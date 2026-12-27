package com.cheese.rolepack.content.entity;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * RPG-7 直线弹道、瞄准方向与粒子采样纯数学工具（无实体静态初始化依赖，便于单元测试与复用）。
 */
public final class Rpg7TrajectoryMath {

    /** 命中方块表面后的爆炸中心回退距离（格），防止贴面浮点数误差导致爆炸视线自遮挡。 */
    public static final double BLOCK_IMPACT_PULLBACK = 0.05D;
    /** 客户端上报开火瞄准角相对服务端视角的最大允许夹角余弦（25°，覆盖 3° 后坐力与快速甩枪延迟）。 */
    public static final double MAX_AIM_DEVIATION_COS = Math.cos(Math.toRadians(25.0D));
    private static final double GOLDEN_ANGLE = Math.PI * (3.0D - Math.sqrt(5.0D));

    private Rpg7TrajectoryMath() {
    }

    /**
     * 解析服务端最终发射方向：优先采用客户端在施加后坐力前捕获的精确瞄准角（与红外线同源），
     * 并在服务端校验其为有限数值且与服务端视角夹角在合理容差（25°）内，否则回退服务端视角。
     */
    public static Vec3 resolveAimDirection(float serverYaw, float serverPitch,
            boolean hasAim, float aimYaw, float aimPitch) {
        Vec3 serverDir = Vec3.directionFromRotation(Mth.clamp(serverPitch, -90.0F, 90.0F), serverYaw).normalize();
        if (!hasAim || !Float.isFinite(aimYaw) || !Float.isFinite(aimPitch)) {
            return serverDir;
        }
        float clampedPitch = Mth.clamp(aimPitch, -90.0F, 90.0F);
        Vec3 clientDir = Vec3.directionFromRotation(clampedPitch, aimYaw).normalize();
        if (serverDir.dot(clientDir) >= MAX_AIM_DEVIATION_COS) {
            return clientDir;
        }
        return serverDir;
    }

    /**
     * 计算方块命中后的爆炸中心：沿入射方向微退 {@value #BLOCK_IMPACT_PULLBACK} 格，
     * 避免爆炸中心正好压在方块碰撞面上导致爆炸视线检测被墙面自身误遮挡。
     */
    public static Vec3 computeBlockImpactCenter(Vec3 start, Vec3 hitLocation) {
        Vec3 seg = hitLocation.subtract(start);
        double len = seg.length();
        if (len <= 1.0E-6D) {
            return start;
        }
        double pullback = Math.min(BLOCK_IMPACT_PULLBACK, len * 0.5D);
        return hitLocation.subtract(seg.scale(pullback / len));
    }

    /**
     * 沿直线弹道段 {@code [start, end]} 按固定间距生成连续尾迹采样点；
     * 首帧可跳过前 {@code skipInitialDist} 格避免烟雾遮挡射手视野。
     */
    public static List<Vec3> sampleTrailPoints(Vec3 start, Vec3 end, double stepSpacing, double skipInitialDist) {
        Vec3 delta = end.subtract(start);
        double len = delta.length();
        if (len <= 1.0E-6D || stepSpacing <= 1.0E-6D) {
            return List.of();
        }
        double fromDist = Math.max(0.0D, skipInitialDist);
        if (fromDist >= len) {
            return List.of();
        }
        Vec3 dir = delta.scale(1.0D / len);
        int estimated = (int) Math.ceil((len - fromDist) / stepSpacing) + 1;
        List<Vec3> points = new ArrayList<>(Math.max(1, estimated));
        for (double d = fromDist; d <= len + 1.0E-6D; d += stepSpacing) {
            double clamped = Math.min(d, len);
            points.add(start.add(dir.scale(clamped)));
        }
        return points;
    }

    /** 生成均匀分布在单位球面上的 {@code count} 个方向向量（用于三维火球与破片射线）。 */
    public static List<Vec3> fibonacciSphereDirections(int count) {
        if (count <= 0) {
            return List.of();
        }
        List<Vec3> dirs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double y = 1.0D - (2.0D * (i + 0.5D)) / count;
            double r = Math.sqrt(Math.max(0.0D, 1.0D - y * y));
            double theta = GOLDEN_ANGLE * i;
            dirs.add(new Vec3(Math.cos(theta) * r, y, Math.sin(theta) * r));
        }
        return dirs;
    }

    /** 生成水平面均匀分布的 {@code count} 个单位方向向量（用于与爆炸半径同步的冲击波外环）。 */
    public static List<Vec3> horizontalRingDirections(int count) {
        if (count <= 0) {
            return List.of();
        }
        List<Vec3> dirs = new ArrayList<>(count);
        double step = (Math.PI * 2.0D) / count;
        for (int i = 0; i < count; i++) {
            double angle = step * i;
            dirs.add(new Vec3(Math.cos(angle), 0.0D, Math.sin(angle)));
        }
        return dirs;
    }
}
