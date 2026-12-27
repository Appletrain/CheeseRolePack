package com.cheese.rolepack.content.entity;

import io.wifi.starrailexpress.contract.economy.EconomyEvents.LedgerCategory;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.compat.HabiCoreTargetGuardCompat;
import com.cheese.rolepack.content.item.Rpg7AnimPayload;
import com.cheese.rolepack.content.item.Rpg7Item;
import com.cheese.rolepack.content.item.Rpg7ShootPayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import com.cheese.rolepack.init.ModEntities;
import com.cheese.rolepack.init.ModItems;
import com.cheese.rolepack.init.ModSounds;
import io.wifi.starrailexpress.api.PlayerParticipationFilter;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.game.GameUtils;
import io.wifi.starrailexpress.util.WeaponRaycastUtils;
import org.agmas.noellesroles.init.ModEffects;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.List;
import java.util.Optional;

/**
 * RPG-7 火箭弹抛射物（移植自 Ricord / noellesroles）。
 * <ul>
 *   <li>极小碰撞箱（0.1×0.1），从射手眼睛沿红外线精确瞄准方向零散布、零下坠、零阻力严格直线飞行；</li>
 *   <li>自动穿透透明屏障/灯光方块（与红外线瞄准器保持一致），可无阻穿过一格方块空隙；</li>
 *   <li>命中方块或实体后引爆：C4 范围、严格不穿墙（视线被实体方块遮挡即无效），
 *       范围内存活的玩家被击杀；</li>
 *   <li>渲染见 {@code com.cheese.rolepack.client.render.Rpg7RocketRenderer}（复用火箭弹物品模型）。</li>
 * </ul>
 */
public class Rpg7RocketEntity extends AbstractArrow {

    /** 最长飞行时间（tick）：100 tick × 4.0 格/tick = 400 格，防止无重力火箭弹飞向天际永不回收。 */
    private static final int MAX_FLIGHT_TICKS = 100;
    /** 跳过透明屏障/灯光方块的最大次数（与 Rpg7LaserRenderer 保持一致）。 */
    private static final int MAX_BARRIER_SKIPS = 8;
    /** 跳过透明屏障后的前进微移（格），与 WeaponRaycastUtils 一致。 */
    private static final double BARRIER_SKIP_EPSILON = 0.05D;
    /** 实体命中判定包围盒外扩（格）：贴近红外线红点（0.03），避免穿过一格窄缝时误勾旁侧实体。 */
    private static final double ENTITY_HIT_INFLATE = 0.05D;
    /** 渲染可见距离上限（与 ModEntities.RPG7_ROCKET trackRangeBlocks=128 对齐）。 */
    private static final double MAX_RENDER_DIST_SQR = 128.0D * 128.0D;
    /** 尾迹粒子采样间距（格）：4 格/tick 速度下每段约 9 个连续烟火尾迹点。 */
    private static final double TRAIL_STEP_SPACING = 0.45D;
    /** 首帧尾迹跳过前 0.75 格，避免烟雾紧贴射手眼睛。 */
    private static final double FIRST_TICK_TRAIL_SKIP = 0.75D;
    /** 远距强制可见粒子广播范围（格）。 */
    private static final double PARTICLE_BROADCAST_RANGE_SQR = 140.0D * 140.0D;
    /** 预计算三维火球射线方向（零每次爆炸三角函数开销）。 */
    private static final List<Vec3> BLAST_SPHERE_DIRS = Rpg7TrajectoryMath.fibonacciSphereDirections(28);
    private static final List<Vec3> BLAST_SHOCK_DIRS = Rpg7TrajectoryMath.horizontalRingDirections(16);

    public Rpg7RocketEntity(EntityType<? extends AbstractArrow> entityType, Level level) {
        super(entityType, level);
        this.pickup = Pickup.DISALLOWED;
        this.setNoGravity(true);
    }

    public Rpg7RocketEntity(EntityType<? extends AbstractArrow> entityType, LivingEntity owner, Level level) {
        super(entityType, owner, level, ModItems.RPG7_AMMO.getDefaultInstance(), null);
        this.pickup = Pickup.DISALLOWED;
        this.setNoGravity(true);
    }

    @Override
    protected double getDefaultGravity() {
        return Rpg7Item.ROCKET_GRAVITY;
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < MAX_RENDER_DIST_SQR;
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        if (entity == null || !entity.isAlive() || entity.isSpectator() || !entity.isPickable()) {
            return false;
        }
        Entity owner = this.getOwner();
        if (owner != null && (entity == owner || owner.isPassengerOfSameVehicle(entity))) {
            return false;
        }
        return true;
    }

