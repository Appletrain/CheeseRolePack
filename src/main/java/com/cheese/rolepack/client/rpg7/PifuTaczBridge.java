package com.cheese.rolepack.client.rpg7;

import com.cheese.rolepack.CheeseRolePack;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.Reader;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端软对接 {@code pifu-mod} 的 TaCZ Bedrock 骨骼动画引擎与 {@code habitrain-lottery} 渲染管线。
 *
 * <p>采用一次解析、长期复用的 {@link MethodHandle} 与动态代理实现：
 * <ul>
 *   <li>不增加对 L4 {@code pifu-mod} 的编译期硬依赖，保持多仓分层构建干净；</li>
 *   <li>零 Mixin，完全走 {@code CustomSkinRenderPipeline} 公开事件；</li>
 *   <li>若运行环境中未安装 {@code pifu} 或 {@code habitrain_lottery}，自动返回不可用并无感回退静态物品模型。</li>
 * </ul>
 */
final class PifuTaczBridge {

    private static final String PIFU_MOD_ID = "pifu";
    private static final String LOTTERY_MOD_ID = "habitrain_lottery";

    private static volatile PifuTaczBridge instance;
    private static volatile boolean initialized;

    private final Gson gson;
    private final Class<?> pojoClass;
    private final Class<?> animFileClass;
    private final MethodHandle createModel;
    private final MethodHandle createAnimations;
    private final MethodHandle clipApplyListeners;
    private final MethodHandle clipNameGetter;
    private final MethodHandle clipPlayTypeSetter;
    private final MethodHandle clipMaxEndTime;
    private final Object playTypeLoop;

    private final MethodHandle modelIdleViewInverse;
    private final MethodHandle modelPathFor;
    private final MethodHandle modelSetRenderHand;
    private final MethodHandle modelCleanAnim;
    private final MethodHandle modelApplyLayers;
    private final MethodHandle modelCapturePose;
    private final MethodHandle modelBlendFrom;
    private final MethodHandle modelGetNode;
    private final MethodHandle modelRender;

    private final MethodHandle partX;
    private final MethodHandle partY;
    private final MethodHandle partZ;
    private final MethodHandle partXRot;
    private final MethodHandle partYRot;
    private final MethodHandle partZRot;
    private final MethodHandle partVisibleSetter;
    private final MethodHandle partGetParent;

    private final MethodHandle firstPersonBodyPass;

    private final Class<?> pipelineClass;

