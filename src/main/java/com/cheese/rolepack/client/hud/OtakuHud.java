package com.cheese.rolepack.client.hud;

import com.cheese.rolepack.role.OtakuRole;
import com.cheese.rolepack.role.OtakuRoleData;
import io.wifi.starrailexpress.api.data.RoleData;
import io.wifi.starrailexpress.api.role.RoleClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import org.agmas.noellesroles.client.event.RoleHudRenderCallback;

/**
 * 「肥宅」的右下角 HUD。
 *
 * <p>三行信息，从下往上：</p>
 * <ol>
 *   <li><b>状态</b>：缓慢 I（显示已完成的锻炼次数 {@code x/2}）或「缓慢已解除」；</li>
 *   <li><b>技能</b>：就绪 / 滚动中（剩余秒）/ 冷却中（剩余秒）；</li>
 *   <li><b>吃喝进度</b>：{@code x/3}，达到 3 后显示「技能已解锁」。</li>
 * </ol>
 *
 * <p>数据来自同步到本地玩家的 {@link OtakuRoleData} —— 服务端在吃喝、
 * 锻炼、技能状态变化时会 {@code sync()}，另外每 20 tick 同步一次冷却剩余时间。</p>
 */
public final class OtakuHud {

    private OtakuHud() {
    }

    public static void register() {
        RoleHudRenderCallback.EVENT.register(OtakuRole.ID, (context, deltaTracker) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null || client.options.hideGui || RoleClient.isPlayerSpectator()) {
                return;
            }

            OtakuRoleData data = RoleData.getNullable(OtakuRoleData.class, client.player);
            int eatDrink = data != null ? data.getEatDrinkCount() : 0;
            int exercise = data != null ? data.getExerciseDone() : 0;
            int cooldown = data != null ? data.getRollCooldown() : 0;
            int rolling = data != null ? data.getRollTicks() : 0;
            boolean slowCleared = data != null && data.isSlowCleared();

            Font font = client.font;
            int right = context.guiWidth() - 8;

            // 第 1 行（最下）：状态
            Component stateText = slowCleared
                    ? Component.translatable("hud.cheeserolepack.otaku.state_clear")
                    : Component.translatable("hud.cheeserolepack.otaku.state_slow",
                            exercise, OtakuRole.EXERCISE_TO_CLEAR_SLOW);
            int stateColor = slowCleared ? 0xFF9BE89B : 0xFFFFB0B0;

            // 第 2 行：技能
            Component skillText;
            int skillColor;
            if (rolling > 0) {
                skillText = Component.translatable("hud.cheeserolepack.otaku.skill_rolling",
                        Math.max(1, (rolling + 19) / 20));
                skillColor = 0xFFFFD27F;
            } else if (eatDrink < OtakuRole.SKILL_UNLOCK_EAT_DRINK) {
                skillText = Component.translatable("hud.cheeserolepack.otaku.skill_locked");
                skillColor = 0xFF9A9A9A;
            } else if (cooldown > 0) {
                skillText = Component.translatable("hud.cheeserolepack.otaku.skill_cooldown",
                        (cooldown + 19) / 20);
                skillColor = 0xFFFF8080;
            } else {
                skillText = Component.translatable("hud.cheeserolepack.otaku.skill_ready");
                skillColor = 0xFF9BE89B;
            }

            // 第 3 行（最上）：吃喝进度
            Component progressText = eatDrink >= OtakuRole.SKILL_UNLOCK_EAT_DRINK
                    ? Component.translatable("hud.cheeserolepack.otaku.progress_done")
                    : Component.translatable("hud.cheeserolepack.otaku.progress",
                            eatDrink, OtakuRole.SKILL_UNLOCK_EAT_DRINK);
            int progressColor = eatDrink >= OtakuRole.SKILL_UNLOCK_EAT_DRINK
                    ? 0xFF9BE89B : 0xFFFFD27F;

            int y3 = context.guiHeight() - 29;
            int y2 = y3 - 11;
            int y1 = y2 - 11;

            context.drawString(font, progressText, right - font.width(progressText), y1, progressColor);
            context.drawString(font, skillText, right - font.width(skillText), y2, skillColor);
            context.drawString(font, stateText, right - font.width(stateText), y3, stateColor);
        });
    }
}
