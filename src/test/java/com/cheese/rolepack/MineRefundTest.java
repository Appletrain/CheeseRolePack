package com.cheese.rolepack;

import com.cheese.rolepack.util.MineRefund;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MineRefundTest {

    private static final ResourceLocation CLAYMORE_ID = CheeseRolePack.id("claymore_mine");
    private static final ResourceLocation AP_MINE_ID = CheeseRolePack.id("anti_personnel_mine");

    @AfterEach
    void tearDown() {
        MineRefund.clearAllPurchaseHistory();
    }

    @Test
    void emptyBlastRefundScalesDynamicallyAndNeverProfitsUnderTemperance() {
        // 阔剑地雷原价 50，节制递减序列：50 -> 45 -> 40 -> 36 -> 32 -> 28 -> 25 -> 25
        int[] claymorePrices = {50, 45, 40, 36, 32, 28, 25, 25};
        int[] expectedClaymoreRefunds = {45, 40, 36, 32, 28, 25, 22, 22};
        for (int i = 0; i < claymorePrices.length; i++) {
            int paid = claymorePrices[i];
            int refund = MineRefund.computeEmptyBlastRefund(paid);
            assertEquals(expectedClaymoreRefunds[i], refund, "claymore step " + i);
            assertTrue(refund < paid, "empty blast refund must never reach or exceed paid price");
        }

        // 反人员地雷原价 80，节制递减序列：80 -> 72 -> 64 -> 57 -> 51 -> 45 -> 40 -> 40
        int[] apPrices = {80, 72, 64, 57, 51, 45, 40, 40};
        int[] expectedApRefunds = {72, 64, 57, 51, 45, 40, 36, 36};
        for (int i = 0; i < apPrices.length; i++) {
            int paid = apPrices[i];
            int refund = MineRefund.computeEmptyBlastRefund(paid);
            assertEquals(expectedApRefunds[i], refund, "ap mine step " + i);
            assertTrue(refund < paid, "empty blast refund must never reach or exceed paid price");
        }

        assertEquals(0, MineRefund.computeEmptyBlastRefund(0));
        assertEquals(0, MineRefund.computeEmptyBlastRefund(-10));
    }

    @Test
    void defuseRefundIsCappedByEffectivePurchasePrice() {
        // 阔剑拆除上限 50
        assertEquals(50, MineRefund.computeDefuseRefund(50, 50));
        assertEquals(25, MineRefund.computeDefuseRefund(50, 25));
        assertEquals(0, MineRefund.computeDefuseRefund(50, 0));

        // 反人员地雷拆除上限 50：原价 80 时仍返还 50，节制降到 40 时封顶为 40
        assertEquals(50, MineRefund.computeDefuseRefund(50, 80));
        assertEquals(50, MineRefund.computeDefuseRefund(50, 50));
        assertEquals(40, MineRefund.computeDefuseRefund(50, 40));
        assertEquals(0, MineRefund.computeDefuseRefund(50, 0));
    }

    @Test
    void purchaseHistoryTracksFifoPerPlayerAndItemAndPreservesPriceOnRetrieve() {
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();

        MineRefund.recordPurchasePrice(playerA, CLAYMORE_ID, 50);
        MineRefund.recordPurchasePrice(playerA, CLAYMORE_ID, 45);
        MineRefund.recordPurchasePrice(playerA, CLAYMORE_ID, 25);
        MineRefund.recordPurchasePrice(playerA, AP_MINE_ID, 40);
        MineRefund.recordPurchasePrice(playerB, CLAYMORE_ID, 30);

        // 布设第一颗阔剑 → 取出 50；收回 → 放回队头；再布设 → 依然是 50
        Integer firstPlaced = MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID);
        assertEquals(50, firstPlaced);
        MineRefund.restorePurchasePrice(playerA, CLAYMORE_ID, firstPlaced);
        assertEquals(50, MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));

        // 其余按 FIFO 依次消耗
        assertEquals(45, MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));
        assertEquals(25, MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));
        assertNull(MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));

        // 不同地雷与不同玩家彼此隔离
        assertEquals(40, MineRefund.pollRecordedPurchasePrice(playerA, AP_MINE_ID));
        assertEquals(30, MineRefund.pollRecordedPurchasePrice(playerB, CLAYMORE_ID));

        // 负价格自动钳到 0，清场后全部清空
        MineRefund.recordPurchasePrice(playerA, CLAYMORE_ID, -5);
        assertEquals(0, MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));

        MineRefund.recordPurchasePrice(playerA, CLAYMORE_ID, 25);
        assertEquals(25, MineRefund.getLastPurchasedPrice(playerA, CLAYMORE_ID));
        assertEquals(25, MineRefund.resolveFallbackPrice(50, 50, MineRefund.getLastPurchasedPrice(playerA, CLAYMORE_ID)));
        assertEquals(20, MineRefund.resolveFallbackPrice(50, 20, MineRefund.getLastPurchasedPrice(playerA, CLAYMORE_ID)));
        assertEquals(50, MineRefund.resolveFallbackPrice(50, 100, null));

        MineRefund.clearAllPurchaseHistory();
        assertNull(MineRefund.pollRecordedPurchasePrice(playerA, CLAYMORE_ID));
        assertNull(MineRefund.getLastPurchasedPrice(playerA, CLAYMORE_ID));
    }
}
