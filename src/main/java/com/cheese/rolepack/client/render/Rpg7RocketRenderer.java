package com.cheese.rolepack.client.render;

import com.cheese.rolepack.content.entity.Rpg7RocketEntity;
import com.cheese.rolepack.init.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * RPG-7 火箭弹渲染器（移植自 Ricord / noellesroles）：复用火箭弹物品模型（{@code rpg7_ammo.json}），
 * 使抛射物沿飞行方向朝向（弹头朝前）显示。
 */
public class Rpg7RocketRenderer extends EntityRenderer<Rpg7RocketEntity> {

    private static final float ROCKET_RENDER_SCALE = 0.70F;
    private static final double FIRST_PERSON_HIDE_DIST_SQR = 0.64D;

    private final ItemRenderer itemRenderer;
    private final ItemStack ammoStack;

    public Rpg7RocketRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.itemRenderer = context.getItemRenderer();
        this.ammoStack = ModItems.RPG7_AMMO.getDefaultInstance();
        this.shadowRadius = 0.1f;
    }

    @Override
    public void render(Rpg7RocketEntity entity, float entityYaw, float partialTick, PoseStack poseStack,
            MultiBufferSource bufferSource, int packedLight) {
        Minecraft client = Minecraft.getInstance();
        if (client.options.getCameraType().isFirstPerson()
                && entity.getOwner() == client.player
                && this.entityRenderDispatcher.distanceToSqr(entity) < FIRST_PERSON_HIDE_DIST_SQR) {
            return;
        }

        poseStack.pushPose();

        float yaw = Mth.lerp(partialTick, entity.yRotO, entity.getYRot());
        float pitch = Mth.lerp(partialTick, entity.xRotO, entity.getXRot());

        // 缩小视觉模型比例（约 0.20×0.20×0.71 格），与小型碰撞箱一致，穿过一格方框时干净利落
        poseStack.scale(ROCKET_RENDER_SCALE, ROCKET_RENDER_SCALE, ROCKET_RENDER_SCALE);
        // 朝向：弹头（碰炸引信）在模型 -Z 方向。先绕 Y 转 -90° 把 -Z 转到 +X，
        // 再按箭矢渲染器的方式（yaw-90 / Z 轴 pitch）对齐飞行方向，使弹头朝前。
        poseStack.mulPose(Axis.YP.rotationDegrees(yaw - 90.0F));
        poseStack.mulPose(Axis.ZP.rotationDegrees(pitch));
        poseStack.mulPose(Axis.YP.rotationDegrees(-90.0F));
        // 新版 rpg7_ammo.json 已严格居中于 (8, 8, 8)/16 = (0.5, 0.5, 0.5)，
        // renderStatic 内部会做 translate(-0.5, -0.5, -0.5)，直接精确落在实体中心。

        this.itemRenderer.renderStatic(ammoStack, ItemDisplayContext.FIXED, packedLight,
                OverlayTexture.NO_OVERLAY, poseStack, bufferSource, entity.level(), entity.getId());

        poseStack.popPose();

        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    @SuppressWarnings("deprecation")
    @Override
    public ResourceLocation getTextureLocation(Rpg7RocketEntity entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
