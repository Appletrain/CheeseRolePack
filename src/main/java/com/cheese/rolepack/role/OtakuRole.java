package com.cheese.rolepack.role;

import com.cheese.rolepack.CheeseRolePack;
import com.cheese.rolepack.compat.CowboyGigantismCompat;
import com.cheese.rolepack.compat.HabiCoreTargetGuardCompat;
import com.cheese.rolepack.init.ModItems;
import io.wifi.starrailexpress.api.PlayerParticipationFilter;
import io.wifi.starrailexpress.api.SRERole;
import io.wifi.starrailexpress.cca.SREPlayerTaskComponent;
import io.wifi.starrailexpress.cca.SREGameWorldComponent;
import io.wifi.starrailexpress.api.NormalRole;
import io.wifi.starrailexpress.util.ShopEntry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 「肥宅」职业。
 *
 * <p><b>平民阵营</b>（{@code isInnocent = true}、{@code canUseKiller = false}），真心情，能看时间。</p>
 *
 * <p><b>核心机制</b></p>
 * <ul>
 *   <li><b>永久缓慢 I</b>：从成为肥宅起一直挂着缓慢 I，完成
 *       {@value #EXERCISE_TO_CLEAR_SLOW} 次<b>锻炼任务</b>后解除；</li>
 *   <li><b>吃喝次数</b>：累计完成 {@value #SKILL_UNLOCK_EAT_DRINK} 次吃喝任务解锁技能「肉蛋葱鸡」；</li>
 *   <li><b>技能：肉蛋葱鸡</b>：人蜷成球在地上滚 {@value #ROLL_DURATION_SECONDS} 秒，
 *       有惯性（冰面手感）、撞墙反弹、撞人小力弹开，期间不能使用物品、可以被杀死；
 *       结束后进入 {@value #ROLL_COOLDOWN_SECONDS} 秒冷却。</li>
 * </ul>
 *
 * <p><b>任务概率</b>：由 {@link OtakuTaskWeightMixin} 在 {@code generateRandomTask} 里按角色加权 ——
 * 吃喝权重高、锻炼权重低。</p>
 */
public class OtakuRole extends NormalRole {

    /** 职业 id：{@code cheeserolepack:otaku}。 */
    public static final ResourceLocation ID = CheeseRolePack.id("otaku");

    /** 暖色调（肥宅的橘黄色，RGB 214, 158, 46）。 */
    private static final int COLOR = 0xFFD69E2E;

    /** 商店里每种食物/饮料的价格。 */
    public static final int FOOD_PRICE = 50;

    /** 炸鸡单独定价：150 金（效果最强，所以最贵）。 */
    public static final int FRIED_CHICKEN_PRICE = 150;

    /** 解锁技能所需的吃喝任务次数。 */
    public static final int SKILL_UNLOCK_EAT_DRINK = 3;

    /** 解除缓慢所需的锻炼任务次数。 */
    public static final int EXERCISE_TO_CLEAR_SLOW = 2;

    /** 滚动持续 tick（20 秒）。 */
    public static final int ROLL_DURATION_TICKS = 10 * 20;

    /** 滚动持续秒数（仅用于文案）。 */
    public static final int ROLL_DURATION_SECONDS = 10;

    /** 技能冷却 tick（60 秒）。 */
    public static final int ROLL_COOLDOWN_TICKS = 120 * 20;

    /** 冷却秒数（仅用于文案）。 */
    public static final int ROLL_COOLDOWN_SECONDS = 120;

    /** 滚动最高速度 */
    public static final double MAX_ROLL_SPEED = 0.45D;

    /** 每 tick 沿视线方向的加速度。 */
    private static final double ROLL_ACCEL = 0.045D;

    /** 每 tick 速度衰减（冰面手感，越小越滑）。 */
    private static final double ROLL_FRICTION = 0.992D;

    /** 撞墙后的反弹系数。 */
    private static final double ROLL_BOUNCE = 1.50D;

    /** 撞到玩家时的推力。 */
    /** 撞人所需的最低水平速度，低于它完全不会撞飞人。 */
    private static final double ROLL_HIT_MIN_SPEED = 0.08D;

    /** 撞人的水平推力区间：速度低时接近 MIN，接近最高速时到 MAX。 */
    private static final double ROLL_PUSH_MIN = 0.28D;
    private static final double ROLL_PUSH_MAX = 1.35D;

    /** 撞人判定半径（格）。 */
    private static final double ROLL_HIT_RANGE = 1.7D;

    /** 只有与滚动方向的夹角余弦 >= 该值才算正面被撞（0.35 约等于 70 度）。 */
    private static final double ROLL_HIT_FRONT_DOT = 0.35D;

    /** 落地弹跳：竖直方向能量保留比例（越小弹得越低）。 */
    private static final double ROLL_VERTICAL_RESTITUTION = 0.65D;

    /** 每次弹跳后下一次允许的最大起跳速度按此比例衰减（保证不会越弹越高）。 */
    private static final double ROLL_BOUNCE_DECAY = 0.85D;

    /** 触发弹跳所需的最小下落速度。 */
    private static final double ROLL_BOUNCE_MIN_FALL = 0.30D;

    private static final double ROLL_PUSH = 1.50D;

    private static OtakuRole instance = null;

    private OtakuRole() {
        super(ID, COLOR, true, false, SRERole.MoodType.REAL,
                io.wifi.starrailexpress.contract.match.RoundTime.ticks(0, 10),
                false);   // canSeeTime = false：肥宅看不见局内时间
    }

    /** 构造角色实例，提交注册后再绑定技能。 */
    public static SRERole create() {
        instance = new OtakuRole();
        SRERole registered = instance.setRoleData(OtakuRoleData::new)
                .setDefaultMax(2)
                .setDefaultEnableNeededPlayerCount(2)
                .setDefaultEnableChance(10000);
        registered.setCanSeeCoin(true);
        registered.setCanSeeTime(false);
        registered.setCanUseInstinctAndNightVision(false);
        return registered;
    }

    public static void register() {
        OtakuSkillServer.register();
        CheeseRolePack.LOGGER.info("已注册肥宅（{}），商店 = 6 种食物（普通 {} 金 / 炸鸡 {} 金），技能 = 肉蛋葱鸡",
                ID, FOOD_PRICE, FRIED_CHICKEN_PRICE);
    }

    /** 已注册的职业实例（未注册时为 {@code null}）。 */
    public static SRERole role() {
        return instance;
    }

    /** 初始物品：<b>没有</b>（吃喝全靠自己花钱在商店买）。 */
    @Override
    public List<ItemStack> getDefaultItems() {
        return List.of();
    }

    /** 商店：六种食物各 {@value #FOOD_PRICE} 金。 */
    @Override
    public List<ShopEntry> getShopEntries() {
        List<ShopEntry> entries = new ArrayList<>();
        entries.add(new ShopEntry(ModItems.COLA.getDefaultInstance(), FOOD_PRICE, ShopEntry.Type.TOOL));
        entries.add(new ShopEntry(ModItems.SPRITE.getDefaultInstance(), FOOD_PRICE, ShopEntry.Type.TOOL));
        entries.add(new ShopEntry(ModItems.FANTA.getDefaultInstance(), FOOD_PRICE, ShopEntry.Type.TOOL));
        entries.add(new ShopEntry(ModItems.FRIED_CHICKEN.getDefaultInstance(), FRIED_CHICKEN_PRICE, ShopEntry.Type.TOOL));
        entries.add(new ShopEntry(ModItems.BURGER.getDefaultInstance(), FOOD_PRICE, ShopEntry.Type.TOOL));
        entries.add(new ShopEntry(ModItems.FRIES.getDefaultInstance(), FOOD_PRICE, ShopEntry.Type.TOOL));
        return entries;
    }

    // ======================= 服务端每 tick 逻辑 =======================

    /** 玩家此刻是不是「肥宅」。 */
    public static boolean isOtaku(Player player) {
        if (!(player.level() instanceof ServerLevel level)) {
            return false;
        }
        try {
            SREGameWorldComponent game = SREGameWorldComponent.KEY.get(level);
            if (game == null) {
                return false;
            }
            var role = game.getRole(player);
            return role != null && ID.equals(role.identifier());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 取职业数据（没有就返回 null）。 */
    public static OtakuRoleData dataOf(Player player) {
        try {
            OtakuRoleData data = io.wifi.starrailexpress.api.data.RoleData.getNullable(OtakuRoleData.class, player);
            return data;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * SRE 的<b>任务完成回调</b>（{@code RoleMethodDispatcher.callOnFinishQuest} 会调用职业的这个方法）。
     *
     * <p>这是统计「锻炼任务」的正确入口 —— 之前我用每 tick 轮询
     * {@code SREPlayerTaskComponent.tasks.get(EXERCISE).isFulfilled()}，
     * 但 SRE 在完成<b>同一个 tick 内就把任务从表里删掉了</b>，轮询永远看不到"已完成"，
     * 所以锻炼次数一直是 0、HUD 不动。</p>
     *
     * <p>{@code quest} 是任务名（{@code ExerciseTask#getName()} 返回 {@code "exercise"}）。</p>
     */
    @Override
    public void onFinishQuest(Player player, String quest) {
        super.onFinishQuest(player, quest);   // 保留默认的任务奖励
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        OtakuRoleData data = dataOf(player);
        if (data == null) {
            return;
        }

        if ("exercise".equalsIgnoreCase(quest)) {
            data.addExercise();   // 内部会 sync()，HUD 立刻更新
            CheeseRolePack.LOGGER.info("[肥宅] 锻炼任务 {}/{}（{}）",
                    data.getExerciseDone(), EXERCISE_TO_CLEAR_SLOW, serverPlayer.getName().getString());
            return;
        }

        // 吃喝【任务】完成才计数（EatTask / DrinkTask 的 getName 分别是 "eat" / "drink"）
        // —— 单纯吃一口/喝一口不算，必须完成任务
        if ("eat".equalsIgnoreCase(quest) || "drink".equalsIgnoreCase(quest)) {
            data.addEatDrink();
            CheeseRolePack.LOGGER.info("[肥宅] 吃喝任务 {}/{}（{}，{}）",
                    data.getEatDrinkCount(), SKILL_UNLOCK_EAT_DRINK,
                    quest, serverPlayer.getName().getString());
        }

    }

        /**
     * 玩家吃/喝了本模组的食物或饮料时调用（由 {@code ShopFoodItem} / {@code DrinkItem} 触发）。
     *
     * <p><b>不再用于技能解锁计数</b>：技能解锁条件已改为"完成 {@value #SKILL_UNLOCK_EAT_DRINK} 次
     * 吃喝<b>任务</b>"，由 {@link #onFinishQuest} 统计（SRE 会移除已完成任务，
     * 轮询会漏计，但任务完成回调是可靠的）。</p>
     *
     * <p>这里仅保留一个调试日志点，方便排查"吃了但没算任务"的问题。</p>
     */
public static void onConsumed(Player player) {
        // 【注意】技能解锁改成"完成吃喝任务"后，这里不再计数。
        // 保留为"吃到/喝到本模组食物"的调试日志点。
        if (player instanceof ServerPlayer serverPlayer && isOtaku(player)) {
            OtakuRoleData data = dataOf(player);
            CheeseRolePack.LOGGER.debug("[肥宅] 食用商店食物（{}），任务进度 {}/{}",
                    serverPlayer.getName().getString(),
                    data == null ? 0 : data.getEatDrinkCount(),
                    SKILL_UNLOCK_EAT_DRINK);
        }

    }



    // ======================= 技能：肉蛋葱鸡 =======================

    /** 是否可以立刻发动技能。 */
    public static boolean canStartRoll(ServerPlayer player, OtakuRoleData data) {
        return data != null
                && data.getEatDrinkCount() >= SKILL_UNLOCK_EAT_DRINK
                && !data.isRolling()
                && data.getRollCooldown() <= 0;
    }

    /** 开始滚动。 */
    public static void startRoll(ServerPlayer player, OtakuRoleData data) {
        // 起手不给任何初速度：完全由玩家自己的移动输入决定往哪滚、滚多快
        data.setRollVelocity(0.0D, 0.0D);
        data.setRollTicks(ROLL_DURATION_TICKS);
        // 冷却在【滚动结束】那一刻才开始计时（见 endRoll），滚动期间冷却为 0
        data.setRollCooldown(0);
        // 记录当前体力：滚动全程不消耗体力（每 tick 恢复到这个值）
        float staminaNow = readStamina(player);
        data.setRollStamina(staminaNow);
        data.sync();   // 让客户端也知道这个目标值，用于本地回填体力条
        // 蜷成一团：用游泳姿势表现"卷起来"
        player.setPose(Pose.SWIMMING);
        // 技能期间所有物品进入原版冷却（无法使用）
        lockInventoryItems(player, data);
        // 广播"开始翻滚"给同维度所有玩家 —— 别人也能看到动画
        // 重置 Y 轴弹跳状态：首次不设上限，之后每次只会更低
        data.setRollLastVy(player.getDeltaMovement().y);
        data.setRollBounceCap(Double.MAX_VALUE);
        com.cheese.rolepack.content.item.RollAnimPayload.broadcast(player, true);
    }

    /** 单个肥宅玩家的每 tick 处理（由 {@link OtakuSkillServer} 调用）。 */
    static void tickPlayer(ServerPlayer player, OtakuRoleData data) {
        // 任务计数由 onFinishQuest 回调完成（轮询会在 SRE 删除任务的瞬间漏计）

        // 0) 巨化修饰符：每 20 tick 检查一次（自带 isModifier 判断，缺了就补上）
        //    这样即使开局被 SRE 的"清空修饰符"冲掉，也会自动恢复。
        //   - 还没绑上时：每 tick 尝试（通常第一 tick 就成功）
        //   - 已经绑上时：每 100 tick（5 秒）复查一次，防止被 SRE 清空修饰符时丢失
        //   - 只有"真正重新加上"才会打 INFO，平时完全静默
        if (!data.isGiantRemoved()
                && (!data.isGiantBound() || player.tickCount % 100 == 0)) {
            if (tryBindGiantModifier(player)) {
                data.setGiantBound(true);
            }
        }
        if (data.isGiantBound() && !data.isGiantRemoved()
                && data.getExerciseDone() >= EXERCISE_TO_CLEAR_SLOW) {
            removeGiantModifier(player);
            data.setGiantRemoved(true);
            data.sync();
        }

        // 1) 缓慢：没解除就保持缓慢 I；锻炼次数够了就解除
        if (!data.isSlowCleared()) {
            if (data.getExerciseDone() >= EXERCISE_TO_CLEAR_SLOW) {
                data.setSlowCleared(true);
                player.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
                data.sync();
            } else if (!player.hasEffect(MobEffects.MOVEMENT_SLOWDOWN)
                    || player.getEffect(MobEffects.MOVEMENT_SLOWDOWN).getDuration() < 40) {
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 200, 0,
                        false, false, true));
            }
        }

        // 2) 冷却（每 20 tick 同步一次，让 HUD 的秒数能走）
        data.tickCooldown();
        if (player.tickCount % 20 == 0) {
            data.sync();
        }

        // 3) 滚动中
        if (data.isRolling()) {
            tickRoll(player, data);
        }
    }

    /** 滚动中的每 tick 物理。 */
    private static void tickRoll(ServerPlayer player, OtakuRoleData data) {
        int left = data.getRollTicks() - 1;
        data.setRollTicks(left);
        if (left <= 0) {
            endRoll(player, data);
            return;
        }

        double vx = data.getRollVelX();
        double vz = data.getRollVelZ();

        // ===== 撞墙反弹：反弹强度按「当前速度」决定 =====
        // 撞击越快 → 还原系数越高（0.55 ~ 1.0）、反弹后不受转向加速影响的时间越长，
        // 于是「速度越快弹得越远」。
        if (player.horizontalCollision) {
            double inSpeed = Math.sqrt(vx * vx + vz * vz);
            double ratio = MAX_ROLL_SPEED <= 0.0D ? 0.0D
                    : Math.min(1.0D, inSpeed / MAX_ROLL_SPEED);
            double restitution = 0.55D + 0.45D * ratio;   // 慢撞 0.55，满速 1.0
            vx = -vx * restitution;
            vz = -vz * restitution;
            data.setBounceGrace((int) Math.round(4.0D + 8.0D * ratio));
        }

        // 摩擦（冰面手感）
        vx *= ROLL_FRICTION;
        vz *= ROLL_FRICTION;

        // 转向加速：只跟随【玩家自己的移动输入】（WASD）。
        // 输入优先用客户端每 tick 上报的 OtakuMovePayload（可靠），
        // 拿不到时退回服务端的 zza/xxa（只在按键变化时才更新，可能为 0）。
        data.tickRollInputAge();
        if (data.getBounceGrace() <= 0) {
            float forward = data.getRollInputForward();
            float strafe = data.getRollInputStrafe();
            if (Math.abs(forward) < 0.01F && Math.abs(strafe) < 0.01F) {
                // 兜底：服务端视角的输入
                forward = player.zza;
                strafe = player.xxa;
            }
            if (Math.abs(forward) > 0.01F || Math.abs(strafe) > 0.01F) {
                // 越接近最高速，加速度越小（平滑逼近上限，而不是瞬间顶满）
                double curSpeed = Math.sqrt(vx * vx + vz * vz);
                double accelScale = Math.max(0.0D, 1.0D - curSpeed / MAX_ROLL_SPEED);
                if (accelScale > 0.0D) {
                    Vec3 dir = inputDirection(player, forward, strafe, ROLL_ACCEL * accelScale);
                    vx += dir.x;
                    vz += dir.z;
                }
            }
        } else {
            data.tickBounceGrace();
        }

        // 限速
        double speed = Math.sqrt(vx * vx + vz * vz);
        if (speed > MAX_ROLL_SPEED) {
            double k = MAX_ROLL_SPEED / speed;
            vx *= k;
            vz *= k;
        }
        data.setRollVelocity(vx, vz);

        // 施加到玩家（保留竖直速度，让重力/落地照常）
        player.setDeltaMovement(vx, player.getDeltaMovement().y, vz);
        player.hurtMarked = true;

        // 不能使用物品：每 tick 强制中断，并且每 10 tick 给新进背包的物品补上冷却
        if (player.isUsingItem()) {
            player.stopUsingItem();
        }
        if (player.tickCount % 10 == 0) {
            lockInventoryItems(player, data);
        }

        // 不消耗体力：
        //  - 先掐掉疾跑标记（SRE 的消耗判定在 Player#aiStep 里看 isSprinting）
        //  - 再用 SRE 官方 API 把体力写回开始值，并【同步给客户端】
        //    （只服务端写回不同步的话，客户端的体力条仍会被本地预测拖着掉）
        player.setSprinting(false);
        float staminaStart = data.getRollStamina();
        if (staminaStart >= 0.0F) {
            // 无条件写回（不做 < 判断：SRE 每 tick 都可能扣一点）
            writeStamina(player, staminaStart);
        }

        // 撞到别人 → 小力弹开（不造成伤害）
        // ===== Y 轴弹跳：从高处落下时向上弹，且越弹越低 =====
        double vy = player.getDeltaMovement().y;
        double lastVy = data.getRollLastVy();
        if (player.onGround() && lastVy < -ROLL_BOUNCE_MIN_FALL) {
            double bounce = Math.min(-lastVy * ROLL_VERTICAL_RESTITUTION, data.getRollBounceCap());
            if (bounce > 0.12D) {
                player.setDeltaMovement(vx, bounce, vz);
                player.hurtMarked = true;
                // 下一次最多只能到这次的 85%，因此永远不会比上一次高
                data.setRollBounceCap(bounce * ROLL_BOUNCE_DECAY);
                data.setRollLastVy(bounce);
                vy = bounce;
            }
        }
        data.setRollLastVy(vy);

        // ===== 撞人：只有「正面 + 有速度」才撞飞，速度越快飞得越远 =====
        double hitSpeed = Math.sqrt(vx * vx + vz * vz);
        if (hitSpeed >= ROLL_HIT_MIN_SPEED && player.level() instanceof ServerLevel level) {
            Vec3 rollDir = new Vec3(vx, 0.0D, vz).normalize();
            double ratio = MAX_ROLL_SPEED <= 0.0D ? 0.0D
                    : Math.min(1.0D, hitSpeed / MAX_ROLL_SPEED);
            double pushStrength = ROLL_PUSH_MIN + (ROLL_PUSH_MAX - ROLL_PUSH_MIN) * ratio;
            double lift = 0.20D + 0.35D * ratio;

            for (Player other : level.players()) {
                if (other == player || !other.isAlive() || other.isSpectator()) {
                    continue;
                }
                if (other instanceof ServerPlayer sp && PlayerParticipationFilter.isExcluded(sp)) {
                    continue;
                }
                if (HabiCoreTargetGuardCompat.isTargetBlocked(player, other)) {
                    continue;
                }
                if (other.distanceToSqr(player) > ROLL_HIT_RANGE * ROLL_HIT_RANGE) {
                    continue;
                }
                Vec3 toOther = new Vec3(other.getX() - player.getX(), 0.0D,
                        other.getZ() - player.getZ());
                if (toOther.lengthSqr() < 1.0E-4D) {
                    continue;
                }
                toOther = toOther.normalize();
                // 只撞正面：与滚动方向的夹角余弦必须够大
                if (toOther.dot(rollDir) < ROLL_HIT_FRONT_DOT) {
                    continue;
                }
                Vec3 push = toOther.scale(pushStrength);
                other.push(push.x, lift, push.z);
                other.hurtMarked = true;
            }
        }

    }

    /** 结束滚动。 */
    public static void endRoll(ServerPlayer player, OtakuRoleData data) {
        data.setRollTicks(0);
        data.setRollVelocity(0.0D, 0.0D);
        // 结束后才进入 60 秒冷却（自然结束与提前中断都从这里开始计时）
        data.setRollCooldown(ROLL_COOLDOWN_TICKS);
        data.sync();
        // 广播"结束翻滚"
        com.cheese.rolepack.content.item.RollAnimPayload.broadcast(player, false);
        // 结束（含提前中断）后解除所有物品冷却
        unlockInventoryItems(player, data);
        player.setPose(Pose.STANDING);
        player.setDeltaMovement(Vec3.ZERO);
        player.hurtMarked = true;
    }

    /**
     * 绑定「巨化」修饰词。
     *
     * <p><b>待接入</b>：巨化修饰词来自 <i>StarRail-Express-Further-modifications</i>，
     * 该模组当前还没有放进 {@code libs/}，因此这里先做成<b>可选反射绑定</b>：
     * 找不到对应 API 时只打一条日志，不影响职业其它功能。</p>
     *
     * <p>把 jar 放进 {@code libs/} 并告诉我修饰词的真实 id 后，我会补上直接调用。</p>
     */

    /** 技能期间：让背包里的所有物品进入"原版冷却"，从而无法使用。 */
    private static void lockInventoryItems(ServerPlayer player, OtakuRoleData data) {
        try {
            var inventory = player.getInventory();
            var cooldowns = player.getCooldowns();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (stack.isEmpty()) {
                    continue;
                }
                var item = stack.getItem();
                data.getLockedItems().add(item);
                if (!cooldowns.isOnCooldown(item)) {
                    cooldowns.addCooldown(item, Math.max(1, data.getRollTicks()));
                }
            }
        } catch (Throwable ignored) {
            // 冷却系统不可用时忽略
        }
    }

    /** 解锁：把技能期间加给物品的冷却全部移除。 */
    private static void unlockInventoryItems(ServerPlayer player, OtakuRoleData data) {
        try {
            var cooldowns = player.getCooldowns();
            for (var item : new java.util.HashSet<>(data.getLockedItems())) {
                cooldowns.removeCooldown(item);
            }
        } catch (Throwable ignored) {
        }
        data.getLockedItems().clear();
    }

    /**
     * 提前中断技能（技能期间再按一次技能键）。
     *
     * <p>效果：立刻停止滚动、恢复站姿、解除物品冷却，并从<b>现在</b>开始进入完整冷却。</p>
     */
    public static void abortRoll(ServerPlayer player, OtakuRoleData data) {
        if (!data.isRolling()) {
            return;
        }
        // endRoll 里已经把冷却设为满额（从此刻开始计时）
        endRoll(player, data);
    }

    static boolean tryBindGiantModifier(ServerPlayer player) {
        return CowboyGigantismCompat.tryBind(player);
    }

    /** 锻炼完成后移除巨化修饰符。 */
    static void removeGiantModifier(ServerPlayer player) {
        CowboyGigantismCompat.remove(player);
    }

    /** 读当前体力（SRE 给 Player 混入的字段，通过 {@link PlayerStaminaGetter} 暴露）。 */
    private static float readStamina(Player player) {
        try {
            return ((io.wifi.starrailexpress.util.PlayerStaminaGetter) player).starrailexpress$getStamina();
        } catch (Throwable ignored) {
            return -1.0F;
        }
    }

    /** 写体力。 */
    private static void writeStamina(Player player, float value) {
        try {
            ((io.wifi.starrailexpress.util.PlayerStaminaGetter) player).starrailexpress$setStamina(value);
        } catch (Throwable ignored) {
            // 没有体力系统时忽略
        }
    }

    /**
     * 把玩家的移动输入（forward / strafe）转成世界坐标系下的水平方向。
     *
     * <p>与 vanilla {@code Entity#getInputVector} 同样的旋转公式（那个方法是 private，
     * 所以这里复刻一份）：</p>
     * <pre>
     * x' =  strafe * cos(yaw) - forward * sin(yaw)
     * z' =  forward * cos(yaw) + strafe * sin(yaw)
     * </pre>
     *
     * @return 已按 {@code scale} 缩放的方向向量（无输入时返回 {@link Vec3#ZERO}）
     */
    private static Vec3 inputDirection(Player player, float forward, float strafe, double scale) {
        double lenSqr = forward * forward + strafe * strafe;
        if (lenSqr < 1.0E-7D) {
            return Vec3.ZERO;
        }
        // vanilla 只在长度 > 1 时归一化（斜向按键不让速度翻倍）
        double norm = lenSqr > 1.0D ? Math.sqrt(lenSqr) : 1.0D;
        float yaw = player.getYRot();
        float sin = (float) Math.sin(Math.toRadians(yaw));
        float cos = (float) Math.cos(Math.toRadians(yaw));
        double x = (strafe * cos - forward * sin) / norm;
        double z = (forward * cos + strafe * sin) / norm;
        return new Vec3(x * scale, 0.0D, z * scale);
    }
}
