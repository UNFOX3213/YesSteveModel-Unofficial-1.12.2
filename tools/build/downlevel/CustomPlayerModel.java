// ============================================================================
// BUILD-ONLY COPY of src/main/java/com/fox/ysmu/client/model/CustomPlayerModel.java
//
// This file is identical to the repository source EXCEPT for a mechanical
// down-levelling of Java 16 `instanceof` pattern matching into the equivalent
// Java 8 form (`instanceof` + cast), which yields the same bytecode.
//
// It exists because the repository is built with Jabel
// (gradle.properties: use_modern_java_syntax = true), i.e. modern syntax
// down-levelled to a major-52 class file, while a plain `javac --release 8`
// cannot parse pattern matching at all.
//
// Do NOT edit this copy: change the repository file instead.
// ============================================================================
package com.fox.ysmu.client.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;

import com.fox.ysmu.client.ClientModelManager;
import com.fox.ysmu.client.LocalModelLoader;
import com.fox.ysmu.client.animation.AnimationRegister;
import com.fox.ysmu.client.entity.CustomPlayerEntity;
import com.fox.ysmu.util.ModelIdUtil;
import com.fox.ysmu.YesSteveModel;

import com.fox.ysmu.geckolib3.core.IAnimatable;
import com.fox.ysmu.geckolib3.core.event.predicate.AnimationEvent;
import com.fox.ysmu.geckolib3.core.molang.MolangParser;
import com.fox.ysmu.geckolib3.core.processor.IBone;
import com.fox.ysmu.geckolib3.geo.render.built.GeoBone;
import com.fox.ysmu.geckolib3.model.AnimatedGeoModel;
import com.fox.ysmu.geckolib3.model.provider.data.EntityModelData;
import com.fox.ysmu.geckolib3.resource.GeckoLibCache;

@SuppressWarnings("all")
public class CustomPlayerModel extends AnimatedGeoModel {

    public static final ResourceLocation DEFAULT_MAIN_MODEL = ModelIdUtil.getMainId(new ResourceLocation(YesSteveModel.MOD_ID, "default"));
    public static final ResourceLocation DEFAULT_MAIN_ANIMATION = ModelIdUtil.getMainId(new ResourceLocation(YesSteveModel.MOD_ID, "default"));
    public static final ResourceLocation DEFAULT_TEXTURE = new ResourceLocation(YesSteveModel.MOD_ID, "default/default.png");
    public static float FIRST_PERSON_HEAD_POS;

    /**
     * 每个实例上一次把“视角旋转”叠加到头部时的 seekTime，以及当时的纯动画姿态基准值。
     * <p>
     * 一个渲染帧里同一个实体会被渲染多次（例如开启光影后，OptiFine 生成阴影贴图时会先把实体再渲染一遍）。
     * 而 {@link com.fox.ysmu.geckolib3.core.processor.AnimationProcessor#tickAnimation} 是按 seekTime
     * 判断要不要重新求解的：seekTime 相同时整段求解直接返回，骨骼<b>不会</b>被重新写回动画姿态。
     * <p>
     * 所以头部这里“在动画姿态上叠加视角旋转”不能写成自增（{@code head.getRotationX() + ...}），
     * 否则一帧渲染 N 次就叠加 N 份，表现就是头低下去埋进胸口；而身体和四肢由于那一次整段跳过
     * 反而不会出错，这也解释了为什么故障只出现在头部。
     * <p>
     * 这里保存“尚未叠加视角旋转”的基准值，每次渲染都用 {@code 基准值 + 视角} 重新赋值：
     * 渲染多少次结果都一致，而且始终使用最新的视角数据。
     */
    private static final class HeadLookState {

        private double seekTime = Double.NaN;
        private float baseRotationX;
        private float baseRotationY;
    }

    private final Map<Integer, HeadLookState> headLookStates = new HashMap<>();

    @Override

    public ResourceLocation getModelLocation(Object object) {
        // 服务端同步会先清空客户端注册表再由它自己下发，本地 config/ysmu/custom/ 里的模型因此会消失。
        // 这里无条件补注册一次：注册表里都在的时候只是一次很小的集合查找，不读盘；
        // 被服务端同步清空后，下一次查找就会自动把本地模型补回来。
        LocalModelLoader.ensureRegistered();
        // 模型确实不存在时不必在这里兜底：CustomPlayerEntity.getMainModel() / getAnimation()
        // 自己就会退回默认模型与默认动画。
        if (object instanceof CustomPlayerEntity) {
            CustomPlayerEntity customPlayer = (CustomPlayerEntity) object;
            return customPlayer.getMainModel();
        }
        return DEFAULT_MAIN_MODEL;
    }

