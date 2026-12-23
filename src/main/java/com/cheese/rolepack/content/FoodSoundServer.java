package com.cheese.rolepack.content;

import com.cheese.rolepack.compat.HabiCoreTargetGuardCompat;
import com.cheese.rolepack.content.item.DrinkItem;
import com.cheese.rolepack.content.item.ShopFoodItem;
import com.cheese.rolepack.init.ModItems;
import com.cheese.rolepack.init.ModSounds;
import io.wifi.starrailexpress.api.PlayerParticipationFilter;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.event.OnGameStarted;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;

import com.cheese.rolepack.role.OtakuKnockbackTracker;
import com.cheese.rolepack.role.OtakuRole;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 食物音效的服务端驱动。
 *
 * <p><b>全部音效都用「实体锚定」播放</b>：
 * {@code level.playSound(null, player, sound, SoundSource.PLAYERS, 1.0F, 1.0F)}。
 * 这种重载会在服务端发送 {@code ClientboundSoundEntityPacket}，客户端生成的声音实例
 * <b>每一 tick 都跟着玩家走</b> —— 所以玩家走动时，附近听到的声音也会跟着移动，
 * 而不是固定在他吃/喝那一刻的位置上。</p>
 *
 * <p>音量 1.0，与 SRE「小刀掏刀」同档，附近玩家都能听见（环境真实音）。</p>
 *
 * <p>负责两件事：</p>
 * <ol>
 *   <li><b>汉堡</b>：检测玩家物品栏选中格变化，切到汉堡时播一次 {@code burger_get}；</li>
 *   <li><b>炸鸡</b>：吃完播彩带礼花炮 + 强制潜行 + 击飞身后玩家。</li>
 * </ol>
 */

public final class FoodSoundServer {

    /** 汉堡等食物切换上手音效的冷却时长：10 秒（200 tick）。 */
    public static final long PICKUP_SOUND_COOLDOWN_TICKS = 10L * 20L;

    /** 每个玩家上次的选中槽位，用于检测"切换物品"。 */
    private static final Map<UUID, Integer> LAST_SELECTED = new HashMap<>();

    /** 每个玩家上次播放食物切换音效时的服务端 tick。 */
    private static final Map<UUID, Long> LAST_PICKUP_SOUND_TICK = new HashMap<>();

    /** 被炸鸡强制潜行的剩余 tick。 */
    private static final Map<UUID, Integer> FORCED_SNEAK = new HashMap<>();

