package com.cheese.rolepack.init;

import com.cheese.rolepack.content.item.ForceSneakPayload;
import com.cheese.rolepack.content.item.RollAnimPayload;
import com.cheese.rolepack.content.item.OtakuMovePayload;
import com.cheese.rolepack.content.item.OtakuRollPayload;
import com.cheese.rolepack.content.item.RemoteDetonatePayload;
import com.cheese.rolepack.content.item.Rpg7AnimPayload;
import com.cheese.rolepack.content.item.Rpg7ShootPayload;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

/**
 * 本模组的网络包注册（移植自 Ricord / noellesroles 的 {@code ModPackets} 中 RPG-7 那一小段）。
 *
 * <p>目前注册两个 C2S 包：</p>
 * <ul>
 *   <li>{@link Rpg7ShootPayload}（{@code cheeserolepack:rpg7_shoot}）：RPG-7 射击 / 装填；</li>
 *   <li>{@link RemoteDetonatePayload}（{@code cheeserolepack:remote_detonate}）：
 *       「更好的悍匪」远程引爆技能，客户端把准星选中的地雷 entity id 发上来。</li>
 * </ul>
 */
public final class ModPackets {

    private ModPackets() {
    }

    /** 在主入口调用：注册 playC2S 包类型与对应的服务端接收器。 */
    public static void register() {
        // 注册 RPG-7 射击/装填网络包（id = cheeserolepack:rpg7_shoot）
        PayloadTypeRegistry.playC2S().register(Rpg7ShootPayload.ID, Rpg7ShootPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Rpg7ShootPayload.ID, Rpg7ShootPayload::handle);

        // 注册远程引爆网络包（id = cheeserolepack:remote_detonate）
        PayloadTypeRegistry.playC2S().register(RemoteDetonatePayload.ID, RemoteDetonatePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(RemoteDetonatePayload.ID, RemoteDetonatePayload::handle);

        // 注册「肉蛋葱鸡」滚动请求（id = cheeserolepack:roll）
        PayloadTypeRegistry.playC2S().register(OtakuRollPayload.ID, OtakuRollPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(OtakuRollPayload.ID, OtakuRollPayload::handle);

        // 滚动期间的移动输入（id = cheeserolepack:otaku_move）
        PayloadTypeRegistry.playC2S().register(OtakuMovePayload.ID, OtakuMovePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(OtakuMovePayload.ID, OtakuMovePayload::handle);

        // 服务端 → 客户端：强制潜行通知（炸鸡效果）
        PayloadTypeRegistry.playS2C().register(ForceSneakPayload.ID, ForceSneakPayload.CODEC);
        // 翻滚动画状态广播（S2C）
        PayloadTypeRegistry.playS2C().register(RollAnimPayload.ID, RollAnimPayload.CODEC);
        // 更好的悍匪疯狂模式音乐匿名状态广播（S2C）
        PayloadTypeRegistry.playS2C().register(
                com.cheese.rolepack.content.item.GangsterPsychoStatePayload.ID,
                com.cheese.rolepack.content.item.GangsterPsychoStatePayload.CODEC);
        // RPG-7 第三人称开火 / 换弹动作广播（S2C）
        PayloadTypeRegistry.playS2C().register(Rpg7AnimPayload.ID, Rpg7AnimPayload.CODEC);
    }
}
