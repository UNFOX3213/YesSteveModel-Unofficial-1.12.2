package com.fox.ysmu;

import com.fox.ysmu.capability.Capabilities;
import com.fox.ysmu.event.CommonEventHandler;
import com.fox.ysmu.network.PacketHandler;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.Map;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.network.NetworkCheckHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;


@Mod(modid = YesSteveModel.MOD_ID, version = Tags.VERSION, name = "ysmu", acceptedMinecraftVersions = "[1.12.2]")
@Mod.EventBusSubscriber()
public class YesSteveModel {

    public static final String MOD_ID = "ysmu";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    @SidedProxy(clientSide = "com.fox.ysmu.client.ClientProxy", serverSide = "com.fox.ysmu.CommonProxy")
    public static CommonProxy proxy;

    public static PacketHandler packetHandler = new PacketHandler();

    @Mod.EventHandler
    // preInit "Run before anything else. Read your config, create blocks, items, etc, and register them with the
    // GameRegistry." (Remove if not needed)
    public void preInit(FMLPreInitializationEvent event) {
        proxy.preInit(event);

        Capabilities.registerCapabilities();
    }

    @Mod.EventHandler
    // load "Do your mod setup. Build whatever data structures you care about. Register recipes." (Remove if not needed)
    public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(new CommonEventHandler());
        proxy.init(event);
        packetHandler.init();
    }

    @Mod.EventHandler
    // postInit "Handle interaction with other mods, complete your setup based on this." (Remove if not needed)
    public void postInit(FMLPostInitializationEvent event) {
        proxy.postInit(event);
    }

    @Mod.EventHandler
    // register server commands in this event handler (Remove if not needed)
    public void serverStarting(FMLServerStartingEvent event) {
        proxy.serverStarting(event);
    }

    /**
     * 让没装本模组的客户端也能连进来 —— 声明这个自定义检查器就会**替换掉** Forge 的默认检查器
     * （{@code NetworkModHolder.DefaultNetworkChecker}），而那条把玩家踢掉的
     * 「Requires version 1.0.1 but mod is not found on client.」正是默认检查器产生的。
     *
     * <p>
     * 背景：模组注册了 {@code ysmu_network} 通道，Forge 因此把它当成「网络模组」，默认要求对端也装。
     * 服务端向未装模组客户端的 mod 列表里找不到 {@code ysmu} 时，握手阶段就会拒绝。
     *
     * <p>
     * 这里一律返回 {@code true}：客户端装不装都放行。真正防止对方掉线的另一半在
     * {@link PacketHandler#sendToClientPlayer} —— 没向服务端打过招呼的客户端，一个包都不会收到。
     */
    @NetworkCheckHandler
    public boolean checkRemote(Map<String, String> remoteMods, Side side) {
        return true;
    }

}
