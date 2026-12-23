package com.cheese.rolepack;

import com.cheese.rolepack.content.FoodSoundServer;
import com.cheese.rolepack.role.OtakuKnockbackTracker;
import net.minecraft.resources.ResourceLocation;
import org.agmas.noellesroles.init.XiaoNaoHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OtakuMechanicsTest {

    @AfterEach
    void tearDown() {
        FoodSoundServer.clearPickupSoundCooldowns();
    }

    @Test
    void burgerPickupSoundHasTenSecondPerPlayerCooldown() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        assertEquals(200L, FoodSoundServer.PICKUP_SOUND_COOLDOWN_TICKS);

        // 首次切换立即触发
        assertTrue(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1000L));
        // 10 秒内（199 tick 内）重复切换全部被拦截，且不会顺延冷却
        assertFalse(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1001L));
        assertFalse(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1100L));
        assertFalse(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1199L));

        // 其他玩家互不影响
        assertTrue(FoodSoundServer.tryConsumePickupSoundCooldown(playerB, 1050L));
        assertFalse(FoodSoundServer.tryConsumePickupSoundCooldown(playerB, 1249L));

        // 满 200 tick（10 秒）后再次允许播放，并刷新下一轮 10 秒冷却
        assertTrue(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1200L));
        assertFalse(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1399L));
        assertTrue(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1400L));

        // 清空后立刻允许再次播放
        FoodSoundServer.clearPickupSoundCooldowns();
        assertTrue(FoodSoundServer.tryConsumePickupSoundCooldown(playerA, 1401L));
    }

    @Test
    void terrainKillReasonsAlignWithXiaoNaoPenalty() {
        List<String> terrainPaths = List.of(
                "fell_out_of_train",
                "fall_damage",
                "cant_swim_drowned",
                "swim_in_lava",
                "incinerator_pushed",
                "manhole_suffocation",
                "stalactite_impale",
                "boulder_crush",
                "touch_incorrect",
                "death_in_darkness"
        );

        for (String path : terrainPaths) {
            ResourceLocation reason = ResourceLocation.fromNamespaceAndPath("starrailexpress", path);
            assertTrue(OtakuKnockbackTracker.isTerrainKillReason(reason, false),
                    "Terrain kill should be attributed when killer is null: " + path);
            assertTrue(OtakuKnockbackTracker.isTerrainKillReason(reason, true),
                    "Terrain kill should override stale lastAttacker: " + path);
            assertTrue(XiaoNaoHandler.isXiaoNaoReason(reason),
                    "Attributed terrain kill must trigger native XiaoNaoHandler: " + path);
        }

        // 地图火焰喷射器（killer == null）归因并触发小脑；燃烧手雷（killer != null）不抢人头
        ResourceLocation flamethrower = ResourceLocation.fromNamespaceAndPath("starrailexpress", "flamethrower_burned");
        assertTrue(OtakuKnockbackTracker.isTerrainKillReason(flamethrower, false));
        assertFalse(OtakuKnockbackTracker.isTerrainKillReason(flamethrower, true));
        assertTrue(XiaoNaoHandler.isXiaoNaoReason(flamethrower));

        // 非地形杀不归因给击飞者
        assertFalse(OtakuKnockbackTracker.isTerrainKillReason(
                ResourceLocation.fromNamespaceAndPath("starrailexpress", "knife_stab"), false));
        assertFalse(OtakuKnockbackTracker.isTerrainKillReason(
                ResourceLocation.fromNamespaceAndPath("starrailexpress", "revolver_shot"), false));
        assertFalse(OtakuKnockbackTracker.isTerrainKillReason(null, false));
    }
}
