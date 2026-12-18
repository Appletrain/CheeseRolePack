package com.cheese.rolepack.compat;

import com.cheese.rolepack.compat.CowboyGigantismCompat.Binding;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GigantismTest {
    @Test void onlyActualGrantsAreReleasedAndRepeatedChecksPreserveOwnership() {
        var calls = new AtomicInteger();
        assertEquals(Binding.EXISTING, Binding.check(false, true, calls::incrementAndGet));
        Binding.EXISTING.release(calls::decrementAndGet);
        assertEquals(0, calls.get());
        var owned = Binding.check(false, false, calls::incrementAndGet);
        assertEquals(Binding.ADDED, owned);
        owned = Binding.check(owned == Binding.ADDED, true, calls::incrementAndGet);
        assertEquals(1, calls.get());
        owned = owned.release(calls::decrementAndGet);
        owned.release(calls::decrementAndGet);
        assertEquals(0, calls.get());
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
