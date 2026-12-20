package com.oneblock;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 不依赖 Android 的匹配规则，方便在本地用假页面核对，而不去点真实账号。
 */
public final class MatchRules {

    private static final Pattern HANDLE = Pattern.compile("^@[^\\s]+$");
    private static final Pattern UNBLOCK = Pattern.compile(
            "(取消屏蔽|解除屏蔽|取消封锁|解除封锁|取消拉黑|unblock)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern BLOCK_WORD = Pattern.compile(
            "^(block|屏蔽|封锁|拉黑)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CONFIRM = Pattern.compile(
            "^(block|屏蔽|封锁|拉黑|确定|确认)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OPTIONS = Pattern.compile(
            "^(发帖选项|帖子选项|更多|更多选项|more|more options|post options|post actions)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private MatchRules() {
    }

    public static String norm(String s) {
        return s == null ? "" : s.trim();
    }

    public static boolean isHandle(String s) {
        return HANDLE.matcher(norm(s)).matches();
    }

    public static boolean isUnblock(String s) {
        String v = norm(s);
        return !v.isEmpty() && UNBLOCK.matcher(v).find();
    }

    /** 菜单里的「屏蔽 @某人 / Block @someone」。取消屏蔽不算。 */
    public static boolean isBlockMenuItem(String s) {
        String v = norm(s);
        if (v.isEmpty() || isUnblock(v)) {
            return false;
        }
        String lower = v.toLowerCase(Locale.ROOT);
        if (lower.startsWith("blocked") || lower.startsWith("blocking")) {
            return false;
        }
        return BLOCK_WORD.matcher(v).find();
    }

    /** 确认弹窗上的短按钮，避免把「屏蔽 @某人」再点一次。 */
    public static boolean isConfirmLabel(String s) {
        return CONFIRM.matcher(norm(s)).matches();
    }

    public static boolean isOptionsLabel(String s) {
        return OPTIONS.matcher(norm(s)).matches();
    }

    public static boolean near(int l1, int t1, int r1, int b1, int l2, int t2, int r2, int b2, int slop) {
        return Math.abs(l1 - l2) <= slop
                && Math.abs(t1 - t2) <= slop
                && Math.abs(r1 - r2) <= slop
                && Math.abs(b1 - b2) <= slop;
    }

    /**
     * 与原来的 pickCenter 相同：取顶部不超过中线、且最靠下的那个。
     * 如果全都在中线下面，改取离中线最近的，避免退回列表第一个而点错帖。
     * tops 与返回下标对应；没有候选时返回 -1。
     */
    public static int pickCenterIndex(int[] tops, int screenHeight) {
        if (tops == null || tops.length == 0) {
            return -1;
        }
        int mid = screenHeight / 2;
        int best = -1;
        int bestTop = Integer.MIN_VALUE;
        for (int i = 0; i < tops.length; i++) {
            if (tops[i] <= mid && tops[i] > bestTop) {
                bestTop = tops[i];
                best = i;
            }
        }
        if (best >= 0) {
            return best;
        }
        int nearest = 0;
        int nearestDist = Math.abs(tops[0] - mid);
        for (int i = 1; i < tops.length; i++) {
            int d = Math.abs(tops[i] - mid);
            if (d < nearestDist) {
                nearestDist = d;
                nearest = i;
            }
        }
        return nearest;
    }

    /**
     * 菜单打开后，找出新出现的 @handle。
     * keys 为 "text|left|top"，before 是打开菜单前的快照。
     */
    public static int firstNewHandle(String[] keys, String[] before) {
        if (keys == null) {
            return -1;
        }
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            if (key == null) {
                continue;
            }
            int bar = key.indexOf('|');
            String text = bar < 0 ? key : key.substring(0, bar);
            if (!isHandle(text)) {
                continue;
            }
            if (!contains(before, key)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean contains(String[] arr, String key) {
        if (arr == null) {
            return false;
        }
        for (int i = 0; i < arr.length; i++) {
            if (key.equals(arr[i])) {
                return true;
            }
        }
        return false;
    }

    /** 面板还开着：看得到屏蔽、取消屏蔽，或确认按钮。 */
    public static boolean panelOpen(String[] labels) {
        if (labels == null) {
            return false;
        }
        for (int i = 0; i < labels.length; i++) {
            String s = labels[i];
            if (isBlockMenuItem(s) || isUnblock(s) || isConfirmLabel(s)) {
                return true;
            }
            String v = norm(s);
            if (v.equals("举报") || v.equalsIgnoreCase("report")
                    || v.equals("取消") || v.equalsIgnoreCase("cancel")) {
                return true;
            }
        }
        return false;
    }
}