    /** 零散布严格直线发射：起点直接落在红外线射线上，速度矢量无任何随机偏移。 */
    public void launchStraight(Vec3 origin, Vec3 direction, float speed) {
        Vec3 unitDir = direction.normalize();
        Vec3 velocity = unitDir.scale(speed);
        this.setPos(origin.x, origin.y, origin.z);
        this.setDeltaMovement(velocity);
        this.setNoGravity(Rpg7Item.ROCKET_GRAVITY == 0.0D);
        syncRotation(unitDir, true);
    }

    private void syncRotation(Vec3 dir, boolean snapPrev) {
        if (dir.lengthSqr() < 1.0E-10D) {
            return;
        }
        float yaw = (float) (Mth.atan2(dir.x, dir.z) * Mth.RAD_TO_DEG);
        float pitch = (float) (Mth.atan2(dir.y, dir.horizontalDistance()) * Mth.RAD_TO_DEG);
        this.setYRot(yaw);
        this.setXRot(pitch);
        if (snapPrev) {
            this.yRotO = yaw;
            this.xRotO = pitch;
        }
    }

    @Override
    public void tick() {
        this.baseTick();

        if (!this.level().isClientSide && this.tickCount > MAX_FLIGHT_TICKS) {
            this.discard();
            return;
        }

        Vec3 motion = this.getDeltaMovement();
        if (motion.lengthSqr() < 1.0E-10D) {
            if (!this.level().isClientSide) {
                this.discard();
            }
            return;
        }

        // 仅当外部动态把 ROCKET_GRAVITY 改回非 0 时才施加下坠；默认 0 = 严格恒速直线、零空气/水阻力
        double gravity = this.getDefaultGravity();
        if (gravity != 0.0D && !this.isNoGravity()) {
            motion = motion.add(0.0D, -gravity, 0.0D);
            this.setDeltaMovement(motion);
        }

        Vec3 start = this.position();
        Vec3 end = start.add(motion);

        BlockHitResult blockHit = clipBlocksSkippingBarriers(this.level(), start, end, this);
        Vec3 traceEnd = blockHit != null ? blockHit.getLocation() : end;
        EntityHitResult entityHit = findClosestEntityHit(start, traceEnd);

        if (entityHit != null) {
            Vec3 hitPos = entityHit.getLocation();
            if (this.level() instanceof ServerLevel serverLevel) {
                emitTrailSegment(serverLevel, start, hitPos, this.tickCount <= 1);
            }
            this.setPos(hitPos.x, hitPos.y, hitPos.z);
            if (!this.level().isClientSide) {
                this.onHitEntity(entityHit);
            } else {
                this.setDeltaMovement(Vec3.ZERO);
            }
            return;
        }

        if (blockHit != null) {
            Vec3 impactCenter = Rpg7TrajectoryMath.computeBlockImpactCenter(start, blockHit.getLocation());
            if (this.level() instanceof ServerLevel serverLevel) {
                emitTrailSegment(serverLevel, start, impactCenter, this.tickCount <= 1);
            }
            this.setPos(impactCenter.x, impactCenter.y, impactCenter.z);
            if (!this.level().isClientSide) {
                this.onHitBlock(blockHit);
            } else {
                this.setDeltaMovement(Vec3.ZERO);
            }
            return;
        }

        if (this.level() instanceof ServerLevel serverLevel) {
            emitTrailSegment(serverLevel, start, end, this.tickCount <= 1);
        }
        this.setPos(end.x, end.y, end.z);
        syncRotation(motion, false);
    }

    private static BlockHitResult clipBlocksSkippingBarriers(Level level, Vec3 start, Vec3 end, Entity contextEntity) {
        Vec3 segment = end.subtract(start);
        if (segment.lengthSqr() < 1.0E-10D) {
            return null;
        }
        Vec3 dir = segment.normalize();
        Vec3 clipStart = start;
        for (int skip = 0; skip < MAX_BARRIER_SKIPS; skip++) {
            BlockHitResult blockHit = level.clip(new ClipContext(
                    clipStart, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, contextEntity));
            if (blockHit.getType() == HitResult.Type.MISS) {
                return null;
            }
            if (WeaponRaycastUtils.isPassThroughBarrier(level, blockHit.getBlockPos())) {
                clipStart = blockHit.getLocation().add(dir.scale(BARRIER_SKIP_EPSILON));
                if (end.subtract(clipStart).dot(dir) <= 1.0E-4D) {
                    return null;
                }
                continue;
            }
            return blockHit;
        }
        return null;
    }

