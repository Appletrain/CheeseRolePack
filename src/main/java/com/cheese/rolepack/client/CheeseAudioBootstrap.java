package com.cheese.rolepack.client;

import com.cheese.rolepack.role.BetterGangsterRole;
import io.wifi.starrailexpress.api.registry.RoleClientBootstrap;
import io.wifi.starrailexpress.api.role.RoleClient;
import net.minecraft.client.Minecraft;

public final class CheeseAudioBootstrap implements RoleClientBootstrap {
    @Override public void register(Context context) {
        CheeseRolePackClient.registerRoleHooks();
        RoleClient.bindWorldAudio(BetterGangsterRole.ID, () -> GangsterPsychoMusic.isActive(Minecraft.getInstance()));
    }
}
