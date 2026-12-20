package com.oneblock;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 无障碍服务：读当前窗口控件树，点击「更多 / 拉黑 / 确认」。
 */
public class BlockAccessibilityService extends AccessibilityService {

    public static volatile BlockAccessibilityService instance;

    /** 最近一次窗口所属包名，getRootInActiveWindow 拿不到时兜底用。 */
    public volatile String lastPackage = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Logx.init(this);
        Logx.add(this, "无障碍服务已连接");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        CharSequence p = event.getPackageName();
        if (p == null) {
            return;
        }
        String pkg = p.toString();
        // 悬浮球自己的窗口、状态栏事件不能盖掉正在看的 App，否则箭头会闪、流程会认错包名
        if (pkg.equals(getPackageName()) || "com.android.systemui".equals(pkg)) {
            return;
        }
        lastPackage = pkg;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        Logx.add(getApplicationContext(), "无障碍服务已断开");
        return super.onUnbind(intent);
    }

    public AccessibilityNodeInfo root() {
        try {
            AccessibilityNodeInfo fromWindows = rootFromWindows();
            if (fromWindows != null) {
                return fromWindows;
            }
            // 没有别的 App 窗口时，才读自己的界面（设置页，或 debug 里的模拟时间线）
            return getRootInActiveWindow();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 悬浮窗有时会变成 active window。优先拿目标 App 自己的窗口，避免读到「拉」字球。
     */
    private AccessibilityNodeInfo rootFromWindows() {
        List<AccessibilityWindowInfo> windows;
        try {
            windows = getWindows();
        } catch (Throwable t) {
            return null;
        }
        if (windows == null || windows.isEmpty()) {
            return null;
        }
        AccessibilityNodeInfo best = null;
        int bestScore = -1;
        for (int i = 0; i < windows.size(); i++) {
            AccessibilityWindowInfo w = windows.get(i);
            if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                continue;
            }
            AccessibilityNodeInfo r;
            try {
                r = w.getRoot();
            } catch (Throwable t) {
                continue;
            }
            if (r == null) {
                continue;
            }
            String pkg = UiUtil.s(r.getPackageName());
            if (pkg.isEmpty() || pkg.equals(getPackageName())) {
                continue;
            }
            int score = 0;
            if (w.isActive()) {
                score += 4;
            }
            if (w.isFocused()) {
                score += 2;
            }
            if (!lastPackage.isEmpty() && pkg.equals(lastPackage)) {
                score += 3;
            }
            if (score > bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return best;
    }

    /**
     * 点控件：自己能点就 performAction；不能点就按坐标点它中心。
     * 不再「信任某个可点击祖先」——B站的黑名单确认按钮就是这种坑：
     * 祖先 clickable=true，performAction 返回成功，实际什么都没发生。
     */
    public boolean clickNode(AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (node.isClickable()) {
            try {
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        Rect r = UiUtil.rect(node);
        if (r.width() > 0 && r.height() > 0) {
            return tap(r.centerX(), r.centerY());
        }
        AccessibilityNodeInfo target = UiUtil.clickableParent(node);
        if (target != null) {
            try {
                return target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public boolean tap(int x, int y) {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(p, 0, 50);
            GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
            final CountDownLatch done = new CountDownLatch(1);
            final boolean[] finished = new boolean[] {false};
            boolean dispatched = dispatchGesture(gd, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    finished[0] = true;
                    done.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    done.countDown();
                }
            }, null);
            if (!dispatched) {
                return false;
            }
            // 等到这一下真的点完再找下一步，避免菜单还没出来就开始扫
            done.await(220, TimeUnit.MILLISECONDS);
            return finished[0] || dispatched;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 按屏幕相对坐标点一下（0~1），用于没有文字/描述的头像之类。 */
    public boolean tapPercent(float px, float py) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int x = (int) (dm.widthPixels * px);
        int y = (int) (dm.heightPixels * py);
        return tap(x, y);
    }

    public int screenHeight() {
        return getResources().getDisplayMetrics().heightPixels;
    }
}
