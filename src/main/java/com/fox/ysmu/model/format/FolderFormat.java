package com.fox.ysmu.model.format;

import com.fox.ysmu.data.EncryptTools;
import com.fox.ysmu.data.ModelData;
import com.fox.ysmu.geckolib3.geo.raw.pojo.Converter;
import com.fox.ysmu.geckolib3.geo.raw.pojo.RawGeoModel;
import com.fox.ysmu.util.Md5Utils;
import com.fox.ysmu.util.ResourceLocationHelp;
import com.google.common.collect.Maps;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.filefilter.DirectoryFileFilter;
import org.apache.commons.io.filefilter.FileFileFilter;
import org.apache.commons.io.filefilter.TrueFileFilter;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.fox.ysmu.model.ServerModelManager.*;

public final class FolderFormat {

    /**
     * 1.2.0（spec 2）目录模型的清单文件名。
     * <p>
     * 这个版本把内容放进子目录（{@code models/}、{@code animations/}、{@code textures/}），
     * 元数据（名称、作者、缩放、额外动画名）则在 {@code ysm.json} 里，而不是像 1.1.4 那样全部摊在顶层。
     */
    private static final String V2_MANIFEST = "ysm.json";
    private static final String V2_MODEL_DIR = "models";
    private static final String V2_ANIMATION_DIR = "animations";
    private static final String V2_TEXTURE_DIR = "textures";

    /** 注入元数据时用；不打印缩进，避免把模型 JSON 撑大。 */
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping()
        .create();

    /**
     * 列出 rootPath 下所有可用的模型 id（相对路径，正斜杠分隔），不写任何缓存、不加密。
     * <p>
     * 客户端用它来发现 {@code config/ysmu/custom/} 里的本地模型。
     */
    public static List<String> listModelIds(Path rootPath) {
        return new ArrayList<>(modelFolders(rootPath).keySet());
    }

    /**
     * 收集「模型 id -> 模型目录」。
     * <p>
     * 递归找到的目录<b>必须用自己真实的路径</b>去读文件。旧实现用
     * {@code rootPath.resolve(dir.getName())} 重新拼路径，只要 {@code custom/} 下面还有一层子目录，
     * 拼出来的路径就不存在，{@code FileUtils.listFiles} 直接抛
     * {@code IllegalArgumentException: Parameter 'directory' is not a directory}，
     * 服务端 preInit 阶段就会崩（Windows / Linux 一样，跟操作系统无关）。
     */
    private static Map<String, File> modelFolders(Path rootPath) {
        Map<String, File> output = Maps.newLinkedHashMap();
        File root = rootPath.toFile();
        if (!root.isDirectory()) {
            return output;
        }
        Collection<File> dirs = FileUtils.listFilesAndDirs(root, DirectoryFileFilter.INSTANCE, TrueFileFilter.INSTANCE);
        for (File dir : dirs) {
            if (dir.equals(root)) {
                continue;
            }
            String modelId = toModelId(rootPath, dir);
            if (!ResourceLocationHelp.isValidResourceLocation(modelId)) {
                continue;
            }
            if (!isModelDir(dir)) {
                continue;
            }
            output.put(modelId, dir);
        }
        return output;
    }

    /** 目录名相对 rootPath 成 id，并把 Windows 的反斜杠换成 {@link ResourceLocationHelp} 接受的斜杠。 */
    private static String toModelId(Path rootPath, File dir) {
        return rootPath.relativize(dir.toPath())
            .toString()
            .replace(File.separatorChar, '/');
    }

    /** 是否是 1.2.0（spec 2）布局：以清单文件为准。 */
    private static boolean isV2Layout(File dir) {
        return new File(dir, V2_MANIFEST).isFile();
    }

