package com.fox.ysmu.ysm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Decoder for the <b>YSGP v3</b> ("new format") {@code .ysm} model container, ported from the
 * author's {@code YSMParserV3} (plus the {@code legacyV1} binary layout used by {@code <format> 1}).
 *
 * <h2>Container layout</h2>
 * <pre>
 *   [0 .. headerLen)              UTF-8 text header, starts with BOM + "YSGP"
 *   [headerLen]                   0x00 terminator
 *   [headerLen+1 .. +5)           crypto version, LE32, must be 3
 *   [.. size-64)                  encrypted payload
 *   [size-64 .. size-32)          key   (32 bytes)
 *   [size-32 .. size-8)           iv    (24 bytes)
 *   [size-8  .. size)             CityHash64WithSeed(file[0..size-8]) (LE64)
 * </pre>
 * The payload is unwrapped with modified XChaCha20 (keyed per block from a CityHash) followed by an
 * MT19937-64 keystream XOR, then decompressed from a modified Zstandard frame.
 *
 * <h2>Scope</h2>
 * The {@code legacyV1} payload layout ({@code format < 4}) is implemented. The {@code legacyV15}
 * (4..15) and {@code modern} (&gt;15) layouts share this container and crypto but use a different
 * binary body; they are reported as unsupported rather than mis-parsed.
 */
public final class YsmV3Parser {

    private static final float DEG = (float) (180.0 / Math.PI);

    private static final int KEY_SIZE = 32;
    private static final int IV_SIZE = 24;
    private static final int TAIL_SIZE = KEY_SIZE + IV_SIZE + 8;

    private static final String MODEL_EXT = ".json";
    private static final String ANIM_EXT = ".animation.json";

    /** Mod-facing artifact name -> file bytes. */
    private final Map<String, byte[]> outputs = new LinkedHashMap<>();

    private final int format;

    private YsmV3Parser(int format) {
        this.format = format;
    }

    // ------------------------------------------------------------------ entry point

    /**
     * Decrypts and decodes a v3 {@code .ysm} file.
     *
     * @return a map of mod-facing file names ({@code main.json}, {@code arm.json},
     *         {@code *.animation.json}, {@code *.png}, ...) to their decoded bytes
     * @throws IOException if the file is not a well-formed v3 container
     */
    public static Map<String, byte[]> parse(byte[] fileData) throws IOException {
        if (fileData.length < 8 + IV_SIZE + KEY_SIZE + 8) {
            throw new IOException("YSM v3 file is too small: " + fileData.length + " bytes");
        }
        if (!(fileData[0] == (byte) 0xEF && fileData[1] == (byte) 0xBB && fileData[2] == (byte) 0xBF
                && fileData[3] == 'Y' && fileData[4] == 'S' && fileData[5] == 'G' && fileData[6] == 'P')) {
            throw new IOException("Not a YSM v3 file (missing UTF-8 BOM + YSGP magic)");
        }

        int headerLen = 0;
        while (headerLen < fileData.length && fileData[headerLen] != 0) {
            headerLen++;
        }
        if (headerLen >= fileData.length) {
            throw new IOException("YSM v3 header is not NUL-terminated");
        }

        String headerText = new String(fileData, 0, headerLen, java.nio.charset.StandardCharsets.UTF_8);
        int fmt = extractFormatFromHeader(headerText);

        int payloadStart = headerLen + 1;
        if (payloadStart + 4 > fileData.length - TAIL_SIZE) {
            throw new IOException("YSM v3 payload is truncated");
        }
        int crypto = readLe32(fileData, payloadStart);
        if (crypto != 3) {
            throw new IOException("Unsupported YSM v3 crypto version: " + crypto);
        }
        payloadStart += 4;

        int tailOffset = fileData.length - TAIL_SIZE;
        byte[] key = Arrays.copyOfRange(fileData, tailOffset, tailOffset + KEY_SIZE);
        byte[] iv = Arrays.copyOfRange(fileData, tailOffset + KEY_SIZE, tailOffset + KEY_SIZE + IV_SIZE);
        long storedFileHash = readLe64(fileData, tailOffset + KEY_SIZE + IV_SIZE);

        // The stored hash covers everything except its own 8 bytes, key and IV included.
        long actualFileHash = YsmCityHash64.cityHash64WithSeed(
                fileData, 0, fileData.length - 8, YsmV3Crypto.SEED_FILE_VERIFICATION);
        if (actualFileHash != storedFileHash) {
            throw new IOException(String.format(
                    "YSM v3 integrity check failed: expected 0x%016X but computed 0x%016X",
                    storedFileHash, actualFileHash));
        }

        int payloadLen = tailOffset - payloadStart;
        byte[] chacha = YsmV3Crypto.modifiedChaChaDecrypt(
                fileData, payloadStart, payloadLen, key, 0, iv, 0, YsmV3Crypto.SEED_RES_VERIFICATION);
        byte[] xored = YsmV3Crypto.mt19937XorDecrypt(chacha, 0, chacha.length, key, 0, iv, 0);

        // First two bytes are a nonce length (masked to 10 bits); the real payload follows it.
        if (xored.length < 2) {
            throw new IOException("YSM v3 decrypted payload is truncated");
        }
        int nonceLen = ((xored[0] & 0xFF) | ((xored[1] & 0xFF) << 8)) & 0x3FF;
        if (2 + nonceLen > xored.length) {
            throw new IOException("YSM v3 nonce length " + nonceLen + " exceeds payload");
        }
        byte[] compressed = Arrays.copyOfRange(xored, 2 + nonceLen, xored.length);

        byte[] decompressed = YsmZstdCodec.decompressWashed(compressed);

        YsmV3Parser parser = new YsmV3Parser(fmt);
        parser.deserialize(decompressed);
        parser.normaliseAnimationAliases();
        return parser.outputs;
    }

    /**
     * 移植版 {@code AnimationRegister.registerAnimationState()} 里硬编码的**全部**标准动画名 ——
     * 也就是 1.12.2 版真正会去播放的那些名字。别名归一化只会往这些槽位里填东西。
     *
     * <p>
     * 注意 {@code climb}/{@code climbing}、{@code sneak}/{@code sneaking}、
     * {@code swim}/{@code swim_stand}、{@code ride}/{@code ride_pig} 这类前缀关系，
     * 由 {@link #mentionsControllerFlag} 的「右侧不得再接标识符字符」规则区分。
     */
    private static final String[] STANDARD_ANIMATIONS = {
        "idle", "walk", "run", "sneak", "sneaking", "jump",
        "climb", "climbing", "swim", "swim_stand", "fly", "elytra_fly",
        "death", "sleep", "attacked",
        "ride", "ride_pig", "boat", "sit"
    };

