package net.minecraft.util;

/**
 * Compile-only stub. Never packaged into the jar.
 */
public class ResourceLocation {

    public ResourceLocation(String resourceName) {}

    public ResourceLocation(String resourceDomainIn, String resourcePathIn) {}

    // MCP names: what the repository source calls.
    public String getPath() {
        return "";
    }

    public String getNamespace() {
        return "";
    }

    // SRG names: what the classes already inside the published jar call, because the
    // shipped jar is remapped. Needed so the test can link against the real ModelIdUtil.
    public String func_110623_a() {
        return "";
    }

    public String func_110624_b() {
        return "";
    }
}
