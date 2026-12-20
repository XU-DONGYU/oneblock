package com.oneblock;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 流程执行器：按当前前台包名挑一套步骤，逐步执行。
 */
public final class FlowEngine {

    public static final int STATE_IDLE = 0;
    public static final int STATE_RUNNING = 1;
    public static final int STATE_OK = 2;
    public static final int STATE_FAIL = 3;

    public interface Listener {
        void onState(int state, String msg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long WATCHDOG_MS = 45000L;
    private static volatile Listener listener;
    private static volatile boolean running;
    private static volatile boolean cancelRequested;
    private static volatile boolean restartRequested;
    private static volatile long startedAt;
    private static volatile int runSeq;
    private static volatile Context appContext;
    private static volatile BlockAccessibilityService lastSvc;
    private static volatile String lastSource = "悬浮球";

    /** 打开 X 菜单前屏幕上已有的 @handle，用来识别菜单里新冒出来的那一行。 */
    private static String[] handlesBeforeMenu = new String[0];

    private FlowEngine() {
    }

    public static void init(Context c) {
        appContext = c.getApplicationContext();
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static boolean isRunning() {
        return running;
    }

    private static void emit(final int state, final String msg) {
        Listener l = listener;
        if (l != null) {
            l.onState(state, msg);
        }
    }

    private static void toast(final String msg) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                Context ctx = appContext;
                if (ctx == null) {
                    return;
                }
                try {
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 执行中再点球：立刻停掉当前这一轮，收起自己打开的面板，然后重跑。 */
    public static void cancelAndRestart(BlockAccessibilityService svc, String source) {
        if (!running) {
            runAsync(svc, source);
            return;
        }
        cancelRequested = true;
        restartRequested = true;
        lastSvc = svc;
        lastSource = source;
        Logx.add(svc, "执行中再次点击，取消并重试");
    }

    public static void runAsync(final BlockAccessibilityService svc, final String source) {
        if (svc == null) {
            toast("先去设置里打开无障碍服务");
            return;
        }
        if (running) {
            long elapsed = System.currentTimeMillis() - startedAt;
            if (elapsed < WATCHDOG_MS) {
                cancelAndRestart(svc, source);
                return;
            }
            Logx.add(svc, "上一次执行卡了 " + (elapsed / 1000) + " 秒，强制重置");
            runSeq++;
            running = false;
            cancelRequested = false;
        }
        startRun(svc, source);
    }

    private static void startRun(final BlockAccessibilityService svc, final String source) {
        running = true;
        cancelRequested = false;
        restartRequested = false;
        startedAt = System.currentTimeMillis();
        lastSvc = svc;
        lastSource = source;
        final int myRun = ++runSeq;
        emit(STATE_RUNNING, "执行中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean cancelled = false;
                try {
                    cancelled = execute(svc, source, myRun);
                } catch (Throwable t) {
                    Logx.add(svc, "执行异常：" + t);
                    emit(STATE_FAIL, "异常：" + t);
                } finally {
                    if (runSeq == myRun) {
                        running = false;
                        boolean restart = restartRequested && cancelled;
                        restartRequested = false;
                        cancelRequested = false;
                        if (restart && lastSvc != null) {
                            startRun(lastSvc, lastSource);
                        } else if (cancelled) {
                            emit(STATE_IDLE, "");
                        }
                    }
                }
            }
        }, "oneblock-flow").start();
    }

    private static boolean stopped(int myRun) {
        return cancelRequested || runSeq != myRun || Thread.currentThread().isInterrupted();
    }

    /** 同一个包可能配了多套流程（比如抖音的视频页和直播间），按 detect 特征挑。 */
    private static Flow pickFlow(AccessibilityNodeInfo root, List<Flow> flows, String pkg) {
        Flow fallback = null;
        for (int i = 0; i < flows.size(); i++) {
            Flow f = flows.get(i);
            if (!f.packages.contains(pkg)) {
                continue;
            }
            if (f.detect() == null) {
                if (fallback == null) {
                    fallback = f;
                }
                continue;
            }
            if (matchesDetect(root, f)) {
                return f;
            }
        }
        return fallback;
    }

    private static boolean matchesDetect(AccessibilityNodeInfo root, Flow f) {
        Pattern p = f.detect();
        if (root == null || p == null) {
            return false;
        }
        List<AccessibilityNodeInfo> cands;
        if (f.detectFind != null && f.detectFind.length() > 0) {
            try {
                cands = root.findAccessibilityNodeInfosByText(f.detectFind);
            } catch (Throwable t) {
                cands = null;
            }
            if (cands == null) {
                return false;
            }
        } else {
            cands = UiUtil.flatten(root, 400);
        }
        return UiUtil.find(cands, f.detectBy, p, true) != null;
    }

    /** @return true 表示被取消 */
    private static boolean execute(BlockAccessibilityService svc, String source, int myRun) {
        AccessibilityNodeInfo root = svc.root();
        String pkg = root != null ? UiUtil.s(root.getPackageName()) : "";
        if (pkg.isEmpty()) {
            pkg = svc.lastPackage;
        }
        List<Flow> flows = Flow.load(svc);
        if ("com.oneblock".equals(pkg) && root != null && mockTimeline(root)) {
            pkg = "com.twitter.android";
        }
        Flow flow = pickFlow(root, flows, pkg);
        if (flow == null) {
            String shown = pkg.isEmpty() ? "当前界面" : pkg;
            Logx.add(svc, "[" + source + "] " + shown + " 没有配置步骤");
            emit(STATE_FAIL, "没有适配 " + shown);
            return false;
        }
        int attempts = Math.max(1, flow.attempts);
        Logx.add(svc, "[" + source + "] 开始：" + flow.name + " / " + pkg + " / " + flow.steps.size() + " 步"
                + (attempts > 1 ? "（最多 " + attempts + " 次）" : ""));
        String lastFail = "";
        handlesBeforeMenu = snapshotHandles(svc);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (stopped(myRun)) {
                closeOwnPanel(svc, flow, pkg);
                return true;
            }
            String fail = runSteps(svc, flow, pkg, myRun);
            if (fail == null) {
                Logx.add(svc, "[" + source + "] 完成：" + flow.name);
                emit(STATE_OK, "完成：" + flow.name);
                return false;
            }
            if ("已取消".equals(fail)) {
                closeOwnPanel(svc, flow, pkg);
                return true;
            }
            lastFail = fail;
            Logx.add(svc, "[" + source + "] 第 " + attempt + " 次尝试卡在：" + fail);
            if (attempt < attempts) {
                resetState(svc, flow, pkg);
            }
        }
        emit(STATE_FAIL, lastFail);
        return false;
    }

