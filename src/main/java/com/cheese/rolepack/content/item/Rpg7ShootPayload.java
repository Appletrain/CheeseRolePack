package com.cheese.rolepack.content.item;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.content.entity.Rpg7RocketEntity;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * RPG-7 网络包：射击(SHOOT) / 装填(RELOAD)。
 * 服务端收到 SHOOT 后消耗弹药、设置冷却并按客户端开火瞬间（施加后坐力前）的精确瞄准角度生成直线火箭弹；
 * 收到 RELOAD 后消耗背包中的火箭弹并装填。
 *
 * <p>包 id 已改写到本模组命名空间：{@code cheeserolepack:rpg7_shoot}。</p>
 */
public record Rpg7ShootPayload(Action action, boolean hasAim, float aimYaw, float aimPitch)
        implements CustomPacketPayload {

    public enum Action {
        SHOOT, RELOAD
    }

    public Rpg7ShootPayload(Action action) {
        this(action, false, 0.0F, 0.0F);
    }

    public static Rpg7ShootPayload shoot(float aimYaw, float aimPitch) {
        return new Rpg7ShootPayload(Action.SHOOT, true, aimYaw, aimPitch);
    }

    public static Rpg7ShootPayload reload() {
        return new Rpg7ShootPayload(Action.RELOAD, false, 0.0F, 0.0F);
    }

    public static final Type<Rpg7ShootPayload> ID = new Type<>(CheeseRolePack.id("rpg7_shoot"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Rpg7ShootPayload> CODEC = StreamCodec.ofMember(
            (Rpg7ShootPayload p, RegistryFriendlyByteBuf buf) -> {
                buf.writeVarInt(p.action().ordinal());
                buf.writeBoolean(p.hasAim());
                if (p.hasAim()) {
                    buf.writeFloat(p.aimYaw());
                    buf.writeFloat(p.aimPitch());
                }
            },
            (RegistryFriendlyByteBuf buf) -> {
                int idx = buf.readVarInt();
                Action[] values = Action.values();
                Action action = idx >= 0 && idx < values.length ? values[idx] : Action.SHOOT;
                boolean hasAim = buf.readBoolean();
                float aimYaw = hasAim ? buf.readFloat() : 0.0F;
                float aimPitch = hasAim ? buf.readFloat() : 0.0F;
                return new Rpg7ShootPayload(action, hasAim, aimYaw, aimPitch);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }

    public static void handle(Rpg7ShootPayload payload, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer player = context.player();
            Rpg7RocketEntity.handleAction(player, payload);
        });
    }
}
