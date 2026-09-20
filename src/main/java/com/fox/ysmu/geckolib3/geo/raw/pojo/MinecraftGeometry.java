package com.fox.ysmu.geckolib3.geo.raw.pojo;

import com.google.gson.annotations.SerializedName;


public class MinecraftGeometry {

    private Bone[] bones;
    private String cape;
    @SerializedName("description")
    private ModelProperties modelProperties;

    /**
     * Bones define the 'skeleton' of the mob: the parts that can be animated, and
     * to which geometry and other bones are attached.
     */
    public Bone[] getBones() {
        return bones;
    }

    public void setBones(Bone[] value) {
        this.bones = value;
    }

    public String getCape() {
        return cape;
    }

    public void setCape(String value) {
        this.cape = value;
    }

    public ModelProperties getProperties() {
        return modelProperties;
    }

    public void setProperties(ModelProperties value) {
        this.modelProperties = value;
    }
}