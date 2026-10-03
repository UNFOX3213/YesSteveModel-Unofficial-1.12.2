package com.fox.ysmu.client;

import com.fox.ysmu.YesSteveModel;
import com.fox.ysmu.data.ModelData;
import com.fox.ysmu.model.ServerModelManager;
import com.fox.ysmu.model.format.FolderFormat;
import net.minecraft.util.ResourceLocation;

import java.util.Collections;
import java.util.List;

/**
 * 客户端侧的「本地模型」加载器。
 *
 * <h2>为什么需要它</h2>
 * 进服时服务端会先让客户端做一次同步：{@code ClientModelManager.sendSyncModelMessage()} 把注册表
 * （{@code MODELS} / {@code SCALE_INFO} / {@code EXTRA_INFO} …）整个清空，之后只由服务端下发的模型重建。
 * 结果就是客户端放在自己 {@code config/ysmu/custom/} 里的模型全部失效——既不出现在模型列表里，
 * 选也选不了。这里把本地模型补注册回去。
 *
 * <h2>规则</h2>
 * <ul>
 *   <li><b>只补注册表里没有的 id</b>：服务端下发过的同名模型优先，本地不会把它覆盖掉。</li>
 *   <li><b>可以被反复调用</b>：服务端再次同步（例如 {@code /ysm} 重载）把注册表清空后，
 *       下一次查找模型时这里会自动把本地模型再补回去，不需要额外的钩子。</li>
 *   <li><b>只注册配置目录里的「完整模型目录」</b>：判定条件与 {@link FolderFormat} 一致
 *       （同时有 main.json、arm.json 和至少一张 png）。</li>
 * </ul>
 *
 * <p>
 * 注意：解析本地模型（读盘 + 解 JSON）发生在第一次调用时所在的线程，也就是渲染线程。数量不多的
 * 情况下开销可以接受；如果本地有大量模型，首次进入世界可能会有一帧卡顿。
 */
public final class LocalModelLoader {

    private LocalModelLoader() {}

    /** 本地 custom 目录里的模型 id 缓存，避免每帧都去扫盘。 */
    private static volatile List<String> cachedIds;

    /**
     * 把本地模型里「注册表中还没有的」补注册进去。可以安全地频繁调用：命中缓存后只是一次集合查找。
     */
    public static void ensureRegistered() {
        List<String> ids = localIds();
        if (ids.isEmpty()) {
            return;
        }
        if (!anyMissing(ids)) {
            return;
        }
        for (String id : ids) {
            ResourceLocation modelId = toResourceLocation(id);
            if (ClientModelManager.MODELS.containsKey(modelId)) {
                // 服务端已经下发过同名模型，以服务端为准
                continue;
            }
            register(id, modelId);
        }
    }

    /** 丢弃 id 缓存，下次调用重新扫描磁盘（本地新增/删除模型后可用）。 */
    public static void invalidate() {
        cachedIds = null;
    }

    private static void register(String id, ResourceLocation modelId) {
        try {
            ModelData data = FolderFormat.getModelData(ServerModelManager.CUSTOM, id, false);
            ClientModelManager.registerAll(data);
            YesSteveModel.LOGGER.debug("[ysmu] 已加载本地模型 {}", modelId);
        } catch (Exception e) {
            // 单个本地模型坏了不能影响渲染
            YesSteveModel.LOGGER.warn("[ysmu] 本地模型 {} 加载失败: {}", id, e.toString());
        }
    }

    private static boolean anyMissing(List<String> ids) {
        for (String id : ids) {
            if (!ClientModelManager.MODELS.containsKey(toResourceLocation(id))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> localIds() {
        List<String> ids = cachedIds;
        if (ids == null) {
            try {
                ids = FolderFormat.listModelIds(ServerModelManager.CUSTOM);
            } catch (Exception e) {
                YesSteveModel.LOGGER.warn("[ysmu] 扫描本地模型目录失败: {}", e.toString());
                ids = Collections.emptyList();
            }
            cachedIds = ids;
        }
        return ids;
    }

    private static ResourceLocation toResourceLocation(String id) {
        return new ResourceLocation(YesSteveModel.MOD_ID, id);
    }
}
