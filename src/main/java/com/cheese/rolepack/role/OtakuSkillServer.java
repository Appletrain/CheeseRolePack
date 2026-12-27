package com.cheese.rolepack.role;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.content.item.RollAnimPayload;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

/**
 * 「肥宅」的服务端 tick 驱动。
 *
 * <p>每 tick 遍历所有玩家，只对<b>正在扮演肥宅</b>的人执行
 * {@link OtakuRole#tickPlayer}（缓慢维持、任务计数、滚动物理、冷却递减）。</p>
 *
 * <p>用全局 tick 而不是职业自带 tick 事件的原因：滚动需要每 tick 连续施加
 * 速度与碰撞处理，用全局 tick 最直接，也方便在职业未分配时安全跳过。</p>
 */
final class OtakuSkillServer {

    private OtakuSkillServer() {
    }

    static void register() {
        OtakuKnockbackTracker.register();
        // 中途加入或重新进入追踪范围的玩家可能错过了开始包。只补发公开的动画状态。
        EntityTrackingEvents.START_TRACKING.register((entity, viewer) -> {
            if (!(entity instanceof ServerPlayer player) || player.level() != viewer.level()) return;
            OtakuRoleData data = OtakuRole.dataOf(player);
            if (data != null && data.isRolling() && ServerPlayNetworking.canSend(viewer, RollAnimPayload.ID)) {
                ServerPlayNetworking.send(viewer, new RollAnimPayload(player.getId(), true));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            OtakuKnockbackTracker.tick(server);
            for (var level : server.getAllLevels()) {
                for (ServerPlayer player : level.players()) {
                    OtakuRoleData data = OtakuRole.dataOf(player);
                    if (data == null) continue;
                    try {
                        if (OtakuRole.isOtaku(player)) {
                            OtakuRole.tickPlayer(player, data);
                        } else {
                            OtakuRole.cleanup(player, data);
                        }
                    } catch (RuntimeException failure) {
                        try {
                            OtakuRole.cleanup(player, data);
                        } catch (RuntimeException cleanupFailure) {
                            failure.addSuppressed(cleanupFailure);
                        }
                        CheeseRolePack.LOGGER.warn("[肥宅] tick 异常，已尝试清理", failure);
                    }
                }
            }
        });
    }
}
