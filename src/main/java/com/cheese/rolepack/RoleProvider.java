package com.cheese.rolepack;

import com.habitrain.core.api.role.v2.RoleExtensionEntrypoint;
import com.habitrain.core.api.role.v2.RoleExtensionRegistrar;
import com.habitrain.core.api.role.v2.definition.RoleDefinition;
import com.cheese.rolepack.role.BetterGangsterRole;
import com.cheese.rolepack.role.GreenRole;
import com.cheese.rolepack.role.OtakuRole;

public final class RoleProvider implements RoleExtensionEntrypoint {
    @Override public boolean requiresClient() { return true; }

    @Override
    public void register(RoleExtensionRegistrar registrar) {
        registrar.add(RoleDefinition.fromRole(GreenRole.create()));
        registrar.add(RoleDefinition.fromRole(BetterGangsterRole.create()));
        registrar.add(RoleDefinition.fromRole(OtakuRole.create()));
    }

    @Override
    public void onCommitted() {
        GreenRole.register();
        BetterGangsterRole.register();
        OtakuRole.register();
    }
}