    /**
     * 重试前收拾现场。X 只在自己的菜单/确认框还开着时才返回，避免一次失败把人踢出当前页。
     * 其他 App 仍沿用原来的 resetFind / 返回策略。
     */
    private static void resetState(BlockAccessibilityService svc, Flow flow, String pkg) {
        if (isTwitter(pkg) && flow.resetFind.isEmpty()) {
            closeOwnPanel(svc, flow, pkg);
            return;
        }
        if (flow.resetFind.isEmpty()) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            sleep(400);
            return;
        }
        for (int round = 0; round < 2; round++) {
            boolean found = false;
            AccessibilityNodeInfo root = svc.root();
            if (root == null) {
                return;
            }
            for (int i = 0; i < flow.resetFind.size() && !found; i++) {
                try {
                    List<AccessibilityNodeInfo> hits =
                            root.findAccessibilityNodeInfosByText(flow.resetFind.get(i));
                    found = hits != null && !hits.isEmpty();
                } catch (Throwable ignored) {
                }
            }
            if (!found) {
                return;
            }
            Logx.add(svc, "重试前关掉残留面板");
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            sleep(400);
        }
    }

    private static void closeOwnPanel(BlockAccessibilityService svc, Flow flow, String pkg) {
        if (!isTwitter(pkg) && (flow == null || flow.resetFind.isEmpty())) {
            return;
        }
        for (int round = 0; round < 2; round++) {
            if (!panelOpen(svc, flow, pkg)) {
                return;
            }
            Logx.add(svc, "收起残留面板");
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            sleep(280);
        }
    }

