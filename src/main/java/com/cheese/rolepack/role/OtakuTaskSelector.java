package com.cheese.rolepack.role;

import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 肥宅任务抽取的三桶加权选择器（供常规任务刷新与交互方块刷新两条路径共用）。
 *
 * <p>概率分配（当对应桶内存在有效候选任务时）：</p>
 * <ul>
 *   <li><b>吃喝桶（{@code EAT} / {@code DRINK}）</b>：50%</li>
 *   <li><b>锻炼桶（{@code EXERCISE}）</b>：40%</li>
 *   <li><b>其它任务桶</b>：10%</li>
 * </ul>
 * <p>若某个桶因玩家已持有该任务或地图禁用了该任务而为空，则按剩余非空桶的权重比例自动归一化，
 * 桶内各任务之间再按 SRE 传入的基础权重（或等权）随机抽取。</p>
 */
public final class OtakuTaskSelector {

    /** 吃喝任务（EAT + DRINK）目标桶概率。 */
    public static final float PROB_EAT_DRINK = 0.50F;

    /** 锻炼任务（EXERCISE）目标桶概率。 */
    public static final float PROB_EXERCISE = 0.40F;

    /** 其它任务目标桶概率。 */
    public static final float PROB_OTHER = 0.10F;

    private OtakuTaskSelector() {
    }

    /**
     * 从带权重的任务候选列表中按「50% 吃喝 / 40% 锻炼 / 10% 其它」选出一个任务。
     *
     * @return 选中的任务；候选为空或权重全为 0 时返回 {@code null}
     */
    public static String pickWeighted(
            RandomSource random,
            List<Map.Entry<String, Float>> candidates) {
        if (random == null || candidates == null || candidates.isEmpty()) {
            return null;
        }
        List<Map.Entry<String, Float>> eatDrink = new ArrayList<>(2);
        List<Map.Entry<String, Float>> exercise = new ArrayList<>(1);
        List<Map.Entry<String, Float>> others = new ArrayList<>(candidates.size());

        float eatDrinkSum = 0.0F;
        float exerciseSum = 0.0F;
        float othersSum = 0.0F;

        for (Map.Entry<String, Float> entry : candidates) {
            if (entry == null || entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            float w = Math.max(0.0F, entry.getValue());
            if (w <= 0.0F) {
                continue;
            }
            String task = entry.getKey();
            if ("EAT".equals(task) || "DRINK".equals(task)) {
                eatDrink.add(entry);
                eatDrinkSum += w;
            } else if ("EXERCISE".equals(task)) {
                exercise.add(entry);
                exerciseSum += w;
            } else {
                others.add(entry);
                othersSum += w;
            }
        }

        float wEatDrink = eatDrinkSum > 0.0F ? PROB_EAT_DRINK : 0.0F;
        float wExercise = exerciseSum > 0.0F ? PROB_EXERCISE : 0.0F;
        float wOthers = othersSum > 0.0F ? PROB_OTHER : 0.0F;
        float totalBucketWeight = wEatDrink + wExercise + wOthers;
        if (totalBucketWeight <= 0.0F) {
            return null;
        }

        float roll = random.nextFloat() * totalBucketWeight;
        if (roll < wEatDrink) {
            return pickFromWeightedBucket(random, eatDrink, eatDrinkSum);
        }
        roll -= wEatDrink;
        if (roll < wExercise) {
            return pickFromWeightedBucket(random, exercise, exerciseSum);
        }
        return pickFromWeightedBucket(random, others, othersSum);
    }

    private static String pickFromWeightedBucket(
            RandomSource random,
            List<Map.Entry<String, Float>> bucket,
            float totalWeight) {
        if (bucket.isEmpty()) {
            return null;
        }
        if (bucket.size() == 1 || totalWeight <= 0.0F) {
            return bucket.get(0).getKey();
        }
        float roll = random.nextFloat() * totalWeight;
        for (Map.Entry<String, Float> entry : bucket) {
            roll -= Math.max(0.0F, entry.getValue());
            if (roll <= 0.0F) {
                return entry.getKey();
            }
        }
        return bucket.get(bucket.size() - 1).getKey();
    }
}
