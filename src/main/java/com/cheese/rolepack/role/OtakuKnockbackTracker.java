package com.cheese.rolepack.role;

import io.wifi.starrailexpress.api.PlayerParticipationFilter;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.event.EarlyKillPlayer;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.event.OnGameStarted;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 肥宅击飞（炸鸡礼花击飞 + 「肉蛋葱鸡」滚动撞击）的虚空/坠落击杀归因追踪器。
 *
 * <p>当玩家被炸鸡或滚动撞飞并在归因窗口内坠落虚空/掉出列车（{@code fell_out_of_train}、
 * {@code fall_damage}、{@code cant_swim_drowned}、{@code swim_in_lava}）身亡时，
 * 通过 SRE 官方事件 {@link EarlyKillPlayer#FIND_KILLER_EVENT} 将真实击杀者归因给击飞者，
 * 从而完整接入 SRE / Noellesroles 原生 {@code XiaoNaoHandler} 小脑惩罚流程：</p>
 * <ul>
 *   <li>好人将好人撞下虚空：自动触发原生小脑惩罚（扣杀违规记录 + {@code shot_innocent} 处决 + 遵守服务器 {@code accidentalKillPunishment} 配置与特殊职业豁免）；</li>
 *   <li>好人将杀手/中立撞下虚空：不触发小脑惩罚，且正常计入击杀归因；</li>
 *   <li>若被击飞者在实体地面安全站立/行走超过 1.5 秒，自动清除归因，避免后续自己失足跳车误罚。</li>
 * </ul>
 */
public final class OtakuKnockbackTracker {

    /** 击飞归因最长持续时间（8 秒 = 160 tick，与 SRE 噪音制造者一致）。 */
    private static final long MAX_ATTRIBUTION_TICKS = 8L * 20L;

    /** 刚被击飞后的起飞宽限期（0.5 秒），避免击飞当帧尚未离地就被误判为安全落地。 */
    private static final long INITIAL_LAUNCH_GRACE_TICKS = 10L;

    /** 在地面连续安全停留满 1.5 秒（30 tick）后清除归因（允许擦碰护栏/车顶后再滑落虚空仍正常归因）。 */
    private static final int SAFE_GROUNDED_CLEAR_TICKS = 30;

    private static final class PushRecord {
        final UUID pusherUuid;
        final long pushTick;
        final long expiryTick;
        int safeGroundedTicks;

        PushRecord(UUID pusherUuid, long pushTick, long expiryTick) {
            this.pusherUuid = pusherUuid;
            this.pushTick = pushTick;
            this.expiryTick = expiryTick;
        }
    }

    /** 可由击飞/撞飞触发并接入 SRE {@code XiaoNaoHandler} 的全部环境地形杀死因路径。 */
    private static final Set<String> TERRAIN_KILL_PATHS = Set.of(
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

    /** 仅当原死因未显式指定击杀者时才归因的环境机关死因（例如地图火焰喷射器 vs 燃烧手雷）。 */
    private static final String FLAMETHROWER_BURNED_PATH = "flamethrower_burned";

    private static final Map<UUID, PushRecord> ACTIVE_PUSHES = new ConcurrentHashMap<>();

    private static boolean registered = false;

    private OtakuKnockbackTracker() {
    }

    /** 注册 SRE 的 {@link EarlyKillPlayer#FIND_KILLER_EVENT} 归因回调（幂等）。 */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        EarlyKillPlayer.FIND_KILLER_EVENT.register(OtakuKnockbackTracker::findTrueKiller);
        OnGameStarted.EVENT.register(level -> ACTIVE_PUSHES.clear());
        OnGameEnd.EVENT.register((level, game) -> ACTIVE_PUSHES.clear());
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ServerPlayer player = handler.getPlayer();
            if (player != null) {
                ACTIVE_PUSHES.remove(player.getUUID());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ACTIVE_PUSHES.clear());
    }

    /**
     * 记录一次击飞事件（由炸鸡击飞或肉蛋葱鸡滚动撞击调用）。
     *
     * @param victim 被击飞的玩家
     * @param pusher 施加击飞的玩家
     */
    public static void recordPush(ServerPlayer victim, ServerPlayer pusher) {
        if (victim == null || pusher == null || victim == pusher) {
            return;
        }
        if (!victim.isAlive() || victim.isSpectator() || PlayerParticipationFilter.isExcluded(victim)) {
            return;
        }
        long now = victim.serverLevel().getGameTime();
        ACTIVE_PUSHES.put(victim.getUUID(), new PushRecord(pusher.getUUID(), now, now + MAX_ATTRIBUTION_TICKS));
    }

    /** 每服务端 tick 维护归因窗口：过期清理 + 安全落地恢复清理。 */
    public static void tick(MinecraftServer server) {
        if (ACTIVE_PUSHES.isEmpty()) {
            return;
        }
        var it = ACTIVE_PUSHES.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            ServerPlayer victim = server.getPlayerList().getPlayer(entry.getKey());
            if (victim == null || !victim.isAlive() || victim.isSpectator()) {
                it.remove();
                continue;
            }
            PushRecord record = entry.getValue();
            long now = victim.serverLevel().getGameTime();
            if (now > record.expiryTick) {
                it.remove();
                continue;
            }
            if (now - record.pushTick >= INITIAL_LAUNCH_GRACE_TICKS) {
                if (victim.onGround()) {
                    record.safeGroundedTicks++;
                    if (record.safeGroundedTicks >= SAFE_GROUNDED_CLEAR_TICKS) {
                        it.remove();
                    }
                } else {
                    record.safeGroundedTicks = 0;
                }
            }
        }
    }

    /** SRE {@code EarlyKillPlayer.FIND_KILLER_EVENT} 处理器。 */
    private static Player findTrueKiller(Player victim, Player originalKiller,
            ResourceLocation deathReason, boolean force) {
        if (!(victim instanceof ServerPlayer serverVictim)
                || !isTerrainKillReason(deathReason, originalKiller != null)) {
            return null;
        }
        SREGameWorldComponent gameWorld = SREGameWorldComponent.KEY.getNullable(serverVictim.serverLevel());
        if (gameWorld == null || !gameWorld.isRunning()) {
            ACTIVE_PUSHES.clear();
            return null;
        }
        PushRecord record = ACTIVE_PUSHES.get(serverVictim.getUUID());
        if (record == null) {
            return null;
        }
        long now = serverVictim.serverLevel().getGameTime();
        if (now > record.expiryTick) {
            ACTIVE_PUSHES.remove(serverVictim.getUUID());
            return null;
        }
        // 不在此处提前移除：若 killPlayer 被拦截后同 tick 走 forceKillPlayer 兜底，仍需命中归因；
        // 玩家死亡变成旁观者后，tick() 会在同 tick 末尾立刻清理该记录。
        Player pusher = serverVictim.serverLevel().getPlayerByUUID(record.pusherUuid);
        if (!(pusher instanceof ServerPlayer) || pusher == serverVictim) {
            return null;
        }
        return pusher;
    }

    /**
     * 判断死因是否属于被撞下虚空 / 掉出列车 / 坠落 / 落水岩浆 / 地图致死机关等环境地形击杀。
     *
     * <p>说明：{@code flamethrower_burned} 同时被地图火焰喷射器机关（{@code killer == null}）
     * 与燃烧手雷（{@code killer != null}）复用，因此仅在无原击杀者时归因给击飞者，避免抢夺手雷击杀。</p>
     */
    public static boolean isTerrainKillReason(ResourceLocation reason, boolean hasOriginalKiller) {
        if (reason == null) {
            return false;
        }
        String path = reason.getPath();
        if (FLAMETHROWER_BURNED_PATH.equals(path)) {
            return !hasOriginalKiller;
        }
        return TERRAIN_KILL_PATHS.contains(path);
    }
}
