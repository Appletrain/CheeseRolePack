package com.cheese.rolepack.compat;

import com.habitrain.core.game.sre.modifier.virtue.TemperanceVirtue;
import com.habitrain.core.game.sre.role.shop.AppleShopComponent;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.game.ShopContent;
import io.wifi.starrailexpress.util.ShopEntry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 可选桥接 {@code habitrain_core} 2.1+ 的动态商店定价链路
 * （节制 {@link TemperanceVirtue} → {@code DynamicShopComponent} → 红苹果 {@link AppleShopComponent}）。
 *
 * <p>运行时按 {@code habitrain_core} 是否加载隔离，未安装时不加载内部实现类，
 * 避免对 {@code habitrain_core} 产生硬依赖。</p>
 */
public final class HabiCoreShopPriceCompat {

    private static final boolean CORE_LOADED = FabricLoader.getInstance().isModLoaded("habitrain_core");

    private HabiCoreShopPriceCompat() {
    }

    /**
     * 查询某玩家当前购买指定商店物品的动态价格；若 {@code habitrain_core} 未加载或查询失败返回 {@code null}。
     */
    public static @Nullable Integer resolveCurrentShopPrice(@Nullable Player player, @Nullable Item item, int defaultPrice) {
        if (!CORE_LOADED || player == null || item == null) {
            return null;
        }
        return Impl.resolveCurrentShopPrice(player, item, defaultPrice);
    }

    private static final class Impl {
        private static @Nullable Integer resolveCurrentShopPrice(Player player, Item item, int defaultPrice) {
            try {
                SREGameWorldComponent gameWorld = SREGameWorldComponent.KEY.getNullable(player.level());
                SRERole role = gameWorld != null ? gameWorld.getRole(player) : null;
                if (role != null) {
                    List<ShopEntry> entries = ShopContent.getShopEntries(role.identifier());
                    if (entries != null) {
                        for (int i = 0; i < entries.size(); i++) {
                            ShopEntry entry = entries.get(i);
                            if (entry != null && !entry.stack().isEmpty() && entry.stack().is(item)) {
                                int normalPrice = TemperanceVirtue.effectiveBuyPrice(player, entry);
                                return Math.max(0, AppleShopComponent.effectivePrice(player, i, entry, normalPrice));
                            }
                        }
                    }
                }
                ShopEntry synthetic = new ShopEntry(item.getDefaultInstance(), defaultPrice, ShopEntry.Type.TOOL);
                return Math.max(0, TemperanceVirtue.effectiveBuyPrice(player, synthetic));
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