    private PifuTaczBridge() throws Throwable {
        ClassLoader cl = PifuTaczBridge.class.getClassLoader();
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();

        Class<?> cubesItemClass = Class.forName("com.pifu.knife.client.resource.pojo.model.CubesItem", true, cl);
        Class<?> cubesDeserializerClass = Class.forName(
                "com.pifu.knife.client.resource.pojo.model.CubesItem$Deserializer", true, cl);
        Class<?> animKeyframesClass = Class.forName(
                "com.pifu.knife.client.resource.pojo.animation.bedrock.AnimationKeyframes", true, cl);
        Class<?> animKeyframesSerClass = Class.forName(
                "com.pifu.knife.client.resource.serialize.AnimationKeyframesSerializer", true, cl);
        Class<?> soundKeyframesClass = Class.forName(
                "com.pifu.knife.client.resource.pojo.animation.bedrock.SoundEffectKeyframes", true, cl);
        Class<?> soundKeyframesSerClass = Class.forName(
                "com.pifu.knife.client.resource.serialize.SoundEffectKeyframesSerializer", true, cl);

        this.gson = new GsonBuilder()
                .registerTypeAdapter(cubesItemClass, cubesDeserializerClass.getDeclaredConstructor().newInstance())
                .registerTypeAdapter(animKeyframesClass, animKeyframesSerClass.getDeclaredConstructor().newInstance())
                .registerTypeAdapter(soundKeyframesClass, soundKeyframesSerClass.getDeclaredConstructor().newInstance())
                .create();

        this.pojoClass = Class.forName("com.pifu.knife.client.resource.pojo.model.BedrockModelPOJO", true, cl);
        this.animFileClass = Class.forName(
                "com.pifu.knife.client.resource.pojo.animation.bedrock.BedrockAnimationFile", true, cl);

        Class<?> animationsClass = Class.forName("com.pifu.knife.api.client.animation.Animations", true, cl);
        Class<?> objectAnimClass = Class.forName("com.pifu.knife.api.client.animation.ObjectAnimation", true, cl);
        Class<?> playTypeClass = Class.forName("com.pifu.knife.api.client.animation.ObjectAnimation$PlayType", true, cl);
        Class<?> listenerSupplierClass = Class.forName(
                "com.pifu.knife.api.client.animation.AnimationListenerSupplier", true, cl);
        Class<?> modelClass = Class.forName("com.pifu.knife.client.McsKnifeModel", true, cl);
        Class<?> partClass = Class.forName("com.pifu.knife.client.model.bedrock.BedrockPart", true, cl);

        this.createModel = lookup.findConstructor(modelClass, MethodType.methodType(void.class, this.pojoClass));
        this.createAnimations = lookup.findStatic(animationsClass, "createAnimationFromBedrock",
                MethodType.methodType(List.class, this.animFileClass));
        this.clipApplyListeners = lookup.findVirtual(objectAnimClass, "applyAnimationListeners",
                MethodType.methodType(void.class, listenerSupplierClass));
        this.clipNameGetter = lookup.findGetter(objectAnimClass, "name", String.class);
        this.clipPlayTypeSetter = lookup.findSetter(objectAnimClass, "playType", playTypeClass);
        this.clipMaxEndTime = lookup.findVirtual(objectAnimClass, "getMaxEndTimeS",
                MethodType.methodType(float.class));
        this.playTypeLoop = Enum.valueOf(playTypeClass.asSubclass(Enum.class), "LOOP");

        this.modelIdleViewInverse = lookup.findVirtual(modelClass, "idleViewInverse",
                MethodType.methodType(Matrix4f.class));
        this.modelPathFor = lookup.findVirtual(modelClass, "pathFor",
                MethodType.methodType(List.class, ItemDisplayContext.class));
        this.modelSetRenderHand = lookup.findVirtual(modelClass, "setRenderHand",
                MethodType.methodType(void.class, boolean.class));
        this.modelCleanAnim = lookup.findVirtual(modelClass, "cleanAnimationTransform",
                MethodType.methodType(void.class));
        this.modelApplyLayers = lookup.findVirtual(modelClass, "applyLayers",
                MethodType.methodType(void.class, objectAnimClass, float.class,
                        objectAnimClass, float.class, objectAnimClass, float.class));
        this.modelCapturePose = lookup.findVirtual(modelClass, "capturePose",
                MethodType.methodType(float[].class));
        this.modelBlendFrom = lookup.findVirtual(modelClass, "blendFrom",
                MethodType.methodType(void.class, float[].class, float.class));
        this.modelGetNode = lookup.findVirtual(modelClass, "getNode",
                MethodType.methodType(partClass, String.class));
        this.modelRender = lookup.findVirtual(modelClass, "render",
                MethodType.methodType(void.class, PoseStack.class, MultiBufferSource.class,
                        ItemDisplayContext.class, RenderType.class, int.class, int.class));

        this.partX = lookup.findGetter(partClass, "x", float.class);
        this.partY = lookup.findGetter(partClass, "y", float.class);
        this.partZ = lookup.findGetter(partClass, "z", float.class);
        this.partXRot = lookup.findGetter(partClass, "xRot", float.class);
        this.partYRot = lookup.findGetter(partClass, "yRot", float.class);
        this.partZRot = lookup.findGetter(partClass, "zRot", float.class);
        this.partVisibleSetter = lookup.findSetter(partClass, "visible", boolean.class);
        this.partGetParent = lookup.findVirtual(partClass, "getParent", MethodType.methodType(partClass));

        MethodHandle fpmHandle = null;
        try {
            Class<?> fpmClass = Class.forName("com.pifu.client.tacz.FirstPersonArms", true, cl);
            fpmHandle = lookup.findStatic(fpmClass, "isFirstPersonBodyPass",
                    MethodType.methodType(boolean.class, AbstractClientPlayer.class));
        } catch (Throwable ignored) {
            // 可选兼容：First-Person-Model 隐藏逻辑缺失不影响主骨骼渲染
        }
        this.firstPersonBodyPass = fpmHandle;

        this.pipelineClass = Class.forName("com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline", true, cl);
    }

    static PifuTaczBridge get() {
        if (!initialized) {
            synchronized (PifuTaczBridge.class) {
                if (!initialized) {
                    FabricLoader loader = FabricLoader.getInstance();
                    if (loader.isModLoaded(PIFU_MOD_ID) && loader.isModLoaded(LOTTERY_MOD_ID)) {
                        try {
                            instance = new PifuTaczBridge();
                            CheeseRolePack.LOGGER.info("[RPG7-TaCZ] 已接入 pifu-mod TaCZ 骨骼动画引擎与渲染管线");
                        } catch (Throwable t) {
                            CheeseRolePack.LOGGER.warn("[RPG7-TaCZ] 初始化 pifu-mod 骨骼引擎桥接失败，回退静态模型", t);
                            instance = null;
                        }
                    } else {
                        CheeseRolePack.LOGGER.info("[RPG7-TaCZ] 未检测到 pifu 或 habitrain_lottery，RPG-7 保持静态模型");
                    }
                    initialized = true;
                }
            }
        }
        return instance;
    }

