package com.fox.ysmu.geckolib3.geo.raw.pojo;

import com.google.gson.annotations.SerializedName;


public class LocatorClass {

    @SerializedName("ignore_inherited_scale")
    private Boolean ignoreInheritedScale;
    private double[] offset;
    private double[] rotation;

    /**
     * Discard scale inherited from parent bone.
     */
    public Boolean getIgnoreInheritedScale() {
        return ignoreInheritedScale;
    }

    public void setIgnoreInheritedScale(Boolean value) {
        this.ignoreInheritedScale = value;
    }

    /**
     * Position of the locator in model space.
     */
    public double[] getOffset() {
        return offset;
    }

    public void setOffset(double[] value) {
        this.offset = value;
    }

    /**
     * Rotation of the locator in model space.
     */
    public double[] getRotation() {
        return rotation;
    }

    public void setRotation(double[] value) {
        this.rotation = value;
    }
}