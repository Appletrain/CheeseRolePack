package com.cheese.rolepack.content.item;

import com.cheese.rolepack.CheeseRolePack;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** S2C 匿名状态同步：当前世界是否存在处于疯狂模式的「更好的悍匪」（不向非杀手泄露身份）。 */
public record GangsterPsychoStatePayload(boolean active) implements CustomPacketPayload {
    public static final Type<GangsterPsychoStatePayload> ID =
            new Type<>(CheeseRolePack.id("gangster_psycho_state"));
    public static final StreamCodec<FriendlyByteBuf, GangsterPsychoStatePayload> CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, GangsterPsychoStatePayload::active,
                    GangsterPsychoStatePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
