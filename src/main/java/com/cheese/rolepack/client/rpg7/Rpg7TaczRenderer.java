package com.cheese.rolepack.client.rpg7;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.content.item.Rpg7Item;
import com.cheese.rolepack.init.ModItems;
import com.cheese.rolepack.init.ModSounds;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.wifi.starrailexpress.contract.client.PlayerPoseRenderRegistry;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;

import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * RPG-7 TaCZ 骨骼动画渲染器（接入 {@code pifu-mod} 骨骼引擎，使用模组自带的 RPG-7 模型与 {@code rpg7_atlas.png} 贴图）。
 *
 * <ul>
 *   <li>第一人称支持 <b>切枪（draw）</b>、<b>开火（shoot）</b>、<b>换弹（reload_empty）</b>、<b>呼吸待机（idle）</b>、
 *       <b>走路（walk_forward/backward/sideway）</b> 与 <b>奔跑（run_start/run/run_end）</b> 动画及平滑跨段混合，不做检视动画；</li>
 *   <li>开火瞬间隐藏 {@code rocket} 弹头骨，换弹时重新显现并由左手推入炮管；</li>
 *   <li>第一人称通过 {@code McsKnifeModel} 的 {@code righthand_pos} / {@code lefthand_pos} 同步渲染玩家皮肤双臂；</li>
 *   <li>第三人称 / 地面 / 展示框 / 物品栏均直接沿用模组原本校准好的 {@code rpg7.json} / {@code rpg7_loaded.json} 静态模型，
 *       与双手握持姿态和战术红点激光完全对齐、不错位。</li>
 * </ul>
 */
public final class Rpg7TaczRenderer {

    private static final ResourceLocation GEO_ID = CheeseRolePack.id("bedrock/rpg7_geo.json");
    private static final ResourceLocation ANIM_ID = CheeseRolePack.id("bedrock/rpg7.animation.json");
    private static final ResourceLocation TEXTURE_ID = CheeseRolePack.id("textures/item/rpg7_atlas.png");
    private static final ResourceLocation RELOAD_ID = CheeseRolePack.id("rpg7_tacz_rig");

    private static final Quaternionf ZP_180 = Axis.ZP.rotationDegrees(180.0f);

    /** 第一人称整体偏移（屏幕空间：+X 向右让出中心视野避开激光发射器，-Y 微降更自然）。 */
    private static final float FP_OFFSET_X = 0.18f;
    private static final float FP_OFFSET_Y = -0.05f;
    private static final float FP_OFFSET_Z = 0.02f;

    /** 开火程序化炮口上抬参数（强力重型火箭筒炮口跳动与肩部后坐手感）。 */
    private static final float SHOOT_RECOIL_DURATION_S = 0.78f;
    private static final float SHOOT_MUZZLE_RISE_DEG = 26.0f;
    private static final float SHOOT_KICK_BACK = 0.24f;
    private static final float SHOOT_ROLL_DEG = -5.5f;
    /** 换弹动画中炮弹真正从视野外被左手举出的时间点（秒），此前必须强制隐藏 rocket 骨防止跨段混合闪现。 */
    private static final float RELOAD_ROCKET_APPEAR_S = 0.54f;

    /** 跨动作平滑混合时长（秒，与 TaCZ 默认 0.1s 一致）。 */
    private static final float BLEND_SECONDS = 0.10f;
    /** 换弹动画播放倍率：reload_empty 3.533s 与 rpg7_reload.ogg 3.576s 严格 1:1 同步。 */
    private static final float RELOAD_SPEED_MULTIPLIER = 1.0f;
    /** 判定切回武器的空档阈值（纳秒）：250ms。 */
    private static final long REAPPEAR_GAP_NANOS = 250_000_000L;

    private static final Map<Integer, AnimTrack> TRACKS = new HashMap<>();

    private static volatile PifuTaczBridge.RigHandle rig;
    private static volatile RenderType cachedRenderType;
    private static volatile boolean registered;
    private static volatile boolean renderWarned;
    private static LivingEntity activeHolder;
    private static final ThreadLocal<Boolean> RENDERING_UNLOADED_TUBE = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static ItemStack unloadedDisplayStack;

    private enum ActionKind {
        NONE,
        DRAW,
        SHOOT,
        RELOAD
    }

