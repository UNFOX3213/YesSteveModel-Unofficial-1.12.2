package com.fox.ysmu.geckolib3.geo.raw.pojo;

import java.lang.reflect.Type;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.JsonAdapter;

/**
 * Gson version of UvUnion: the JSON value is either an array of numbers (box UV)
 * or an object (per-face UV). The original used a Jackson JsonDeserializer.
 */
@JsonAdapter(UvUnion.Deserializer.class)
public class UvUnion {

    public double[] boxUVCoords;
    public UvFaces faceUV;
    public boolean isBoxUV;

    public static class Deserializer implements JsonDeserializer<UvUnion> {

        @Override
        public UvUnion deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                throws JsonParseException {
            UvUnion value = new UvUnion();
            if (json == null || json.isJsonNull()) {
                return value;
            }
            if (json.isJsonArray()) {
                value.boxUVCoords = context.deserialize(json, double[].class);
                value.isBoxUV = true;
                return value;
            }
            if (json.isJsonObject()) {
                JsonObject obj = json.getAsJsonObject();
                // some exports wrap the faces under a "uv" key
                JsonElement inner = obj.get("uv");
                if (inner != null && inner.isJsonObject()) {
                    obj = inner.getAsJsonObject();
                }
                value.faceUV = context.deserialize(obj, UvFaces.class);
                value.isBoxUV = false;
                return value;
            }
            throw new JsonParseException("Cannot deserialize UvUnion: " + json);
        }
    }
}
