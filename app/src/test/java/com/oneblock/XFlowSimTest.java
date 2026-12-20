package com.oneblock;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 假的 X 时间线：三帖、菜单、确认框。只验证决策，不向真实账号发送屏蔽。
 */
public class XFlowSimTest {

    @Test
    public void timelineBlockHitsTheMiddlePostAndStopsAtConfirm() {
        FakeX page = FakeX.timeline();
        page.scrollMidTo(1);
        SimResult result = Sim.block(page);
        assertTrue(result.ok);
        assertEquals("@bob", result.blocked);
        assertEquals(Arrays.asList("open:1", "block:@bob", "confirm:@bob"), result.trace);
        assertFalse(page.confirmVisible);
    }

    @Test
    public void nestedHandleMenuStillReachesBlock() {
        FakeX page = FakeX.timeline();
        page.nested = true;
        page.scrollMidTo(2);
        SimResult result = Sim.block(page);
        assertTrue(result.ok);
        assertEquals("@cara", result.blocked);
        assertTrue(result.trace.contains("expand:@cara"));
        assertEquals("confirm:@cara", result.trace.get(result.trace.size() - 1));
    }

    @Test
    public void alreadyBlockedFailsFastWithoutConfirm() {
        FakeX page = FakeX.timeline();
        page.alreadyBlocked = true;
        page.scrollMidTo(0);
        SimResult result = Sim.block(page);
        assertFalse(result.ok);
        assertEquals("已经屏蔽过了", result.reason);
        assertEquals(null, result.blocked);
        assertFalse(result.trace.contains("confirm:@alice"));
    }

    @Test
    public void missedMenuRetriesWithoutLeavingTheTimeline() {
        FakeX page = FakeX.timeline();
        page.dropFirstMenuOpen = true;
        page.scrollMidTo(1);
        SimResult result = Sim.block(page);
        assertTrue(result.ok);
        assertEquals("@bob", result.blocked);
        assertFalse(page.leftTimeline);
        assertTrue(result.trace.contains("retry-open"));
    }

    @Test
    public void secondTapCancelsAStuckConfirm() {
        FakeX page = FakeX.timeline();
        page.confirmStuck = true;
        page.scrollMidTo(1);
        SimResult result = Sim.block(page);
        assertFalse(result.ok);
        assertTrue(page.confirmVisible);
        result = Sim.cancel(page);
        assertTrue(result.cancelled);
        assertFalse(page.confirmVisible);
        assertFalse(page.leftTimeline);
    }

    static final class SimResult {
        boolean ok;
        boolean cancelled;
        String blocked;
        String reason = "";
        final List<String> trace = new ArrayList<String>();
    }

    static final class Sim {
        static SimResult block(FakeX page) {
            SimResult out = new SimResult();
            int target = MatchRules.pickCenterIndex(page.optionTops(), page.height);
            if (target < 0) {
                out.reason = "没有帖子";
                return out;
            }
            String[] before = page.handleKeys();
            if (!page.openMenu(target)) {
                out.trace.add("retry-open");
                if (!page.openMenu(target)) {
                    out.reason = "菜单没打开";
                    return out;
                }
            } else {
                out.trace.add("open:" + target);
            }
            if (page.menuHasUnblock() && !page.menuHasBlock()) {
                out.reason = "已经屏蔽过了";
                page.closePanel();
                return out;
            }
            if (!page.menuHasBlock()) {
                int fresh = MatchRules.firstNewHandle(page.handleKeys(), before);
                String opened = fresh < 0 ? "" : page.handleText(fresh);
                if (fresh < 0 || !page.expandHandle(fresh)) {
                    out.reason = "找不到屏蔽";
                    page.closePanel();
                    return out;
                }
                out.trace.add("expand:" + opened);
            }
            String user = page.menuUser();
            if (!page.tapBlock()) {
                out.reason = "屏蔽没点上";
                page.closePanel();
                return out;
            }
            out.trace.add("block:" + user);
            if (!page.tapConfirm()) {
                out.reason = "确认卡住";
                return out;
            }
            out.trace.add("confirm:" + user);
            out.ok = true;
            out.blocked = user;
            return out;
        }

        static SimResult cancel(FakeX page) {
            SimResult out = new SimResult();
            page.closePanel();
            out.cancelled = true;
            return out;
        }
    }

    static final class FakeX {
        final int height = 2000;
        final String[] users = new String[] {"@alice", "@bob", "@cara"};
        final int[] tops = new int[] {240, 880, 1460};
        int focus = 1;
        boolean nested;
        boolean alreadyBlocked;
        boolean dropFirstMenuOpen;
        boolean confirmStuck;
        boolean menuOpen;
        boolean submenuOpen;
        boolean confirmVisible;
        boolean leftTimeline;
        int openAttempts;
        String menuUser;

        static FakeX timeline() {
            return new FakeX();
        }

        void scrollMidTo(int index) {
            focus = index;
            int mid = height / 2;
            int shift = mid - 40 - tops[index];
            for (int i = 0; i < tops.length; i++) {
                tops[i] += shift;
            }
        }

        int[] optionTops() {
            return tops;
        }

        String[] handleKeys() {
            List<String> keys = new ArrayList<String>();
            for (int i = 0; i < users.length; i++) {
                keys.add(users[i] + "|36|" + tops[i]);
            }
            if (menuOpen && nested && !submenuOpen) {
                keys.add(users[focus] + "|72|1520");
            }
            return keys.toArray(new String[0]);
        }

        String handleText(int index) {
            String[] keys = handleKeys();
            if (index < 0 || index >= keys.length) {
                return "";
            }
            return keys[index].split("\\|")[0];
        }

        boolean openMenu(int index) {
            openAttempts++;
            if (dropFirstMenuOpen && openAttempts == 1) {
                return false;
            }
            focus = index;
            menuOpen = true;
            submenuOpen = !nested;
            menuUser = users[index];
            return true;
        }

        boolean menuHasBlock() {
            return menuOpen && submenuOpen && !alreadyBlocked;
        }

        boolean menuHasUnblock() {
            return menuOpen && submenuOpen && alreadyBlocked;
        }

        String menuUser() {
            return menuUser;
        }

        boolean expandHandle(int index) {
            if (!menuOpen || !nested) {
                return false;
            }
            String label = handleText(index);
            submenuOpen = true;
            return label.equals(users[focus]);
        }

        boolean tapBlock() {
            if (!menuHasBlock()) {
                return false;
            }
            confirmVisible = true;
            return true;
        }

        boolean tapConfirm() {
            if (!confirmVisible || confirmStuck) {
                return false;
            }
            confirmVisible = false;
            menuOpen = false;
            submenuOpen = false;
            return true;
        }

        void closePanel() {
            confirmVisible = false;
            menuOpen = false;
            submenuOpen = false;
        }
    }
}
