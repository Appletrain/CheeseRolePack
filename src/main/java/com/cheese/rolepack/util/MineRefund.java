package com.cheese.rolepack.util;

import com.cheese.rolepack.init.ModItems;
import io.wifi.starrailexpress.cca.DynamicShopComponent;
import io.wifi.starrailexpress.cca.SREPlayerShopComponent;
import io.wifi.starrailexpress.contract.economy.EconomyEvents;
import io.wifi.starrailexpress.contract.economy.EconomyEvents.LedgerCategory;
import io.wifi.starrailexpress.util.ShopEntry;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 地雷「空炸」（爆炸了但一个人都没炸到）时的金币返还，以及地雷实际购买价格的动态追踪。
 *
 * <p><b>规则</b>：</p>
 * <ul>
 *   <li><b>没人被炸到</b> → 按该颗地雷的实际购买价（或当前动态商店价兜底）返还 {@value #REFUND_PERCENT}%
 *       （原价时：阔剑地雷 50 → 45，反人员地雷 80 → 72；节制减半后：阔剑 25 → 22，反人员 40 → 36）；</li>
 *   <li><b>炸到人了</b>（不管死没死）→ 不返还；</li>
 *   <li><b>被钳子拆除</b> → 返还金额同样以该颗地雷的实际购买价（或当前动态价）封顶，防止低价买雷拆雷刷金币。</li>
 * </ul>
 *
 * <p><b>价格追踪机制</b>：</p>
 * <ol>
 *   <li>监听 SRE 的 {@link OnShopPurchase#EVENT}，记录每次成功购买地雷时真正扣除的金币数
 *       （自动涵盖节制、{@link DynamicShopComponent}、红苹果等所有改价来源），按玩家+物品维护 FIFO 队列与最近成交价；</li>
 *   <li>布设地雷时从队列队头取出实际购买价写入地雷实体并存档；收回地雷时再把该价格放回队头
 *       （既保持背包堆叠不分裂，又防止反复布设收回洗白价格）；</li>
 *   <li>若队列为空（例如开局赠送的初始阔剑、创造/指令获得、旧存档实体），则按
 *       {@code min(默认售价, DynamicShopComponent 动态价, 最近成交价)} 兜底，避免低价期刷钱或涨价期套利。</li>
 * </ol>
 */
public final class MineRefund {

    /** 空炸时返还的百分比。 */
    public static final int REFUND_PERCENT = 90;

    /** 收回地雷且背包已满掉落到地面时，写在物品自定义数据上的实际购买价键名。 */
    private static final String TAG_STACK_PURCHASE_PRICE = "CheeseMinePurchasePrice";

    /** 单玩家单种地雷最多保留的待布设购买价记录条数，防止异常场景无限增长。 */
    private static final int MAX_TRACKED_PRICES_PER_ITEM = 64;

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static final Map<PurchaseKey, Deque<Integer>> PURCHASE_PRICE_HISTORY = new ConcurrentHashMap<>();

    /** 记录同局内该玩家最近一次购买该地雷的实际单价，用于空队列（如初始赠送地雷）兜底封顶。 */
    private static final Map<PurchaseKey, Integer> LAST_PURCHASED_PRICE = new ConcurrentHashMap<>();

    private record PurchaseKey(UUID playerUuid, ResourceLocation itemId) {
    }

    private MineRefund() {
    }

    /** 注册商店购买监听与停服清理钩子（幂等，在模组初始化时调用一次）。 */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        EconomyEvents.PURCHASE_COMMITTED.register((ctx, price) -> {
            if (ctx == null || ctx.buyer() == null || ctx.previewStack() == null || ctx.previewStack().isEmpty()) {
                return;
            }
            Item item = ctx.previewStack().getItem();
            if (item != ModItems.CLAYMORE_MINE && item != ModItems.ANTI_PERSONNEL_MINE) {
                return;
            }
            int count = Math.max(1, ctx.previewStack().getCount());
            int unitPrice = Math.max(0, price) / count;
            for (int i = 0; i < count; i++) {
                recordPurchasePrice(ctx.buyer().getUUID(), item, unitPrice);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clearAllPurchaseHistory());
    }

    /** 清空所有玩家的待布设购买价记录与最近成交价（开局 / 局终 / 停服时调用）。 */
    public static void clearAllPurchaseHistory() {
        PURCHASE_PRICE_HISTORY.clear();
        LAST_PURCHASED_PRICE.clear();
    }

    /** 记录一次商店购买地雷的实际单价（入队尾，FIFO）。 */
    public static void recordPurchasePrice(@Nullable UUID playerUuid, @Nullable Item item, int price) {
        recordPurchasePrice(playerUuid, itemIdOf(item), price);
    }

    /** 记录一次商店购买地雷的实际单价（入队尾，FIFO）。 */
    public static void recordPurchasePrice(@Nullable UUID playerUuid, @Nullable ResourceLocation itemId, int price) {
        if (playerUuid == null || itemId == null) {
            return;
        }
        int clamped = Math.max(0, price);
        PurchaseKey key = new PurchaseKey(playerUuid, itemId);
        LAST_PURCHASED_PRICE.put(key, clamped);
        Deque<Integer> deque = PURCHASE_PRICE_HISTORY.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (deque.size() >= MAX_TRACKED_PRICES_PER_ITEM) {
                deque.pollFirst();
            }
            deque.addLast(clamped);
        }
    }

    /** 查询该玩家同局内最近一次购买该地雷的实际单价；尚未购买过返回 {@code null}。 */
    public static @Nullable Integer getLastPurchasedPrice(@Nullable UUID playerUuid, @Nullable ResourceLocation itemId) {
        if (playerUuid == null || itemId == null) {
            return null;
        }
        return LAST_PURCHASED_PRICE.get(new PurchaseKey(playerUuid, itemId));
    }

    /** 收回已布设地雷时把该颗地雷的购买价放回队头，确保再次布设时沿用同一价格。 */
    public static void restorePurchasePrice(@Nullable Player player, @Nullable Item item, int price) {
        if (player == null) {
            return;
        }
        restorePurchasePrice(player.getUUID(), itemIdOf(item), price);
    }

    /** 收回已布设地雷时把该颗地雷的购买价放回队头。 */
    public static void restorePurchasePrice(@Nullable UUID playerUuid, @Nullable ResourceLocation itemId, int price) {
        if (playerUuid == null || itemId == null || price < 0) {
            return;
        }
        Deque<Integer> deque = PURCHASE_PRICE_HISTORY.computeIfAbsent(
                new PurchaseKey(playerUuid, itemId), k -> new ArrayDeque<>());
        synchronized (deque) {
            while (deque.size() >= MAX_TRACKED_PRICES_PER_ITEM) {
                deque.pollLast();
            }
            deque.addFirst(price);
        }
    }

    /** 取出该玩家对应地雷最早的一笔待布设购买价；没有记录则返回 {@code null}。 */
    public static @Nullable Integer pollRecordedPurchasePrice(@Nullable UUID playerUuid, @Nullable Item item) {
        return pollRecordedPurchasePrice(playerUuid, itemIdOf(item));
    }

    /** 取出该玩家对应地雷最早的一笔待布设购买价；没有记录则返回 {@code null}。 */
    public static @Nullable Integer pollRecordedPurchasePrice(@Nullable UUID playerUuid, @Nullable ResourceLocation itemId) {
        if (playerUuid == null || itemId == null) {
            return null;
        }
        PurchaseKey key = new PurchaseKey(playerUuid, itemId);
        Deque<Integer> deque = PURCHASE_PRICE_HISTORY.get(key);
        if (deque == null) {
            return null;
        }
        synchronized (deque) {
            Integer value = deque.pollFirst();
            if (deque.isEmpty()) {
                PURCHASE_PRICE_HISTORY.remove(key, deque);
            }
            return value;
        }
    }

    /** 把购买价写入掉落在地面的地雷物品（仅在收回地雷且背包已满时使用，不影响常规堆叠）。 */
    public static void writeStackPurchasePrice(@Nullable ItemStack stack, int price) {
        if (stack == null || stack.isEmpty() || price < 0) {
            return;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> tag.putInt(TAG_STACK_PURCHASE_PRICE, price));
    }

    /** 读取地雷物品上附带的购买价；未标记则返回 {@code -1}。 */
    public static int readStackPurchasePrice(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return -1;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return -1;
        }
        var tag = data.copyTag();
        return tag.contains(TAG_STACK_PURCHASE_PRICE) ? Math.max(0, tag.getInt(TAG_STACK_PURCHASE_PRICE)) : -1;
    }

    /**
     * 布设地雷时确定这颗地雷的购买价：
     * 优先读物品自带标签 → 再从购买历史队头出队 → 最后按 {@code min(默认售价, 当前动态价, 最近成交价)} 兜底。
     */
    public static int consumePriceOnPlace(@Nullable Player player, @Nullable ItemStack stack,
            @Nullable Item item, int defaultPrice) {
        int stackPrice = readStackPurchasePrice(stack);
        if (stackPrice >= 0) {
            return stackPrice;
        }
        if (player != null) {
            Integer recorded = pollRecordedPurchasePrice(player.getUUID(), item);
            if (recorded != null) {
                return recorded;
            }
        }
        return resolveFallbackPrice(player, item, defaultPrice);
    }

    /**
     * 爆炸或拆除结算时解析这颗地雷的返还基价：
     * 已记录购买价时直接采用；未记录（例如旧存档或指令生成）时按 {@code min(默认售价, 当前动态价, 最近成交价)} 兜底。
     */
    public static int resolveMinePrice(@Nullable ServerLevel level, @Nullable UUID ownerUuid,
            int recordedPrice, @Nullable Item item, int defaultPrice) {
        if (recordedPrice >= 0) {
            return recordedPrice;
        }
        ServerPlayer owner = (level != null && ownerUuid != null && level.getServer() != null)
                ? level.getServer().getPlayerList().getPlayer(ownerUuid)
                : null;
        return resolveFallbackPrice(owner, item, defaultPrice);
    }

    /** 未记录购买价时的兜底基价：尊重当前折扣与同局最近成交价，但不因涨价而超过默认售价。 */
    public static int resolveFallbackPrice(@Nullable Player player, @Nullable Item item, int defaultPrice) {
        int safeDefault = Math.max(0, defaultPrice);
        if (player == null || item == null) {
            return safeDefault;
        }
        ResourceLocation itemId = itemIdOf(item);
        int dynamicPrice = resolveCurrentDynamicPrice(player, itemId, safeDefault);
        Integer lastPurchased = getLastPurchasedPrice(player.getUUID(), itemId);
        return resolveFallbackPrice(safeDefault, dynamicPrice, lastPurchased);
    }

    /** 纯函数版兜底基价计算，便于单元测试。 */
    public static int resolveFallbackPrice(int defaultPrice, int dynamicPrice, @Nullable Integer lastPurchasedPrice) {
        int bound = Math.min(Math.max(0, defaultPrice), Math.max(0, dynamicPrice));
        if (lastPurchasedPrice != null && lastPurchasedPrice >= 0) {
            bound = Math.min(bound, lastPurchasedPrice);
        }
        return Math.max(0, bound);
    }

    /** 查询 SRE 公开的 {@link DynamicShopComponent} 当前动态商店价。 */
    public static int resolveCurrentDynamicPrice(@Nullable Player player, @Nullable ResourceLocation itemId, int defaultPrice) {
        int safeDefault = Math.max(0, defaultPrice);
        if (player == null || itemId == null) {
            return safeDefault;
        }
        try {
            DynamicShopComponent dyn = DynamicShopComponent.KEY.get(player);
            if (dyn != null) {
                Item item = BuiltInRegistries.ITEM.get(itemId);
                return Math.max(0, dyn.effectivePrice(new ShopEntry(new ItemStack(item), safeDefault, ShopEntry.Type.TOOL)));
            }
        } catch (Throwable ignored) {
        }
        return safeDefault;
    }

    /** 计算空炸返还金币：{@code floor(price * 90 / 100)}。 */
    public static int computeEmptyBlastRefund(int price) {
        if (price <= 0) {
            return 0;
        }
        return price * REFUND_PERCENT / 100;
    }

    /** 计算拆除返还金币：不超过上限，也不超过该颗地雷的实际/动态购买价。 */
    public static int computeDefuseRefund(int maxRefund, int effectivePrice) {
        return Math.max(0, Math.min(Math.max(0, maxRefund), Math.max(0, effectivePrice)));
    }

    /**
     * 空炸（爆炸体积内没有任何玩家）时，把 {@code price * 90%} 返还给地雷所有者。
     *
     * @param level     爆炸发生的服务端世界
     * @param ownerUuid 地雷所有者的 UUID（可能为 null，例如清场产生的雷）
     * @param price     该颗地雷的返还基价（金币）
     * @param hits      本次爆炸<b>命中爆炸体积的玩家数</b>（不是击杀数）
     */
    public static void refundIfEmptyBlast(ServerLevel level, @Nullable UUID ownerUuid, int price, int hits) {
        if (hits > 0 || ownerUuid == null || level == null) {
            return;
        }
        int amount = computeEmptyBlastRefund(price);
        if (amount <= 0) {
            return;
        }
        ServerPlayer owner = level.getServer() == null
                ? null
                : level.getServer().getPlayerList().getPlayer(ownerUuid);
        if (owner == null) {
            // 所有者离线：钱是给在场玩家的，离线时无处可进
            return;
        }
        try {
            SREPlayerShopComponent.KEY.get(owner).award(amount, LedgerCategory.MODIFIER_EFFECT);
            owner.displayClientMessage(
                    Component.translatable("message.cheeserolepack.mine.empty_blast_refund", amount), true);
        } catch (Throwable ignored) {
            // 拿不到商店组件就算了，绝不影响爆炸流程本身
        }
    }

    private static @Nullable ResourceLocation itemIdOf(@Nullable Item item) {
        if (item == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.getKey(item);
    }
}