    interface HandCallback {
        boolean render(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand, float swing,
                       ItemStack stack, float equip, PoseStack poses, MultiBufferSource buffers, int light);
    }

    interface ItemCallback {
        boolean render(ItemRenderer renderer, ItemStack stack, ItemDisplayContext context, boolean left,
                       PoseStack poses, MultiBufferSource buffers, int light, int overlay, BakedModel model);
    }

    interface HideArmCallback {
        boolean hide(LivingEntity entity);
    }

    interface HolderCallback {
        void around(LivingEntity entity, ItemStack stack, Runnable draw);
    }

    void registerPipelineCallbacks(HandCallback handCb, ItemCallback itemCb,
                                   HideArmCallback hideArmCb, HolderCallback holderCb) throws Throwable {
        ClassLoader cl = this.pipelineClass.getClassLoader();
        registerEvent("HAND", "com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline$Hand", cl,
                (proxy, method, args) -> {
                    if ("render".equals(method.getName()) && args != null && args.length == 10) {
                        return handCb.render(
                                (AbstractClientPlayer) args[0],
                                (Float) args[1],
                                (Float) args[2],
                                (InteractionHand) args[3],
                                (Float) args[4],
                                (ItemStack) args[5],
                                (Float) args[6],
                                (PoseStack) args[7],
                                (MultiBufferSource) args[8],
                                (Integer) args[9]);
                    }
                    return defaultObjectMethod(proxy, method, args);
                });

        registerEvent("ITEM", "com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline$Item", cl,
                (proxy, method, args) -> {
                    if ("render".equals(method.getName()) && args != null && args.length == 9) {
                        return itemCb.render(
                                (ItemRenderer) args[0],
                                (ItemStack) args[1],
                                (ItemDisplayContext) args[2],
                                (Boolean) args[3],
                                (PoseStack) args[4],
                                (MultiBufferSource) args[5],
                                (Integer) args[6],
                                (Integer) args[7],
                                (BakedModel) args[8]);
                    }
                    return defaultObjectMethod(proxy, method, args);
                });

        registerEvent("HIDE_ARM", "com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline$Test", cl,
                (proxy, method, args) -> {
                    if ("hide".equals(method.getName()) && args != null && args.length == 1) {
                        return hideArmCb.hide((LivingEntity) args[0]);
                    }
                    return defaultObjectMethod(proxy, method, args);
                });

        registerEvent("HOLDER", "com.habitrain.lottery.api.skin.client.CustomSkinRenderPipeline$Owner", cl,
                (proxy, method, args) -> {
                    if ("around".equals(method.getName()) && args != null && args.length == 3) {
                        holderCb.around((LivingEntity) args[0], (ItemStack) args[1], (Runnable) args[2]);
                        return null;
                    }
                    return defaultObjectMethod(proxy, method, args);
                });
    }

    @SuppressWarnings("unchecked")
    private void registerEvent(String fieldName, String ifaceName, ClassLoader cl,
                               java.lang.reflect.InvocationHandler handler) throws Throwable {
        Field field = this.pipelineClass.getField(fieldName);
        Event<Object> event = (Event<Object>) field.get(null);
        Class<?> iface = Class.forName(ifaceName, true, cl);
        Object listener = Proxy.newProxyInstance(cl, new Class<?>[]{iface}, handler);
        event.register(listener);
    }