    private EntityHitResult findClosestEntityHit(Vec3 start, Vec3 end) {
        AABB searchBox = this.getBoundingBox().expandTowards(end.subtract(start)).inflate(0.5D);
        double closestDistSqr = start.distanceToSqr(end);
        Entity closestEntity = null;
        Vec3 closestHitPos = null;

        for (Entity candidate : this.level().getEntities(this, searchBox, this::canHitEntity)) {
            AABB box = candidate.getBoundingBox().inflate(ENTITY_HIT_INFLATE);
            Optional<Vec3> clip = box.clip(start, end);
            if (clip.isPresent()) {
                double d2 = start.distanceToSqr(clip.get());
                if (d2 < closestDistSqr) {
                    closestDistSqr = d2;
                    closestEntity = candidate;
                    closestHitPos = clip.get();
                }
            } else if (box.contains(start)) {
                closestDistSqr = 0.0D;
                closestEntity = candidate;
                closestHitPos = start;
                break;
            }
        }
        return closestEntity != null ? new EntityHitResult(closestEntity, closestHitPos) : null;
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        if (this.level().isClientSide) {
            return;
        }
        explode();
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        if (this.level().isClientSide) {
            return;
        }
        explode();
    }

    @Override
    protected ItemStack getDefaultPickupItem() {
        return ModItems.RPG7_AMMO.getDefaultInstance();
    }

    /** 服务端引爆：C4 范围、严格不穿墙；爆炸粒子与 {@link Rpg7Item#BLAST_RADIUS} 严格同步且受墙体裁剪。 */
    private void explode() {
        ServerLevel level = (ServerLevel) this.level();
        Vec3 center = this.position();
        double radius = Rpg7Item.BLAST_RADIUS;

        level.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE,
                SoundSource.BLOCKS, 5.0f, 0.92f);
        emitSyncedBlastParticles(level, center, radius);
        Player attacker = this.getOwner() instanceof Player p ? p : null;
        // 本次爆炸的赏金封顶基准：整次爆炸**只取一次**，炸死多人合计也不超过 MAX_MONEY_PER_KILL
        int balanceBefore = balanceOf(attacker);

