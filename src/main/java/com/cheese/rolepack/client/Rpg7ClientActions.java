package com.cheese.rolepack.client;

import com.cheese.rolepack.content.item.Rpg7Item;
import com.cheese.rolepack.content.item.Rpg7ShootPayload;
import com.cheese.rolepack.init.ModItems;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.api.role.RoleClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * RPG-7 客户端专用逻辑（与通用 {@link Rpg7Item} 严格隔离，避免服务端加载客户端类）。
 */
public final class Rpg7ClientActions {

    private Rpg7ClientActions() {
    }

    /** 绑定客户端使用回调（在客户端初始化阶段调用一次）。 */
    public static void register() {
        Rpg7Item.setClientUseHandler(Rpg7ClientActions::handleClientShoot);
    }

    /**
     * 客户端右键发射前校验 + 后坐力 + 发送 C2S 射击包。
     *
     * @return {@code true} 表示放行使用；{@code false} 表示角色禁止开枪
     */
    public static boolean handleClientShoot(Player user) {
        SREGameWorldComponent gameComponent = RoleClient.game();
        if (gameComponent != null) {
            SRERole role = gameComponent.getRole(user);
            if (role != null && !role.onUseGun(user)) {
                return false;
            }
        }
        // 先捕获未施加后坐力前的精确准星角度（与红外线瞄准射线完全一致），发送给服务端后再施加视觉后坐力
        float aimYaw = user.getYRot();
        float aimPitch = user.getXRot();
        ClientPlayNetworking.send(Rpg7ShootPayload.shoot(aimYaw, aimPitch));
        com.cheese.rolepack.client.rpg7.Rpg7TaczRenderer.triggerShoot(user);
        com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.triggerShoot(user.getId());
        user.setXRot(Mth.clamp(aimPitch - 3.0F, -90.0F, 90.0F));
        return true;
    }

    /** 由客户端 {@code MouseHandlerMixin} 在左键时调用：尝试装填 RPG-7。 */
    public static void tryReloadFromClient(Player user) {
        ItemStack stack = user.getMainHandItem();
        if (!stack.is(ModItems.RPG7)) {
            return;
        }
        if (Rpg7Item.isInSafeTime(user)) {
            return;
        }
        if (user.getCooldowns().isOnCooldown(stack.getItem())) {
            return;
        }
        if (Rpg7Item.getAmmoCount(stack) >= Rpg7Item.MAX_AMMO) {
            return;
        }

        boolean hasAmmo = false;
        for (int i = 0; i < user.getInventory().getContainerSize(); i++) {
            if (user.getInventory().getItem(i).is(ModItems.RPG7_AMMO)) {
                hasAmmo = true;
                break;
            }
        }
        if (!hasAmmo) {
            return;
        }

        ClientPlayNetworking.send(Rpg7ShootPayload.reload());
        com.cheese.rolepack.client.rpg7.Rpg7TaczRenderer.triggerReload(user);
        com.cheese.rolepack.client.rpg7.Rpg7ThirdPersonPose.triggerReload(user.getId());
        user.getCooldowns().addCooldown(ModItems.RPG7, Rpg7Item.RELOAD_TICKS);
    }
}
