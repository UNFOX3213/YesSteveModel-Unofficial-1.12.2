package com.fox.ysmu.geckolib3.geo.raw.pojo;

import java.io.IOException;
import java.lang.reflect.Type;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;

/**
 * Gson version of FormatVersion. In JSON this is the string "1.12.0" / "1.14.0".
 * The original used Jackson's @JsonValue / @JsonCreator; here we use @JsonAdapter.
 */
@JsonAdapter(FormatVersion.Adapter.class)
public enum FormatVersion {

    VERSION_1_12_0,
    VERSION_1_14_0;

    public String toValue() {
        switch (this) {
            case VERSION_1_12_0:
                return "1.12.0";
            case VERSION_1_14_0:
                return "1.14.0";
        }
        return null;
    }

    public static FormatVersion forValue(String value) throws IOException {
        if (value == null) {
            throw new IOException("Cannot deserialize FormatVersion");
        }
        if (value.equals("1.12.0")) return VERSION_1_12_0;
        if (value.equals("1.14.0")) return VERSION_1_14_0;
        throw new IOException("Cannot deserialize FormatVersion");
    }

    public static class Adapter implements JsonDeserializer<FormatVersion>, JsonSerializer<FormatVersion> {

        @Override
        public FormatVersion deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                throws JsonParseException {
            try {
                return FormatVersion.forValue(json.getAsString());
            } catch (Exception e) {
                throw new JsonParseException("Cannot deserialize FormatVersion: " + json, e);
            }
        }

        @Override
        public JsonElement serialize(FormatVersion src, Type typeOfSrc, JsonSerializationContext context) {
            return new JsonPrimitive(src.toValue());
        }
    }
}
