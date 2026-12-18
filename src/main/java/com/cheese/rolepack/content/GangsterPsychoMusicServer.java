package com.cheese.rolepack.content;

import com.cheese.rolepack.content.item.GangsterPsychoStatePayload;
import com.cheese.rolepack.role.BetterGangsterRole;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.cca.SREPlayerPsychoComponent;
import io.wifi.starrailexpress.event.OnGameEnd;
import io.wifi.starrailexpress.contract.match.PlayerParticipation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;

/**
 * 服务端权威追踪「更好的悍匪」是否处于疯狂模式，仅在状态变化及玩家入服时向同维度全员
 * 同步匿名布尔值，确保普通好人与非杀手玩家在无法查看杀手身份时也能听到专属疯狂音乐。
 */
public final class GangsterPsychoMusicServer {
    private static final Map<ResourceKey<Level>, Boolean> ACTIVE_BY_LEVEL = new HashMap<>();

    private GangsterPsychoMusicServer() {}

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(GangsterPsychoMusicServer::tickServer);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer sp = handler.player;
            boolean active = Boolean.TRUE.equals(ACTIVE_BY_LEVEL.get(sp.serverLevel().dimension()));
            ServerPlayNetworking.send(sp, new GangsterPsychoStatePayload(active));
        });
        OnGameEnd.EVENT.register((level, game) -> {
            if (level != null && Boolean.TRUE.equals(ACTIVE_BY_LEVEL.remove(level.dimension()))) {
                broadcast(level, false);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> ACTIVE_BY_LEVEL.clear());
    }

    private static void tickServer(MinecraftServer server) {
        if (server.getTickCount() % 5 != 0) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            boolean now = computeActive(level);
            ResourceKey<Level> key = level.dimension();
            boolean prev = Boolean.TRUE.equals(ACTIVE_BY_LEVEL.get(key));
            if (now == prev) {
                continue;
            }
            if (now) {
                ACTIVE_BY_LEVEL.put(key, Boolean.TRUE);
            } else {
                ACTIVE_BY_LEVEL.remove(key);
            }
            broadcast(level, now);
        }
    }

    private static boolean computeActive(ServerLevel level) {
        SREGameWorldComponent game = SREGameWorldComponent.KEY.maybeGet(level).orElse(null);
        if (game == null || !game.isRunning()) {
            return false;
        }
        for (ServerPlayer player : level.players()) {
            if (!PlayerParticipation.isActive(player)) {
                continue;
            }
            SRERole role = game.getRole(player);
            if (role == null || role.identifier() == null) {
                continue;
            }
            boolean isBetterGangster = BetterGangsterRole.ID.equals(role.identifier())
                    || "better_gangster".equals(role.identifier().getPath());
            if (!isBetterGangster) {
                continue;
            }
            SREPlayerPsychoComponent psycho = SREPlayerPsychoComponent.KEY.maybeGet(player).orElse(null);
            if (psycho != null && psycho.psychoTicks > 0) {
                return true;
            }
        }
        return false;
    }

    private static void broadcast(ServerLevel level, boolean active) {
        GangsterPsychoStatePayload payload = new GangsterPsychoStatePayload(active);
        for (ServerPlayer player : level.players()) {
            ServerPlayNetworking.send(player, payload);
        }
    }
}
