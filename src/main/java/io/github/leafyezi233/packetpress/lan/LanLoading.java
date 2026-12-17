package io.github.leafyezi233.packetpress.lan;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.util.Map;

@IFMLLoadingPlugin.Name("PacketPress LAN")
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1001)
@IFMLLoadingPlugin.TransformerExclusions("io.github.leafyezi233.packetpress.lan.")
public final class LanLoading implements IFMLLoadingPlugin {
    public String[] getASMTransformerClass() { return new String[] { "io.github.leafyezi233.packetpress.lan.LanTransformer" }; }
    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public String getAccessTransformerClass() { return null; }
    public void injectData(Map<String,Object> data) {
        LanTransformer.runtimeDeobfuscationEnabled = !Boolean.FALSE.equals(data.get("runtimeDeobfuscationEnabled"));
    }
}
