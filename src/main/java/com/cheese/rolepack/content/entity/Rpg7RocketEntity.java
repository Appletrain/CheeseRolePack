package com.cheese.rolepack.content.entity;

import io.wifi.starrailexpress.contract.economy.EconomyEvents.LedgerCategory;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.compat.HabiCoreTargetGuardCompat;
import com.cheese.rolepack.content.item.Rpg7Item;
import com.cheese.rolepack.content.item.Rpg7ShootPayload;
import com.cheese.rolepack.init.ModEntities;
import com.cheese.rolepack.init.ModItems;
import com.cheese.rolepack.init.ModSounds;
import io.wifi.starrailexpress.api.PlayerParticipationFilter;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.game.GameUtils;
import org.agmas.noellesroles.init.ModEffects;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * RPG-7 火箭弹抛射物（移植自 Ricord / noellesroles）。
 * <ul>
 *   <li>以接近弩箭的速度直线飞行，带重力下坠与烟雾/火焰拖尾粒子；</li>
 *   <li>命中方块或实体后引爆：C4 范围、严格不穿墙（视线被实体方块遮挡即无效），
 *       范围内存活的玩家被击杀；</li>
 *   <li>渲染见 {@code com.cheese.rolepack.client.render.Rpg7RocketRenderer}（复用火箭弹物品模型）。</li>
 * </ul>
 */
public class Rpg7RocketEntity extends AbstractArrow {

    public Rpg7RocketEntity(EntityType<? extends AbstractArrow> entityType, Level level) {
        super(entityType, level);
        this.pickup = Pickup.DISALLOWED;
    }

    public Rpg7RocketEntity(EntityType<? extends AbstractArrow> entityType, LivingEntity owner, Level level) {
        super(entityType, owner, level, ModItems.RPG7_AMMO.getDefaultInstance(), null);
        this.pickup = Pickup.DISALLOWED;
    }

    @Override
    protected double getDefaultGravity() {
        return Rpg7Item.ROCKET_GRAVITY;
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide && !this.inGround) {
            // 火箭弹路径拖尾粒子
            this.level().addParticle(ParticleTypes.SMOKE, this.getX(), this.getY(), this.getZ(), 0, 0, 0);
            this.level().addParticle(ParticleTypes.FLAME, this.getX(), this.getY(), this.getZ(), 0, 0, 0);
        }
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

    /** 服务端引爆：C4 范围、严格不穿墙。 */
    private void explode() {
        ServerLevel level = (ServerLevel) this.level();
        Vec3 center = this.position();

        level.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE,
                SoundSource.BLOCKS, 5.0f, 1.0f);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.x, center.y, center.z, 2, 0, 0, 0, 0.2);
        level.sendParticles(ParticleTypes.FLAME, center.x, center.y, center.z, 60, 0.4, 0.4, 0.4, 0.1);
        level.sendParticles(ParticleTypes.SMOKE, center.x, center.y, center.z, 40, 0.4, 0.4, 0.4, 0.05);

        double radius = Rpg7Item.BLAST_RADIUS;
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

    // === 服务端射击 / 装填入口（由 Rpg7ShootPayload 调用） ===

    public static void handleAction(ServerPlayer player, Rpg7ShootPayload.Action action) {
        if (player == null || !player.isAlive() || player.isSpectator()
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
        switch (action) {
            case SHOOT -> handleShoot(player, stack);
            case RELOAD -> handleReload(player, stack);
        }
    }

    private static void handleShoot(ServerPlayer player, ItemStack stack) {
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
        // 炮管冷却：冒险模式 30 秒，其余用默认值
        player.getCooldowns().addCooldown(stack.getItem(), Rpg7Item.cooldownTicksFor(player));

        ServerLevel level = player.serverLevel();
        Vec3 look = player.getLookAngle();
        Vec3 eye = player.getEyePosition();

        Rpg7RocketEntity rocket = new Rpg7RocketEntity(ModEntities.RPG7_ROCKET, player, level);
        rocket.setPos(eye.x + look.x * 0.5, eye.y + look.y * 0.5 - 0.1, eye.z + look.z * 0.5);
        rocket.shoot(look.x, look.y, look.z, Rpg7Item.ROCKET_SPEED, 0);
        level.addFreshEntity(rocket);

        // 狙击枪式的全场音效：可听半径已在 ModSounds 里固定为 512 格，
        // 这里再把音量拉高（4.0 = 远距离也够响），音调略降一点更像「大枪」。
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
                ModSounds.RPG7_SHOOT, SoundSource.PLAYERS, 4.0F, 0.9F);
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
                SoundEvents.ARMOR_EQUIP_IRON, SoundSource.PLAYERS, 0.6f, 1f);
    }
}
