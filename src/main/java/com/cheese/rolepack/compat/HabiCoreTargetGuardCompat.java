package com.cheese.rolepack.compat;

import com.habitrain.core.api.role.v3.SkillTargetGuardApi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * 可选桥接 {@code habitrain_core} 2.1+ 的 {@link SkillTargetGuardApi}：
 * 让本模组的范围技能、爆炸、地雷与击退效果同步尊重核心与其他附属模组注册的目标保护
 * （淘汰休息区、维修模式、假人、结界/免疫职业等）。
 */
public final class HabiCoreTargetGuardCompat {

    private static final boolean CORE_LOADED = FabricLoader.getInstance().isModLoaded("habitrain_core");

    private HabiCoreTargetGuardCompat() {
    }

    public static boolean isTargetBlocked(@Nullable Player caster, @Nullable Player target) {
        if (target == null) {
            return true;
        }
        return isTargetBlocked(caster, target.getUUID());
    }

    public static boolean isTargetBlocked(@Nullable Player caster, @Nullable UUID targetUuid) {
        if (!CORE_LOADED || targetUuid == null) {
            return false;
        }
        return Impl.isBlocked(caster, targetUuid);
    }

    private static final class Impl {
        private static boolean isBlocked(@Nullable Player caster, UUID targetUuid) {
            try {
                return SkillTargetGuardApi.isServerTargetBlocked(caster, targetUuid);
            } catch (Throwable ignored) {
                return false;
            }
        }
    }
}
