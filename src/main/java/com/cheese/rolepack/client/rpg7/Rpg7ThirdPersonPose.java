package com.cheese.rolepack.client.rpg7;

import com.cheese.rolepack.init.ModItems;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RPG-7 第三人称双手动画控制器（开火炮口上抬后坐 + 与 {@code rpg7_reload.ogg} 1:1 同步的 3.53s 换弹动作）。
 *
 * <p>通过 {@code PlayerPoseRenderRegistry.AFTER_SETUP} 在原版与 SRE 持枪姿态之后叠加，
 * 待机时完全不改动原持枪姿势，确保第三人称模型与激光发射器保持像素级对齐。</p>
 */
public final class Rpg7ThirdPersonPose {

    private static final float SHOOT_DURATION_S = 0.72f;
    private static final float RELOAD_DURATION_S = 3.5333f;
    /** 第三人称弹头完全推入炮管的时间点（秒）：此前显示空管 + 左手 3D 火箭弹，此后显示已装弹炮管。 */
    public static final float RELOAD_SEAT_TIME_S = 2.02f;
    /** 第三人称左手 3D 火箭弹显现区间（从腰侧掏出 → 举到炮口前 → 推入炮管）。 */
    public static final float RELOAD_AMMO_SHOW_START_S = 0.48f;
    private static final long DEBOUNCE_NANOS = 100_000_000L;

    private static final Map<Integer, State> STATES = new ConcurrentHashMap<>();

    private enum Kind {
        NONE,
        SHOOT,
        RELOAD
    }

    private static final class State {
        Kind kind = Kind.NONE;
        long startNanos;
        int lastSlot = -1;
    }

    private Rpg7ThirdPersonPose() {
    }

    public static void triggerShoot(int entityId) {
        trigger(entityId, Kind.SHOOT);
    }

    public static void triggerReload(int entityId) {
        trigger(entityId, Kind.RELOAD);
    }

    private static void trigger(int entityId, Kind kind) {
        if (STATES.size() > 256) {
            STATES.clear();
        }
        State s = STATES.computeIfAbsent(entityId, id -> new State());
        long now = System.nanoTime();
        if (s.kind == kind && (now - s.startNanos) < DEBOUNCE_NANOS) {
            return;
        }
        s.kind = kind;
        s.startNanos = now;
    }

    public static void clear() {
        STATES.clear();
    }

    /** 返回实体当前换弹已播放的秒数；未处于换弹中返回 {@code -1.0f}。 */
    public static float reloadElapsedSeconds(LivingEntity entity) {
        if (entity == null || !entity.getMainHandItem().is(ModItems.RPG7)) {
            return -1.0f;
        }
        State s = STATES.get(entity.getId());
        if (s == null || s.kind != Kind.RELOAD) {
            return -1.0f;
        }
        float elapsed = (float) ((System.nanoTime() - s.startNanos) / 1.0E9D);
        if (elapsed < 0.0f || elapsed >= RELOAD_DURATION_S) {
            return -1.0f;
        }
        return elapsed;
    }

    /** 换弹开始至炮弹完全推入炮口（{@value #RELOAD_SEAT_TIME_S}s）前，第三人称炮管应渲染为空管。 */
    public static boolean shouldShowUnloadedTube(LivingEntity entity) {
        float elapsed = reloadElapsedSeconds(entity);
        return elapsed >= 0.0f && elapsed < RELOAD_SEAT_TIME_S;
    }

    public static void apply(HumanoidModel<?> model, LivingEntity entity) {
        if (model == null || entity == null || !entity.isAlive() || entity.isSpectator()
                || entity.isSleeping() || entity.isSwimming() || entity.isFallFlying()) {
            return;
        }
        if (!entity.getMainHandItem().is(ModItems.RPG7)) {
            STATES.remove(entity.getId());
            return;
        }
        State s = STATES.get(entity.getId());
        if (s == null || s.kind == Kind.NONE) {
            return;
        }
        int slot = entity instanceof Player p ? p.getInventory().selected : -1;
        if (slot >= 0 && s.lastSlot >= 0 && slot != s.lastSlot) {
            s.kind = Kind.NONE;
            s.lastSlot = slot;
            return;
        }
        s.lastSlot = slot;

        float elapsed = (float) ((System.nanoTime() - s.startNanos) / 1.0E9D);
        boolean rightHanded = entity.getMainArm() == HumanoidArm.RIGHT;
        float sign = rightHanded ? 1.0f : -1.0f;
        ModelPart mainArm = rightHanded ? model.rightArm : model.leftArm;
        ModelPart offArm = rightHanded ? model.leftArm : model.rightArm;
        boolean emptyOffhand = entity.getOffhandItem().isEmpty();

        if (s.kind == Kind.SHOOT) {
            if (elapsed < 0.0f || elapsed >= SHOOT_DURATION_S) {
                s.kind = Kind.NONE;
                return;
            }
            float kick = Rpg7TaczRenderer.computeRecoilCurve(elapsed, SHOOT_DURATION_S);
            mainArm.xRot -= kick * 0.62f;
            mainArm.z += kick * 1.15f;
            if (emptyOffhand) {
                offArm.xRot -= kick * 0.50f;
                offArm.z += kick * 0.85f;
            }
        } else if (s.kind == Kind.RELOAD) {
            if (elapsed < 0.0f || elapsed >= RELOAD_DURATION_S) {
                s.kind = Kind.NONE;
                return;
            }
            applyReloadPose(model, mainArm, offArm, emptyOffhand, sign, elapsed);
        }

        if (model instanceof PlayerModel<?> playerModel) {
            playerModel.rightSleeve.copyFrom(playerModel.rightArm);
            playerModel.leftSleeve.copyFrom(playerModel.leftArm);
        }
    }

