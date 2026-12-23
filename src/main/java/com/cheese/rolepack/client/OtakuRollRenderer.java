package com.cheese.rolepack.client;

import com.cheese.rolepack.client.render.OtakuRollSphereLayer;
import com.cheese.rolepack.init.ModItems;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Quaternionf;
import com.cheese.rolepack.role.OtakuRoleData;
import com.mojang.blaze3d.vertex.PoseStack;
import io.wifi.starrailexpress.api.data.RoleData;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

final class OtakuRollRenderer {
    private OtakuRollRenderer() {}
    private static final java.util.Set<PlayerModel<?>> curled =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final double TORSO_CENTER_Y = (1.501D - OtakuRollSphereLayer.TORSO_CENTER_Y) * 0.9375D;
    private static final float ROLL_SCALE = 1.05F;
    private static final double ROLL_GROUND_CENTER_Y = 0.52D;
    private static final double ROLL_LIFT = 0.04D;

    static void rotate(Player player, PoseStack poseStack, float rotationYaw, float partialTick) {
        if (!isRolling(player)) return;
        Quaternionf w = OtakuRollSpin.getRotation(player);
        Quaternionf y = new Quaternionf()
                .rotateY((float) Math.toRadians(180.0D - rotationYaw));
        Quaternionf rotation = new Quaternionf(y).conjugate()
                .mul(w)
                .mul(y);

        double phase = Math.toRadians(OtakuRollSpin.getTotalDegrees(player));
        double lift = Math.sin(phase) * ROLL_LIFT;

        // PoseStack 变换从下往上作用于顶点：
        // 1) 把躯干球心移到原点  2) 缩放  3) 绕球心旋转  4) 抬到地面上方一倍半径处
        poseStack.translate(0.0D, ROLL_GROUND_CENTER_Y + lift, 0.0D);
        poseStack.mulPose(rotation);
        poseStack.scale(ROLL_SCALE, ROLL_SCALE, ROLL_SCALE);
        poseStack.translate(0.0D, -TORSO_CENTER_Y, 0.0D);
    }

    private static boolean isRolling(Player player) {
        if (RollAnimState.isRolling(player)) return true;
        OtakuRoleData data = RoleData.getNullable(OtakuRoleData.class, player);
        return data != null && data.isRolling();
    }

    static void restore(PlayerModel<?> model, LivingEntity entity, float walk, float speed, float age, float yaw, float pitch) {
        if (!curled.remove(model)) return;
        for (ModelPart part : new ModelPart[]{model.head, model.hat, model.body, model.rightArm,
                model.leftArm, model.rightLeg, model.leftLeg}) {
            var initial = part.getInitialPose();
            part.setPos(initial.x, initial.y, initial.z);
        }
        if (entity instanceof Player player && !player.isSpectator()) {
            model.body.visible = true;
            model.jacket.visible = player.isModelPartShown(net.minecraft.world.entity.player.PlayerModelPart.JACKET);
        }
    }

    static void curl(PlayerModel<?> model, LivingEntity entity, float walk, float speed, float age, float yaw, float pitch) {
        if (!(entity instanceof Player player)) return;
        if (isRolling(player)) {
            curlBody(model);
        } else {
            aim(model, player);
        }
        model.rightSleeve.copyFrom(model.rightArm);
        model.leftSleeve.copyFrom(model.leftArm);
        model.rightPants.copyFrom(model.rightLeg);
        model.leftPants.copyFrom(model.leftLeg);
    }

    private static void curlBody(PlayerModel<?> model) {
        curled.add(model);
        model.jacket.visible = false;
        model.body.visible = false;
        model.body.xRot = 0.0F;
        model.body.yRot = 0.0F;
        model.body.zRot = 0.0F;
        model.head.x = 0.0F;
        model.head.y = -1.2F;
        model.head.z = -1.2F;
        model.head.xRot = 0.35F;
        model.head.yRot = 0.0F;
        model.head.zRot = 0.0F;
        model.hat.copyFrom(model.head);

        // 双臂移到圆球两侧表面并向前环抱肚皮（外扩避免穿模进球体内部）
        model.rightArm.x = -7.6F;
        model.rightArm.y = 3.8F;
        model.rightArm.z = -0.8F;
        model.rightArm.xRot = -1.05F;
        model.rightArm.yRot = -0.45F;
        model.rightArm.zRot = 0.25F;

        model.leftArm.x = 7.6F;
        model.leftArm.y = 3.8F;
        model.leftArm.z = -0.8F;
        model.leftArm.xRot = -1.05F;
        model.leftArm.yRot = 0.45F;
        model.leftArm.zRot = -0.25F;

        // 双腿紧贴圆球下缘向前微收
        model.rightLeg.x = -3.0F;
        model.rightLeg.y = 12.6F;
        model.rightLeg.z = -1.2F;
        model.rightLeg.xRot = -1.15F;
        model.rightLeg.yRot = 0.22F;
        model.rightLeg.zRot = 0.12F;

        model.leftLeg.x = 3.0F;
        model.leftLeg.y = 12.6F;
        model.leftLeg.z = -1.2F;
        model.leftLeg.xRot = -1.15F;
        model.leftLeg.yRot = -0.22F;
        model.leftLeg.zRot = -0.12F;
    }

    private static void aim(PlayerModel<?> model, Player player) {
        boolean holdingMain = player.getMainHandItem().is(ModItems.RPG7);
        boolean holdingOff = !holdingMain && player.getOffhandItem().is(ModItems.RPG7);
        if (!holdingMain && !holdingOff) {
            return;
        }

        boolean rightHanded = player.getMainArm() == HumanoidArm.RIGHT;
        boolean holdingRight = (holdingMain == rightHanded);

        ModelPart primaryArm = holdingRight ? model.rightArm : model.leftArm;
        ModelPart supportArm = holdingRight ? model.leftArm : model.rightArm;

        float headYaw = model.head.yRot;
        float headPitchRad = model.head.xRot;

        // 主手严格对准视线中心（去掉 SRE 左轮的 -0.3F 内拧与 +0.1F 下压）
        primaryArm.yRot = headYaw;
        primaryArm.xRot = -Mth.HALF_PI + headPitchRad;
        primaryArm.zRot = 0.0F;

        // 副手抬起并向内跨托护木/副握把，实现贴合炮身的双手握持
        supportArm.yRot = headYaw + (holdingRight ? 0.68F : -0.68F);
        supportArm.xRot = -Mth.HALF_PI + headPitchRad + 0.06F;
        supportArm.zRot = holdingRight ? -0.10F : 0.10F;
    }
}
