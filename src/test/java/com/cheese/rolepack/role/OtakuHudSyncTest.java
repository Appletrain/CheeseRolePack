package com.cheese.rolepack.role;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OtakuHudSyncTest {
    @Test
    void idleDoesNotRefreshAndFinalCooldownTickShowsReady() {
        assertFalse(OtakuRoleData.hudSecondChanged(0, 0));
        assertFalse(OtakuRoleData.hudSecondChanged(20, 19));
        assertTrue(OtakuRoleData.hudSecondChanged(21, 20));
        assertTrue(OtakuRoleData.hudSecondChanged(1, 0));
    }

    @Test
    void timersRefreshWhenDisplayedSecondsChangeRegardlessOfPlayerTick() {
        for (int duration : new int[]{OtakuRole.ROLL_DURATION_TICKS, OtakuRole.ROLL_COOLDOWN_TICKS}) {
            for (int before = duration; before > 0; --before) {
                int after = before - 1;
                assertEquals((before + 19) / 20 != (after + 19) / 20,
                        OtakuRoleData.hudSecondChanged(before, after));
            }
        }
    }
}