    /**
     * 第三人称 3.53s 换弹节拍（与左手掌心 3D 炮弹、第一人称 {@code reload_empty} 和 {@code rpg7_reload.ogg} 1:1 同步）：
     * <ul>
     *   <li>0.00~0.44s：右手将炮管略微回拉并斜横胸前，把炮口收进左手臂展内；左手下探腰侧弹药包；</li>
     *   <li>0.48~1.00s：左手掌心紧握 3D 火箭弹从腰侧抬起到空炮口正前方；</li>
     *   <li>1.02~2.02s：左手亲手分两段向炮口方向推弹入膛（右手同步受冲微震）；</li>
     *   <li>2.02~3.45s：弹头入膛显现，左手松手归位托握，右手将装好弹的 RPG-7 抬回肩部瞄准位。</li>
     * </ul>
     */
    private static void applyReloadPose(HumanoidModel<?> model, ModelPart mainArm, ModelPart offArm,
                                        boolean emptyOffhand, float sign, float t) {
        float pitch = Mth.clamp(model.head.xRot, -1.1f, 1.1f);
        float yaw = Mth.clamp(model.head.yRot, -0.8f, 0.8f);

        float tubeHold = smoothRange(t, 0.04f, 0.42f, 2.15f, 3.28f);
        float seatJolt = bell(t, 1.08f, 1.26f, 1.48f) * 0.55f + bell(t, 1.66f, 1.86f, 2.06f);
        float safetyClick = bell(t, 2.40f, 2.55f, 2.75f);

        // 右手将炮管顺势回拉至腋侧并向胸前内倾约 14°，使空炮口稳稳落在左手臂展正前方
        mainArm.xRot = Mth.lerp(tubeHold, mainArm.xRot, -1.28f + pitch * 0.35f)
                + seatJolt * 0.14f - safetyClick * 0.08f;
        mainArm.yRot = Mth.lerp(tubeHold, mainArm.yRot, yaw - 0.24f * sign);
        mainArm.zRot = Mth.lerp(tubeHold, mainArm.zRot, -0.05f * sign);
        mainArm.z += tubeHold * 5.0f + seatJolt * 0.65f;

        if (!emptyOffhand) {
            return;
        }
        // 1) 0.04~0.50s：左手下探腰侧取弹
        float reachHip = smoothRange(t, 0.04f, 0.34f, 0.50f, 0.80f);
        // 2) 0.48~2.55s：左手握着 3D 火箭弹举到空炮口正前方，再沿炮管轴线向后分两段插入
        float loadPhase = smoothRange(t, 0.48f, 0.98f, 2.05f, 2.68f);
        float firstPush = smoothstep((t - 1.04f) / 0.34f);
        float secondPush = smoothstep((t - 1.54f) / 0.38f);
        float push = 0.52f * firstPush + 0.48f * secondPush;
        float finalRam = bell(t, 1.66f, 1.86f, 2.04f);

        if (reachHip > 0.001f) {
            offArm.xRot = Mth.lerp(reachHip, offArm.xRot, 0.18f);
            offArm.yRot = Mth.lerp(reachHip, offArm.yRot, yaw - 0.12f * sign);
            offArm.zRot = Mth.lerp(reachHip, offArm.zRot, -0.22f * sign);
        }
        if (loadPhase > 0.001f) {
            // push=0：左手前伸至空炮口正前方将尾管对准膛口；push=1：左手沿炮管轴线向后把炮弹推入膛内
            float targetOffX = -1.36f + pitch * 0.35f + push * 0.04f + finalRam * 0.05f;
            float targetOffY = yaw + (0.44f + push * 0.08f) * sign;
            float targetOffZ = 0.06f * sign;
            offArm.xRot = Mth.lerp(loadPhase, offArm.xRot, targetOffX);
            offArm.yRot = Mth.lerp(loadPhase, offArm.yRot, targetOffY);
            offArm.zRot = Mth.lerp(loadPhase, offArm.zRot, targetOffZ);
            offArm.z += loadPhase * (-2.60f + push * 2.40f + finalRam * 0.35f);
            offArm.x += loadPhase * ((-0.95f - push * 0.50f) * sign);
        }
    }

    private static float smoothstep(float x) {
        float t = Mth.clamp(x, 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static float smoothRange(float t, float inStart, float inEnd, float outStart, float outEnd) {
        if (t <= inStart || t >= outEnd) {
            return 0.0f;
        }
        if (t < inEnd) {
            return smoothstep((t - inStart) / (inEnd - inStart));
        }
        if (t > outStart) {
            return 1.0f - smoothstep((t - outStart) / (outEnd - outStart));
        }
        return 1.0f;
    }

    private static float bell(float t, float start, float peak, float end) {
        if (t <= start || t >= end) {
            return 0.0f;
        }
        if (t < peak) {
            return smoothstep((t - start) / (peak - start));
        }
        return 1.0f - smoothstep((t - peak) / (end - peak));
    }
}
