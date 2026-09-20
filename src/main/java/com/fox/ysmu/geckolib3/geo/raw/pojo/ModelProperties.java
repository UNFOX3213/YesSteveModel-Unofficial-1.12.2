package com.fox.ysmu.geckolib3.geo.raw.pojo;

import com.google.gson.annotations.SerializedName;

import java.io.Serializable;


public class ModelProperties implements Serializable {

    private static final long serialVersionUID = 42L;
    private Boolean animationArmsDown;
    private Boolean animationArmsOutFront;
    private Boolean animationDontShowArmor;
    private Boolean animationInvertedCrouch;
    private Boolean animationNoHeadBob;
    private Boolean animationSingleArmAnimation;
    private Boolean animationSingleLegAnimation;
    private Boolean animationStationaryLegs;
    private Boolean animationStatueOfLibertyArms;
    private Boolean animationUpsideDown;
    private String identifier;
    @SerializedName("preserve_model_pose")
    private Boolean preserveModelPose;
    @SerializedName("texture_height")
    private Double textureHeight;
    @SerializedName("texture_width")
    private Double textureWidth;
    @SerializedName("visible_bounds_height")
    private Double visibleBoundsHeight;
    @SerializedName("visible_bounds_offset")
    private double[] visibleBoundsOffset;
    @SerializedName("visible_bounds_width")
    private Double visibleBoundsWidth;
    @SerializedName("ysm_height_scale")
    private Double heightScale = 0.7D;
    @SerializedName("ysm_width_scale")
    private Double widthScale = 0.7D;
    @SerializedName("ysm_extra_info")
    private ExtraInfo extraInfo = null;

    public Boolean getAnimationArmsDown() {
        return animationArmsDown;
    }

    public void setAnimationArmsDown(Boolean value) {
        this.animationArmsDown = value;
    }

    public Boolean getAnimationArmsOutFront() {
        return animationArmsOutFront;
    }

    public void setAnimationArmsOutFront(Boolean value) {
        this.animationArmsOutFront = value;
    }

    public Boolean getAnimationDontShowArmor() {
        return animationDontShowArmor;
    }

    public void setAnimationDontShowArmor(Boolean value) {
        this.animationDontShowArmor = value;
    }

    public Boolean getAnimationInvertedCrouch() {
        return animationInvertedCrouch;
    }

    public void setAnimationInvertedCrouch(Boolean value) {
        this.animationInvertedCrouch = value;
    }

    public Boolean getAnimationNoHeadBob() {
        return animationNoHeadBob;
    }

    public void setAnimationNoHeadBob(Boolean value) {
        this.animationNoHeadBob = value;
    }

    public Boolean getAnimationSingleArmAnimation() {
        return animationSingleArmAnimation;
    }

    public void setAnimationSingleArmAnimation(Boolean value) {
        this.animationSingleArmAnimation = value;
    }

    public Boolean getAnimationSingleLegAnimation() {
        return animationSingleLegAnimation;
    }

    public void setAnimationSingleLegAnimation(Boolean value) {
        this.animationSingleLegAnimation = value;
    }

    public Boolean getAnimationStationaryLegs() {
        return animationStationaryLegs;
    }

    public void setAnimationStationaryLegs(Boolean value) {
        this.animationStationaryLegs = value;
    }

    public Boolean getAnimationStatueOfLibertyArms() {
        return animationStatueOfLibertyArms;
    }

    public void setAnimationStatueOfLibertyArms(Boolean value) {
        this.animationStatueOfLibertyArms = value;
    }

    public Boolean getAnimationUpsideDown() {
        return animationUpsideDown;
    }

    public void setAnimationUpsideDown(Boolean value) {
        this.animationUpsideDown = value;
    }

    public String getIdentifier() {
        return identifier;
    }

    public void setIdentifier(String value) {
        this.identifier = value;
    }

    public Boolean getPreserveModelPose() {
        return preserveModelPose;
    }

    public void setPreserveModelPose(Boolean value) {
        this.preserveModelPose = value;
    }

    /**
     * Assumed height in texels of the texture that will be bound to this geometry.
     */
    public Double getTextureHeight() {
        return textureHeight;
    }

    public void setTextureHeight(Double value) {
        this.textureHeight = value;
    }

    /**
     * Assumed width in texels of the texture that will be bound to this geometry.
     */
    public Double getTextureWidth() {
        return textureWidth;
    }

    public void setTextureWidth(Double value) {
        this.textureWidth = value;
    }

    /**
     * Height of the visible bounding box (in model space units).
     */
    public Double getVisibleBoundsHeight() {
        return visibleBoundsHeight;
    }

    public void setVisibleBoundsHeight(Double value) {
        this.visibleBoundsHeight = value;
    }

    /**
     * Offset of the visibility bounding box from the entity location point (in
     * model space units).
     */
    public double[] getVisibleBoundsOffset() {
        return visibleBoundsOffset;
    }

    public void setVisibleBoundsOffset(double[] value) {
        this.visibleBoundsOffset = value;
    }

    /**
     * Width of the visibility bounding box (in model space units).
     */
    public Double getVisibleBoundsWidth() {
        return visibleBoundsWidth;
    }

    public void setVisibleBoundsWidth(Double value) {
        this.visibleBoundsWidth = value;
    }

    public Double getHeightScale() {
        return heightScale;
    }

    public void setHeightScale(Double heightScale) {
        this.heightScale = heightScale;
    }

    public Double getWidthScale() {
        return widthScale;
    }

    public void setWidthScale(Double widthScale) {
        this.widthScale = widthScale;
    }

    public ExtraInfo getExtraInfo() {
        return extraInfo;
    }

    public void setExtraInfo(ExtraInfo extraInfo) {
        this.extraInfo = extraInfo;
    }
}