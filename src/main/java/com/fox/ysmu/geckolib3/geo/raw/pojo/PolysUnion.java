package com.fox.ysmu.geckolib3.geo.raw.pojo;

import java.lang.reflect.Type;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.JsonAdapter;

/**
 * Gson version of PolysUnion: the JSON value is either a string ("tri_list" /
 * "quad_list") or an array of numbers. The original used a Jackson JsonDeserializer.
 */
@JsonAdapter(PolysUnion.Deserializer.class)
public class PolysUnion {

    public double[][][] doubleArrayArrayArrayValue;
    public PolysEnum enumValue;

    public static class Deserializer implements JsonDeserializer<PolysUnion> {

        @Override
        public PolysUnion deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                throws JsonParseException {
            PolysUnion value = new PolysUnion();
            if (json == null || json.isJsonNull()) {
                return value;
            }
            if (json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
                String string = json.getAsString();
                try {
                    value.enumValue = PolysEnum.forValue(string);
                } catch (Exception ignored) {
                    // ignored, same as the original implementation
                }
                return value;
            }
            if (json.isJsonArray()) {
                value.doubleArrayArrayArrayValue = context.deserialize(json, double[][][].class);
                return value;
            }
            throw new JsonParseException("Cannot deserialize PolysUnion: " + json);
        }
    }
}
