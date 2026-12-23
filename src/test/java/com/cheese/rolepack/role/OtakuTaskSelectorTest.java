package com.cheese.rolepack.role;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class OtakuTaskSelectorTest {
    @Test
    void weightsApplyWithinGroupsAndEmptyGroupsDropOut() {
        var random = RandomSource.create(1234L);
        var tasks = List.of(Map.entry("EAT", 1f), Map.entry("DRINK", 3f),
                Map.entry("EXERCISE", 1f), Map.entry("SLEEP", 20f));
        int eat = 0, drink = 0, exercise = 0;
        for (int i = 0; i < 20000; i++) {
            switch (OtakuTaskSelector.pickWeighted(random, tasks)) {
                case "EAT" -> eat++;
                case "DRINK" -> drink++;
                case "EXERCISE" -> exercise++;
                case "SLEEP" -> {}
                default -> fail();
            }
        }
        assertEquals(0.50, (eat + drink) / 20000.0, 0.015);
        assertEquals(0.40, exercise / 20000.0, 0.015);
        assertEquals(0.25, (double) eat / (eat + drink), 0.02);
        assertEquals("SLEEP", OtakuTaskSelector.pickWeighted(random,
                List.of(Map.entry("EAT", 0f), Map.entry("SLEEP", 1f))));
        assertNull(OtakuTaskSelector.pickWeighted(random, List.of()));
    }
}