    private static boolean panelOpen(BlockAccessibilityService svc, Flow flow, String pkg) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return false;
        }
        if (flow != null && !flow.resetFind.isEmpty()) {
            for (int i = 0; i < flow.resetFind.size(); i++) {
                try {
                    List<AccessibilityNodeInfo> hits =
                            root.findAccessibilityNodeInfosByText(flow.resetFind.get(i));
                    if (hits != null && !hits.isEmpty()) {
                        return true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (!isTwitter(pkg)) {
            return false;
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 500);
        String[] labels = new String[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            String t = UiUtil.s(nodes.get(i).getText());
            String d = UiUtil.s(nodes.get(i).getContentDescription());
            labels[i] = t.isEmpty() ? d : t;
        }
        return MatchRules.panelOpen(labels);
    }

    private static boolean isTwitter(String pkg) {
        return "com.twitter.android".equals(pkg) || "com.oneblock".equals(pkg);
    }

    /** debug 包里的模拟时间线带「发帖选项」，主界面没有，避免在设置页误跑 X 流程。 */
    private static boolean mockTimeline(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 200);
        Pattern p = Pattern.compile("发帖选项");
        return UiUtil.find(nodes, "any", p, true) != null;
    }

    /** 跑一遍整套步骤：成功返回 null，失败返回卡住的那一步。 */
    private static String runSteps(BlockAccessibilityService svc, Flow flow, String pkg, int myRun) {
        for (int i = 0; i < flow.steps.size(); i++) {
            if (stopped(myRun)) {
                return "已取消";
            }
            Flow.Step step = flow.steps.get(i);
            boolean ok = runStep(svc, step, i + 1, pkg, myRun);
            if (stopped(myRun)) {
                return "已取消";
            }
            if (!ok && !step.optional) {
                if (isTwitter(pkg) && sawUnblockWithoutBlock(svc)) {
                    return "已经屏蔽过了";
                }
                return "第" + (i + 1) + "步 " + step.describe();
            }
            if (!ok) {
                Logx.add(svc, "第" + (i + 1) + "步（可跳过）未命中：" + step.describe());
            }
        }
        return null;
    }

    private static boolean sawUnblockWithoutBlock(BlockAccessibilityService svc) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return false;
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 400);
        boolean unblock = false;
        boolean block = false;
        for (int i = 0; i < nodes.size(); i++) {
            String t = UiUtil.s(nodes.get(i).getText());
            String d = UiUtil.s(nodes.get(i).getContentDescription());
            if (MatchRules.isUnblock(t) || MatchRules.isUnblock(d)) {
                unblock = true;
            }
            if (MatchRules.isBlockMenuItem(t) || MatchRules.isBlockMenuItem(d)) {
                block = true;
            }
        }
        return unblock && !block;
    }

    /**
     * 同一个文字可能既出现在正文里、又出现在按钮上（比如抖音视频页的 @作者，正文里也有一份）。
     * 命中多个时优先挑「能点的那个」，否则很可能点在正文上、什么都没发生。
     */
    private static List<AccessibilityNodeInfo> preferClickable(List<AccessibilityNodeInfo> hits) {
        if (hits.size() < 2) {
            return hits;
        }
        List<AccessibilityNodeInfo> out = new ArrayList<AccessibilityNodeInfo>();
        for (int i = 0; i < hits.size(); i++) {
            AccessibilityNodeInfo n = hits.get(i);
            AccessibilityNodeInfo target = n;
            try {
                if (!n.isClickable()) {
                    AccessibilityNodeInfo p = n;
                    for (int d = 0; d < 3 && p != null; d++) {
                        p = p.getParent();
                        if (p != null && p.isClickable()) {
                            android.graphics.Rect a = UiUtil.rect(n);
                            android.graphics.Rect b = UiUtil.rect(p);
                            long an = (long) a.width() * a.height();
                            long bn = (long) b.width() * b.height();
                            // 只接受「紧包着文字」的可点祖先，避免点到整个屏幕那么大的容器
                            if (bn > 0 && bn <= 8 * Math.max(1L, an)) {
                                target = p;
                            }
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            out.add(target);
        }
        return out;
    }

    /** 按 step 的条件找节点：文字优先走系统搜索（快），其他走全量遍历。 */
    private static List<AccessibilityNodeInfo> search(BlockAccessibilityService svc, Flow.Step step) {
        return search(svc, step.by, step.pattern, step.findText, step.compiled());
    }

    private static List<AccessibilityNodeInfo> search(BlockAccessibilityService svc, String by,
                                                     String pattern, String findText, Pattern compiled) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return new ArrayList<AccessibilityNodeInfo>();
        }
        if (("text".equals(by) || "any".equals(by)) && findText != null && findText.length() > 0) {
            List<AccessibilityNodeInfo> found;
            try {
                found = root.findAccessibilityNodeInfosByText(findText);
            } catch (Throwable t) {
                found = null;
            }
            List<AccessibilityNodeInfo> filtered = found == null
                    ? new ArrayList<AccessibilityNodeInfo>()
                    : UiUtil.findAll(found, by, compiled, true);
            if (!filtered.isEmpty() || "text".equals(by)) {
                return filtered;
            }
        }
        return UiUtil.findAll(UiUtil.flatten(root, 500), by, compiled, true);
    }

    private static boolean runStep(BlockAccessibilityService svc, Flow.Step step, int idx,
                                   String pkg, int myRun) {
        String a = step.action;
        if ("wait".equals(a)) {
            sleep(step.ms);
            return !stopped(myRun);
        }
        if ("back".equals(a)) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            sleep(280);
            return !stopped(myRun);
        }
        if ("gesture".equals(a)) {
            int tries = Math.max(1, step.tries);
            boolean hasExpect = step.pattern != null && step.pattern.length() > 0;
            for (int t = 1; t <= tries; t++) {
                if (stopped(myRun)) {
                    return false;
                }
                boolean ok = svc.tapPercent(step.x, step.y);
                Logx.add(svc, "第" + idx + "步 点坐标 " + step.x + "," + step.y
                        + (tries > 1 ? "（第" + t + "/" + tries + "次）" : "") + (ok ? " OK" : " 失败"));
                if (!ok) {
                    return false;
                }
                if (!hasExpect) {
                    sleep(step.gapMs);
                    return true;
                }
                long deadline = System.currentTimeMillis() + Math.max(400L, step.timeoutMs);
                while (System.currentTimeMillis() < deadline) {
                    if (stopped(myRun)) {
                        return false;
                    }
                    if (!search(svc, step).isEmpty()) {
                        Logx.add(svc, "第" + idx + "步 坐标点击生效");
                        sleep(step.gapMs);
                        return true;
                    }
                    sleep(80);
                }
                Logx.add(svc, "第" + idx + "步 点了没反应，等不到 " + step.describe());
                sleep(200);
            }
            return false;
        }
        if ("dump".equals(a)) {
            dumpTree(svc);
            return true;
        }
        if ("waitFor".equals(a)) {
            long deadline = System.currentTimeMillis() + Math.max(300L, step.timeoutMs);
            while (System.currentTimeMillis() < deadline) {
                if (stopped(myRun)) {
                    return false;
                }
                if (!search(svc, step).isEmpty()) {
                    Logx.add(svc, "第" + idx + "步 已就绪 " + step.describe());
                    return true;
                }
                sleep(80);
            }
            return false;
        }
        if ("settle".equals(a)) {
            long deadline = System.currentTimeMillis() + Math.max(500L, step.timeoutMs);
            String last = null;
            while (System.currentTimeMillis() < deadline) {
                if (stopped(myRun)) {
                    return false;
                }
                List<AccessibilityNodeInfo> hits = search(svc, step);
                String sig = hits.isEmpty() ? "" : UiUtil.s(hits.get(0).getText());
                if (!sig.isEmpty() && sig.equals(last)) {
                    Logx.add(svc, "第" + idx + "步 界面已稳定：" + sig);
                    return true;
                }
                last = sig;
                sleep(80);
            }
            Logx.add(svc, "第" + idx + "步 界面还在动，按现状继续");
            return false;
        }

        // 目标一出现就点。位置允许少量抖动；超过 160ms 还在动也点当前坐标，避免一直空等到超时。
        long deadline = System.currentTimeMillis() + Math.max(300L, step.timeoutMs);
        long started = System.currentTimeMillis();
        int revealed = 0;
        boolean expanded = false;
        Rect lastRect = null;
        int stable = 0;
        boolean blockStep = isTwitter(pkg) && looksLikeBlockStep(step);
        while (System.currentTimeMillis() < deadline) {
            if (stopped(myRun)) {
                return false;
            }
            if (blockStep && sawUnblockWithoutBlock(svc)) {
                Logx.add(svc, "第" + idx + "步 已经屏蔽过了");
                return false;
            }
            List<AccessibilityNodeInfo> hits = preferClickable(search(svc, step));
            AccessibilityNodeInfo hit = null;
            if (!hits.isEmpty()) {
                hit = "center".equals(step.pick)
                        ? UiUtil.pickCenter(hits, svc.screenHeight())
                        : hits.get(0);
            }
            if (hit == null) {
                lastRect = null;
                stable = 0;
                long elapsed = System.currentTimeMillis() - started;
                if (blockStep && !expanded && elapsed > 280) {
                    expanded = expandNewHandle(svc, idx);
                }
                if (step.reveal && revealed == 0 && elapsed > 80) {
                    revealed = 1;
                    svc.tapPercent(0.5f, 0.5f);
                } else if (step.reveal && revealed == 1 && elapsed > 420) {
                    // 控制条本来就显示时，第一下会把它关掉，再点一次唤回来
                    revealed = 2;
                    svc.tapPercent(0.5f, 0.5f);
                }
                sleep(40);
                continue;
            }
            Rect r = UiUtil.rect(hit);
            if (lastRect != null && MatchRules.near(
                    r.left, r.top, r.right, r.bottom,
                    lastRect.left, lastRect.top, lastRect.right, lastRect.bottom, 4)) {
                stable++;
            } else {
                stable = 0;
                lastRect = r;
            }
            if (stable >= 1 || System.currentTimeMillis() - started > 160) {
                if (looksLikeOptionsStep(step)) {
                    handlesBeforeMenu = snapshotHandles(svc);
                }
                boolean ok = svc.clickNode(hit);
                String extra = hits.size() > 1 ? "（" + hits.size() + " 个候选，取" + ("center".equals(step.pick) ? "中间" : "第一个") + "）" : "";
                Logx.add(svc, "第" + idx + "步 点击 " + step.describe() + extra + (ok ? " OK" : " 点击未生效"));
                if (!ok) {
                    return false;
                }
                if (!afterClick(svc, step, idx, myRun)) {
                    // 菜单没出来就再点一次，不把整轮直接判死
                    if (!stopped(myRun) && svc.clickNode(hit) && afterClick(svc, step, idx, myRun)) {
                        return true;
                    }
                    return false;
                }
                return true;
            }
            sleep(40);
        }
        return false;
    }

    private static boolean afterClick(BlockAccessibilityService svc, Flow.Step step, int idx, int myRun) {
        if (step.expectGone) {
            long deadline = System.currentTimeMillis() + Math.max(300L, step.expectTimeoutMs);
            while (System.currentTimeMillis() < deadline) {
                if (stopped(myRun)) {
                    return false;
                }
                if (search(svc, step).isEmpty()) {
                    Logx.add(svc, "第" + idx + "步 确认框已关闭");
                    return true;
                }
                sleep(40);
            }
            Logx.add(svc, "第" + idx + "步 确认框还在");
            return false;
        }
        if (step.expect != null && step.expect.length() > 0) {
            Pattern p = Pattern.compile(step.expect, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            long deadline = System.currentTimeMillis() + Math.max(240L, step.expectTimeoutMs);
            while (System.currentTimeMillis() < deadline) {
                if (stopped(myRun)) {
                    return false;
                }
                if (!search(svc, step.expectBy, step.expect, step.expectFind, p).isEmpty()) {
                    Logx.add(svc, "第" + idx + "步 已看到下一步");
                    return true;
                }
                // 有的 X 版本把屏蔽收进 @用户 二级菜单，第一层可能还没有「屏蔽」
                if (looksLikeOptionsStep(step) && firstNewHandle(svc) >= 0) {
                    Logx.add(svc, "第" + idx + "步 菜单已打开，屏蔽在二级入口里");
                    return true;
                }
                sleep(40);
            }
            Logx.add(svc, "第" + idx + "步 点完没等到 " + step.expect);
            return false;
        }
        sleep(step.gapMs);
        return true;
    }

    private static boolean looksLikeOptionsStep(Flow.Step step) {
        String p = step.pattern == null ? "" : step.pattern;
        return p.contains("发帖选项") || p.contains("更多选项") || p.contains("post options")
                || p.contains("more options");
    }

    private static boolean looksLikeBlockStep(Flow.Step step) {
        String p = step.pattern == null ? "" : step.pattern;
        return p.contains("屏蔽") || p.contains("block") || p.contains("拉黑") || p.contains("封锁");
    }

    private static boolean expandNewHandle(BlockAccessibilityService svc, int idx) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return false;
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 500);
        List<AccessibilityNodeInfo> handles = new ArrayList<AccessibilityNodeInfo>();
        List<String> keys = new ArrayList<String>();
        for (int i = 0; i < nodes.size(); i++) {
            AccessibilityNodeInfo n = nodes.get(i);
            String t = UiUtil.s(n.getText());
            String d = UiUtil.s(n.getContentDescription());
            String label = MatchRules.isHandle(t) ? t : (MatchRules.isHandle(d) ? d : "");
            if (label.isEmpty()) {
                continue;
            }
            Rect r = UiUtil.rect(n);
            handles.add(n);
            keys.add(label + "|" + r.left + "|" + r.top);
        }
        int fresh = MatchRules.firstNewHandle(keys.toArray(new String[0]), handlesBeforeMenu);
        if (fresh < 0 || fresh >= handles.size()) {
            return false;
        }
        Logx.add(svc, "第" + idx + "步 展开菜单里的 " + keys.get(fresh));
        return svc.clickNode(handles.get(fresh));
    }

    private static int firstNewHandle(BlockAccessibilityService svc) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return -1;
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 500);
        List<String> keys = new ArrayList<String>();
        for (int i = 0; i < nodes.size(); i++) {
            AccessibilityNodeInfo n = nodes.get(i);
            String t = UiUtil.s(n.getText());
            String d = UiUtil.s(n.getContentDescription());
            String label = MatchRules.isHandle(t) ? t : (MatchRules.isHandle(d) ? d : "");
            if (label.isEmpty()) {
                continue;
            }
            Rect r = UiUtil.rect(n);
            keys.add(label + "|" + r.left + "|" + r.top);
        }
        return MatchRules.firstNewHandle(keys.toArray(new String[0]), handlesBeforeMenu);
    }

    private static String[] snapshotHandles(BlockAccessibilityService svc) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            return new String[0];
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 500);
        List<String> keys = new ArrayList<String>();
        for (int i = 0; i < nodes.size(); i++) {
            AccessibilityNodeInfo n = nodes.get(i);
            String t = UiUtil.s(n.getText());
            String d = UiUtil.s(n.getContentDescription());
            String label = MatchRules.isHandle(t) ? t : (MatchRules.isHandle(d) ? d : "");
            if (label.isEmpty()) {
                continue;
            }
            Rect r = UiUtil.rect(n);
            keys.add(label + "|" + r.left + "|" + r.top);
        }
        return keys.toArray(new String[0]);
    }

    /** 长按悬浮球：把当前界面能看到的控件打出来，方便照着改 flows.json。 */
    public static void dumpTree(final BlockAccessibilityService svc) {
        AccessibilityNodeInfo root = svc.root();
        if (root == null) {
            Logx.add(svc, "抓取失败：读不到当前界面（锁屏或安全窗口？）");
            return;
        }
        List<AccessibilityNodeInfo> nodes = UiUtil.flatten(root, 500);
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (int i = 0; i < nodes.size(); i++) {
            AccessibilityNodeInfo n = nodes.get(i);
            if (!n.isVisibleToUser()) {
                continue;
            }
            String t = UiUtil.s(n.getText());
            String d = UiUtil.s(n.getContentDescription());
            if (t.isEmpty() && d.isEmpty() && !n.isClickable()) {
                continue;
            }
            sb.append(UiUtil.describe(n)).append('\n');
            shown++;
            if (shown >= 150) {
                break;
            }
        }
        final String all = sb.toString();
        Logx.add(svc, "界面控件 " + shown + " 个（已复制到剪贴板）：");
        String[] lines = all.split("\n");
        int max = Math.min(lines.length, 40);
        for (int i = 0; i < max; i++) {
            Logx.add(svc, "  " + lines[i]);
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("oneblock", all));
                    }
                } catch (Throwable ignored) {
                }
                try {
                    Toast.makeText(svc, "控件树已复制（" + all.length() + " 字）", Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void sleep(long ms) {
        long end = System.currentTimeMillis() + Math.max(0L, ms);
        while (System.currentTimeMillis() < end) {
            if (cancelRequested) {
                return;
            }
            try {
                Thread.sleep(Math.min(30L, Math.max(1L, end - System.currentTimeMillis())));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
