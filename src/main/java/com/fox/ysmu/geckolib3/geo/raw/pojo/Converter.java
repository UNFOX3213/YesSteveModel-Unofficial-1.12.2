package com.fox.ysmu.geckolib3.geo.raw.pojo;

import java.io.IOException;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;

/**
 * Gson replacement for the original Jackson-based Converter.
 *
 * Why: the original required jackson-databind (+ jackson-core / jackson-annotations)
 * to be visible on the classpath. Forge 1.12.2 does not put those on the classpath,
 * which made the mod crash during preInit with:
 *
 *   NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
 *
 * Minecraft 1.12.2 already ships Gson (com.google.code.gson:gson:2.8.0), so we use
 * that instead and drop the Jackson dependency entirely.
 *
 * Behaviour notes:
 *  - Field naming: identical to the Jackson version, via @SerializedName.
 *  - "Either X or Y" JSON values (UvUnion / LocatorValue / PolysUnion) and the two
 *    string-backed enums (FormatVersion / PolysEnum) are handled by @JsonAdapter.
 *  - The original date/time helpers (OffsetDateTime / OffsetTime) were unused by the
 *    rest of the mod and are intentionally not carried over; parseDateTimeString and
 *    parseTimeString are kept as thin ISO-8601 wrappers for API compatibility.
 */
public class Converter {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping()
            .create();

    public static java.time.OffsetDateTime parseDateTimeString(String str) {
        return java.time.OffsetDateTime.parse(str);
    }

    public static java.time.OffsetTime parseTimeString(String str) {
        return java.time.OffsetTime.parse(str);
    }

    public static RawGeoModel fromJsonString(String json) throws IOException {
        if (json == null) {
            throw new IOException("Cannot deserialize RawGeoModel: input was null");
        }
        try {
            RawGeoModel model = GSON.fromJson(json, RawGeoModel.class);
            if (model == null) {
                throw new IOException("Cannot deserialize RawGeoModel: input produced null");
            }
            return model;
        } catch (JsonSyntaxException e) {
            throw new IOException("Cannot deserialize RawGeoModel: " + e.getMessage(), e);
        }
    }

    public static String toJsonString(RawGeoModel obj) {
        return GSON.toJson(obj, RawGeoModel.class);
    }
}