    @Override

    public ResourceLocation getTextureLocation(Object object) {
        if (object instanceof CustomPlayerEntity) {
            CustomPlayerEntity customPlayer = (CustomPlayerEntity) object;
            return customPlayer.getTexture();
        }
        return DEFAULT_TEXTURE;
    }

    @Override

    public ResourceLocation getAnimationFileLocation(Object object) {
        if (object instanceof CustomPlayerEntity) {
            CustomPlayerEntity customPlayer = (CustomPlayerEntity) object;
            return customPlayer.getAnimation();
        }
        return DEFAULT_MAIN_ANIMATION;
    }

    @Override
    public void setLivingAnimations(IAnimatable animatable, Integer instanceId, AnimationEvent animationEvent) {
        List extraData = animationEvent.getExtraData();
        MolangParser parser = GeckoLibCache.getInstance().parser;
        boolean hasModelData = extraData.size() == 1 && extraData.get(0) instanceof EntityModelData;
        CustomPlayerEntity customPlayer = animatable instanceof CustomPlayerEntity ? (CustomPlayerEntity) animatable
            : null;
        EntityPlayer player = customPlayer != null ? customPlayer.getPlayer() : null;
        if (!Minecraft.getMinecraft()
            .isGamePaused() && hasModelData && player != null) {
            EntityModelData data = (EntityModelData) extraData.get(0);
            AnimationRegister.setParserValue(animationEvent, parser, data, player);
            super.setLivingAnimations(animatable, instanceId, animationEvent);
            this.codeAnimation(animationEvent, instanceId, data, player);
        } else {
            super.setLivingAnimations(animatable, instanceId, animationEvent);
        }
    }

    private void codeAnimation(AnimationEvent animationEvent, Integer instanceId, EntityModelData data,
        EntityPlayer player) {
        // FIXME: 2023/6/21 这一块设计应该改成 molang 的，而且这个寻找效率低下
        IBone head = getBone("Head");
        FIRST_PERSON_HEAD_POS = 24;
        if (head != null) {
            applyHeadLook(head, instanceId, animationEvent.animationTick, data);
            FIRST_PERSON_HEAD_POS = head.getPivotY()
                * ((CustomPlayerEntity) animationEvent.getAnimatable()).getHeightScale();
        }
        if (getCurrentModel().firstPersonViewLocator != null) {
            float heightScale = ((CustomPlayerEntity) animationEvent.getAnimatable()).getHeightScale();
            GeoBone locator = getCurrentModel().firstPersonViewLocator;
            FIRST_PERSON_HEAD_POS = locator.getPivotY() * heightScale;
        }
    }

    /**
     * 把玩家视角（俯仰 + 左右转头）叠加到头部骨骼上。
     * <p>
     * seekTime 没变就说明 {@code AnimationProcessor} 这一次没有重新求解、头部仍然带着上一次叠加的结果，
     * 此时必须从保存的基准值重新算，而不能在当前值上继续加——详见 {@link HeadLookState}。
     */
    private void applyHeadLook(IBone head, Integer instanceId, double seekTime, EntityModelData data) {
        Integer key = instanceId != null ? instanceId : Integer.valueOf(0);
        HeadLookState state = this.headLookStates.get(key);
        if (state == null) {
            state = new HeadLookState();
            this.headLookStates.put(key, state);
        }
        if (state.seekTime != seekTime) {
            // seekTime 变化 => 刚刚完整求解过，此刻的头部就是纯动画姿态，记下来当基准
            state.seekTime = seekTime;
            state.baseRotationX = head.getRotationX();
            state.baseRotationY = head.getRotationY();
        }
        head.setRotationX(state.baseRotationX + (float) Math.toRadians(data.headPitch));
        head.setRotationY(state.baseRotationY + (float) Math.toRadians(data.netHeadYaw));
    }

    @Override

    @Nullable
    public IBone getBone(String boneName) {
        return getAnimationProcessor().getBone(boneName);
    }

    @Override

    public void setMolangQueries(IAnimatable animatable, double seekTime) {}
}