    private static Object defaultObjectMethod(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "toString" -> "CheeseRpg7PipelineProxy";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == (args != null && args.length > 0 ? args[0] : null);
            default -> false;
        };
    }

    RigHandle loadRig(Reader geoReader, Reader animReader) throws Throwable {
        Object pojo = this.gson.fromJson(geoReader, this.pojoClass);
        if (pojo == null) {
            throw new IllegalStateException("RPG-7 geo JSON parsed to null");
        }
        Object model = this.createModel.invoke(pojo);
        Map<String, ClipHandle> clips = new HashMap<>();
        if (animReader != null) {
            Object animFile = this.gson.fromJson(animReader, this.animFileClass);
            if (animFile != null) {
                List<?> rawClips = (List<?>) this.createAnimations.invoke(animFile);
                for (Object clip : rawClips) {
                    this.clipApplyListeners.invoke(clip, model);
                    String name = (String) this.clipNameGetter.invoke(clip);
                    if (isLoopingClip(name)) {
                        this.clipPlayTypeSetter.invoke(clip, this.playTypeLoop);
                    }
                    float maxEnd = (float) this.clipMaxEndTime.invoke(clip);
                    clips.put(name, new ClipHandle(name, clip, maxEnd));
                }
            }
        }
        Matrix4f idleViewInverse = (Matrix4f) this.modelIdleViewInverse.invoke(model);
        Object rocketPart = this.modelGetNode.invoke(model, "rocket");
        return new RigHandle(this, model, idleViewInverse, rocketPart, Map.copyOf(clips));
    }

    private static boolean isLoopingClip(String name) {
        return "static_idle".equals(name)
                || "idle".equals(name)
                || "walk_forward".equals(name)
                || "walk_backward".equals(name)
                || "walk_sideway".equals(name)
                || "run".equals(name);
    }

    boolean isFirstPersonBodyPass(AbstractClientPlayer player) {
        if (this.firstPersonBodyPass == null || player == null) {
            return false;
        }
        try {
            return (boolean) this.firstPersonBodyPass.invoke(player);
        } catch (Throwable ignored) {
            return false;
        }
    }

    void applyPositioningNodeTransform(List<?> nodePath, PoseStack poseStack, Vector3f scale) throws Throwable {
        if (nodePath == null) {
            return;
        }
        float sx = scale == null ? 1.0f : scale.x;
        float sy = scale == null ? 1.0f : scale.y;
        float sz = scale == null ? 1.0f : scale.z;
        poseStack.translate(0.0f, 1.5f, 0.0f);
        for (int i = nodePath.size() - 1; i >= 0; --i) {
            Object part = nodePath.get(i);
            float xr = (float) this.partXRot.invoke(part);
            float yr = (float) this.partYRot.invoke(part);
            float zr = (float) this.partZRot.invoke(part);
            if (xr != 0.0f) {
                poseStack.mulPose(Axis.XP.rotation(xr));
            }
            if (yr != 0.0f) {
                poseStack.mulPose(Axis.YP.rotation(yr));
            }
            if (zr != 0.0f) {
                poseStack.mulPose(Axis.ZP.rotation(zr));
            }
            float px = (float) this.partX.invoke(part);
            float py = (float) this.partY.invoke(part);
            float pz = (float) this.partZ.invoke(part);
            Object parent = this.partGetParent.invoke(part);
            if (parent != null) {
                poseStack.translate(-px * sx * 0.0625f, -py * sy * 0.0625f, -pz * sz * 0.0625f);
            } else {
                poseStack.translate(-px * sx * 0.0625f, (1.5f - py * 0.0625f) * sy, -pz * sz * 0.0625f);
            }
        }
        poseStack.translate(0.0f, -1.5f, 0.0f);
    }

    static final class ClipHandle {
        final String name;
        final Object raw;
        final float durationSeconds;

        ClipHandle(String name, Object raw, float durationSeconds) {
            this.name = name;
            this.raw = raw;
            this.durationSeconds = durationSeconds;
        }
    }

    static final class RigHandle {
        private final PifuTaczBridge bridge;
        private final Object model;
        final Matrix4f idleViewInverse;
        private final Object rocketPart;
        private final Map<String, ClipHandle> clips;

        RigHandle(PifuTaczBridge bridge, Object model, Matrix4f idleViewInverse,
                  Object rocketPart, Map<String, ClipHandle> clips) {
            this.bridge = bridge;
            this.model = model;
            this.idleViewInverse = idleViewInverse;
            this.rocketPart = rocketPart;
            this.clips = clips;
        }

        ClipHandle clip(String name) {
            return this.clips.get(name);
        }

        List<?> pathFor(ItemDisplayContext context) throws Throwable {
            return (List<?>) this.bridge.modelPathFor.invoke(this.model, context);
        }

        void setRenderHand(boolean renderHand) throws Throwable {
            this.bridge.modelSetRenderHand.invoke(this.model, renderHand);
        }

        void setRocketVisible(boolean visible) throws Throwable {
            if (this.rocketPart != null) {
                this.bridge.partVisibleSetter.invoke(this.rocketPart, visible);
            }
        }

        void cleanAnimationTransform() throws Throwable {
            this.bridge.modelCleanAnim.invoke(this.model);
        }

        void applyLayers(ClipHandle base, float baseTime,
                         ClipHandle move, float moveTime,
                         ClipHandle main, float mainTime) throws Throwable {
            Object baseRaw = base == null ? null : base.raw;
            Object moveRaw = move == null ? null : move.raw;
            Object mainRaw = main == null ? null : main.raw;
            this.bridge.modelApplyLayers.invoke(this.model, baseRaw, baseTime, moveRaw, moveTime, mainRaw, mainTime);
        }

        float[] capturePose() throws Throwable {
            return (float[]) this.bridge.modelCapturePose.invoke(this.model);
        }

        void blendFrom(float[] from, float alpha) throws Throwable {
            this.bridge.modelBlendFrom.invoke(this.model, from, alpha);
        }

        void render(PoseStack poseStack, MultiBufferSource bufferSource, ItemDisplayContext context,
                    RenderType renderType, int light, int overlay) throws Throwable {
            this.bridge.modelRender.invoke(this.model, poseStack, bufferSource, context, renderType, light, overlay);
        }
    }
}