    private static final class AnimTrack {
        ActionKind action = ActionKind.NONE;
        long actionStartNanos;
        long lastRenderNanos;
        int lastSelectedSlot = -1;
        boolean switchedAway = true;

        String moveClipName = "";
        long moveStartNanos;
        boolean sprinting;

        PifuTaczBridge.ClipHandle lastClip;
        float lastClipTime;
        PifuTaczBridge.ClipHandle lastMove;
        float lastMoveTime;
        float[] blendFrom;
        long blendStartNanos;
        boolean skipNextBlend;
    }

    private Rpg7TaczRenderer() {
    }

    /** 在客户端初始化时注册：若 {@code pifu} 与 {@code habitrain_lottery} 均已加载则启用骨骼渲染。 */
    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        PifuTaczBridge bridge = PifuTaczBridge.get();
        if (bridge == null) {
            return;
        }

        try {
            bridge.registerPipelineCallbacks(
                    Rpg7TaczRenderer::renderFirstPersonHand,
                    Rpg7TaczRenderer::renderWorldItem,
                    Rpg7TaczRenderer::shouldHideVanillaArm,
                    Rpg7TaczRenderer::aroundHolder);
        } catch (Throwable t) {
            CheeseRolePack.LOGGER.warn("[RPG7-TaCZ] 注册渲染管线失败，RPG-7 保持静态模型", t);
            return;
        }

