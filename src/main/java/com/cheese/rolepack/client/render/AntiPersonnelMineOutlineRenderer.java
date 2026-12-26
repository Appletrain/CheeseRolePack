package com.cheese.rolepack.client.render;

import com.cheese.rolepack.content.entity.AntiPersonnelMineEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 反人员地雷的<b>高辨识度红色战术透视</b>渲染器。
 *
 * <p>与阔剑地雷保持统一的加粗红色透视风格（{@value MineOutlineRenderHelper#XRAY_LINE_WIDTH}px）：</p>
 * <ul>
 *   <li>经典八边形贴地圆盘雷体 + 顶部引信压力板环 + 中心十字（共 30 条加粗红线）；</li>
 *   <li>统一警戒红配色 + 亮红引信高光，杀手/杀手中立/旁观者隔墙一眼即可看清；</li>
 *   <li>视线看向地雷且在 20 格内时，正上方柔和淡入无黑底迷你标签「反人员地雷」。</li>
 * </ul>
 */
public final class AntiPersonnelMineOutlineRenderer {

    private static final Component LABEL = Component.translatable("overlay.cheeserolepack.anti_personnel_mine");

    /** 外盘配色：与阔剑地雷统一的醒目警戒红。 */
    private static final float BODY_R = MineOutlineRenderHelper.OUTLINE_RED_R;
    private static final float BODY_G = MineOutlineRenderHelper.OUTLINE_RED_G;
    private static final float BODY_B = MineOutlineRenderHelper.OUTLINE_RED_B;

    /** 顶部引信压力板配色：亮红高光辅色，强化「踩踏式地雷」的视觉特征。 */
    private static final float FUSE_R = MineOutlineRenderHelper.OUTLINE_ACCENT_R;
    private static final float FUSE_G = MineOutlineRenderHelper.OUTLINE_ACCENT_G;
    private static final float FUSE_B = MineOutlineRenderHelper.OUTLINE_ACCENT_B;

    /** 迷你标签文字色（与阔剑地雷统一的警戒红）。 */
    private static final int LABEL_RGB = MineOutlineRenderHelper.OUTLINE_LABEL_RGB;

    /** 八边形预计算单位圆顶点，避免每帧重复算三角函数。 */
    private static final int SEGMENTS = 8;
    private static final float[] COS_TABLE = new float[SEGMENTS];
    private static final float[] SIN_TABLE = new float[SEGMENTS];

    static {
        for (int i = 0; i < SEGMENTS; i++) {
            double angle = (Math.PI * 2.0D * i) / SEGMENTS + (Math.PI / SEGMENTS);
            COS_TABLE[i] = (float) Math.cos(angle);
            SIN_TABLE[i] = (float) Math.sin(angle);
        }
    }

    private AntiPersonnelMineOutlineRenderer() {
    }

    /** 注册到 {@code WorldRenderEvents.AFTER_TRANSLUCENT}。 */
    public static void render(WorldRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            return;
        }
        MultiBufferSource consumers = context.consumers();
        PoseStack matrices = context.matrixStack();
        Level level = context.world();
        if (consumers == null || matrices == null || level == null) {
            return;
        }
        if (!MineOutlineRenderHelper.canSeeMineOutline(client)) {
            return;
        }

        Camera camera = context.camera();
        Vec3 cameraPos = camera.getPosition();
        VertexConsumer builder = null;
        List<AntiPersonnelMineEntity> visibleMines = null;

        AABB search = client.player.getBoundingBox().inflate(MineOutlineRenderHelper.MAX_RENDER_DISTANCE);
        for (AntiPersonnelMineEntity mine : level.getEntitiesOfClass(AntiPersonnelMineEntity.class, search)) {
            if (!mine.isArmed()) {
                continue;
            }
            double distSqr = mine.distanceToSqr(cameraPos);
            if (distSqr > MineOutlineRenderHelper.MAX_RENDER_DISTANCE_SQR) {
                continue;
            }
            if (builder == null) {
                builder = consumers.getBuffer(MineOutlineRenderHelper.XRAY_LINES);
                visibleMines = new ArrayList<>();
            }
            visibleMines.add(mine);

            float bodyAlpha = MineOutlineRenderHelper.distanceAlpha(distSqr, 0.94F, 0.74F, 0.46F);
            renderDiscMineSilhouette(matrices, builder, mine, cameraPos, bodyAlpha);
        }

        if (builder != null) {
            MineOutlineRenderHelper.flushLines(consumers);
        }

        // 智能迷你标签：仅当视线靠近地雷且距离 ≤ 20 格时淡入
        if (visibleMines != null) {
            for (AntiPersonnelMineEntity mine : visibleMines) {
                MineOutlineRenderHelper.renderSmartLabel(matrices, consumers, camera,
                        mine.getX(), mine.getY() + 0.36D, mine.getZ(), LABEL, LABEL_RGB);
            }
            MineOutlineRenderHelper.flushLabels(consumers);
        }
    }

    /**
     * 绘制贴地八边形圆盘地雷轮廓 + 顶部压力引信环 + 中心十字（与 3.3~12.7 / 0~2.3 模型严丝合缝）。
     */
    private static void renderDiscMineSilhouette(PoseStack matrices, VertexConsumer builder,
            AntiPersonnelMineEntity mine, Vec3 cameraPos, float alpha) {
        float ox = (float) (mine.getX() - cameraPos.x);
        float oy = (float) (mine.getY() - cameraPos.y);
        float oz = (float) (mine.getZ() - cameraPos.z);

        PoseStack.Pose pose = matrices.last();

        float outerR = 0.285F;
        float yBot = 0.01F;
        float yTop = 0.125F;

        // 外盘底圈 + 顶圈 + 4 条均布侧棱
        for (int i = 0; i < SEGMENTS; i++) {
            int next = (i + 1) % SEGMENTS;
            float x1 = ox + COS_TABLE[i] * outerR;
            float z1 = oz + SIN_TABLE[i] * outerR;
            float x2 = ox + COS_TABLE[next] * outerR;
            float z2 = oz + SIN_TABLE[next] * outerR;

            MineOutlineRenderHelper.addLine(pose, builder, x1, oy + yBot, z1, x2, oy + yBot, z2,
                    BODY_R, BODY_G, BODY_B, alpha * 0.92F);
            MineOutlineRenderHelper.addLine(pose, builder, x1, oy + yTop, z1, x2, oy + yTop, z2,
                    BODY_R, BODY_G, BODY_B, alpha);

            if ((i & 1) == 0) {
                MineOutlineRenderHelper.addLine(pose, builder, x1, oy + yBot, z1, x1, oy + yTop, z1,
                        BODY_R, BODY_G, BODY_B, alpha * 0.88F);
            }
        }

        // 顶部压力引信环 + 中心十字（经典反人员地雷压力板识别特征）
        float fuseR = 0.115F;
        float yFuse = 0.16F;
        float fuseAlpha = Math.min(1.0F, alpha * 1.1F);
        for (int i = 0; i < SEGMENTS; i++) {
            int next = (i + 1) % SEGMENTS;
            float x1 = ox + COS_TABLE[i] * fuseR;
            float z1 = oz + SIN_TABLE[i] * fuseR;
            float x2 = ox + COS_TABLE[next] * fuseR;
            float z2 = oz + SIN_TABLE[next] * fuseR;
            MineOutlineRenderHelper.addLine(pose, builder, x1, oy + yFuse, z1, x2, oy + yFuse, z2,
                    FUSE_R, FUSE_G, FUSE_B, fuseAlpha);
        }

        float crossR = 0.075F;
        MineOutlineRenderHelper.addLine(pose, builder,
                ox - crossR, oy + yFuse, oz, ox + crossR, oy + yFuse, oz,
                FUSE_R, FUSE_G, FUSE_B, fuseAlpha);
        MineOutlineRenderHelper.addLine(pose, builder,
                ox, oy + yFuse, oz - crossR, ox, oy + yFuse, oz + crossR,
                FUSE_R, FUSE_G, FUSE_B, fuseAlpha);
    }
}