        for (ServerPlayer victim : level.players()) {
            if (!victim.isAlive() || victim.isSpectator() || victim.isCreative()) {
                continue;
            }
            if (PlayerParticipationFilter.isExcluded(victim)
                    || HabiCoreTargetGuardCompat.isTargetBlocked(attacker, victim)) {
                continue;
            }
            if (victim.distanceToSqr(center) > radius * radius) {
                continue;
            }
            if (!hasClearLineOfSight(level, center, victim)) {
                continue;
            }
            // ———— 赏金封顶 350（对齐 RKD 对 SRE 的补丁，但不需要修改 SRE 本体）————
            // SRE 在 GameUtils.killPlayer 内部对「可使用杀手特性」的 killer 同步调用
            // SREPlayerShopComponent#addToBalance(gift)，gift = 事件加成 + 每杀赏金。
            // RKD 是在 SRE 源码里把 gift 夹到 350；附加模组改不了 SRE，
            // 于是改为「击杀前后对余额做差，超出部分回退」，玩家最终到手的金额与封顶结果一致。
            GameUtils.killPlayer(victim, true, attacker, CheeseRolePack.id("rpg_explosion"));
        }
        // 整次爆炸在这里统一结算封顶（而不是每名受害者各封顶一次）
        capExplosionReward(attacker, balanceBefore);
        this.discard();
    }

    /** 读杀手当前余额；任何异常/拿不到都返回 -1，表示「不参与封顶」。 */
    private static int balanceOf(Player player) {
        if (player == null) {
            return -1;
        }
        try {
            return io.wifi.starrailexpress.cca.SREPlayerShopComponent.KEY.get(player).balance;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** 若「这一次爆炸」让杀手总收入超过 Rpg7Item.MAX_MONEY_PER_KILL，则把超出部分一次性回退。 */
    private static void capExplosionReward(Player killer, int balanceBefore) {
        if (killer == null || balanceBefore < 0) {
            return;
        }
        try {
            io.wifi.starrailexpress.cca.SREPlayerShopComponent shop =
                    io.wifi.starrailexpress.cca.SREPlayerShopComponent.KEY.get(killer);
            int gained = shop.balance - balanceBefore;
            if (gained > Rpg7Item.MAX_MONEY_PER_KILL) {
                shop.replaceBalance(balanceBefore + Rpg7Item.MAX_MONEY_PER_KILL, LedgerCategory.MODIFIER_EFFECT);
                CheeseRolePack.LOGGER.info("[RPGReward] {} 本次火箭弹爆炸共获得 {}，超过单次上限 {}，已封顶",
                        killer.getName().getString(), gained, Rpg7Item.MAX_MONEY_PER_KILL);
            }
        } catch (Throwable ignored) {
            // 拿不到商店组件时静默跳过，绝不影响爆炸本身
        }
    }
    /** 从爆炸中心到目标（眼睛或身体中心）做射线检测，任一畅通即视为可命中（不穿墙）。 */
    private static boolean hasClearLineOfSight(ServerLevel level, Vec3 from, ServerPlayer victim) {
        Vec3 eye = victim.getEyePosition();
        Vec3 body = victim.position().add(0.0, victim.getBbHeight() * 0.5, 0.0);
        return clearLine(level, from, eye) || clearLine(level, from, body);
    }

    private static boolean clearLine(ServerLevel level, Vec3 from, Vec3 to) {
        BlockHitResult hit = level.clip(new ClipContext(from, to,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS;
    }

    /** 沿火箭弹每帧直线飞行段生成连续浓烟 + 喷射尾焰轨迹（远距强制可见，近距单帧命中也保留完整弹道）。 */
    private static void emitTrailSegment(ServerLevel level, Vec3 start, Vec3 end, boolean isFirstTick) {
        List<Vec3> points = Rpg7TrajectoryMath.sampleTrailPoints(
                start, end, TRAIL_STEP_SPACING, isFirstTick ? FIRST_TICK_TRAIL_SKIP : 0.0D);
        for (int i = 0; i < points.size(); i++) {
            Vec3 p = points.get(i);
            sendParticlesForced(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, p.x, p.y, p.z, 1, 0.025, 0.025, 0.025, 0.008);
            sendParticlesForced(level, ParticleTypes.FLAME, p.x, p.y, p.z, 1, 0.015, 0.015, 0.015, 0.012);
            if ((i & 1) == 0) {
                sendParticlesForced(level, ParticleTypes.SMALL_FLAME, p.x, p.y, p.z, 1, 0.03, 0.03, 0.03, 0.018);
                sendParticlesForced(level, ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0.04, 0.04, 0.04, 0.015);
            }
        }
    }

    /**
     * 与 {@link Rpg7Item#BLAST_RADIUS} 严格同步的写实分层爆炸特效（无人工红圈，全受实心墙体裁剪）：
     * <ol>
     *   <li>爆心闪爆：{@code FLASH} + 多点 {@code EXPLOSION_EMITTER} + 核心烈焰、熔融弹片火花与浓烟；</li>
     *   <li>三维火球（28 向球面射线，受实心墙体裁剪）：爆炸团、烈焰与升腾蘑菇烟柱填充实际杀伤空间；</li>
     *   <li>贴地气浪烟尘（16 向扩散到 {@code radius} 内，带自然抖动，无生硬圆环）。</li>
     * </ol>
     */
    private static void emitSyncedBlastParticles(ServerLevel level, Vec3 center, double radius) {
        double safeRadius = Math.max(1.0D, radius);

        // 1. 爆心瞬闪与主爆炸云团
        sendParticlesForced(level, ParticleTypes.FLASH, center.x, center.y, center.z, 1, 0, 0, 0, 0);
        sendParticlesForced(level, ParticleTypes.EXPLOSION_EMITTER, center.x, center.y, center.z, 1, 0, 0, 0, 0);
        double coreSpread = Math.max(0.45D, safeRadius * 0.18D);
        sendParticlesForced(level, ParticleTypes.FLAME, center.x, center.y, center.z, 40, coreSpread, coreSpread, coreSpread, 0.16);
        sendParticlesForced(level, ParticleTypes.LAVA, center.x, center.y, center.z, 28, coreSpread * 0.85, coreSpread * 0.85, coreSpread * 0.85, 0.22);
        sendParticlesForced(level, ParticleTypes.LARGE_SMOKE, center.x, center.y, center.z, 28, coreSpread, coreSpread, coreSpread, 0.09);

        // 随爆炸半径缩放的次级爆心（4 水平方向 + 上方）
        double subBlastDist = safeRadius * 0.34D;
        Vec3[] subDirs = {
                new Vec3(1, 0.15, 0).normalize(),
                new Vec3(-1, 0.15, 0).normalize(),
                new Vec3(0, 0.15, 1).normalize(),
                new Vec3(0, 0.15, -1).normalize(),
                new Vec3(0, 1, 0)
        };
        for (Vec3 dir : subDirs) {
            Vec3 p = clipBlastRay(level, center, dir, subBlastDist);
            sendParticlesForced(level, ParticleTypes.EXPLOSION_EMITTER, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        }

        // 2. 写实三维火球、破片火花与升腾浓烟（严格按 BLAST_RADIUS 与墙体裁剪）
        for (int i = 0; i < BLAST_SPHERE_DIRS.size(); i++) {
            Vec3 dir = BLAST_SPHERE_DIRS.get(i);
            double reachRatio = 0.72D + 0.24D * ((i * 7) % 5) / 4.0D;
            Vec3 outer = clipBlastRay(level, center, dir, safeRadius * reachRatio);
            Vec3 mid = center.lerp(outer, 0.55D);
            if ((i & 1) == 0) {
                sendParticlesForced(level, ParticleTypes.EXPLOSION, mid.x, mid.y, mid.z, 1, 0.22, 0.22, 0.22, 0.02);
            }
            sendParticlesForced(level, ParticleTypes.FLAME, mid.x, mid.y, mid.z, 2, 0.25, 0.25, 0.25, 0.10);
            if (dir.y > 0.15D) {
                sendParticlesForced(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, outer.x, outer.y, outer.z, 1, 0.25, 0.25, 0.25, 0.05);
            } else {
                sendParticlesForced(level, ParticleTypes.LARGE_SMOKE, outer.x, outer.y, outer.z, 1, 0.28, 0.22, 0.28, 0.06);
            }
            if ((i % 3) == 0) {
                sendParticlesForced(level, ParticleTypes.LAVA, mid.x, mid.y, mid.z, 1, 0.18, 0.18, 0.18, 0.16);
            }
        }

        // 3. 自然扩散的冲击气浪尘雾（无生硬彩色圆环，仅以稀薄烟尘与火星表现真实冲击范围）
        for (int i = 0; i < BLAST_SHOCK_DIRS.size(); i++) {
            Vec3 dir = BLAST_SHOCK_DIRS.get(i);
            double frac = 0.78D + 0.22D * ((i * 3) % 4) / 3.0D;
            Vec3 edge = clipBlastRay(level, center, dir, safeRadius * frac);
            sendParticlesForced(level, ParticleTypes.SMOKE, edge.x, edge.y + 0.15D, edge.z, 2, 0.30, 0.18, 0.30, 0.05);
            if ((i & 1) == 0) {
                sendParticlesForced(level, ParticleTypes.EXPLOSION, edge.x, edge.y + 0.20D, edge.z, 1, 0.25, 0.20, 0.25, 0.01);
            } else {
                sendParticlesForced(level, ParticleTypes.SMALL_FLAME, edge.x, edge.y + 0.12D, edge.z, 2, 0.25, 0.15, 0.25, 0.07);
            }
        }
    }

    /** 沿爆炸方向投射指定距离，遇到实心方块则停在墙面前 0.12 格，使爆炸特效与不穿墙杀伤范围一致。 */
    private static Vec3 clipBlastRay(ServerLevel level, Vec3 center, Vec3 unitDir, double distance) {
        Vec3 target = center.add(unitDir.scale(distance));
        BlockHitResult hit = level.clip(new ClipContext(
                center, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.MISS) {
            return target;
        }
        Vec3 hitLoc = hit.getLocation();
        double hitDist = hitLoc.distanceTo(center);
        double clamped = Math.max(0.0D, hitDist - 0.12D);
        return center.add(unitDir.scale(clamped));
    }

    private static void sendParticlesForced(ServerLevel level, ParticleOptions particle,
            double x, double y, double z, int count, double dx, double dy, double dz, double speed) {
        for (ServerPlayer viewer : level.players()) {
            if (viewer.distanceToSqr(x, y, z) <= PARTICLE_BROADCAST_RANGE_SQR) {
                level.sendParticles(viewer, particle, true, x, y, z, count, dx, dy, dz, speed);
            }
        }
    }

    // === 服务端射击 / 装填入口（由 Rpg7ShootPayload 调用） ===

    public static void handleAction(ServerPlayer player, Rpg7ShootPayload.Action action) {
        handleAction(player, new Rpg7ShootPayload(action));
    }

    public static void handleAction(ServerPlayer player, Rpg7ShootPayload payload) {
        if (player == null || payload == null || !player.isAlive() || player.isSpectator()
                || PlayerParticipationFilter.isExcluded(player)
                || player.hasEffect(ModEffects.USED_BANED)) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!stack.is(ModItems.RPG7)) {
            return;
        }
        // 安全时间：服务端权威拦截（开火与装填都禁用），静默返回
        if (Rpg7Item.isInSafeTime(player)) {
            return;
        }
        switch (payload.action()) {
            case SHOOT -> handleShoot(player, stack, payload);
            case RELOAD -> handleReload(player, stack);
        }
    }

    private static void handleShoot(ServerPlayer player, ItemStack stack, Rpg7ShootPayload payload) {
        if (player.getCooldowns().isOnCooldown(stack.getItem())) {
            return;
        }
        if (Rpg7Item.getAmmoCount(stack) <= 0) {
            return;
        }
        SREGameWorldComponent gameComponent = SREGameWorldComponent.KEY.get(player.level());
        if (gameComponent != null) {
            SRERole role = gameComponent.getRole(player);
            if (role != null && !role.onUseGun(player)) {
                return;
            }
        }

        if (!player.isCreative()) {
            Rpg7Item.setAmmoCount(stack, Rpg7Item.getAmmoCount(stack) - 1);
        }
        // 炮管射击冷却（默认 0，无额外射击间隔冷却；仅在外部动态设为正值时生效）
        int shootCooldown = Rpg7Item.cooldownTicksFor(player);
        if (shootCooldown > 0) {
            player.getCooldowns().addCooldown(stack.getItem(), shootCooldown);
        }

        ServerLevel level = player.serverLevel();
        Vec3 aimDir = Rpg7TrajectoryMath.resolveAimDirection(
                player.getYRot(), player.getXRot(),
                payload.hasAim(), payload.aimYaw(), payload.aimPitch());
        Vec3 eye = player.getEyePosition();

        Rpg7RocketEntity rocket = new Rpg7RocketEntity(ModEntities.RPG7_ROCKET, player, level);
        rocket.launchStraight(eye, aimDir, Rpg7Item.ROCKET_SPEED);
        level.addFreshEntity(rocket);

        // 狙击枪式的全场音效：可听半径已在 ModSounds 里固定为 512 格，采用 TaCZ 原版 RPG-7 开火音效（原速音调 1.0F）。
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                ModSounds.RPG7_SHOOT, SoundSource.PLAYERS, 4.0F, 1.0F);
        broadcastAnim(level, player, Rpg7AnimPayload.Kind.SHOOT);
    }

    private static void handleReload(ServerPlayer player, ItemStack stack) {
        if (player.getCooldowns().isOnCooldown(stack.getItem())) {
            return;
        }
        if (Rpg7Item.getAmmoCount(stack) >= Rpg7Item.MAX_AMMO) {
            return;
        }

        boolean hasAmmo = false;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack inv = player.getInventory().getItem(i);
            if (inv.is(ModItems.RPG7_AMMO)) {
                if (!player.isCreative()) {
                    inv.shrink(1);
                }
                hasAmmo = true;
                break;
            }
        }
        if (!hasAmmo) {
            return;
        }

        Rpg7Item.setAmmoCount(stack, 1);
        // 换弹后进入换弹冷却（5 秒）。以前这里不加冷却，只有客户端那份 1 秒的冷却，
        // 于是服务端可以被连续触发换弹 —— 两端都按 RELOAD_TICKS 对齐。
        player.getCooldowns().addCooldown(stack.getItem(), Rpg7Item.RELOAD_TICKS);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                ModSounds.RPG7_RELOAD, SoundSource.PLAYERS, 0.85f, 1.0f);
        broadcastAnim(player.serverLevel(), player, Rpg7AnimPayload.Kind.RELOAD);
    }

    private static void broadcastAnim(ServerLevel level, ServerPlayer actor, Rpg7AnimPayload.Kind kind) {
        Rpg7AnimPayload payload = new Rpg7AnimPayload(actor.getId(), kind);
        for (ServerPlayer viewer : level.players()) {
            if (viewer.distanceToSqr(actor) <= MAX_RENDER_DIST_SQR) {
                ServerPlayNetworking.send(viewer, payload);
            }
        }
    }
}
