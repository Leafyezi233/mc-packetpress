import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;

import java.net.URLClassLoader;
import java.util.HashMap;

/** Boot Forge's event transformer and class loader in isolation; never start a game or server. */
public final class ForgeBootstrap {
    public static void main(String[] args) throws Exception {
        URLClassLoader parent = (URLClassLoader) ForgeBootstrap.class.getClassLoader();
        Launch.classLoader = new LaunchClassLoader(parent.getURLs());
        Launch.blackboard = new HashMap<String, Object>();
        Thread.currentThread().setContextClassLoader(Launch.classLoader);
        Launch.classLoader.addTransformerExclusion("com.google.common.");
        Launch.classLoader.addTransformerExclusion("org.objectweb.asm.");
        Launch.classLoader.addTransformerExclusion("io.netty.");
        Launch.classLoader.addTransformerExclusion("cpw.mods.fml.common.asm.");
        Launch.classLoader.registerTransformer("cpw.mods.fml.common.asm.transformers.EventSubscriptionTransformer");
        Launch.classLoader.loadClass("ForgeWireTest").getMethod("main", String[].class)
                .invoke(null, (Object) args);
    }
}
