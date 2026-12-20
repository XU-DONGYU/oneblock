package com.oneblock;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 用假标签核对 X 选择规则。不连接真实 X，也不执行拉黑。
 */
public class MatchRulesTest {

    @Test
    public void optionsLabelsCoverChineseAndEnglish() {
        assertTrue(MatchRules.isOptionsLabel("发帖选项"));
        assertTrue(MatchRules.isOptionsLabel("更多选项"));
        assertTrue(MatchRules.isOptionsLabel("Post options"));
        assertTrue(MatchRules.isOptionsLabel("More options"));
        assertFalse(MatchRules.isOptionsLabel("分享"));
    }

    @Test
    public void blockMenuDoesNotTreatUnblockAsBlock() {
        assertTrue(MatchRules.isBlockMenuItem("屏蔽 @demo"));
        assertTrue(MatchRules.isBlockMenuItem("Block @demo"));
        assertTrue(MatchRules.isBlockMenuItem("拉黑 @demo"));
        assertFalse(MatchRules.isBlockMenuItem("取消屏蔽 @demo"));
        assertFalse(MatchRules.isBlockMenuItem("Unblock @demo"));
        assertFalse(MatchRules.isBlockMenuItem("Blocked accounts"));
        assertFalse(MatchRules.isConfirmLabel("屏蔽 @demo"));
        assertTrue(MatchRules.isConfirmLabel("屏蔽"));
        assertTrue(MatchRules.isConfirmLabel("Block"));
    }

    @Test
    public void centerPickUsesThePostUnderTheMidline() {
        // 屏幕高 2000，中线 1000。三条帖的「发帖选项」分别在 220、860、1280。
        int[] tops = new int[] {220, 860, 1280};
        assertEquals(1, MatchRules.pickCenterIndex(tops, 2000));
    }

    @Test
    public void centerPickFallsBackToNearestWhenAllAreBelowMidline() {
        int[] tops = new int[] {1200, 1500, 1800};
        assertEquals(0, MatchRules.pickCenterIndex(tops, 2000));
    }

    @Test
    public void jitterWithinSlopCountsAsStable() {
        assertTrue(MatchRules.near(10, 20, 40, 60, 12, 21, 41, 59, 3));
        assertFalse(MatchRules.near(10, 20, 40, 60, 20, 20, 40, 60, 3));
    }

    @Test
    public void nestedMenuFindsOnlyTheHandleThatAppearedAfterOpening() {
        String[] before = new String[] {"@alice|40|200", "@bob|40|860"};
        String[] after = new String[] {
                "@alice|40|200",
                "@bob|40|860",
                "@bob|80|1500"
        };
        assertEquals(2, MatchRules.firstNewHandle(after, before));
    }

    @Test
    public void panelDetectionClosesOnlyWhenOurSheetIsVisible() {
        assertTrue(MatchRules.panelOpen(new String[] {"首页", "屏蔽 @bob", "举报"}));
        assertTrue(MatchRules.panelOpen(new String[] {"屏蔽"}));
        assertFalse(MatchRules.panelOpen(new String[] {"首页", "@bob", "发帖选项"}));
    }
}
