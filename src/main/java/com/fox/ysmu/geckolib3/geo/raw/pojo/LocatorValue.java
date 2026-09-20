package com.fox.ysmu.geckolib3.geo.raw.pojo;

import java.lang.reflect.Type;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.JsonAdapter;

/**
 * Gson version of LocatorValue: the JSON value is either an array of numbers or
 * an object (LocatorClass). The original used a Jackson JsonDeserializer.
 */
@JsonAdapter(LocatorValue.Deserializer.class)
public class LocatorValue {

    public LocatorClass locatorClassValue;
    public double[] doubleArrayValue;

    public static class Deserializer implements JsonDeserializer<LocatorValue> {

        @Override
        public LocatorValue deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                throws JsonParseException {
            LocatorValue value = new LocatorValue();
            if (json == null || json.isJsonNull()) {
                return value;
            }
            if (json.isJsonArray()) {
                value.doubleArrayValue = context.deserialize(json, double[].class);
                return value;
            }
            if (json.isJsonObject()) {
                value.locatorClassValue = context.deserialize(json, LocatorClass.class);
                return value;
            }
            throw new JsonParseException("Cannot deserialize LocatorValue: " + json);
        }
    }
}
