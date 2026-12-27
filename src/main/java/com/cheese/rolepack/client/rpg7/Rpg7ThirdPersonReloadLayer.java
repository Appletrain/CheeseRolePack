package com.cheese.rolepack.client.rpg7;

import com.cheese.rolepack.init.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * 第三人称 RPG-7 换弹 3D 炮弹渲染层（直接绑定在副手掌心，杜绝悬空原力换弹）：
 *
 * <p>在换弹的 {@code 0.48s ~ 2.02s} 期间，将完整 3D 火箭弹（{@link ModItems#RPG7_AMMO}）直接握在玩家副手
 * （左手）掌心中，随左手从腰侧掏出、举至空炮口前并分两段推入炮管；{@code >= 2.02s} 后手内火箭弹消失，
 * 炮管无缝切换为已装弹的 {@code rpg7_loaded.json} 模型。</p>
 */
public final class Rpg7ThirdPersonReloadLayer
        extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {

    private final ItemStack ammoStack = ModItems.RPG7_AMMO.getDefaultInstance();

    public Rpg7ThirdPersonReloadLayer(
            RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource bufferSource, int packedLight,
                       AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
                       float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        if (player == null || player.isInvisible() || player.isSpectator() || !player.getOffhandItem().isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player && mc.options.getCameraType().isFirstPerson()) {
            return;
        }
        float t = Rpg7ThirdPersonPose.reloadElapsedSeconds(player);
        if (t < Rpg7ThirdPersonPose.RELOAD_AMMO_SHOW_START_S || t >= Rpg7ThirdPersonPose.RELOAD_SEAT_TIME_S) {
            return;
        }

        HumanoidArm mainArm = player.getMainArm();
        HumanoidArm offArm = mainArm.getOpposite();
        boolean isLeftOff = offArm == HumanoidArm.LEFT;
        float sign = isLeftOff ? 1.0f : -1.0f;

        // 0.48~0.98s：左手从腰侧抬起炮弹并把尾管对准斜扣的炮口；1.04~1.98s：分两段顺着掌心推入炮管
        float align = smoothstep((t - Rpg7ThirdPersonPose.RELOAD_AMMO_SHOW_START_S) / 0.50f);
        float push1 = smoothstep((t - 1.04f) / 0.34f);
        float push2 = smoothstep((t - 1.54f) / 0.38f);
        float push = 0.52f * push1 + 0.48f * push2;

        poseStack.pushPose();
        try {
            // 直接绑定到副手（左手）掌心，保证火箭弹始终被手真实握持
            this.getParentModel().translateToHand(offArm, poseStack);
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0f));
            poseStack.translate((isLeftOff ? -1 : 1) / 16.0f, 0.125f, -0.625f);

            // 精确矩阵推导：物品空间绕 +Y 旋转 yawDeg 在模型空间产生 (sin(yawDeg - armYRot), 0, -cos(yawDeg - armYRot))。
            // 左臂内收 +25°~+30°，炮管内倾 -14°（即指向 +14°），故 yawDeg = +39°~+43.5° 与炮管轴线严格共线：
            // 左手掌心紧握火箭弹尾管中段，绿色弹头笔直朝前(-Z)，尾管(+Z)正对空炮口直线插入。
            float yawDeg = Mth.lerp(align, 18.0f, 39.0f + push * 4.5f) * sign;
            float pitchDeg = Mth.lerp(align, -14.0f, -4.5f);
            poseStack.translate(-0.02f * sign, 0.02f, -0.26f + push * 0.08f);
            poseStack.mulPose(Axis.YP.rotationDegrees(yawDeg));
            poseStack.mulPose(Axis.XP.rotationDegrees(pitchDeg));
            poseStack.scale(0.70f, 0.70f, 0.70f);

            ItemRenderer itemRenderer = mc.getItemRenderer();
            itemRenderer.renderStatic(
                    player, this.ammoStack, ItemDisplayContext.FIXED, false,
                    poseStack, bufferSource, player.level(), packedLight,
                    OverlayTexture.NO_OVERLAY, player.getId());
        } finally {
            poseStack.popPose();
        }
    }

    private static float smoothstep(float x) {
        float t = Mth.clamp(x, 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }
}