        // First-Person-Model 兼容：第一人称持 RPG-7 时隐藏身体双臂，避免与骨骼手臂重影
        PlayerPoseRenderRegistry.AFTER_SETUP.register((model, entity, walk, speed, age, yaw, pitch) -> {
            if (shouldHideFirstPersonBodyArms(bridge, entity)) {
                model.leftArm.visible = model.rightArm.visible = false;
                model.leftSleeve.visible = model.rightSleeve.visible = false;
            }
        });
        PlayerPoseRenderRegistry.HELD_ITEM.register((model, entity, stack, context, arm, pose, buffers, light) ->
                shouldHideFirstPersonBodyArms(bridge, entity) && stack.is(ModItems.RPG7));

        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new IdentifiableResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return RELOAD_ID;
                    }

                    @Override
                    public CompletableFuture<Void> reload(
                            PreparationBarrier barrier,
                            ResourceManager manager,
                            ProfilerFiller prepareProfiler,
                            ProfilerFiller applyProfiler,
                            Executor backgroundExecutor,
                            Executor gameExecutor) {
                        return CompletableFuture
                                .supplyAsync(() -> loadRigQuietly(bridge, manager), backgroundExecutor)
                                .thenCompose(barrier::wait)
                                .thenAcceptAsync(loaded -> {
                                    rig = loaded;
                                    cachedRenderType = loaded != null ? RenderType.entityCutout(TEXTURE_ID) : null;
                                    TRACKS.clear();
                                    renderWarned = false;
                                    if (loaded != null) {
                                        CheeseRolePack.LOGGER.info("[RPG7-TaCZ] RPG-7 骨骼与动画资源加载完成");
                                    }
                                }, gameExecutor);
                    }
                });
    }

    /** 开火事件触发（由 {@code Rpg7ClientActions#handleClientShoot} 在确认开火瞬间调用）。 */
    public static void triggerShoot(Player player) {
        if (player == null || rig == null) {
            return;
        }
        AnimTrack track = trackOf(player);
        track.action = ActionKind.SHOOT;
        track.actionStartNanos = System.nanoTime();
        track.switchedAway = false;
    }

    /** 换弹事件触发（由 {@code Rpg7ClientActions#tryReloadFromClient} 在确认背包有弹药且发起换弹时调用）。 */
    public static void triggerReload(Player player) {
        if (player == null || rig == null) {
            return;
        }
        AnimTrack track = trackOf(player);
        track.action = ActionKind.RELOAD;
        track.actionStartNanos = System.nanoTime();
        track.switchedAway = false;
    }

    /** 断线 / 切世界时清空客户端动画缓存。 */
    public static void reset() {
        TRACKS.clear();
        activeHolder = null;
    }

    private static PifuTaczBridge.RigHandle loadRigQuietly(PifuTaczBridge bridge, ResourceManager manager) {
        try {
            var geoRes = manager.getResource(GEO_ID);
            var animRes = manager.getResource(ANIM_ID);
            if (geoRes.isEmpty() || animRes.isEmpty()) {
                CheeseRolePack.LOGGER.warn("[RPG7-TaCZ] 缺少资源文件 geo={} anim={}", GEO_ID, ANIM_ID);
                return null;
            }
            try (Reader geoReader = geoRes.get().openAsReader();
                 Reader animReader = animRes.get().openAsReader()) {
                return bridge.loadRig(geoReader, animReader);
            }
        } catch (Throwable t) {
            CheeseRolePack.LOGGER.warn("[RPG7-TaCZ] 加载 RPG-7 骨骼资源失败，回退静态模型", t);
            return null;
        }
    }

    private static PifuTaczBridge.RigHandle ensureRig() {
        PifuTaczBridge.RigHandle current = rig;
        if (current != null) {
            return current;
        }
        PifuTaczBridge bridge = PifuTaczBridge.get();
        Minecraft mc = Minecraft.getInstance();
        if (bridge == null || mc == null || mc.getResourceManager() == null) {
            return null;
        }
        PifuTaczBridge.RigHandle loaded = loadRigQuietly(bridge, mc.getResourceManager());
        if (loaded != null) {
            rig = loaded;
            cachedRenderType = RenderType.entityCutout(TEXTURE_ID);
        }
        return loaded;
    }

    private static void aroundHolder(LivingEntity entity, ItemStack stack, Runnable draw) {
        LivingEntity previous = activeHolder;
        activeHolder = entity;
        try {
            draw.run();
        } finally {
            activeHolder = previous;
        }
    }

    private static boolean shouldHideVanillaArm(LivingEntity entity) {
        return entity != null && entity.getMainHandItem().is(ModItems.RPG7) && rig != null;
    }

    private static boolean shouldHideFirstPersonBodyArms(PifuTaczBridge bridge, LivingEntity entity) {
        return rig != null
                && entity instanceof AbstractClientPlayer player
                && bridge.isFirstPersonBodyPass(player)
                && (player.getMainHandItem().is(ModItems.RPG7) || player.getOffhandItem().is(ModItems.RPG7));
    }

    private static boolean renderFirstPersonHand(
            AbstractClientPlayer player, float partial, float pitch, InteractionHand hand, float swing,
            ItemStack stack, float equip, PoseStack poses, MultiBufferSource buffers, int light) {
        if (player == null) {
            return false;
        }
        ItemStack mainHand = player.getMainHandItem();
        if (!mainHand.is(ModItems.RPG7)) {
            if (hand == InteractionHand.MAIN_HAND) {
                notifySwitchedAway(player);
            }
            return false;
        }
        PifuTaczBridge.RigHandle loaded = ensureRig();
        if (loaded == null) {
            return false;
        }
        if (hand != InteractionHand.MAIN_HAND) {
            // 副手为空时抑制原版左手，避免与 RPG-7 骨骼左手重叠
            return stack.isEmpty();
        }

        RenderType renderType = cachedRenderType != null ? cachedRenderType : RenderType.entityCutout(TEXTURE_ID);
        poses.pushPose();
        try {
            loaded.setRenderHand(true);
            applyFirstPersonPose(poses, loaded, player);
            applyFirstPersonAnimation(loaded, player, mainHand);
            loaded.render(poses, buffers, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                    renderType, light, OverlayTexture.NO_OVERLAY);
            return true;
        } catch (Throwable t) {
            warnRenderOnce(t);
            return false;
        } finally {
            poses.popPose();
        }
    }

    private static boolean renderWorldItem(
            ItemRenderer renderer, ItemStack stack, ItemDisplayContext context, boolean left,
            PoseStack poses, MultiBufferSource buffers, int light, int overlay, BakedModel model) {
        if (stack == null || !stack.is(ModItems.RPG7) || Boolean.TRUE.equals(RENDERING_UNLOADED_TUBE.get())) {
            return false;
        }
        // 第三人称换弹期间、弹头尚未推入炮口前（< 2.0s）：强制渲染空管模型（rpg7.json），
        // 避免按完左键炮管前端就提前长出炮弹；等左手把 3D 火箭弹推入炮口后再自动切回已装弹模型。
        if ((context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND)
                && activeHolder != null
                && Rpg7ThirdPersonPose.shouldShowUnloadedTube(activeHolder)) {
            ItemStack emptyStack = getUnloadedDisplayStack();
            BakedModel emptyModel = renderer.getModel(emptyStack, activeHolder.level(), activeHolder, 0);
            RENDERING_UNLOADED_TUBE.set(Boolean.TRUE);
            try {
                renderer.render(emptyStack, context, left, poses, buffers, light, overlay, emptyModel);
                return true;
            } finally {
                RENDERING_UNLOADED_TUBE.set(Boolean.FALSE);
            }
        }
        return false;
    }

    private static ItemStack getUnloadedDisplayStack() {
        ItemStack cached = unloadedDisplayStack;
        if (cached == null || cached.isEmpty()) {
            cached = new ItemStack(ModItems.RPG7);
            Rpg7Item.setAmmoCount(cached, 0);
            unloadedDisplayStack = cached;
        }
        return cached;
    }

    private static void applyFirstPersonPose(
            PoseStack poseStack, PifuTaczBridge.RigHandle loaded, AbstractClientPlayer player) {
        poseStack.translate(FP_OFFSET_X, FP_OFFSET_Y, FP_OFFSET_Z);
        applyShootMuzzleRise(poseStack, trackOf(player), System.nanoTime());
        poseStack.translate(0.0f, 1.5f, 0.0f);
        poseStack.mulPose(ZP_180);
        poseStack.translate(0.0f, 1.5f, 0.0f);
        poseStack.mulPose(loaded.idleViewInverse);
        poseStack.translate(0.0f, -1.5f, 0.0f);
    }

    /** 开火时叠加绕肩部支点的炮口上抬与后坐回稳（+XP 在右手视图空间中使 -Z 炮口向上抬起）。 */
    private static void applyShootMuzzleRise(PoseStack poseStack, AnimTrack track, long nowNanos) {
        if (track.action != ActionKind.SHOOT) {
            return;
        }
        float elapsed = (float) ((nowNanos - track.actionStartNanos) / 1.0E9D);
        float kick = computeRecoilCurve(elapsed, SHOOT_RECOIL_DURATION_S);
        if (kick == 0.0f) {
            return;
        }
        poseStack.translate(0.0f, -0.22f, 0.35f);
        poseStack.mulPose(Axis.XP.rotationDegrees(kick * SHOOT_MUZZLE_RISE_DEG));
        poseStack.mulPose(Axis.ZP.rotationDegrees(kick * SHOOT_ROLL_DEG));
        poseStack.translate(0.0f, 0.22f, -0.35f + kick * SHOOT_KICK_BACK);
    }

    /** 重型火箭筒后坐力曲线：0~0.045s 爆发式炮口上抬 → 0.14s 滞空余震 → 0.44s 阻尼过冲下压 → 0.78s 稳停回正。 */
    static float computeRecoilCurve(float elapsed, float duration) {
        if (elapsed <= 0.0f || elapsed >= duration) {
            return 0.0f;
        }
        if (elapsed < 0.045f) {
            float u = elapsed / 0.045f;
            float inv = 1.0f - u;
            return 1.0f - inv * inv * inv;
        }
        if (elapsed < 0.15f) {
            float u = (elapsed - 0.045f) / 0.105f;
            return 1.0f - 0.12f * u;
        }
        if (elapsed < 0.44f) {
            float u = smoothstep((elapsed - 0.15f) / 0.29f);
            return 0.88f + (-0.14f - 0.88f) * u;
        }
        float u = smoothstep((elapsed - 0.44f) / Math.max(0.05f, duration - 0.44f));
        return -0.14f * (1.0f - u);
    }

    private static float smoothstep(float x) {
        float t = Math.max(0.0f, Math.min(1.0f, x));
        return t * t * (3.0f - 2.0f * t);
    }

    private static void applyFirstPersonAnimation(
            PifuTaczBridge.RigHandle loaded, AbstractClientPlayer player, ItemStack stack) throws Throwable {
        AnimTrack track = trackOf(player);
        long nowNanos = System.nanoTime();
        int selectedSlot = player.getInventory().selected;
        boolean reappeared = track.lastRenderNanos != 0L && (nowNanos - track.lastRenderNanos) > REAPPEAR_GAP_NANOS;
        boolean slotChanged = track.lastSelectedSlot >= 0 && selectedSlot != track.lastSelectedSlot;
        boolean switchedToRpg = track.switchedAway || reappeared || slotChanged;
        track.lastRenderNanos = nowNanos;
        track.lastSelectedSlot = selectedSlot;
        track.switchedAway = false;

        if (switchedToRpg) {
            track.action = ActionKind.DRAW;
            track.actionStartNanos = nowNanos;
            track.skipNextBlend = true;
            playLocalDrawSound(player);
        }

        PifuTaczBridge.ClipHandle base = loaded.clip("static_idle");
        PifuTaczBridge.ClipHandle activeClip = null;
        float activeTime = 0.0f;
        boolean playingReload = false;

        if (track.action != ActionKind.NONE) {
            String clipName = switch (track.action) {
                case DRAW -> "draw";
                case SHOOT -> "shoot";
                case RELOAD -> "reload_empty";
                case NONE -> null;
            };
            PifuTaczBridge.ClipHandle candidate = clipName != null ? loaded.clip(clipName) : null;
            if (candidate != null && candidate.durationSeconds > 0.0f) {
                float speed = track.action == ActionKind.RELOAD ? RELOAD_SPEED_MULTIPLIER : 1.0f;
                float elapsed = (float) ((nowNanos - track.actionStartNanos) / 1.0E9D) * speed;
                if (elapsed >= 0.0f && elapsed < candidate.durationSeconds) {
                    activeClip = candidate;
                    activeTime = elapsed;
                    playingReload = track.action == ActionKind.RELOAD;
                } else {
                    track.action = ActionKind.NONE;
                }
            } else {
                track.action = ActionKind.NONE;
            }
        }

        PifuTaczBridge.ClipHandle moveClip = pickMoveClip(loaded, player, track, nowNanos, activeClip != null);
        float moveTime = computeMoveTime(track, moveClip, nowNanos);

        // 切段（动作切换，或待机时走/跑/静止状态切换）时做 0.1s 平滑过渡
        if (track.skipNextBlend) {
            track.skipNextBlend = false;
            track.blendFrom = null;
            track.lastClip = activeClip;
        } else if (track.lastClip != activeClip || (activeClip == null && track.lastMove != moveClip)) {
            loaded.applyLayers(base, 0.0f, track.lastMove, track.lastMoveTime, track.lastClip, track.lastClipTime);
            track.blendFrom = loaded.capturePose();
            track.blendStartNanos = nowNanos;
            track.lastClip = activeClip;
        }

        loaded.applyLayers(base, 0.0f, moveClip, moveTime, activeClip, activeTime);
        track.lastMove = moveClip;
        track.lastMoveTime = moveTime;
        track.lastClipTime = activeTime;

        if (track.blendFrom != null) {
            float alpha = (float) ((nowNanos - track.blendStartNanos) / 1.0E9D) / BLEND_SECONDS;
            if (alpha >= 1.0f) {
                track.blendFrom = null;
            } else {
                loaded.blendFrom(track.blendFrom, alpha);
            }
        }

        // 换弹前 0.54s 强制隐藏弹头（防止 0.1s 跨段混合把空管里的弹头短暂插值显形）；
        // 0.54s 后左手从屏幕外举出新炮弹并推入炮管；开火瞬间立即隐藏弹头。
        boolean showRocket = (playingReload && activeTime >= RELOAD_ROCKET_APPEAR_S)
                || (!playingReload && track.action != ActionKind.SHOOT && Rpg7Item.getAmmoCount(stack) > 0);
        loaded.setRocketVisible(showRocket);
    }

    /**
     * 移动混合层选段（对齐 TaCZ 默认步枪/火箭筒移动状态机与 pifu-mod {@code McsKnifeRenderer}）：
     * 静止 → {@code idle} 呼吸微晃；行走 → {@code walk_forward / walk_backward / walk_sideway}；
     * 疾跑 → {@code run_start} → {@code run} → {@code run_end}；
     * 开火/换弹/切枪主轨播放期间屏蔽疾跑压枪，仅保留自然行走/待机。
     */
    private static PifuTaczBridge.ClipHandle pickMoveClip(
            PifuTaczBridge.RigHandle loaded, AbstractClientPlayer player,
            AnimTrack track, long nowNanos, boolean mainActive) {
        double dx = player.getX() - player.xo;
        double dz = player.getZ() - player.zo;
        boolean moving = dx * dx + dz * dz > 1.0E-4D;
        double yawRad = Math.toRadians(player.yBodyRot);
        double forward = -dx * Math.sin(yawRad) + dz * Math.cos(yawRad);
        double side = dx * Math.cos(yawRad) + dz * Math.sin(yawRad);
        String walking = !moving ? "" : (Math.abs(side) > Math.abs(forward)
                ? "walk_sideway"
                : (forward < 0.0D ? "walk_backward" : "walk_forward"));
        boolean running = player.isSprinting() && moving && player.onGround();

        if (mainActive) {
            track.sprinting = running;
            if (!walking.equals(track.moveClipName)) {
                track.moveClipName = walking;
                track.moveStartNanos = nowNanos;
            }
            if (walking.isEmpty()) {
                return loaded.clip("idle");
            }
            PifuTaczBridge.ClipHandle walkClip = loaded.clip(walking);
            return walkClip != null ? walkClip : loaded.clip("idle");
        }

        float moveElapsed = (float) ((nowNanos - track.moveStartNanos) / 1.0E9D);
        String movement;
        if (running && !track.sprinting) {
            movement = "run_start";
        } else if (!running && track.sprinting) {
            movement = "run_end";
        } else if (running) {
            PifuTaczBridge.ClipHandle runStart = loaded.clip("run_start");
            movement = "run_start".equals(track.moveClipName)
                    && runStart != null && moveElapsed < runStart.durationSeconds
                    ? "run_start" : "run";
        } else {
            PifuTaczBridge.ClipHandle runEnd = loaded.clip("run_end");
            movement = "run_end".equals(track.moveClipName)
                    && runEnd != null && moveElapsed < runEnd.durationSeconds
                    ? "run_end" : walking;
        }
        track.sprinting = running;
        if (!movement.equals(track.moveClipName)) {
            track.moveClipName = movement;
            track.moveStartNanos = nowNanos;
        }
        if (movement.isEmpty()) {
            return loaded.clip("idle");
        }
        PifuTaczBridge.ClipHandle chosen = loaded.clip(movement);
        return chosen != null ? chosen : loaded.clip("idle");
    }

    private static float computeMoveTime(AnimTrack track, PifuTaczBridge.ClipHandle moveClip, long nowNanos) {
        if (moveClip == null) {
            return 0.0f;
        }
        float elapsed = Math.max(0.0f, (float) ((nowNanos - track.moveStartNanos) / 1.0E9D));
        float duration = Math.max(moveClip.durationSeconds, 1.0E-4f);
        if ("run_start".equals(moveClip.name) || "run_end".equals(moveClip.name)) {
            return Math.min(elapsed, duration);
        }
        return elapsed % duration;
    }

    private static void playLocalDrawSound(AbstractClientPlayer player) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        mc.getSoundManager().play(new SimpleSoundInstance(
                ModSounds.RPG7_DRAW, SoundSource.PLAYERS, 0.55f, 1.0f,
                RandomSource.create(), player.getX(), player.getY(), player.getZ()));
    }

    private static void notifySwitchedAway(Player player) {
        AnimTrack track = TRACKS.get(player.getId());
        if (track == null) {
            return;
        }
        track.switchedAway = true;
        track.action = ActionKind.NONE;
        track.moveClipName = "";
        track.sprinting = false;
        track.blendFrom = null;
        track.lastClip = null;
        track.lastMove = null;
    }

    private static AnimTrack trackOf(Player player) {
        if (TRACKS.size() > 64) {
            TRACKS.clear();
        }
        return TRACKS.computeIfAbsent(player.getId(), id -> new AnimTrack());
    }

    private static void warnRenderOnce(Throwable t) {
        if (!renderWarned) {
            renderWarned = true;
            CheeseRolePack.LOGGER.warn("[RPG7-TaCZ] RPG-7 骨骼渲染异常，已回退静态模型", t);
        }
    }
}
