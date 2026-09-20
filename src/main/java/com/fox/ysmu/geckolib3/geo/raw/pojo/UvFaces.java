package com.fox.ysmu.geckolib3.geo.raw.pojo;


public class UvFaces {

    private FaceUv down;
    private FaceUv east;
    private FaceUv north;
    private FaceUv south;
    private FaceUv up;
    private FaceUv west;

    /**
     * Specifies the UV's for the face that stretches along the x and z axes, and
     * faces the -y axis
     */
    public FaceUv getDown() {
        return down;
    }

    public void setDown(FaceUv value) {
        this.down = value;
    }

    /**
     * Specifies the UV's for the face that stretches along the z and y axes, and
     * faces the x axis
     */
    public FaceUv getEast() {
        return east;
    }

    public void setEast(FaceUv value) {
        this.east = value;
    }

    /**
     * Specifies the UV's for the face that stretches along the x and y axes, and
     * faces the -z axis.
     */
    public FaceUv getNorth() {
        return north;
    }

    public void setNorth(FaceUv value) {
        this.north = value;
    }

    /**
     * Specifies the UV's for the face that stretches along the x and y axes, and
     * faces the z axis
     */
    public FaceUv getSouth() {
        return south;
    }

    public void setSouth(FaceUv value) {
        this.south = value;
    }

    /**
     * Specifies the UV's for the face that stretches along the x and z axes, and
     * faces the y axis
     */
    public FaceUv getUp() {
        return up;
    }

    public void setUp(FaceUv value) {
        this.up = value;
    }

    /**
     * Specifies the UV's for the face that stretches along the z and y axes, and
     * faces the -x axis
     */
    public FaceUv getWest() {
        return west;
    }

    public void setWest(FaceUv value) {
        this.west = value;
    }
}