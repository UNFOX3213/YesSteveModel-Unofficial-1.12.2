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
 * Gson version of PolysEnum. In JSON this is the string "quad_list" / "tri_list".
 *
 * If not specifying vertex indices, arrays of data must be a list of tris or
 * quads, set by making this property either "tri_list" or "quad_list"
 */
@JsonAdapter(PolysEnum.Adapter.class)
public enum PolysEnum {

    QUAD_LIST,
    TRI_LIST;

    public String toValue() {
        switch (this) {
            case QUAD_LIST:
                return "quad_list";
            case TRI_LIST:
                return "tri_list";
        }
        return null;
    }

    public static PolysEnum forValue(String value) throws IOException {
        if (value == null) {
            throw new IOException("Cannot deserialize PolysEnum");
        }
        if (value.equals("quad_list")) return QUAD_LIST;
        if (value.equals("tri_list")) return TRI_LIST;
        throw new IOException("Cannot deserialize PolysEnum");
    }

    public static class Adapter implements JsonDeserializer<PolysEnum>, JsonSerializer<PolysEnum> {

        @Override
        public PolysEnum deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                throws JsonParseException {
            try {
                return PolysEnum.forValue(json.getAsString());
            } catch (Exception e) {
                throw new JsonParseException("Cannot deserialize PolysEnum: " + json, e);
            }
        }

        @Override
        public JsonElement serialize(PolysEnum src, Type typeOfSrc, JsonSerializationContext context) {
            return new JsonPrimitive(src.toValue());
        }
    }
}