    /**
     * 新版模型把动画放在自定义名字下（多为中文），并用 Bedrock 风格的
     * {@code animation_controllers} 状态机驱动；而 1.12.2 移植版只认硬编码的英文标准名
     * （walk / run / idle / ...），于是它播放的是那些空壳槽位，走动、跑步完全没有动作。
     *
     * <p>
     * 状态机本身与移植版无关，但它把「标准状态 -> 实际动画名」这层对应关系写得很明确，
     * 所以在解析期就把它翻译出来，并把实际动画的内容复制到空的标准槽位。
     * 只填空槽位，已经有内容的模型（绝大多数老模型）完全不受影响。
     */
    private void normaliseAnimationAliases() {
        Map<String, String> alias = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : outputs.entrySet()) {
            if (!entry.getKey().endsWith(".json") || entry.getValue() == null) {
                continue;
            }
            JsonObject root;
            try {
                JsonElement parsed = new com.google.gson.JsonParser().parse(
                    new String(entry.getValue(), java.nio.charset.StandardCharsets.UTF_8));
                if (!parsed.isJsonObject()) {
                    continue;
                }
                root = parsed.getAsJsonObject();
            } catch (RuntimeException ex) {
                continue; // 不是 JSON 或解析失败：与动画无关
            }
            if (root.has("animation_controllers") && root.get("animation_controllers").isJsonObject()) {
                collectControllerAliases(root.getAsJsonObject("animation_controllers"), alias);
            }
        }
        if (alias.isEmpty()) {
            return;
        }
        for (String fileName : new String[] { "main.animation.json", "arm.animation.json" }) {
            byte[] animationJson = outputs.get(fileName);
            if (animationJson != null) {
                outputs.put(fileName, applyAnimationAliases(animationJson, alias));
            }
        }
    }

    /** 从状态机里读出 标准名 -> 实际动画名。 */
    private static void collectControllerAliases(JsonObject controllers, Map<String, String> alias) {
        for (Map.Entry<String, JsonElement> entry : controllers.entrySet()) {
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            JsonObject controller = entry.getValue().getAsJsonObject();
            if (!controller.has("states") || !controller.get("states").isJsonObject()) {
                continue;
            }
            JsonObject states = controller.getAsJsonObject("states");

            // 初始状态就是待机
            if (controller.has("initial_state") && controller.get("initial_state").isJsonPrimitive()) {
                String idle = firstAnimationOf(states, controller.get("initial_state").getAsString());
                if (idle != null) {
                    alias.putIfAbsent("idle", idle);
                }
            }

            // 状态在条件 ctrl.X 成立时跳过去，它绑定的第一个动画就是 X 该播的动画
            for (Map.Entry<String, JsonElement> stateEntry : states.entrySet()) {
                if (!stateEntry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject state = stateEntry.getValue().getAsJsonObject();
                if (!state.has("transitions") || !state.get("transitions").isJsonArray()) {
                    continue;
                }
                for (JsonElement transition : state.getAsJsonArray("transitions")) {
                    if (!transition.isJsonObject()) {
                        continue;
                    }
                    for (Map.Entry<String, JsonElement> target : transition.getAsJsonObject().entrySet()) {
                        if (!target.getValue().isJsonPrimitive()) {
                            continue;
                        }
                        String condition = target.getValue().getAsString();
                        String animation = firstAnimationOf(states, target.getKey());
                        if (animation == null) {
                            continue;
                        }
                        for (String standard : STANDARD_ANIMATIONS) {
                            if (mentionsControllerFlag(condition, standard)) {
                                alias.putIfAbsent(standard, animation);
                            }
                        }
                    }
                }
            }
        }
    }

    private static String firstAnimationOf(JsonObject states, String stateName) {
        if (!states.has(stateName) || !states.get(stateName).isJsonObject()) {
            return null;
        }
        JsonObject state = states.getAsJsonObject(stateName);
        if (!state.has("animations") || !state.get("animations").isJsonArray()) {
            return null;
        }
        JsonArray animations = state.getAsJsonArray("animations");
        if (animations.size() == 0) {
            return null;
        }
        JsonElement first = animations.get(0);
        return first.isJsonPrimitive() ? first.getAsString() : null;
    }

    /**
     * 判断条件里是否**肯定**地用到了 {@code ctrl.X}。
     *
     * <p>
     * 否定形式不能算：{@code {"静止":"!ctrl.walk"}} 的意思是「不走路的时侯切回静止」，
     * 目标状态 {@code 静止} 的动画（待机）并不是 walk 该播的东西。只有肯定形式
     * {@code {"移动":"ctrl.walk"}} 才说明 {@code 移动} 状态绑定的就是 walk 的动画。
     *
     * <p>
     * 另外 {@code ctrl.sneak} 也出现在 {@code ctrl.sneaking} 里，所以匹配到的位置右边不能
     * 再接标识符字符；否定号还可能被括号隔开，例如 {@code !(ctrl.sneak)}。
     */
    private static boolean mentionsControllerFlag(String condition, String standard) {
        String needle = "ctrl." + standard;
        int from = 0;
        while (true) {
            int index = condition.indexOf(needle, from);
            if (index < 0) {
                return false;
            }
            int end = index + needle.length();
            boolean rightOk = end >= condition.length() || !isIdentifierChar(condition.charAt(end));
            if (rightOk && !isNegated(condition, index)) {
                return true;
            }
            from = index + 1;
        }
    }

    /** 向左跳过左括号，看是不是紧跟一个 {@code !}。 */
    private static boolean isNegated(String condition, int index) {
        int i = index - 1;
        while (i >= 0 && condition.charAt(i) == '(') {
            i--;
        }
        return i >= 0 && condition.charAt(i) == '!';
    }

    private static boolean isIdentifierChar(char c) {
        return c == '_' || c == '.'
            || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    /** 把实际动画的内容复制到空的标准槽位；已有内容的槽位一律不动。 */
    private static byte[] applyAnimationAliases(byte[] animationJsonBytes, Map<String, String> alias) {
        JsonObject root;
        try {
            JsonElement parsed = new com.google.gson.JsonParser().parse(
                new String(animationJsonBytes, java.nio.charset.StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                return animationJsonBytes;
            }
            root = parsed.getAsJsonObject();
        } catch (RuntimeException ex) {
            return animationJsonBytes;
        }
        if (!root.has("animations") || !root.get("animations").isJsonObject()) {
            return animationJsonBytes;
        }
        JsonObject animations = root.getAsJsonObject("animations");

        boolean changed = false;
        for (Map.Entry<String, String> entry : alias.entrySet()) {
            String standard = entry.getKey();
            String actual = entry.getValue();
            if (standard.equals(actual) || !animations.has(actual)) {
                continue;
            }
            if (animations.has(standard) && animationHasBones(animations.get(standard))) {
                continue; // 槽位已经有内容，绝不覆盖
            }
            JsonElement source = animations.get(actual);
            if (!animationHasBones(source)) {
                continue;
            }
            // 直接挂同一个节点即可：这里之后马上会把整棵树序列化出去
            animations.add(standard, source);
            changed = true;
        }
        if (!changed) {
            return animationJsonBytes;
        }
        return root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean animationHasBones(JsonElement animation) {
        if (animation == null || !animation.isJsonObject()) {
            return false;
        }
        JsonObject object = animation.getAsJsonObject();
        if (!object.has("bones") || !object.get("bones").isJsonObject()) {
            return false;
        }
        return object.getAsJsonObject("bones").size() > 0;
    }

    private static int extractFormatFromHeader(String headerData) throws IOException {
        int pos = headerData.indexOf("<format>");
        if (pos < 0) {
            throw new IOException("YSM v3 header has no <format> entry");
        }
        pos += 8;
        while (pos < headerData.length() && (headerData.charAt(pos) == ' ' || headerData.charAt(pos) == '\t')) {
            pos++;
        }
        int end = pos;
        while (end < headerData.length() && headerData.charAt(end) >= '0' && headerData.charAt(end) <= '9') {
            end++;
        }
        if (end == pos) {
            throw new IOException("YSM v3 <format> value is not numeric");
        }
        return Integer.parseInt(headerData.substring(pos, end));
    }

    private static int readLe32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static long readLe64(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24)
                | ((b[off + 4] & 0xFFL) << 32)
                | ((b[off + 5] & 0xFFL) << 40)
                | ((b[off + 6] & 0xFFL) << 48)
                | ((b[off + 7] & 0xFFL) << 56);
    }

    // ------------------------------------------------------------------ body dispatch

    private void deserialize(byte[] data) throws IOException {
        YsmByteReader r = new YsmByteReader(data);
        int version = r.readInt() & 0xFFFFFFFF;
        if (version != format) {
            throw new IOException("YSM v3 declared <format> " + format + " but body says " + version);
        }
        if (format < 4) {
            deserializeLegacyV1(r);
        } else if (format <= 15) {
            deserializeLegacyV15(r);
        } else {
            deserializeModern(r);
        }
    }

    // ------------------------------------------------------------------ legacyV1 layout

    private void deserializeLegacyV1(YsmByteReader r) throws IOException {
        long skip = r.readVarint();
        r.offset += (int) skip;

        List<Long> modelIds = new ArrayList<>();
        long modelCount = r.readVarint();
        for (long i = 0; i < modelCount; i++) {
            long modelId = r.readVarint();
            modelIds.add(modelId);
            r.expectVarint(1, "model section marker");
            byte[] model = parseModels(r);
            outputs.put(modelName(modelId) + MODEL_EXT, model);
        }

        List<Long> animIds = new ArrayList<>();
        long animCount = r.readVarint();
        for (long i = 0; i < animCount; i++) {
            long animId = r.readVarint();
            animIds.add(animId);
            r.readVarint(); // unknown, not validated upstream either
            byte[] anim = parseAnimations(r);
            outputs.put(animationName(animId) + ANIM_EXT, anim);
        }

        long textureCount = r.readVarint();
        for (long i = 0; i < textureCount; i++) {
            String textureName = r.readString();
            boolean isArrow = "/ARROW\\".equals(textureName);
            if (isArrow) {
                textureName = "arrow";
            }
            if (format < 4) {
                r.expectVarint(1, "texture marker");
            }
            byte[] rgba = r.readByteSequence();
            int width = (int) r.readVarint();
            int height = (int) r.readVarint();
            // The 1.12.2 mod has no arrow model, so keep only player textures. Everything that
            // reaches the output under a ".png" key becomes a candidate for the model's default
            // texture, so unrelated images must not be emitted here.
            if (!isArrow) {
                putTexture(textureName, encodeRgbaToPng(rgba, width, height));
            }
        }

        // The trailing id->hash tables are consumed for completeness; the hash is only used to
        // name files when exporting to a directory, which the mod does not need.
        long modelTable = r.readVarint();
        for (long i = 0; i < modelTable; i++) {
            r.readVarint();
            r.readString();
        }
        long animTable = r.readVarint();
        for (long i = 0; i < animTable; i++) {
            r.readVarint();
            r.readString();
        }
        long textureTable = r.readVarint();
        for (long i = 0; i < textureTable; i++) {
            r.readString();
            r.readString();
        }
    }

    private static String modelName(long id) throws IOException {
        if (id == 1) {
            return "main";
        }
        if (id == 2) {
            return "arm";
        }
        if (id == 3) {
            return "arrow";
        }
        throw new IOException("Unknown legacyV1 model id: " + id);
    }

    private static String animationName(long id) throws IOException {
        switch ((int) id) {
            case 1: return "main";
            case 2: return "arm";
            case 3: return "extra";
            case 4: return "tac";
            case 5: return "arrow";
            case 6: return "carryon";
            case 7: return "parcool";
            case 8: return "swem";
            case 9: return "slashblade";
            case 10: return "tlm";
            case 11: return "fp.arm";
            case 12: return "immersive_melodies";
            case 13: return "iss";
            default: throw new IOException("Unknown legacyV1 animation id: " + id);
        }
    }

    private static String pngName(String textureName) {
        if (textureName.length() >= 4 && textureName.regionMatches(true, textureName.length() - 4, ".png", 0, 4)) {
            return textureName;
        }
        return textureName + ".png";
    }

    /**
     * Adds a player texture to the output.
     * <p>
     * The mod turns every {@code .png} key into {@code new ResourceLocation(ns, modelId + "/" + key)},
     * and Minecraft 1.12.2 only accepts {@code [a-z0-9/._-]} in a resource path. A name with an
     * uppercase letter, a space or a non-ASCII character makes that constructor throw, which aborts
     * texture registration for the whole model and renders it untextured ("white model").
     */
    private void putTexture(String rawName, byte[] data) {
        outputs.put(safeResourcePath(pngName(rawName)), data);
    }

    /** Lowercases and replaces anything outside {@code [a-z0-9/._-]} so the name is usable as a path. */
    private static String safeResourcePath(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '-' || c == '.' || c == '/'
                    || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (c >= 'A' && c <= 'Z') {
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ legacyV15 layout (format 4..15)

    private void deserializeLegacyV15(YsmByteReader r) throws IOException {
        long skip = r.readVarint();
        r.offset += (int) skip;

        long modelCount = r.readVarint();
        for (long i = 0; i < modelCount; i++) {
            long modelId = r.readVarint();
            r.readVarint(); // unknown
            byte[] model = parseModels(r);
            outputs.put(modelName(modelId) + MODEL_EXT, model);
        }

        long animCount = r.readVarint();
        for (long i = 0; i < animCount; i++) {
            long animId = r.readVarint();
            r.readVarint(); // unknown
            byte[] anim = parseAnimations(r);
            outputs.put(animationNameV15(animId) + ANIM_EXT, anim);
        }

        if (format > 9) {
            long controllerCount = r.readVarint();
            for (long i = 0; i < controllerCount; i++) {
                String controllerName;
                if (format <= 15) {
                    controllerName = "controller";
                    r.readVarint();
                } else {
                    controllerName = r.readString();
                    r.readString(); // hash
                }
                outputs.put(controllerName + ".json", parseAnimationControllers(r));
            }

            long controllerTable = r.readVarint();
            for (long i = 0; i < controllerTable; i++) {
                r.readString();
                r.readString();
            }
        }

        long textureCount = r.readVarint();
        for (long i = 0; i < textureCount; i++) {
            String textureName = r.readString();
            boolean isArrow = "/ARROW\\".equals(textureName);
            if (isArrow) {
                textureName = "arrow";
            }
            // legacyV15 stores raw RGBA and expects the reader to encode a PNG.
            byte[] rgba = r.readByteSequence();
            int width = (int) r.readVarint();
            int height = (int) r.readVarint();
            if (!isArrow) {
                putTexture(textureName, encodeRgbaToPng(rgba, width, height));
            }

            long subTextureCount = r.readVarint();
            for (long j = 0; j < subTextureCount; j++) {
                r.readVarint(); // specular type: normal / specular render layer
                r.readByteSequence();
                r.readVarint(); // width
                r.readVarint(); // height
                // Normal/specular maps are not used by the 1.12.2 renderer, so they are consumed
                // but deliberately not emitted: emitting them would let them be picked as the
                // model's default texture.
            }
        }

        if (format > 9) {
            parseSoundFiles(r);
            long soundTable = r.readVarint();
            for (long i = 0; i < soundTable; i++) {
                r.readString();
                r.readString();
            }
        }

        long extraTextureCount = r.readVarint();
        for (long i = 0; i < extraTextureCount; i++) {
            // Avatar portraits: consumed but not emitted. The 1.12.2 mod has no avatar support, and
            // avatar names are frequently not valid ResourceLocation paths (uppercase / CJK), which
            // would make texture registration throw and leave the whole model untextured.
            r.readString();
            r.readByteSequence();
            r.readVarint();
            r.readVarint();
        }

        long modelTable = r.readVarint();
        for (long i = 0; i < modelTable; i++) {
            r.readVarint();
            r.readString();
        }

        long animTable = r.readVarint();
        for (long i = 0; i < animTable; i++) {
            r.readVarint();
            r.readString();
        }

        long textureTable = r.readVarint();
        for (long i = 0; i < textureTable; i++) {
            r.readString();
            r.readString();
            long subTextureCount = r.readVarint();
            for (long j = 0; j < subTextureCount; j++) {
                r.readVarint();
                r.readString();
            }
        }

        parseYsmJson(r);
    }

    /** Animation id -> name for the legacyV15 / modern layouts (differs from legacyV1 for 11/13). */
    private static String animationNameV15(long id) throws IOException {
        switch ((int) id) {
            case 1: return "main";
            case 2: return "arm";
            case 3: return "extra";
            case 4: return "tac";
            case 5: return "arrow";
            case 6: return "carryon";
            case 7: return "parcool";
            case 8: return "swem";
            case 9: return "slashblade";
            case 10: return "tlm";
            case 11: return "fp_arm";
            case 12: return "immersive_melodies";
            case 13: return "irons_spell_books";
            default: throw new IOException("Unknown legacyV15 animation id: " + id);
        }
    }

    // ------------------------------------------------------------------ modern layout (format > 15)

    private void deserializeModern(YsmByteReader r) throws IOException {
        parseSoundFiles(r);
        parseFunctionFiles(r);
        parseLanguageFiles(r);

        if (format < 26) {
            long subEntityCount = r.readVarint();
            for (long i = 0; i < subEntityCount; i++) {
                parseSubEntity(r, "SubEntity", i);
            }
            r.readVarint(); // footer flag
        } else {
            long vehicles = r.readVarint();
            for (long i = 0; i < vehicles; i++) {
                parseSubEntity(r, "vehicle", i);
            }
            long projectiles = r.readVarint();
            for (long i = 0; i < projectiles; i++) {
                parseSubEntity(r, "projectiles", i);
            }
        }

        r.expectVarint(1, "modern section marker");

        long animCount = r.readVarint();
        for (long i = 0; i < animCount; i++) {
            long animId = r.readVarint();
            byte[] anim = parseAnimations(r);
            outputs.put(animationNameV15(animId) + ANIM_EXT, anim);
        }

        long controllerCount = r.readVarint();
        for (long i = 0; i < controllerCount; i++) {
            String controllerName;
            if (format <= 15) {
                controllerName = "controller";
                r.readVarint();
            } else {
                controllerName = r.readString();
                r.readString(); // hash
            }
            outputs.put(controllerName + ".json", parseAnimationControllers(r));
        }

        parseTextureFiles(r);

        long modelCount = r.readVarint();
        for (long i = 0; i < modelCount; i++) {
            long modelId = r.readVarint();
            byte[] model = parseModels(r);
            if (modelId == 1) {
                outputs.put("main" + MODEL_EXT, model);
            } else if (modelId == 2) {
                outputs.put("arm" + MODEL_EXT, model);
            } else {
                throw new IOException("Unknown modern model id: " + modelId);
            }
        }

        parseYsmJson(r);
    }

    /**
     * One vehicle / projectile / sub-entity block. Format 26 keeps the name in the header, later
     * formats store it in a footer loop that may hold several names sharing one model.
     */
    private void parseSubEntity(YsmByteReader r, String categoryName, long index) throws IOException {
        String subModuleName = "";
        if (format <= 26) {
            subModuleName = r.readString();
        }

        byte[] anim = null;
        if (r.readVarint() != 0) {
            anim = parseAnimations(r);
        }

        byte[] controller = null;
        boolean hasController = r.readVarint() != 0;
        if (hasController) {
            r.readString(); // controller hash
            controller = parseAnimationControllers(r);
        }

        parseSpecialImage(r); // base texture: not used by the 1.12.2 renderer
        r.readVarint(); // uv width
        r.readVarint(); // uv height
        r.readVarint(); // uv image format
        r.readVarint(); // uv unknown (usually 1)

        long subTextureCount = r.readVarint();
        for (long i = 0; i < subTextureCount; i++) {
            r.readVarint(); // specular type
            parseSpecialImage(r);
            r.readVarint(); // width
            r.readVarint(); // height
            r.readVarint(); // image format
            r.readVarint(); // unknown
        }

        byte[] model = parseModels(r);

        if (format > 26) {
            long subModels = r.readVarint();
            for (long j = 0; j < subModels; j++) {
                storeSubEntity(r.readString(), categoryName, model, anim, hasController, controller);
            }
            return;
        }

        storeSubEntity(subModuleName, categoryName, model, anim, hasController, controller);
    }

    /**
     * Sub-entity (vehicle / projectile) models are kept for completeness, but their textures are
     * deliberately dropped: the 1.12.2 mod only renders the player's main/arm models, and every
     * {@code .png} reaching the output becomes a candidate for the player's default texture.
     */
    private void storeSubEntity(String rawName, String categoryName, byte[] model,
                                byte[] anim, boolean hasController, byte[] controller) {
        String name = rawName;
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(colon + 1);
        }
        if ("main".equals(name) || "arm".equals(name)) {
            return; // never shadow the player's own models
        }

        outputs.put(name + MODEL_EXT, model);
        if (anim != null) {
            outputs.put(categoryName + "/" + name + ANIM_EXT, anim);
        }
        if (hasController && controller != null) {
            outputs.put(categoryName + "/" + name + ".json", controller);
        }
    }

    // ------------------------------------------------------------------ shared block readers

    private void parseSoundFiles(YsmByteReader r) throws IOException {
        long count = r.readVarint();
        for (long i = 0; i < count; i++) {
            String name = r.readString();
            if (format > 15) {
                r.readString(); // hash
            }
            byte[] data = r.readByteSequence();
            outputs.put(name.endsWith(".ogg") ? name : name + ".ogg", data);
        }
    }

    private void parseFunctionFiles(YsmByteReader r) throws IOException {
        long count = r.readVarint();
        for (long i = 0; i < count; i++) {
            String name = r.readString();
            r.readString(); // hash
            byte[] data = r.readByteSequence();
            outputs.put(name.endsWith(".molang") ? name : name + ".molang", data);
        }
    }

    private void parseLanguageFiles(YsmByteReader r) throws IOException {
        long count = r.readVarint();
        for (long i = 0; i < count; i++) {
            String name = r.readString();
            r.readString(); // hash

            JsonObject nodes = new JsonObject();
            long nodeCount = r.readVarint();
            for (long j = 0; j < nodeCount; j++) {
                String key = r.readString();
                nodes.addProperty(key, r.readString());
            }
            outputs.put(name.endsWith(".json") ? name : name + ".json",
                    nodes.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** Reads a state-machine animation controller and rebuilds the Bedrock-style JSON. */
    private byte[] parseAnimationControllers(YsmByteReader r) throws IOException {
        JsonObject controllers = new JsonObject();

        long controllerCount = r.readVarint();
        for (long c = 0; c < controllerCount; c++) {
            String controllerName = r.readString();
            JsonObject controllerData = new JsonObject();

            String initialState = r.readString();
            if (!initialState.isEmpty()) {
                controllerData.addProperty("initial_state", initialState);
            }

            JsonObject states = new JsonObject();
            long stateCount = r.readVarint();
            for (long i = 0; i < stateCount; i++) {
                String stateName = r.readString();
                JsonObject state = new JsonObject();

                long animSize = r.readVarint();
                if (animSize > 0) {
                    JsonArray animArray = new JsonArray();
                    for (long j = 0; j < animSize; j++) {
                        String ak = r.readString();
                        String av = r.readString();
                        if (av.isEmpty()) {
                            animArray.add(ak);
                        } else {
                            JsonObject item = new JsonObject();
                            item.addProperty(ak, av);
                            animArray.add(item);
                        }
                    }
                    state.add("animations", animArray);
                }

                long transitionSize = r.readVarint();
                if (transitionSize > 0) {
                    JsonArray transitions = new JsonArray();
                    for (long j = 0; j < transitionSize; j++) {
                        String tk = r.readString();
                        String tv = r.readString();
                        JsonObject item = new JsonObject();
                        item.addProperty(tk, tv);
                        transitions.add(item);
                    }
                    state.add("transitions", transitions);
                }

                long onEntryCount = r.readVarint();
                if (onEntryCount > 0) {
                    JsonArray onEntry = new JsonArray();
                    for (long j = 0; j < onEntryCount; j++) {
                        onEntry.add(r.readString());
                    }
                    state.add("on_entry", onEntry);
                }

                long onExitCount = r.readVarint();
                if (onExitCount > 0) {
                    JsonArray onExit = new JsonArray();
                    for (long j = 0; j < onExitCount; j++) {
                        onExit.add(r.readString());
                    }
                    state.add("on_exit", onExit);
                }

                if (r.readVarint() != 0) {
                    state.addProperty("blend_transition", r.readFloat());
                } else {
                    long blendCount = r.readVarint();
                    if (blendCount > 0) {
                        JsonObject blends = new JsonObject();
                        for (long j = 0; j < blendCount; j++) {
                            // JSON object keys are strings, so the float key is stringified the same
                            // way the reference implementation does (std::to_string).
                            float key = r.readFloat();
                            float value = r.readFloat();
                            blends.addProperty(defaultFloat(key), value);
                        }
                        state.add("blend_transitions", blends);
                    }
                }

                if (r.readVarint() != 0) {
                    state.addProperty("blend_via_shortest_path", true);
                }

                // Absent in format 26, present from 28 onwards.
                if (format > 26) {
                    long soundCount = r.readVarint();
                    if (soundCount > 0) {
                        JsonArray soundEffects = new JsonArray();
                        for (long j = 0; j < soundCount; j++) {
                            JsonObject item = new JsonObject();
                            item.addProperty("effect", r.readString());
                            soundEffects.add(item);
                        }
                        state.add("sound_effects", soundEffects);
                    }
                }

                states.add(stateName, state);
            }

            controllerData.add("states", states);
            controllers.add(controllerName, controllerData);
        }

        JsonObject root = new JsonObject();
        root.addProperty("format_version", "1.19.0");
        root.add("animation_controllers", controllers);
        return root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Modern-layout texture table: the payload is an encoded image that may need transcoding. */
    private void parseTextureFiles(YsmByteReader r) throws IOException {
        long count = r.readVarint();
        for (long i = 0; i < count; i++) {
            String name = r.readString();
            r.readString(); // hash
            byte[] imageData = r.readByteSequence();
            int declaredWidth = (int) r.readVarint();
            int declaredHeight = (int) r.readVarint();
            r.readVarint(); // image format code (1=BMP, 2=PNG, 3=JPEG, 4=WEBP, 5=AVIF)
            r.readVarint(); // unknown flag

            long subTextureCount = r.readVarint();
            for (long j = 0; j < subTextureCount; j++) {
                r.readVarint(); // specular type: normal / specular render layer
                parseSpecialImage(r);
                r.readVarint(); // width
                r.readVarint(); // height
                r.readVarint(); // image format
                r.readVarint(); // unknown flag
            }

            putTexture(name, toModReadableImage(name, imageData, declaredWidth, declaredHeight));
        }
    }

    /**
     * Makes a stored texture readable by the mod's loader.
     * <p>
     * {@code OuterFileTexture} decodes textures with {@code ImageIO.read}, and the Java 8 runtime
     * the game uses has no WebP support. YSGP v3 packages may store textures as WebP (VP8L), so a
     * WebP blob is transcoded to PNG here; everything ImageIO already understands passes through.
     *
     * @throws IOException if the image cannot be made readable
     */
    private static byte[] toModReadableImage(String name, byte[] data, int declaredWidth, int declaredHeight)
            throws IOException {
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return data;
        }
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return data; // JPEG
        }
        if (data.length >= 2 && data[0] == 'B' && data[1] == 'M') {
            return data; // BMP
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            java.awt.image.BufferedImage image;
            try (java.io.InputStream in = new java.io.ByteArrayInputStream(data)) {
                image = net.burningtnt.webp.awt.AWTImageLoader.decode(in);
            }
            if (declaredWidth > 0 && declaredHeight > 0
                    && (image.getWidth() != declaredWidth || image.getHeight() != declaredHeight)) {
                throw new IOException("WebP texture " + name + " decoded to " + image.getWidth() + "x"
                        + image.getHeight() + " but the package declares " + declaredWidth + "x" + declaredHeight);
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            if (!javax.imageio.ImageIO.write(image, "png", out)) {
                throw new IOException("No PNG encoder available for WebP texture " + name);
            }
            return out.toByteArray();
        }
        // Unknown container: hand it through and let the mod's loader decide.
        return data;
    }

    private byte[] parseSpecialImage(YsmByteReader r) throws IOException {
        r.readString(); // hash
        return r.readByteSequence();
    }

    // ------------------------------------------------------------------ package metadata (ysm.json)

    /**
     * Reads the trailing model-package metadata. The decoded {@code ysm.json} is exposed for
     * reference; the mod itself only consumes the model/animation/texture entries.
     */
    private void parseYsmJson(YsmByteReader r) throws IOException {
        r.readString(); // package sha256

        long isNewVersion = r.readVarint();
        if (isNewVersion == 0) {
            return;
        }

        if (format <= 15) {
            r.readVarint();
        }

        JsonObject metadata = new JsonObject();
        metadata.addProperty("name", r.readString());
        metadata.addProperty("tips", r.readString());

        JsonObject license = new JsonObject();
        license.addProperty("type", r.readString());
        license.addProperty("desc", r.readString());
        metadata.add("license", license);

        long authorCount = r.readVarint();
        if (authorCount > 0) {
            JsonArray authors = new JsonArray();
            for (long i = 0; i < authorCount; i++) {
                JsonObject author = new JsonObject();
                String authorName = r.readString();
                author.addProperty("name", authorName);
                author.addProperty("role", r.readString());

                long contactCount = r.readVarint();
                if (contactCount > 0) {
                    JsonObject contacts = new JsonObject();
                    for (long j = 0; j < contactCount; j++) {
                        contacts.addProperty(r.readString(), r.readString());
                    }
                    author.add("contact", contacts);
                }
                author.addProperty("comment", r.readString());
                author.addProperty("avatar", "avatar/" + sanitizeFileName(authorName + ".png"));
                authors.add(author);
            }
            metadata.add("authors", authors);
        }

        long linkCount = r.readVarint();
        if (linkCount > 0) {
            JsonObject links = new JsonObject();
            for (long i = 0; i < linkCount; i++) {
                links.addProperty(r.readString(), r.readString());
            }
            metadata.add("link", links);
        }

        JsonObject properties = new JsonObject();
        properties.addProperty("width_scale", r.readFloat());
        properties.addProperty("height_scale", r.readFloat());

        long extraAnimations = r.readVarint();
        if (extraAnimations > 0) {
            JsonObject extra = new JsonObject();
            for (long i = 0; i < extraAnimations; i++) {
                extra.addProperty(r.readString(), r.readString());
            }
            properties.add("extra_animation", extra);
        }

        if (format > 9) {
            long buttonCount = r.readVarint();
            if (buttonCount > 0) {
                JsonArray buttons = new JsonArray();
                for (long i = 0; i < buttonCount; i++) {
                    JsonObject button = new JsonObject();
                    button.addProperty("id", r.readString());
                    button.addProperty("name", r.readString());
                    r.expectVarint(0, "extra_animation_buttons flag");

                    long formCount = r.readVarint();
                    if (formCount > 0) {
                        JsonArray forms = new JsonArray();
                        for (long j = 0; j < formCount; j++) {
                            JsonObject form = new JsonObject();
                            String type = r.readString();
                            form.addProperty("type", type);
                            form.addProperty("title", r.readString());
                            form.addProperty("description", r.readString());
                            form.addProperty("value", r.readString());

                            float step = r.readFloat();
                            float min = r.readFloat();
                            float max = r.readFloat();
                            if ("range".equals(type)) {
                                form.addProperty("step", step);
                                form.addProperty("min", min);
                                form.addProperty("max", max);
                            }

                            long labelCount = r.readVarint();
                            if (labelCount > 0) {
                                JsonObject labels = new JsonObject();
                                for (long k = 0; k < labelCount; k++) {
                                    labels.addProperty(r.readString(), r.readString());
                                }
                                form.add("labels", labels);
                            }
                            forms.add(form);
                        }
                        button.add("config_forms", forms);
                    }
                    buttons.add(button);
                }
                properties.add("extra_animation_buttons", buttons);
            }

            long classifyCount = r.readVarint();
            JsonArray classify = new JsonArray();
            for (long i = 0; i < classifyCount; i++) {
                JsonObject entry = new JsonObject();
                entry.addProperty("id", r.readString());
                long extras = r.readVarint();
                JsonObject extra = new JsonObject();
                for (long j = 0; j < extras; j++) {
                    extra.addProperty(r.readString(), r.readString());
                }
                entry.add("extra_animation", extra);
                classify.add(entry);
            }
            properties.add("extra_animation_classify", classify);
        }

        String defaultTexture = r.readString();
        if (!defaultTexture.isEmpty()) {
            properties.addProperty("default_texture", defaultTexture);
        }
        String previewAnimation = r.readString();
        if (!previewAnimation.isEmpty()) {
            properties.addProperty("preview_animation", previewAnimation);
        }

        properties.addProperty("free", r.readVarint() != 0);
        if (format > 4) {
            properties.addProperty("render_layers_first", r.readVarint() != 0);
        }
        if (format >= 15) {
            properties.addProperty("all_cutout", r.readVarint() != 0);
            properties.addProperty("disable_preview_rotation", r.readVarint() != 0);
        }

        String guiForeground = "";
        String guiBackground = "";
        if (format > 15) {
            properties.addProperty("gui_no_lighting", r.readVarint() != 0);
            if (format >= 32) {
                properties.addProperty("merge_multiline_expr", r.readVarint() != 0);
            }
            guiForeground = r.readString();
            if (!guiForeground.isEmpty()) {
                properties.addProperty("gui_foreground", guiForeground);
            }
            guiBackground = r.readString();
            if (!guiBackground.isEmpty()) {
                properties.addProperty("gui_background", guiBackground);
            }

            long avatarCount = r.readVarint();
            for (long i = 0; i < avatarCount; i++) {
                // Avatar portraits: consumed but not emitted (see the legacyV15 note above).
                r.readString();
                r.readByteSequence();
                r.readVarint(); // width
                r.readVarint(); // height
                r.readVarint(); // image format
                r.readVarint(); // unknown flag
            }
        }

        JsonObject root = new JsonObject();
        root.addProperty("spec", 2);
        root.add("metadata", metadata);
        root.add("properties", properties);
        outputs.put("ysm.json", root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));

        if (format <= 15) {
            return;
        }

        // Some packages only carry the GUI background blobs when a path was declared above.
        if (!guiForeground.isEmpty() || !guiBackground.isEmpty()) {
            long backgroundCount = r.readVarint();
            for (long i = 0; i < backgroundCount; i++) {
                // GUI images: consumed but not emitted (not model textures).
                r.readString();
                r.readByteSequence();
                r.readVarint(); // width
                r.readVarint(); // height
                r.readVarint(); // image format
                r.readVarint(); // unknown flag
            }
        }
    }

    private static String sanitizeFileName(String filename) {
        String invalid = "\\/:*?\"<>|";
        StringBuilder sb = new StringBuilder(filename.length());
        for (int i = 0; i < filename.length(); i++) {
            char c = filename.charAt(i);
            sb.append(invalid.indexOf(c) >= 0 ? '_' : c);
        }
        int end = sb.length();
        while (end > 0 && (sb.charAt(end - 1) == ' ' || sb.charAt(end - 1) == '.')) {
            end--;
        }
        sb.setLength(end);
        return sb.length() == 0 ? "unnamed_file" : sb.toString();
    }

    // ------------------------------------------------------------------ geometry

    private byte[] parseModels(YsmByteReader r) throws IOException {
        if (format > 15) {
            r.readString(); // per-model sha256, unused by the mod
        }

        List<Bone> bones = new ArrayList<>();
        long boneCount = r.readVarint();
        for (long i = 0; i < boneCount; i++) {
            Bone bone = new Bone();
            bone.parent = r.readString();

            long cubeCount = r.readVarint();
            for (long j = 0; j < cubeCount; j++) {
                Cube cube = new Cube();
                long faceCount = r.readVarint();
                for (long k = 0; k < faceCount; k++) {
                    Face face = new Face();
                    face.normal = r.readVector3D();
                    for (int v = 0; v < 4; v++) {
                        face.vertices[v] = new Vertex(r.readVector3D());
                        face.vertices[v].u = r.readFloat();
                        face.vertices[v].v = r.readFloat();
                    }
                    cube.faces.add(face);
                }
                r.readVarint();
                r.readVarint();
                r.readVarint();
                bone.cubes.add(cube);
            }

            bone.name = r.readString();
            // Five per-bone flags. A normal bone carries 0,0,0,0,1; newer models append
            // "anti_parse_dummy_NN" bones -- empty helper bones meant to trip up third-party
            // parsers, always with no geometry -- and those set the first flag to 1. None of the
            // five gates any extra data, and the mod never reads them, so they are consumed and
            // ignored. Asserting 0 here rejected the entire model: jkkanami.ysm, tsukivelpro.ysm
            // and xitong.ysm all failed with "bone flag 1: expected 0 but got 1" until this was
            // relaxed, and all three decode completely afterwards.
            r.readVarint(); // flag 1: 1 on anti_parse_dummy_* bones
            r.readVarint(); // flag 2
            r.readVarint(); // flag 3
            r.readVarint(); // flag 4
            r.readVarint(); // flag 5: observed to be 1
            bone.pivot = r.readVector3D();
            bone.rotation = r.readVector3D();
            bones.add(bone);
        }

        String identifier = r.readString();
        // NOTE: the binary stores height *before* width; the upstream parser reads them in that
        // order and then swaps them back when emitting JSON. Preserved verbatim.
        float textureHeight = r.readFloat();
        float textureWidth = r.readFloat();
        float visibleBoundsHeight = r.readFloat();
        float visibleBoundsWidth = r.readFloat();

        int boundsOffsetSize = (int) r.readVarint();
        float[] boundsOffset = new float[boundsOffsetSize];
        for (int i = 0; i < boundsOffsetSize; i++) {
            boundsOffset[i] = r.readFloat();
        }

        r.readFloat(); // scaleX, read but never emitted upstream
        r.readFloat(); // scaleY, read but never emitted upstream

        long hasInfoJson = r.readVarint();
        if (hasInfoJson > 0) {
            parseLegacyYsmInfo(r);
        }
        r.readVarint();
        r.readVarint();
        r.readVarint();

        int texW = (int) textureWidth;
        int texH = (int) textureHeight;

        JsonObject description = new JsonObject();
        description.addProperty("identifier", identifier);
        description.addProperty("texture_width", cleanNumber(textureWidth));
        description.addProperty("texture_height", cleanNumber(textureHeight));
        description.addProperty("visible_bounds_width", cleanNumber(visibleBoundsWidth));
        description.addProperty("visible_bounds_height", cleanNumber(visibleBoundsHeight));
        JsonArray offsetArr = new JsonArray();
        for (float v : boundsOffset) {
            offsetArr.add(new JsonPrimitive(cleanNumber(v)));
        }
        description.add("visible_bounds_offset", offsetArr);

        JsonArray bonesArr = new JsonArray();
        for (Bone bone : bones) {
            JsonObject b = new JsonObject();
            b.addProperty("name", bone.name);
            JsonArray pivot = new JsonArray();
            pivot.add(new JsonPrimitive(cleanNumber(-bone.pivot[0])));
            pivot.add(new JsonPrimitive(cleanNumber(bone.pivot[1])));
            pivot.add(new JsonPrimitive(cleanNumber(bone.pivot[2])));
            b.add("pivot", pivot);

            if (bone.parent != null && !bone.parent.isEmpty()) {
                b.addProperty("parent", bone.parent);
            }

            float rx = -bone.rotation[0] * DEG;
            float ry = -bone.rotation[1] * DEG;
            float rz = bone.rotation[2] * DEG;
            if (Math.abs(rx) > 1e-6f || Math.abs(ry) > 1e-6f || Math.abs(rz) > 1e-6f) {
                b.add("rotation", cleanVector(rx, ry, rz));
            }

            JsonArray cubes = new JsonArray();
            for (Cube cube : bone.cubes) {
                try {
                    BlockbenchCube bb = restoreBlockbenchCube(cube.faces, 0.0f, texW, texH);
                    JsonObject c = new JsonObject();
                    c.add("origin", cleanVector(bb.origin));
                    c.add("size", cleanVector(bb.size));
                    c.add("pivot", cleanVector(bb.pivot));
                    c.add("rotation", cleanVector(bb.rotation));

                    JsonObject uv = new JsonObject();
                    for (Map.Entry<String, UVBox> e : bb.uv.entrySet()) {
                        JsonObject face = new JsonObject();
                        JsonArray uvArr = new JsonArray();
                        uvArr.add(new JsonPrimitive(cleanNumber(e.getValue().u)));
                        uvArr.add(new JsonPrimitive(cleanNumber(e.getValue().v)));
                        face.add("uv", uvArr);
                        JsonArray sizeArr = new JsonArray();
                        sizeArr.add(new JsonPrimitive(cleanNumber(e.getValue().uSize)));
                        sizeArr.add(new JsonPrimitive(cleanNumber(e.getValue().vSize)));
                        face.add("uv_size", sizeArr);
                        uv.add(e.getKey(), face);
                    }
                    c.add("uv", uv);
                    cubes.add(c);
                } catch (RuntimeException ex) {
                    // Upstream swallows per-cube failures so one bad cube cannot kill the model.
                }
            }
            if (cubes.size() > 0) {
                b.add("cubes", cubes);
            }
            bonesArr.add(b);
        }

        JsonObject geometry = new JsonObject();
        geometry.add("description", description);
        geometry.add("bones", bonesArr);

        JsonArray geometryArr = new JsonArray();
        geometryArr.add(geometry);

        JsonObject root = new JsonObject();
        root.addProperty("format_version", "1.12.0");
        root.add("minecraft:geometry", geometryArr);

        return root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void parseLegacyYsmInfo(YsmByteReader r) throws IOException {
        String infoName = r.readString();
        String infoTips = r.readString();

        JsonArray extraAnimNames = new JsonArray();
        long extraAnims = r.readVarint();
        for (long i = 0; i < extraAnims; i++) {
            extraAnimNames.add(r.readString());
        }

        JsonArray authors = new JsonArray();
        long authorCount = r.readVarint();
        for (long i = 0; i < authorCount; i++) {
            authors.add(r.readString());
        }

        String license = r.readString();
        boolean free = r.readVarint() != 0;

        JsonObject info = new JsonObject();
        info.addProperty("name", infoName);
        info.addProperty("tips", infoTips);
        info.add("authors", authors);
        info.addProperty("license", license);
        info.add("extra_animation_names", extraAnimNames);
        info.addProperty("free", free);

        byte[] infoJson = info.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        outputs.put("info.json", infoJson);
    }
    // ------------------------------------------------------------------ animations

    private byte[] parseAnimations(YsmByteReader r) throws IOException {
        if (format > 15) {
            r.readString(); // per-blob sha256, unused by the mod
        }

        JsonObject animationsDesc = new JsonObject();
        long animCount = r.readVarint();
        for (long anim = 0; anim < animCount; anim++) {
            String animName = r.readString();
            JsonObject animObj = new JsonObject();

            float animLen = r.readFloat() / 20.0f;
            if (animLen > 0.0f && !Float.isInfinite(animLen)) {
                animObj.addProperty("animation_length", animLen);
            }

            int loop = (int) r.readVarint();
            if (loop == 1) {
                animObj.addProperty("loop", true);
            } else if (loop == 3) {
                animObj.addProperty("loop", "hold_on_last_frame");
            }

            if (format > 9) {
                r.expectVarint(0, "animation flag A");
                r.expectVarint(0, "animation flag B");

                long blendWeightMolangs = r.readVarint();
                for (long i = 0; i < blendWeightMolangs; i++) {
                    int type = r.readByte();
                    if (type == 0x01) {
                        animObj.addProperty("blend_weight", r.readFloat());
                    } else if (type == 0x02) {
                        animObj.addProperty("blend_weight", r.readString());
                    } else {
                        throw new IOException("Unknown blend_weight molang type: " + type);
                    }
                }
                r.expectVarint(0, "animation flag C");
            }

            long boneCount = r.readVarint();
            JsonObject bonesObj = new JsonObject();
            for (long i = 0; i < boneCount; i++) {
                String boneName = r.readString();
                JsonObject boneData = new JsonObject();

                BonesKeyFrame rotation = parseChannel(r);
                BonesKeyFrame position = parseChannel(r);
                BonesKeyFrame scale = parseChannel(r);

                JsonElement rotJson = channelToJson(rotation);
                if (rotJson != null) {
                    boneData.add("rotation", rotJson);
                }
                JsonElement posJson = channelToJson(position);
                if (posJson != null) {
                    boneData.add("position", posJson);
                }
                JsonElement scaleJson = channelToJson(scale);
                if (scaleJson != null) {
                    boneData.add("scale", scaleJson);
                }

                if (boneData.size() > 0) {
                    bonesObj.add(boneName, boneData);
                }
            }
            if (bonesObj.size() > 0) {
                animObj.add("bones", bonesObj);
            }

            TimeLine tl = parseTimeLine(r);
            if (tl != null && !tl.times.isEmpty()) {
                JsonObject tlObj = new JsonObject();
                for (TimeLine.Entry e : tl.times) {
                    JsonArray events = new JsonArray();
                    for (String s : e.values) {
                        events.add(s);
                    }
                    tlObj.add(defaultFloat(e.time), events);
                }
                animObj.add("timeline", tlObj);
            }

            if (format > 9) {
                Effects effects = parseEffect(r);
                if (effects != null && !effects.effects.isEmpty()) {
                    JsonObject efObj = new JsonObject();
                    for (Effects.Entry e : effects.effects) {
                        JsonObject item = new JsonObject();
                        item.addProperty("effect", e.effect);
                        String key = Math.abs(e.time) < 1e-6f ? "0.0" : defaultFloat(e.time);
                        efObj.add(key, item);
                    }
                    animObj.add("sound_effects", efObj);
                }
            }

            animationsDesc.add(animName, animObj);
        }

        JsonObject root = new JsonObject();
        root.addProperty("format_version", "1.8.0");
        if (animationsDesc.size() > 0) {
            root.add("animations", animationsDesc);
        }
        return root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** A molang value is either a number or a string expression. */
    private static final class MolangValue {
        final Float number;
        final String text;

        private MolangValue(Float number, String text) {
            this.number = number;
            this.text = text;
        }

        static MolangValue of(float v) {
            return new MolangValue(v, null);
        }

        static MolangValue of(String s) {
            return new MolangValue(null, s);
        }

        boolean isNumber() {
            return number != null;
        }
    }

    private static final class MolangPair {
        final MolangValue[] m = new MolangValue[3];
    }

    private static final class Keyframe {
        MolangPair post;
        MolangPair pre;
        int lerpMode;
    }

    private static final class BonesKeyFrame {
        final List<float[]> times = new ArrayList<>();
        final List<Keyframe> frames = new ArrayList<>();
    }

    private static final class TimeLine {
        static final class Entry {
            float time;
            List<String> values;
        }

        final List<Entry> times = new ArrayList<>();
    }

    private static final class Effects {
        static final class Entry {
            float time;
            String effect;
        }

        final List<Entry> effects = new ArrayList<>();
    }

    /** Reads one rotation/position/scale channel; a leading 0 means "channel absent". */
    private static BonesKeyFrame parseChannel(YsmByteReader r) throws IOException {
        long molangs = r.readVarint();
        if (molangs == 0) {
            return null;
        }

        BonesKeyFrame kf = new BonesKeyFrame();
        for (long i = 0; i < molangs; i++) {
            float time = r.readFloat() / 20.0f;
            int lerpMode = (int) r.readVarint();

            MolangPair first = readMolangPair(r);
            long hasPre = r.readVarint();
            if (hasPre >= 2) {
                throw new IOException("Unexpected keyframe pre-flag: " + hasPre);
            }

            Keyframe frame = new Keyframe();
            frame.lerpMode = lerpMode;
            if (hasPre != 0) {
                // Note the upstream swap: the first group becomes "pre", the second "post".
                frame.pre = first;
                frame.post = readMolangPair(r);
            } else {
                frame.post = first;
            }

            kf.times.add(new float[] { time });
            kf.frames.add(frame);
        }
        return kf;
    }

    private static MolangPair readMolangPair(YsmByteReader r) throws IOException {
        MolangPair pair = new MolangPair();
        for (int j = 0; j < 3; j++) {
            int type = r.readByte();
            if (type == 0x01) {
                pair.m[j] = MolangValue.of(r.readFloat());
            } else if (type == 0x02) {
                pair.m[j] = MolangValue.of(r.readString());
            } else {
                throw new IOException("Unknown keyframe value type: " + type);
            }
        }
        return pair;
    }

    private static Effects parseEffect(YsmByteReader r) throws IOException {
        long header = r.readVarint();
        if (header == 0) {
            return null;
        }
        Effects eff = new Effects();
        for (long i = 0; i < header; i++) {
            Effects.Entry e = new Effects.Entry();
            e.effect = r.readString();
            e.time = r.readFloat() / 20.0f;
            eff.effects.add(e);
        }
        return eff;
    }

    private static TimeLine parseTimeLine(YsmByteReader r) throws IOException {
        long header = r.readVarint();
        if (header == 0) {
            return null;
        }
        TimeLine timeline = new TimeLine();
        for (long i = 0; i < header; i++) {
            TimeLine.Entry e = new TimeLine.Entry();
            long inside = r.readVarint();
            e.values = new ArrayList<>();
            for (long j = 0; j < inside; j++) {
                e.values.add(r.readString());
            }
            e.time = r.readFloat() / 20.0f;
            timeline.times.add(e);
        }
        return timeline;
    }

    /**
     * Converts one channel to its JSON form. The result is a bare molang value when the channel is
     * a single linear keyframe at t=0, otherwise an object keyed by timestamp.
     */
    private static JsonElement channelToJson(BonesKeyFrame channel) {
        if (channel == null || channel.frames.isEmpty()) {
            return null;
        }

        // A lone linear keyframe at t=0 collapses to a bare value.
        if (channel.frames.size() == 1 && Math.abs(channel.times.get(0)[0]) < 1e-9f) {
            Keyframe only = channel.frames.get(0);
            if (only.pre == null && only.lerpMode == 0) {
                return molangToJson(only.post);
            }
        }

        JsonObject keyframes = new JsonObject();
        for (int i = 0; i < channel.frames.size(); i++) {
            float time = channel.times.get(i)[0];
            Keyframe kf = channel.frames.get(i);

            String tStr;
            if (Math.abs(time) < 1e-6f) {
                tStr = "0.0";
            } else {
                String s = String.format(Locale.ROOT, "%.6f", time);
                int end = s.length();
                while (end > 0 && s.charAt(end - 1) == '0') {
                    end--;
                }
                s = s.substring(0, end);
                if (!s.isEmpty() && s.charAt(s.length() - 1) == '.') {
                    s = s + "0";
                }
                tStr = s;
            }

            JsonElement val;
            if (kf.pre == null && kf.lerpMode == 0) {
                val = molangToJson(kf.post);
            } else {
                JsonObject kfData = new JsonObject();
                kfData.add("post", molangToJson(kf.post));
                if (kf.pre != null) {
                    kfData.add("pre", molangToJson(kf.pre));
                }
                if (kf.lerpMode == 1) {
                    kfData.addProperty("lerp_mode", "step");
                } else if (kf.lerpMode == 2) {
                    kfData.addProperty("lerp_mode", "catmullrom");
                }
                val = kfData;
            }

            // LinkedTreeMap keeps the original position when re-adding an existing key, matching
            // the upstream "replace the last entry in place" behaviour.
            keyframes.add(tStr, val);
        }
        return keyframes;
    }

    private static JsonElement molangToJson(MolangPair mp) {
        MolangValue a = mp.m[0];
        MolangValue b = mp.m[1];
        MolangValue c = mp.m[2];

        if (a.isNumber() && b.isNumber() && c.isNumber()) {
            float f0 = a.number;
            float f1 = b.number;
            float f2 = c.number;
            if (Math.abs(f0 - f1) < 1e-6f && Math.abs(f1 - f2) < 1e-6f) {
                return new JsonPrimitive(Math.abs(f0) < 1e-6f ? 0.0f : f0);
            }
        } else if (!a.isNumber() && !b.isNumber() && !c.isNumber()) {
            if (a.text.equals(b.text) && a.text.equals(c.text)) {
                return new JsonPrimitive(a.text);
            }
        }

        JsonArray arr = new JsonArray();
        for (MolangValue v : mp.m) {
            if (v.isNumber()) {
                arr.add(new JsonPrimitive(Math.abs(v.number) < 1e-6f ? 0.0f : v.number));
            } else {
                arr.add(new JsonPrimitive(v.text));
            }
        }
        return arr;
    }

    // ------------------------------------------------------------------ cube restoration

    private static final class UVBox {
        float u;
        float v;
        float uSize;
        float vSize;
    }

    private static final class BlockbenchCube {
        float[] origin;
        float[] size;
        float[] pivot;
        float[] rotation;
        final Map<String, UVBox> uv = new LinkedHashMap<>();
    }

    private static final class FaceInfo {
        float[] nW;
        float[] tU;
        float[] tV;
        Face rawF;
    }

    private static final class Mat3 {
        float[] c0;
        float[] c1;
        float[] c2;

        float det() {
            return dot(c0, cross(c1, c2));
        }

        /** {@code mat.T @ v} */
        float[] transposeMul(float[] v) {
            return new float[] { dot(c0, v), dot(c1, v), dot(c2, v) };
        }
    }

    private static final class Bone {
        String parent;
        final List<Cube> cubes = new ArrayList<>();
        String name;
        float[] pivot;
        float[] rotation;
    }

    private static final class Cube {
        final List<Face> faces = new ArrayList<>();
    }

    private static final class Vertex {
        final float[] vec;
        float u;
        float v;

        Vertex(float[] vec) {
            this.vec = vec;
        }
    }

    private static final class Face {
        float[] normal;
        final Vertex[] vertices = new Vertex[4];
    }

    private static float[] sub(float[] a, float[] b) {
        return new float[] { a[0] - b[0], a[1] - b[1], a[2] - b[2] };
    }

    private static float[] add(float[] a, float[] b) {
        return new float[] { a[0] + b[0], a[1] + b[1], a[2] + b[2] };
    }

    private static float[] mul(float[] a, float s) {
        return new float[] { a[0] * s, a[1] * s, a[2] * s };
    }

    private static float[] div(float[] a, float s) {
        return new float[] { a[0] / s, a[1] / s, a[2] / s };
    }

    private static float[] mulEach(float[] a, float[] b) {
        return new float[] { a[0] * b[0], a[1] * b[1], a[2] * b[2] };
    }

    private static float dot(float[] a, float[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static float[] cross(float[] a, float[] b) {
        return new float[] {
                a[1] * b[2] - a[2] * b[1],
                a[2] * b[0] - a[0] * b[2],
                a[0] * b[1] - a[1] * b[0]
        };
    }

    private static float length(float[] a) {
        return (float) Math.sqrt(dot(a, a));
    }

    private static float[] normalize(float[] a) {
        float l = length(a);
        return l > 1e-8f ? div(a, l) : new float[] { 0, 0, 0 };
    }

    private static float[] roundVec(float[] a) {
        return new float[] { stdRound(a[0]), stdRound(a[1]), stdRound(a[2]) };
    }

    /** {@code std::round}: half away from zero (Java's {@code Math.round} rounds half up instead). */
    private static float stdRound(float v) {
        return (float) Math.floor(Math.abs((double) v) + 0.5d) * (v < 0.0f ? -1.0f : 1.0f);
    }

    private static float cleanVal(float v) {
        return stdRound(v * 10000.0f) / 10000.0f;
    }

    private static float cleanNumber(float value) {
        if (Math.abs(value) < 1e-9f) {
            return 0.0f;
        }
        float roundedInt = stdRound(value);
        if (Math.abs(value - roundedInt) < 1e-6f) {
            return roundedInt;
        }
        return stdRound(value * 100000.0f) / 100000.0f;
    }

    private static JsonArray cleanVector(float[] vec) {
        JsonArray arr = new JsonArray();
        arr.add(new JsonPrimitive(cleanNumber(vec[0])));
        arr.add(new JsonPrimitive(cleanNumber(vec[1])));
        arr.add(new JsonPrimitive(cleanNumber(vec[2])));
        return arr;
    }

    private static JsonArray cleanVector(float x, float y, float z) {
        return cleanVector(new float[] { x, y, z });
    }

    private static float[] matrixToEulerXyz(Mat3 m) {
        float sy = (float) Math.sqrt(m.c0[0] * m.c0[0] + m.c0[1] * m.c0[1]);
        boolean singular = sy < 1e-6f;
        float xRad;
        float yRad;
        float zRad;
        if (!singular) {
            xRad = (float) Math.atan2(m.c1[2], m.c2[2]);
            yRad = (float) Math.atan2(-m.c0[2], sy);
            zRad = (float) Math.atan2(m.c0[1], m.c0[0]);
        } else {
            xRad = (float) Math.atan2(-m.c2[1], m.c1[1]);
            yRad = (float) Math.atan2(-m.c0[2], sy);
            zRad = 0.0f;
        }
        return new float[] { xRad * DEG, yRad * DEG, zRad * DEG };
    }

    private static void getExpectedUvDirs(float[] localNormal, float[][] out) {
        float[] n = roundVec(localNormal);
        out[0] = new float[] { 0, 0, 0 };
        out[1] = new float[] { 0, 0, 0 };
        if (n[0] == -1) {
            out[0] = new float[] { 0, 0, 1 };
            out[1] = new float[] { 0, -1, 0 };
            return;
        }
        if (n[0] == 1) {
            out[0] = new float[] { 0, 0, -1 };
            out[1] = new float[] { 0, -1, 0 };
            return;
        }
        if (n[1] == 1) {
            out[0] = new float[] { -1, 0, 0 };
            out[1] = new float[] { 0, 0, -1 };
            return;
        }
        if (n[1] == -1) {
            out[0] = new float[] { -1, 0, 0 };
            out[1] = new float[] { 0, 0, 1 };
            return;
        }
        if (n[2] == -1) {
            out[0] = new float[] { -1, 0, 0 };
            out[1] = new float[] { 0, -1, 0 };
            return;
        }
        if (n[2] == 1) {
            out[0] = new float[] { 1, 0, 0 };
            out[1] = new float[] { 0, -1, 0 };
        }
    }

    /**
     * Recovers a Blockbench-style cube (origin/size/pivot/rotation/per-face UV) from the raw set of
     * textured quads stored in the model. The stored representation is axis-agnostic: the original
     * parser scores all 48 orthonormal axis frame candidates against the quad normals and UV
     * directions and keeps the best one, then re-derives the box from that frame.
     */
    private static BlockbenchCube restoreBlockbenchCube(List<Face> facesData, float originalInflate,
                                                        int textureWidth, int textureHeight) {
        // Upstream keeps a std::set of unique points, but only ever uses it for min/max bounds and
        // for the largest absolute extent. Those are duplicate-insensitive, so the dedup step is
        // skipped here; it cannot change the result.
        List<float[]> points = new ArrayList<>();

        List<float[]> candidateAxes = new ArrayList<>();
        List<FaceInfo> faceInfos = new ArrayList<>();

        for (Face f : facesData) {
            float[][] verts = new float[4][];
            for (int i = 0; i < 4; i++) {
                verts[i] = mul(f.vertices[i].vec, 16.0f);
                points.add(new float[] {
                        stdRound(verts[i][0] * 10000.0f) / 10000.0f,
                        stdRound(verts[i][1] * 10000.0f) / 10000.0f,
                        stdRound(verts[i][2] * 10000.0f) / 10000.0f
                });
            }

            float[] nW = f.normal;
            float[] tU = new float[] { 0, 0, 0 };
            float[] tV = new float[] { 0, 0, 0 };

            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                float[] dx = sub(verts[i], verts[j]);
                float du = f.vertices[i].u - f.vertices[j].u;
                float dv = f.vertices[i].v - f.vertices[j].v;
                float lenDx = length(dx);

                if (lenDx < 1e-5f) {
                    continue;
                }
                if (Math.abs(du) > 1e-5f && Math.abs(dv) < 1e-5f) {
                    tU = mul(div(dx, lenDx), du > 0 ? 1.0f : -1.0f);
                }
                if (Math.abs(dv) > 1e-5f && Math.abs(du) < 1e-5f) {
                    tV = mul(div(dx, lenDx), dv > 0 ? 1.0f : -1.0f);
                }
            }

            FaceInfo info = new FaceInfo();
            info.nW = nW;
            info.tU = tU;
            info.tV = tV;
            info.rawF = f;
            faceInfos.add(info);

            candidateAxes.add(nW);
            if (length(tU) > 0.5f) {
                candidateAxes.add(tU);
            }
            if (length(tV) > 0.5f) {
                candidateAxes.add(tV);
            }
        }

        List<float[]> rawAxes = new ArrayList<>();
        for (float[] vec : candidateAxes) {
            float[] vecNorm = normalize(vec);
            boolean axisExists = false;
            for (float[] a : rawAxes) {
                if (Math.abs(dot(vecNorm, a)) > 0.95f) {
                    axisExists = true;
                    break;
                }
            }
            if (!axisExists) {
                rawAxes.add(vecNorm);
            }
            if (rawAxes.size() == 3) {
                break;
            }
        }

        if (rawAxes.size() == 1) {
            float[] n = rawAxes.get(0);
            float[] temp = Math.abs(n[0]) < 0.9f ? new float[] { 1, 0, 0 } : new float[] { 0, 1, 0 };
            float[] u = normalize(cross(n, temp));
            rawAxes.add(u);
            rawAxes.add(normalize(cross(n, u)));
        } else if (rawAxes.size() == 2) {
            float[] w = cross(rawAxes.get(0), rawAxes.get(1));
            if (length(w) > 1e-5f) {
                rawAxes.add(normalize(w));
            }
        } else if (rawAxes.isEmpty()) {
            rawAxes.add(new float[] { 1, 0, 0 });
            rawAxes.add(new float[] { 0, 1, 0 });
            rawAxes.add(new float[] { 0, 0, 1 });
        }

        float bestScore = Float.NEGATIVE_INFINITY;
        Mat3 bestRotMatrix = null;
        float[] bestEuler = new float[] { 0, 0, 0 };
        float minEulerSum = Float.POSITIVE_INFINITY;

        int[][] perms = { { 0, 1, 2 }, { 0, 2, 1 }, { 1, 0, 2 }, { 1, 2, 0 }, { 2, 0, 1 }, { 2, 1, 0 } };
        float[][] signs = {
                { 1, 1, 1 }, { 1, 1, -1 }, { 1, -1, 1 }, { 1, -1, -1 },
                { -1, 1, 1 }, { -1, 1, -1 }, { -1, -1, 1 }, { -1, -1, -1 }
        };

        for (int[] p : perms) {
            for (float[] s : signs) {
                Mat3 mat = new Mat3();
                mat.c0 = mul(rawAxes.get(p[0]), s[0]);
                mat.c1 = mul(rawAxes.get(p[1]), s[1]);
                mat.c2 = mul(rawAxes.get(p[2]), s[2]);

                if (mat.det() < 0.9f) {
                    continue;
                }

                Mat3 rotMat = new Mat3();
                rotMat.c0 = normalize(mat.c0);
                float[] projOn0 = mul(rotMat.c0, dot(mat.c1, rotMat.c0));
                rotMat.c1 = normalize(sub(mat.c1, projOn0));
                rotMat.c2 = normalize(cross(rotMat.c0, rotMat.c1));

                float score = 0.0f;
                float[][] dirs = new float[2][];
                for (FaceInfo info : faceInfos) {
                    float[] nLocal = rotMat.transposeMul(info.nW);
                    float[] tULocal = rotMat.transposeMul(info.tU);
                    float[] tVLocal = rotMat.transposeMul(info.tV);

                    getExpectedUvDirs(nLocal, dirs);
                    score += Math.abs(dot(tULocal, dirs[0]));
                    score += Math.abs(dot(tVLocal, dirs[1]));
                }

                float[] euler = matrixToEulerXyz(rotMat);
                float eulerSum = Math.abs(euler[0]) + Math.abs(euler[1]) + Math.abs(euler[2]);

                if (score > bestScore + 1e-4f) {
                    bestScore = score;
                    bestRotMatrix = rotMat;
                    bestEuler = euler;
                    minEulerSum = eulerSum;
                } else if (Math.abs(score - bestScore) <= 1e-4f && eulerSum < minEulerSum) {
                    bestRotMatrix = rotMat;
                    bestEuler = euler;
                    minEulerSum = eulerSum;
                }
            }
        }

        if (bestRotMatrix == null) {
            throw new IllegalStateException("Could not determine a valid cube orientation");
        }

        float[] localMin = { 1e9f, 1e9f, 1e9f };
        float[] localMax = { -1e9f, -1e9f, -1e9f };
        for (float[] pt : points) {
            float[] localPt = bestRotMatrix.transposeMul(pt);
            for (int i = 0; i < 3; i++) {
                localMin[i] = Math.min(localMin[i], localPt[i]);
                localMax[i] = Math.max(localMax[i], localPt[i]);
            }
        }

        float[] localCenter = {
                (localMin[0] + localMax[0]) / 2.0f,
                (localMin[1] + localMax[1]) / 2.0f,
                (localMin[2] + localMax[2]) / 2.0f
        };

        float[] dumpCenter = add(add(mul(bestRotMatrix.c0, localCenter[0]),
                mul(bestRotMatrix.c1, localCenter[1])), mul(bestRotMatrix.c2, localCenter[2]));

        float[] bbPivot = { -dumpCenter[0], dumpCenter[1], dumpCenter[2] };

        float[] sizeSigns = { 1.0f, 1.0f, 1.0f };
        for (int axIdx = 0; axIdx < 3; axIdx++) {
            float[] localAx = axIdx == 0 ? bestRotMatrix.c0 : (axIdx == 1 ? bestRotMatrix.c1 : bestRotMatrix.c2);
            for (FaceInfo info : faceInfos) {
                float[] nLocal = bestRotMatrix.transposeMul(info.nW);
                float nLocalVal = nLocal[axIdx];

                if (Math.abs(nLocalVal) > 0.5f) {
                    float[] faceCenter = { 0, 0, 0 };
                    for (int i = 0; i < 4; i++) {
                        faceCenter = add(faceCenter, mul(info.rawF.vertices[i].vec, 16.0f));
                    }
                    faceCenter = div(faceCenter, 4.0f);
                    float[] offset = sub(faceCenter, dumpCenter);

                    float dotOffset = dot(offset, localAx);
                    if (Math.abs(dotOffset) > 1e-3f && dotOffset * nLocalVal < 0) {
                        sizeSigns[axIdx] = -1.0f;
                    }
                    break;
                }
            }
        }

        float[] bbRot = { -bestEuler[0], -bestEuler[1], bestEuler[2] };

        float sxMax = 0.0f;
        float syMax = 0.0f;
        float szMax = 0.0f;
        for (float[] pt : points) {
            float[] d = sub(pt, dumpCenter);
            sxMax = Math.max(sxMax, Math.abs(dot(d, bestRotMatrix.c0)));
            syMax = Math.max(syMax, Math.abs(dot(d, bestRotMatrix.c1)));
            szMax = Math.max(szMax, Math.abs(dot(d, bestRotMatrix.c2)));
        }

        float[] bbSize = {
                (sxMax * 2 - 2 * originalInflate) * sizeSigns[0],
                (syMax * 2 - 2 * originalInflate) * sizeSigns[1],
                (szMax * 2 - 2 * originalInflate) * sizeSigns[2]
        };

        float[] bbOrigin = sub(bbPivot, div(bbSize, 2.0f));

        BlockbenchCube result = new BlockbenchCube();
        result.origin = bbOrigin;
        result.size = bbSize;
        result.pivot = bbPivot;
        result.rotation = bbRot;

        float[][] dirs = new float[2][];
        for (FaceInfo info : faceInfos) {
            float[] nLocal = bestRotMatrix.transposeMul(info.nW);
            float[] tULocal = bestRotMatrix.transposeMul(info.tU);
            float[] tVLocal = bestRotMatrix.transposeMul(info.tV);

            getExpectedUvDirs(nLocal, dirs);
            float[] expU = mulEach(dirs[0], sizeSigns);
            float[] expV = mulEach(dirs[1], sizeSigns);

            float uMin = 1e9f;
            float vMin = 1e9f;
            float uMax = -1e9f;
            float vMax = -1e9f;
            for (int i = 0; i < 4; i++) {
                float u = info.rawF.vertices[i].u * textureWidth;
                float v = info.rawF.vertices[i].v * textureHeight;
                uMin = Math.min(uMin, u);
                uMax = Math.max(uMax, u);
                vMin = Math.min(vMin, v);
                vMax = Math.max(vMax, v);
            }

            float uStart = uMin;
            float vStart = vMin;
            float uSz = uMax - uMin;
            float vSz = vMax - vMin;

            if (dot(tULocal, expU) < -0.2f) {
                uStart = uMax;
                uSz = -uSz;
            }
            if (dot(tVLocal, expV) < -0.2f) {
                vStart = vMax;
                vSz = -vSz;
            }

            UVBox box = new UVBox();
            box.u = cleanVal(uStart);
            box.v = cleanVal(vStart);
            box.uSize = cleanVal(uSz);
            box.vSize = cleanVal(vSz);

            if (dot(nLocal, new float[] { 1, 0, 0 }) > 0.9f) {
                result.uv.put("east", box);
            } else if (dot(nLocal, new float[] { -1, 0, 0 }) > 0.9f) {
                result.uv.put("west", box);
            } else if (dot(nLocal, new float[] { 0, 1, 0 }) > 0.9f) {
                result.uv.put("up", box);
            } else if (dot(nLocal, new float[] { 0, -1, 0 }) > 0.9f) {
                result.uv.put("down", box);
            } else if (dot(nLocal, new float[] { 0, 0, 1 }) > 0.9f) {
                result.uv.put("south", box);
            } else if (dot(nLocal, new float[] { 0, 0, -1 }) > 0.9f) {
                result.uv.put("north", box);
            }
        }

        return result;
    }

    // ------------------------------------------------------------------ textures

    /**
     * Textures are stored as raw RGBA plus dimensions (upstream encodes them with fpng); the mod
     * needs PNG, so they are re-encoded here.
     */
    private static byte[] encodeRgbaToPng(byte[] rgba, int width, int height) throws IOException {
        long expected = (long) width * (long) height * 4L;
        if (width <= 0 || height <= 0 || expected != rgba.length) {
            throw new IOException("Texture payload mismatch: " + width + "x" + height
                    + " needs " + expected + " bytes but got " + rgba.length);
        }

        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        int[] argb = new int[width * height];
        for (int i = 0, p = 0; i < argb.length; i++, p += 4) {
            int r = rgba[p] & 0xFF;
            int g = rgba[p + 1] & 0xFF;
            int b = rgba[p + 2] & 0xFF;
            int a = rgba[p + 3] & 0xFF;
            argb[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        image.setRGB(0, 0, width, height, argb, 0, width);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!javax.imageio.ImageIO.write(image, "png", out)) {
            throw new IOException("No PNG encoder available");
        }
        return out.toByteArray();
    }

    /** Mimics {@code std::ostream} default float formatting (6 significant digits, no trailing zeros). */
    private static String defaultFloat(float v) {
        java.math.BigDecimal bd = new java.math.BigDecimal(Float.toString(v))
                .round(new java.math.MathContext(6));
        String s = bd.stripTrailingZeros().toPlainString();
        return s.isEmpty() ? "0" : s;
    }
}
