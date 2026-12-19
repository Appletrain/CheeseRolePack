package com.cheese.rolepack;

import com.habitrain.core.api.role.v3.RoleBehaviorBootstrap;
import com.habitrain.core.api.role.v3.RoleBindings;
import com.cheese.rolepack.role.BetterGangsterRole;
import com.cheese.rolepack.role.GreenRole;
import com.cheese.rolepack.role.OtakuRole;

public final class RoleProvider implements RoleBehaviorBootstrap {
    @Override public boolean requiresClient() { return true; }

    @Override
    public void register(RoleBindings registrar) {
        registrar.bind(GreenRole.create());
        registrar.bind(BetterGangsterRole.create());
        registrar.bind(OtakuRole.create());
    }

    @Override
    public void onCommitted() {
        io.wifi.starrailexpress.contract.combat.PlayerEliminationEvents.AFTER_REVIVE.register(GreenRole::markRevived);
        io.wifi.starrailexpress.contract.economy.QuestEvents.SELECT_TASK.register((player, candidates) -> {
            if (!com.cheese.rolepack.role.OtakuRole.isOtaku(player)) return null;
            return com.cheese.rolepack.role.OtakuTaskSelector.pickWeighted(
                    player.getRandom(), java.util.List.copyOf(candidates.entrySet()));
        });

        // 更好的悍匪疯狂模式音乐服务端匿名状态同步
        com.cheese.rolepack.content.GangsterPsychoMusicServer.register();
        GreenRole.register();
        BetterGangsterRole.register();
        OtakuRole.register();
    }
}