    private static boolean hasPng(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return false;
        }
        for (File file : files) {
            if (file.isFile() && file.getName()
                .toLowerCase(Locale.US)
                .endsWith(".png")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isModelDir(File dir) {
        // 1.2.0：内容在 models/ 与 textures/ 子目录里，顶层只有 ysm.json
        if (isV2Layout(dir)) {
            boolean hasMain = isNotBlankFile(new File(dir, V2_MODEL_DIR + "/" + MAIN_MODEL_FILE_NAME));
            boolean hasArm = isNotBlankFile(new File(dir, V2_MODEL_DIR + "/" + ARM_MODEL_FILE_NAME));
            return hasMain && hasArm && hasPng(new File(dir, V2_TEXTURE_DIR));
        }

        // 1.1.4：全部摊在顶层
        boolean noMainModelFile = true;
        boolean noArmModelFile = true;
        boolean noTextureFile = true;
        Collection<File> files = FileUtils.listFiles(dir, FileFileFilter.FILE, null);
        for (File file : files) {
            String fileName = file.getName();
            if (MAIN_MODEL_FILE_NAME.equals(fileName) && isNotBlankFile(file)) {
                noMainModelFile = false;
            }
            if (ARM_MODEL_FILE_NAME.equals(fileName) && isNotBlankFile(file)) {
                noArmModelFile = false;
            }
            if (fileName.endsWith(".png")) {
                noTextureFile = false;
            }
        }
        return !noMainModelFile && !noArmModelFile && !noTextureFile;
    }

    public static void cacheAllModels(Path rootPath) {
        for (Map.Entry<String, File> entry : modelFolders(rootPath).entrySet()) {
            String modelId = entry.getKey();
            if (rootPath.equals(AUTH)) {
                ServerModelInfo info = cacheModel(AUTH, modelId);
                if (info != null) {
                    CACHE_NAME_INFO.put(modelId, info);
                    AUTH_MODELS.add(modelId);
                }
            } else {
                ServerModelInfo info = cacheModel(CUSTOM, modelId);
                if (info != null) {
                    CACHE_NAME_INFO.put(modelId, info);
                }
            }
        }
    }

    private static ServerModelInfo cacheModel(Path rootPath, String modelId) {
        try {
            ModelData data = getModelData(rootPath, modelId, false);
            byte[] dataBytes = EncryptTools.assembleEncryptModels(data);
            data.setMd5(
                    Md5Utils.md5Hex(dataBytes)
                            .toUpperCase(Locale.US));
            FileUtils.writeByteArrayToFile(
                    CACHE_SERVER.resolve(
                                    data.getInfo()
                                            .getMd5())
                            .toFile(),
                    dataBytes);
            return data.getInfo();
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    @NotNull
    public static ModelData getModelData(Path rootPath, String modelId, boolean isAuth) throws IOException {
        File dir = rootPath.resolve(modelId)
            .toFile();
        boolean v2 = isV2Layout(dir);

        File modelRoot = v2 ? new File(dir, V2_MODEL_DIR) : dir;
        File animationRoot = v2 ? new File(dir, V2_ANIMATION_DIR) : dir;
        File textureRoot = v2 ? new File(dir, V2_TEXTURE_DIR) : dir;

        Map<String, byte[]> model = Maps.newHashMap();
        model.put("main", readModelBytes(dir, new File(modelRoot, MAIN_MODEL_FILE_NAME), v2));
        model.put("arm", readModelBytes(dir, new File(modelRoot, ARM_MODEL_FILE_NAME), false));

        Map<String, byte[]> texture = readTextures(dir, textureRoot, v2);

        Map<String, byte[]> animation = Maps.newHashMap();
        animation.put("main", readAnimationBytes(animationRoot, MAIN_ANIMATION_FILE_NAME));
        animation.put("arm", readAnimationBytes(animationRoot, ARM_ANIMATION_FILE_NAME));
        animation.put("extra", readAnimationBytes(animationRoot, EXTRA_ANIMATION_FILE_NAME));

        return new ModelData(modelId, isAuth, Type.FOLDER, model, texture, animation);
    }

    /**
     * 贴图映射，键是文件名（id 由 {@code ModelIdUtil.getSubModelId} 按文件名拼出来，所以键不能改）。
     * <p>
     * <b>顺序有意义</b>：{@link ServerModelInfo#getTexture()} 取的是集合里的第一个元素，而 1.2.0 的模型
     * 目录里往往同时存在主贴图和别的 png（例如 {@code skin.png} 与 {@code texture.png}）。如果顺序像以前那样
     * 由 HashMap 决定，运行时就会随机挑到另一张，模型看起来"大面积掉贴图"。所以这里用有序 Map，
     * 并把清单 {@code files.player.texture[0].uv} 声明的那张排在最前。
     */
    private static Map<String, byte[]> readTextures(File dir, File textureRoot, boolean v2) throws IOException {
        Map<String, byte[]> texture = Maps.newLinkedHashMap();
        File[] files = textureRoot.listFiles();
        if (files == null) {
            return texture;
        }

        List<File> ordered = new ArrayList<>();
        for (File file : files) {
            if (file.isFile() && file.getName()
                .toLowerCase(Locale.US)
                .endsWith(".png")) {
                ordered.add(file);
            }
        }

        String declared = v2 ? readV2MainTexture(dir) : null;
        if (declared != null) {
            for (int i = 0; i < ordered.size(); i++) {
                if (ordered.get(i)
                    .getName()
                    .equals(declared)) {
                    ordered.add(0, ordered.remove(i));
                    break;
                }
            }
        }

        for (File file : ordered) {
            texture.put(file.getName(), FileUtils.readFileToByteArray(file));
        }
        return texture;
    }

    /** 读 {@code ysm.json -> files.player.texture[0].uv} 的文件名部分；拿不到就返回 null。 */
    private static String readV2MainTexture(File dir) {
        JsonObject manifest = readJson(new File(dir, V2_MANIFEST));
        if (manifest == null) {
            return null;
        }
        JsonObject files = asObject(manifest, "files");
        JsonObject player = files == null ? null : asObject(files, "player");
        JsonArray textures = player == null ? null : asArray(player, "texture");
        if (textures == null || textures.size() == 0) {
            return null;
        }
        JsonElement first = textures.get(0);
        if (!first.isJsonObject()) {
            return null;
        }
        JsonElement uv = first.getAsJsonObject()
            .get("uv");
        if (uv == null || uv.isJsonNull()) {
            return null;
        }
        String path = uv.getAsString()
            .replace('\\', '/');
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static byte[] readModelBytes(File dir, File modelFile, boolean injectV2Metadata) throws IOException {
        String modelJson = FileUtils.readFileToString(modelFile, StandardCharsets.UTF_8);
        if (!injectV2Metadata) {
            // 保持原有行为：解析一次作为校验，但仍然直接把原 JSON 交给运行时
            Converter.fromJsonString(modelJson);
            return modelJson.getBytes(StandardCharsets.UTF_8);
        }

        JsonObject root = new JsonParser().parse(modelJson)
            .getAsJsonObject();
        applyV2Metadata(dir, root);
        String merged = GSON.toJson(root);
        Converter.fromJsonString(merged);
        return merged.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 把 1.2.0 清单里的元数据注入几何文件的
     * {@code minecraft:geometry[0].description}，因为运行时只认这里的
     * {@code ysm_extra_info} / {@code ysm_height_scale} / {@code ysm_width_scale}。
     * <p>
     * GUI 那个"修复"按钮做的是同一件事，区别是它在磁盘上把整个目录摊平（并顺带丢掉 {@code avatar/}、
     * {@code sounds/}、{@code tac}/{@code carryon} 动画等文件）。这里只在内存里合并，不动磁盘、不丢文件。
     */
    private static void applyV2Metadata(File dir, JsonObject mainJson) {
        JsonObject manifest = readJson(new File(dir, V2_MANIFEST));
        if (manifest == null) {
            return;
        }

        JsonObject meta = new JsonObject();
        JsonObject metadata = asObject(manifest, "metadata");
        if (metadata != null) {
            if (metadata.has("name")) {
                meta.add("name", metadata.get("name"));
            }
            if (metadata.has("tips")) {
                meta.add("tips", metadata.get("tips"));
            }
            JsonObject license = asObject(metadata, "license");
            if (license != null && license.has("type")) {
                meta.add("license", license.get("type"));
            }
            JsonArray authors = asArray(metadata, "authors");
            if (authors != null) {
                JsonArray names = new JsonArray();
                for (JsonElement element : authors) {
                    if (element.isJsonObject() && element.getAsJsonObject()
                        .has("name")) {
                        names.add(
                                element.getAsJsonObject()
                                    .get("name"));
                    }
                }
                meta.add("authors", names);
            }
        }

        Double heightScale = null;
        Double widthScale = null;
        JsonObject properties = asObject(manifest, "properties");
        if (properties != null) {
            if (properties.has("height_scale")) {
                heightScale = properties.get("height_scale")
                    .getAsDouble();
            }
            if (properties.has("width_scale")) {
                widthScale = properties.get("width_scale")
                    .getAsDouble();
            }
            JsonObject extraAnimation = asObject(properties, "extra_animation");
            if (extraAnimation != null) {
                JsonArray names = new JsonArray();
                for (Map.Entry<String, JsonElement> entry : extraAnimation.entrySet()) {
                    names.add(entry.getValue());
                }
                meta.add("extra_animation_names", names);
            }
        }

        JsonArray geometry = asArray(mainJson, "minecraft:geometry");
        if (geometry == null || geometry.size() == 0 || !geometry.get(0)
            .isJsonObject()) {
            return;
        }
        JsonObject first = geometry.get(0)
            .getAsJsonObject();
        JsonObject description = asObject(first, "description");
        if (description == null) {
            description = new JsonObject();
            first.add("description", description);
        }
        description.add("ysm_extra_info", meta);
        if (heightScale != null) {
            description.addProperty("ysm_height_scale", heightScale);
        }
        if (widthScale != null) {
            description.addProperty("ysm_width_scale", widthScale);
        }
    }

    private static byte[] readAnimationBytes(File root, String fileName) throws IOException {
        File file = new File(root, fileName);
        if (!file.isFile()) {
            file = CUSTOM.resolve("default/" + fileName)
                .toFile();
        }
        return FileUtils.readFileToByteArray(file);
    }

    private static JsonObject readJson(File file) {
        if (!file.isFile()) {
            return null;
        }
        try {
            JsonElement parsed = new JsonParser().parse(FileUtils.readFileToString(file, StandardCharsets.UTF_8));
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonObject asObject(JsonObject parent, String name) {
        JsonElement element = parent.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static JsonArray asArray(JsonObject parent, String name) {
        JsonElement element = parent.get(name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private static boolean isNotBlankFile(File file) {
        try {
            String fileText = FileUtils.readFileToString(file, StandardCharsets.UTF_8);
            return StringUtils.isNoneBlank(fileText);
        } catch (IOException e) {
            e.printStackTrace();
        }
        return false;
    }
}
