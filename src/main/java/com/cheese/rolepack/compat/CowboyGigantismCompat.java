package com.cheese.rolepack.compat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.harpymodloader.component.WorldModifierComponent;
import org.agmas.harpymodloader.modifiers.HMLModifiers;
import org.agmas.harpymodloader.modifiers.SREModifier;

import java.util.UUID;

/** Only the owner mod registers gigantism. Resolve once after all mod initializers. */
public final class CowboyGigantismCompat {
    private static final ResourceLocation ID = ResourceLocation.parse("western_cowboy:gigantism");
    private static final ResourceLocation PROVIDER = ResourceLocation.parse("cheeserolepack:otaku");
    private static SREModifier modifier;
    private static Binding unavailable = Binding.ABSENT;

    private CowboyGigantismCompat() {}

    public static void register() {
        if (!FabricLoader.getInstance().isModLoaded(ID.getNamespace())) return;
        unavailable = Binding.UNREGISTERED;
        ServerLifecycleEvents.SERVER_STARTED.register(server -> modifier = HMLModifiers.getModifier(ID));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> modifier = null);
    }

    public enum Binding {
        NEW, ABSENT, UNREGISTERED, EXISTING, ADDED, RELEASED;

        public boolean needsCheck(int tick) {
            return this == NEW || ((this == ADDED || this == EXISTING) && tick % 100 == 0);
        }

        boolean canClaim(boolean held) {
            return this == NEW || (this == ADDED || this == EXISTING) && held;
        }

        Binding release(Runnable remove) {
            if (this == ADDED || this == EXISTING) remove.run();
            return RELEASED;
        }

        public Binding refresh(ServerPlayer player, UUID grant) {
            if (modifier == null) return unavailable;
            var world = WorldModifierComponent.getInstance(player.level());
            var uuid = player.getUUID();
            if (!canClaim(world.hasModifierClaim(uuid, modifier, PROVIDER, grant))) return RELEASED;
            boolean added = world.claimModifier(uuid, modifier, PROVIDER, grant);
            return added || this == ADDED ? ADDED : EXISTING;
        }

        public Binding release(ServerPlayer player, UUID grant) {
            return release(() -> {
                if (modifier == null) return;
                var world = WorldModifierComponent.getInstance(player.level());
                world.releaseModifier(player.getUUID(), modifier, PROVIDER, grant);
            });
        }
    }
}
