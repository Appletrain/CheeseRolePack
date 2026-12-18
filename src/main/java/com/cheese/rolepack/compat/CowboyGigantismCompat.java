package com.cheese.rolepack.compat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.agmas.harpymodloader.component.WorldModifierComponent;
import org.agmas.harpymodloader.modifiers.HMLModifiers;
import org.agmas.harpymodloader.modifiers.SREModifier;

/** Only the owner mod registers gigantism. Resolve once after all mod initializers. */
public final class CowboyGigantismCompat {
    private static final ResourceLocation ID = ResourceLocation.parse("western_cowboy:gigantism");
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

        static Binding check(boolean owned, boolean present, Runnable add) {
            if (present) return owned ? ADDED : EXISTING;
            add.run();
            return ADDED;
        }

        Binding release(Runnable remove) {
            if (this == ADDED) remove.run();
            return RELEASED;
        }

        public Binding refresh(ServerPlayer player) {
            if (modifier == null) return unavailable;
            var world = WorldModifierComponent.getInstance(player.level());
            return check(this == ADDED, world.isModifier(player, modifier),
                    () -> world.addModifier(player.getUUID(), modifier));
        }

        public Binding release(ServerPlayer player) {
            return release(() -> {
                if (modifier == null) return;
                var world = WorldModifierComponent.getInstance(player.level());
                if (world.isModifier(player, modifier)) world.removeModifier(player.getUUID(), modifier);
            });
        }
    }
}