    private FoodSoundServer() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            long serverTick = server.getTickCount();
            for (var level : server.getAllLevels()) {
                for (ServerPlayer player : level.players()) {
                    try {
                        // 注意：可乐的饮用音效已改为【纯客户端】维护的可停止循环音
                        // （服务端广播的一次性音效无法被"取消饮用"叫停，会残留播放）。
                        tickSelectionSound(player, serverTick);
                        tickForcedSneak(player);
                    } catch (Throwable ignored) {
                        // 单个玩家出错不影响整局
                    }
                }
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.getPlayer();
            if (player != null) {
                UUID id = player.getUUID();
                LAST_SELECTED.remove(id);
                LAST_PICKUP_SOUND_TICK.remove(id);
                FORCED_SNEAK.remove(id);
            }
        });
        OnGameStarted.EVENT.register(level -> LAST_PICKUP_SOUND_TICK.clear());
        OnGameEnd.EVENT.register((level, game) -> {
            LAST_PICKUP_SOUND_TICK.clear();
            FORCED_SNEAK.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            try {
                LAST_SELECTED.clear();
                LAST_PICKUP_SOUND_TICK.clear();
                FORCED_SNEAK.clear();
            } catch (Throwable ignored) {
            }
        });
    }

    /** 切到汉堡时播一声 burger_get（带 {@value #PICKUP_SOUND_COOLDOWN_TICKS} tick = 10 秒冷却）。 */
    private static void tickSelectionSound(ServerPlayer player, long serverTick) {
        int selected = player.getInventory().selected;
        Integer previous = LAST_SELECTED.put(player.getUUID(), selected);
        if (previous == null || previous == selected) {
            return;
        }
        var stack = player.getInventory().getSelected();
        if (stack.getItem() instanceof ShopFoodItem food) {
            var sound = food.getPickupSound();
            if (sound != null && tryConsumePickupSoundCooldown(player.getUUID(), serverTick)) {
                player.level().playSound(null, player, sound,
                        SoundSource.PLAYERS, 1.0F, 1.0F);
            }
        }
    }

    /**
     * 检查并消耗该玩家的食物切换音效冷却（10 秒）。
     *
     * @return {@code true} 表示不在冷却中且已刷新本次播放时间戳；{@code false} 表示仍在冷却中
     */
    public static boolean tryConsumePickupSoundCooldown(UUID playerUuid, long nowTick) {
        if (playerUuid == null) {
            return false;
        }
        Long lastTick = LAST_PICKUP_SOUND_TICK.get(playerUuid);
        if (lastTick != null && nowTick - lastTick < PICKUP_SOUND_COOLDOWN_TICKS) {
            return false;
        }
        LAST_PICKUP_SOUND_TICK.put(playerUuid, nowTick);
        return true;
    }

    /** 清空切换音效冷却状态（测试 / 局间重置用）。 */
    public static void clearPickupSoundCooldowns() {
        LAST_PICKUP_SOUND_TICK.clear();
    }

    /** 兼容：饮料的循环音效字段（供客户端控制器读取）。 */
    public static boolean hasLoopSound(net.minecraft.world.item.ItemStack stack) {
        return stack.getItem() instanceof DrinkItem drink && drink.getLoopSound() != null;
    }

    // ====================== 炸鸡：彩带礼花炮音效 + 强制潜行 + 击飞后方玩家 ======================

    /** 炸鸡吃完后的完整效果。 */
    public static void friedChickenPopper(ServerPlayer player) {
        // 1) 彩带礼花炮音效（服务端广播，附近玩家都能听到）
        player.level().playSound(null, player,
                ModSounds.FOOD_POPPER, SoundSource.PLAYERS, 1.0F, 1.0F);
        // 2) 强制潜行 1 秒（20 tick）
        FORCED_SNEAK.put(player.getUUID(), 20);
        applyForcedSneak(player);
        //    同时通知客户端：让"自己"也被强制蹲下（服务端设置只影响别人看到的）
        try {
            com.cheese.rolepack.content.item.ForceSneakPayload.sendTo(player, 20);
        } catch (Throwable ignored) {
            // 网络未就绪时忽略
        }
        // 3) 击飞身后的玩家
        knockBackBehind(player);
    }

    /** 每 tick 维持"强制潜行"。 */
    private static void tickForcedSneak(ServerPlayer player) {
        Integer remain = FORCED_SNEAK.get(player.getUUID());
        if (remain == null) {
            return;
        }
        if (remain <= 0) {
            FORCED_SNEAK.remove(player.getUUID());
            player.setShiftKeyDown(false);
            return;
        }
        FORCED_SNEAK.put(player.getUUID(), remain - 1);
        applyForcedSneak(player);
    }

    /** 服务端强制蹲下：同时置按键状态与姿势，其他玩家能看到你蹲下。 */
    private static void applyForcedSneak(ServerPlayer player) {
        player.setShiftKeyDown(true);
        player.setPose(Pose.CROUCHING);
    }

    /**
     * 把"身后"的玩家击飞出去。
     *
     * <p>判定"身后"：目标相对玩家的方向与玩家视线方向的点积为负（夹角 &gt; 90°）。
     * 击飞方向取"从玩家指向目标"的水平方向，并抬高一点，形成抛物线。</p>
     */
    private static void knockBackBehind(ServerPlayer player) {
        final double range = 5.0D;          // 判定半径（格）
        final double strength = 2.2D;       // 水平推力（调大 = 飞得更远）
        final double lift = 1.0D;           // 垂直抬升（击飞高度）

        Vec3 look = player.getLookAngle();
        Vec3 flatLook = new Vec3(look.x, 0.0D, look.z);
        if (flatLook.lengthSqr() < 1.0E-4D) {
            return;
        }
        flatLook = flatLook.normalize();

        for (var other : player.level().players()) {
            if (other == player || !other.isAlive() || other.isSpectator()) {
                continue;
            }
            if (other instanceof ServerPlayer sp && PlayerParticipationFilter.isExcluded(sp)) {
                continue;
            }
            if (HabiCoreTargetGuardCompat.isTargetBlocked(player, other)) {
                continue;
            }
            if (other.distanceToSqr(player) > range * range) {
                continue;
            }
            Vec3 offset = new Vec3(other.getX() - player.getX(), 0.0D, other.getZ() - player.getZ());
            if (offset.lengthSqr() < 1.0E-4D) {
                continue;
            }
            // 点积 < 0 表示在玩家身后
            if (offset.dot(flatLook) >= 0.0D) {
                continue;
            }
            Vec3 push = offset.normalize().scale(strength);
            other.push(push.x, lift, push.z);
            other.hurtMarked = true;
            if (other instanceof ServerPlayer victimPlayer) {
                OtakuKnockbackTracker.recordPush(victimPlayer, player);
            }
        }
    }
}
