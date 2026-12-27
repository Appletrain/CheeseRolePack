package com.cheese.rolepack.client;

import io.wifi.starrailexpress.contract.client.HudVisibilityGate;
import com.cheese.rolepack.init.ModItems;
import com.cheese.rolepack.CheeseRolePack;
import com.habitrain.core.api.client.input.ClientInputLockApi;
import io.wifi.starrailexpress.contract.client.PlayerPoseRenderRegistry;
import org.lwjgl.glfw.GLFW;

import net.fabricmc.api.ClientModInitializer;

/** Shared weapon inputs, item renderers and item sounds. */
public class CheeseRolePackClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        CheeseRolePackClientHooks.registerItems();
        HudVisibilityGate.register(layer -> {
            if (layer != HudVisibilityGate.Layer.CROSSHAIR) return false;
            var player = net.minecraft.client.Minecraft.getInstance().player;
            return player != null && !player.isSpectator()
                    && (player.getMainHandItem().is(ModItems.RPG7) || player.getOffhandItem().is(ModItems.RPG7));
        });
        ClientInputLockApi.MOUSE_BUTTON.register((player, button, action, mods) -> {
            if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || action != GLFW.GLFW_PRESS
                    || !player.getMainHandItem().is(ModItems.RPG7)) return false;
            Rpg7ClientActions.tryReloadFromClient(player);
            return true;
        });
        // 可乐：喝的时候循环播放，打断立即停止
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> ColaUseSound.tick());

        // RPG-7 第三人称开火 / 换弹动作广播接收（支持 F5 与多人其他玩家同步）
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                com.cheese.rolepack.content.item.Rpg7AnimPayload.ID,
                (payload, context) -> context.client().execute(() -> {
                    if (payload.kind() == com.cheese.rolepack.content.item.Rpg7AnimPayload.Kind.RELOAD) {
                        com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.triggerReload(payload.entityId());
                    } else {
                        com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.triggerShoot(payload.entityId());
                    }
                }));
        PlayerPoseRenderRegistry.AFTER_SETUP.register((model, entity, walk, speed, age, yaw, pitch) ->
                com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.apply(model, entity));

        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT
                .register((handler, client) -> client.execute(() -> {
                    ColaUseSound.reset(client);
                    com.cheese.rolepack.client.rpg7.Rpg7TaczRenderer.reset();
                    com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.clear();
                }));
    }

    static void registerRoleHooks() {
        CheeseRolePackClientHooks.registerRoles();
        PlayerPoseRenderRegistry.AFTER_ROTATIONS.register(OtakuRollRenderer::rotate);
        PlayerPoseRenderRegistry.BEFORE_SETUP.register(OtakuRollRenderer::restore);
        PlayerPoseRenderRegistry.AFTER_SETUP.register(OtakuRollRenderer::curl);
        ClientInputLockApi.registerInputLock(CheeseRolePack.id("otaku"),
                player -> OtakuForceSneak.isForced() ? ClientInputLockApi.LOCK_FORCE_SNEAK : 0);
        // 肥宅技能键「肉蛋葱鸡」
        OtakuClientSkill.register();
        // 更好的悍匪「疯狂模式」专属音乐：服务端匿名状态同步 + 每 tick 检查进入/退出并切换播放
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                com.cheese.rolepack.content.item.GangsterPsychoStatePayload.ID,
                (payload, context) -> context.client().execute(
                        () -> GangsterPsychoMusic.setServerActive(payload.active())));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> GangsterPsychoMusic.tick());
        // 肥宅翻滚期间：客户端也把体力回填（否则体力条仍会被本地预测拖着掉）
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> OtakuClientStamina.tick());
        // 翻滚角度按移速累加（每移动 1 格转固定角度）
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> OtakuRollSpin.tick());
        // 服务端 → 客户端：强制潜行（炸鸡效果）
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                com.cheese.rolepack.content.item.ForceSneakPayload.ID,
                (payload, context) -> context.client().execute(
                        () -> OtakuForceSneak.force(payload.ticks())));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> OtakuForceSneak.tick());

        // 翻滚期间强制第三人称背部视角（结束后恢复第一人称）
        OtakuRollCamera.register();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> OtakuRollCamera.tick());

        // 服务端 → 客户端：翻滚动画状态（这样别人也能看到你在滚）
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(
                com.cheese.rolepack.content.item.RollAnimPayload.ID,
                (payload, context) -> context.client().execute(
                        () -> RollAnimState.set(payload.entityId(), payload.rolling())));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(client -> {
                    RollAnimState.tick();
                    RollAnimState.clearIfAbsent();
                });

        // 断开连接时仅重置本模组客户端缓存（绝不碰服务端静态状态，避免单机集成服串扰）
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT
                .register((handler, client) -> client.execute(() -> {
                    GangsterPsychoMusic.reset(client);
                    OtakuRollSpin.clear();
                    RollAnimState.clear();
                    OtakuForceSneak.clear();
                    OtakuRollCamera.reset();
                }));
    }
}
