package com.cheese.rolepack.client;

import com.cheese.rolepack.role.OtakuRoleData;
import com.mojang.blaze3d.vertex.PoseStack;
import io.wifi.starrailexpress.api.data.RoleData;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

final class OtakuRollRenderer {
    private OtakuRollRenderer() {}
    private static final double ROLL_PIVOT = 0.78D;

    /** 蜷缩缩放：<1 时身体变小，视觉上像缩成一团。 */
    private static final float ROLL_SCALE = 1.1F;

    /** 滚动时整体下移（格），让"球"贴地。 */
    private static final double ROLL_DROP = 0.45D;

    /** 滚动时的起伏幅度（格）：与旋转同周期，转一圈起伏一次。 */
    private static final double ROLL_LIFT = 0.07D;

    static void rotate(Player player, PoseStack poseStack, float rotationYaw, float partialTick) {
        if (!isRolling(player)) return;
        org.joml.Quaternionf w = com.cheese.rolepack.client.OtakuRollSpin.getRotation(player);
        org.joml.Quaternionf y = new org.joml.Quaternionf()
                .rotateY((float) Math.toRadians(180.0D - rotationYaw));
        org.joml.Quaternionf rotation = new org.joml.Quaternionf(y).conjugate()
                .mul(w)
                .mul(y);
        // 起伏跟着累计角度走：每转一圈起伏一次
        double phase = Math.toRadians(com.cheese.rolepack.client.OtakuRollSpin.getTotalDegrees(player));
        double lift = Math.sin(phase) * ROLL_LIFT;

        double worldOffset = lift - ROLL_DROP;
        double s = ROLL_SCALE;
        // 让脚底最终仍落在 worldOffset 的补偿量
        double t3 = worldOffset * (1.0D - s) - s * ROLL_PIVOT;

        poseStack.translate(0.0D, worldOffset, 0.0D);       // 1) 整体抬/压
        poseStack.translate(0.0D, ROLL_PIVOT, 0.0D);        // 2) 移到身体轴心
        poseStack.mulPose(rotation);                        // 3) 全角度旋转（绕与速度垂直的轴）
        poseStack.scale((float) s, (float) s, (float) s);   // 4) 蜷起来
        poseStack.translate(0.0D, t3, 0.0D);                // 5) 回位，脚底贴 worldOffset
    }

    /** 从同步数据里读"是不是在滚"。 */
    private static boolean isRolling(Player player) {
        if (RollAnimState.isRolling(player)) return true;
        OtakuRoleData data = RoleData.getNullable(OtakuRoleData.class, player);
        return data != null && data.isRolling();
    }

    static void curl(PlayerModel<?> model, LivingEntity entity, float walk, float speed, float age, float yaw, float pitch) {
        if (!(entity instanceof Player player) || !isRolling(player)) return;
        model.rightArm.xRot = -1.40F;
        model.rightArm.yRot = -0.55F;
        model.rightArm.zRot = 0.85F;
        model.leftArm.xRot = -1.40F;
        model.leftArm.yRot = 0.55F;
        model.leftArm.zRot = -0.85F;

        // 双腿收起
        model.rightLeg.xRot = -1.50F;
        model.rightLeg.yRot = 0.18F;
        model.leftLeg.xRot = -1.50F;
        model.leftLeg.yRot = -0.18F;

        // 躯干前倾 + 低头（收下巴）
        model.body.xRot = 0.35F;
        model.head.xRot = 0.45F;
    }
}
