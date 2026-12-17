import io.github.leafyezi233.packetpress.lan.LanGui;
import io.github.leafyezi233.packetpress.lan.LanTransformer;
import io.github.leafyezi233.packetpress.lan.LanOptions;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.io.*;
import java.util.Arrays;
import java.util.jar.*;

public final class LanTransformerTest {
    static final String INTEGRATED = "net.minecraft.server.integrated.IntegratedServer";
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        byte[] original;
        try (JarFile jar = new JarFile(args[0]);
             InputStream in = jar.getInputStream(jar.getJarEntry("bsx.class"));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
            original = out.toByteArray();
        }
        LanTransformer transform = new LanTransformer();
        require(transform.transform("bsx", "net.minecraft.server.dedicated.DedicatedServer", original) == original);
        byte[] result = transform.transform("bsx", INTEGRATED, original);
        require(!Arrays.equals(original, result));
        ClassNode transformed = new ClassNode(Opcodes.ASM5);
        new ClassReader(result).accept(transformed, 0);
        int matches = 0;
        int afterBindNames = 0;
        MethodNode added = null;
        for (Object item : transformed.methods) {
            MethodNode m = (MethodNode) item;
            if (m.name.equals("packetpress$pickLanPort")) { added = m; continue; }
            if (!m.name.equals("a") || !m.desc.equals("(Lahk;Z)Ljava/lang/String;")) continue;
            for (AbstractInsnNode insn : m.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.name.equals("takeName")) {
                    require(call.getPrevious() instanceof MethodInsnNode);
                    require(((MethodInsnNode) call.getPrevious()).name.equals("ae"));
                    boolean afterBind = false;
                    for (AbstractInsnNode old = call.getPrevious(); old != null; old = old.getPrevious()) {
                        if (old instanceof MethodInsnNode) {
                            MethodInsnNode bind = (MethodInsnNode) old;
                            if (bind.owner.equals("nc") && bind.name.equals("a") &&
                                    bind.desc.equals("(Ljava/net/InetAddress;I)V")) afterBind = true;
                        }
                    }
                    require(afterBind);
                    afterBindNames++;
                    m.instructions.remove(call);
                }
                if (!call.name.equals("packetpress$pickLanPort")) continue;
                matches++;
                m.instructions.set(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, "pv", "a", "()I", false));
            }
        }
        require(matches == 1 && afterBindNames == 1 && added != null);
        // Execute the exact injected Java 8 bytecode with official vanilla HttpUtil still at pv.a.
        ClassNode harness = new ClassNode(Opcodes.ASM5);
        harness.version = Opcodes.V1_8;
        harness.access = Opcodes.ACC_PUBLIC;
        harness.name = "PacketPressLanBridgeHarness";
        harness.superName = "java/lang/Object";
        added.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
        harness.methods.add(added);
        ClassWriter standalone = new ClassWriter(0);
        harness.accept(standalone);
        final byte[] executable = standalone.toByteArray();
        Class<?> h = new ClassLoader(LanTransformerTest.class.getClassLoader()) {
            Class<?> create() { return defineClass("PacketPressLanBridgeHarness", executable, 0, executable.length); }
        }.create();
        java.lang.reflect.Field next = LanOptions.class.getDeclaredField("NEXT_PORT");
        next.setAccessible(true);
        @SuppressWarnings("unchecked") ThreadLocal<Integer> requested = (ThreadLocal<Integer>) next.get(null);
        requested.set(25591);
        require(Integer.valueOf(25591).equals(h.getMethod("packetpress$pickLanPort").invoke(null)));
        require(requested.get() == null);
        transformed.methods.remove(added);
        ClassWriter revert = new ClassWriter(0);
        transformed.accept(revert);
        ClassNode vanilla = new ClassNode(Opcodes.ASM5);
        new ClassReader(original).accept(vanilla, 0);
        ClassWriter normalized = new ClassWriter(0);
        vanilla.accept(normalized);
        require(Arrays.equals(normalized.toByteArray(), revert.toByteArray()));
        byte[] screen;
        try (JarFile jar = new JarFile(args[0]);
             InputStream in = jar.getInputStream(jar.getJarEntry("bdz.class"));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
            screen = out.toByteArray();
        }
        String screenName = "net.minecraft.client.gui.GuiShareToLan";
        byte[] edit = transform.transform("bdz", screenName, screen);
        require(!Arrays.equals(screen, edit));
        ClassNode edited = new ClassNode(Opcodes.ASM5);
        new ClassReader(edit).accept(edited, 0);
        MethodNode keyHook = null;
        for (Object entry : edited.methods) {
            MethodNode m = (MethodNode) entry;
            if (m.name.equals("a") && m.desc.equals("(CI)V")) keyHook = m;
        }
        require(keyHook != null);
        int parentDelegation = 0;
        for (AbstractInsnNode x : keyHook.instructions.toArray()) {
            if (x.getOpcode() != Opcodes.INVOKESPECIAL || !(x instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) x;
            if (call.owner.equals("bdw") && call.name.equals("a") && call.desc.equals("(CI)V")) parentDelegation++;
        }
        require(parentDelegation == 1);
        require(transform.transform("bdz", screenName, edit) == edit);
        edited.methods.remove(keyHook);
        int clearedNativeReturn = 0;
        for (Object entry : edited.methods) {
            MethodNode m = (MethodNode) entry;
            for (AbstractInsnNode instruction : m.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode &&
                    ((MethodInsnNode) instruction).name.equals("afterNativeAction")) {
                    require(m.name.equals("a") && m.desc.equals("(Lbcb;)V"));
                    require(instruction.getNext().getOpcode() == Opcodes.RETURN);
                    clearedNativeReturn++;
                    m.instructions.remove(instruction);
                }
            }
        }
        require(clearedNativeReturn == 1);
        ClassReader readScreen = new ClassReader(screen);
        ClassWriter originalScreen = new ClassWriter(0);
        ClassNode originalNode = new ClassNode(Opcodes.ASM5);
        readScreen.accept(originalNode, 0);
        originalNode.accept(originalScreen);
        ClassWriter revertedScreen = new ClassWriter(0);
        edited.accept(revertedScreen);
        require(Arrays.equals(originalScreen.toByteArray(), revertedScreen.toByteArray()));
        Class<?> selection = Class.forName("io.github.leafyezi233.packetpress.lan.LanGui$Selection");
        java.lang.reflect.Constructor<?> config = selection.getDeclaredConstructor(int.class);
        config.setAccessible(true);
        java.lang.reflect.Method input = selection.getDeclaredMethod("edit", char.class, int.class);
        java.lang.reflect.Method port = selection.getDeclaredMethod("port");
        input.setAccessible(true); port.setAccessible(true);
        for (int target : new int[] {1024, 23456, 65535, 1, 999, 65536, 99999}) {
            Object state = config.newInstance(25565);
            require(port.invoke(state).equals(25565));
            for (char c : Integer.toString(target).toCharArray())
                require(input.invoke(state, c, 2).equals(true));
            require(port.invoke(state).equals(target >= 1024 && target <= 65535 ? target : 0));
            require(input.invoke(state, (char)27, 1).equals(false));
            require(input.invoke(state, (char)8, 14).equals(true));
            require(port.invoke(state).equals(target / 10 >= 1024 ? target / 10 : 0));
        }
        System.out.println("LAN screen: exact official keyboard hook, parent fallback, idempotence, integer entry, boundaries and Backspace verified.");
        java.lang.reflect.Field pendingNameField = LanOptions.class.getDeclaredField("NEXT_NAME");
        pendingNameField.setAccessible(true);
        @SuppressWarnings("unchecked") ThreadLocal<String> pendingName =
            (ThreadLocal<String>) pendingNameField.get(null);
        require(LanOptions.takeName("Mojang").equals("Mojang"));
        pendingName.set("");
        require(LanOptions.takeName("Mojang").equals("Mojang"));
        pendingName.set("Custom room");
        require(LanOptions.takeName("Mojang").equals("Custom room"));
        require(LanOptions.takeName("Mojang").equals("Mojang"));
        pendingName.set("Failed bind does not consume yet");
        requested.set(23456);
        // Failed-bind normal exit reaches the native action's injected cleanup.
        LanGui.afterNativeAction();
        require(requested.get() == null && pendingName.get() == null &&
            LanOptions.takeName("Mojang").equals("Mojang"));
        java.lang.reflect.Method editName = selection.getDeclaredMethod("editName", char.class, int.class);
        java.lang.reflect.Field name = selection.getDeclaredField("name");
        editName.setAccessible(true); name.setAccessible(true);
        Object label = config.newInstance(25565);
        for (char c : "叶子的房间[a]".toCharArray()) require(editName.invoke(label, c, 2).equals(true));
        require(name.get(label).equals("叶子的房间a"));
        require(editName.invoke(label, (char)8, 14).equals(true));
        require(name.get(label).equals("叶子的房间"));
        require(editName.invoke(label, (char)27, 1).equals(false));
        System.out.println("LAN broadcast: native bind-success-only label, defaults, one-shot scope, failed-bind cleanup, and safe label editing verified.");
        System.clearProperty(LanOptions.PORT_PROPERTY);
        System.out.println("LAN transformer: official integrated bytecode changes only the selected port and discovery name call sites; option scope verified, dedicated bypass unchanged.");
    }
}
