package com.cheese.rolepack.content.item;

import com.cheese.rolepack.CheeseRolePack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * 服务端 → 客户端广播 RPG-7 第三人称动作状态（开火上抬后坐 / 换弹动作），
 * 让 F5 视角与多人旁观/队友均能看到同步的第三人称动画。
 */
public record Rpg7AnimPayload(int entityId, Kind kind) implements CustomPacketPayload {

    public enum Kind {
        SHOOT,
        RELOAD
    }

    public static final Type<Rpg7AnimPayload> ID = new Type<>(CheeseRolePack.id("rpg7_anim"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Rpg7AnimPayload> CODEC = StreamCodec.ofMember(
            (Rpg7AnimPayload p, RegistryFriendlyByteBuf buf) -> {
                buf.writeVarInt(p.entityId());
                buf.writeVarInt(p.kind().ordinal());
            },
            (RegistryFriendlyByteBuf buf) -> {
                int entityId = buf.readVarInt();
                int idx = buf.readVarInt();
                Kind[] values = Kind.values();
                return new Rpg7AnimPayload(entityId, idx >= 0 && idx < values.length ? values[idx] : Kind.SHOOT);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
