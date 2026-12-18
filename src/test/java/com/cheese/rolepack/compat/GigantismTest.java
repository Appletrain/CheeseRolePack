package com.cheese.rolepack.compat;

import com.cheese.rolepack.compat.CowboyGigantismCompat.Binding;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GigantismTest {
    @Test void bothSharedAndSoleOwnersReleaseTheirOwnClaimOnce() {
        for (Binding state : new Binding[]{Binding.EXISTING, Binding.ADDED}) {
            var releases = new AtomicInteger();
            Binding released = state.release(releases::incrementAndGet);
            released.release(releases::incrementAndGet);
            assertEquals(1, releases.get());
        }
    }

    @Test void forcedClearCannotBeUndoneByPeriodicChecks() {
        assertTrue(Binding.NEW.canClaim(false));
        assertTrue(Binding.ADDED.canClaim(true));
        assertTrue(Binding.EXISTING.canClaim(true));
        assertFalse(Binding.EXISTING.canClaim(false));
        assertFalse(Binding.ADDED.canClaim(false));
        assertFalse(Binding.RELEASED.canClaim(true));
    }

    @Test void noRetryWhenAbsentOrUnregistered() {
        for (Binding state : new Binding[]{Binding.ABSENT, Binding.UNREGISTERED, Binding.RELEASED}) {
            assertFalse(state.needsCheck(100));
            assertFalse(state.needsCheck(101));
        }
        assertTrue(Binding.NEW.needsCheck(1));
        assertTrue(Binding.ADDED.needsCheck(100));
        assertFalse(Binding.ADDED.needsCheck(101));
    }
}
