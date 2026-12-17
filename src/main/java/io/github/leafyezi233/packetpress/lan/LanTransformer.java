package io.github.leafyezi233.packetpress.lan;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

public final class LanTransformer implements IClassTransformer, Opcodes {
    private static final String SERVER = "net.minecraft.server.integrated.IntegratedServer";
    private static final String GUI = "net.minecraft.client.gui.GuiShareToLan";
    static volatile boolean editKeysInstalled;
    static volatile boolean roomNameInstalled;
    static volatile boolean runtimeDeobfuscationEnabled = true;
    private static final String HTTP = "net/minecraft/util/HttpUtil";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) return null;
        if (GUI.equals(transformedName)) return editLanScreen(bytes);
        if (!SERVER.equals(transformedName)) return bytes;
        ClassNode node = new ClassNode(ASM5);
        new ClassReader(bytes).accept(node, 0);
        String desc = "(Lnet/minecraft/world/WorldSettings\u0024GameType;Z)Ljava/lang/String;";
        MethodInsnNode original = null;
        MethodNode target = null;
        int count = 0;
        for (Object entry : node.methods) {
            MethodNode m = (MethodNode) entry;
            boolean obf = node.name.equals("bsx");
            if (!(obf ? m.name.equals("a") && m.desc.equals("(Lahk;Z)Ljava/lang/String;")
                : (m.name.equals("func_71206_a") || m.name.equals("shareToLAN")) && m.desc.equals(desc))) continue;
            for (AbstractInsnNode op : m.instructions.toArray()) {
                if (op.getOpcode() != INVOKESTATIC || !(op instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) op;
                if (call.desc.equals("()I") && (obf ? call.owner.equals("pv") && call.name.equals("a")
                    : call.owner.equals(HTTP) && (call.name.equals("func_76181_a") || call.name.equals("getSuitableLanPort")))) {
                    count++; original = call; target = m;
                }
            }
        }
        if (count != 1) {
            System.err.println("[PacketPress LAN] exact vanilla lookup not found; not altering IntegratedServer.");
            return bytes;
        }
        String helper = "packetpress$pickLanPort";
        for (Object entry : node.methods) {
            if (((MethodNode) entry).name.equals(helper)) return bytes;
        }
        MethodNode bridge = new MethodNode(ASM5, ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC,
                helper, "()I", null, new String[] {"java/io/IOException"});
        LabelNode normal = new LabelNode();
        bridge.instructions.add(new MethodInsnNode(INVOKESTATIC,
                "io/github/leafyezi233/packetpress/lan/LanOptions", "takePort", "()I", false));
        bridge.instructions.add(new InsnNode(DUP));
        bridge.instructions.add(new JumpInsnNode(IFEQ, normal));
        bridge.instructions.add(new InsnNode(IRETURN));
        bridge.instructions.add(normal);
        bridge.instructions.add(new FrameNode(F_SAME1, 0, null, 1, new Object[] {INTEGER}));
        bridge.instructions.add(new InsnNode(POP));
        bridge.instructions.add(new MethodInsnNode(INVOKESTATIC, original.owner, original.name, original.desc, false));
        bridge.instructions.add(new InsnNode(IRETURN));
        bridge.maxStack = 2;
        node.methods.add(bridge);
        target.instructions.set(original, new MethodInsnNode(INVOKESTATIC, node.name, helper, "()I", false));
        MethodInsnNode nativeName = null;
        boolean nativeBroadcast = false;
        int names = 0;
        boolean obf = node.name.equals("bsx");
        for (AbstractInsnNode op : target.instructions.toArray()) {
            if (!(op instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) op;
            if (call.getOpcode() == INVOKEVIRTUAL && call.desc.equals("()Ljava/lang/String;") &&
                (call.owner.equals(node.name) || call.owner.equals("net/minecraft/server/MinecraftServer")) &&
                (obf ? call.name.equals("ae") : (call.name.equals("func_71273_Y") || call.name.equals("getMOTD")))) {
                names++;
                nativeName = call;
            }
            if (call.getOpcode() == INVOKESPECIAL && call.name.equals("<init>") &&
                call.desc.equals("(Ljava/lang/String;Ljava/lang/String;)V") &&
                call.owner.equals(obf ? "bte" : "net/minecraft/client/multiplayer/ThreadLanServerPing")) {
                nativeBroadcast = nativeName != null;
            }
        }
        if (names == 1 && nativeBroadcast) {
            target.instructions.insert(nativeName, new MethodInsnNode(INVOKESTATIC,
                    "io/github/leafyezi233/packetpress/lan/LanOptions", "takeName",
                    "(Ljava/lang/String;)Ljava/lang/String;", false));
            roomNameInstalled = true;
        }
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        byte[] result = writer.toByteArray();
        LanOptions.installed = true;
        return result;
    }
    private static byte[] editLanScreen(byte[] bytes) {
        ClassNode gui = new ClassNode(ASM5);
        new ClassReader(bytes).accept(gui, 0);
        boolean obf = gui.name.equals("bdz") && gui.superName.equals("bdw");
        if (!obf && !(gui.name.equals("net/minecraft/client/gui/GuiShareToLan") &&
            gui.superName.equals("net/minecraft/client/gui/GuiScreen"))) return bytes;
        String upstream = obf ? "a" : (runtimeDeobfuscationEnabled ? "func_73869_a" : "keyTyped");
        for (Object entry : gui.methods) {
            MethodNode method = (MethodNode) entry;
            if (method.desc.equals("(CI)V")) return bytes;
        }
        MethodNode keys = new MethodNode(ASM5, ACC_PROTECTED, upstream, "(CI)V", null, null);
        LabelNode normal = new LabelNode();
        keys.instructions.add(new VarInsnNode(ALOAD, 0));
        keys.instructions.add(new VarInsnNode(ILOAD, 1));
        keys.instructions.add(new VarInsnNode(ILOAD, 2));
        keys.instructions.add(new MethodInsnNode(INVOKESTATIC,
                "io/github/leafyezi233/packetpress/lan/LanGui", "key", "(Ljava/lang/Object;CI)Z", false));
        keys.instructions.add(new JumpInsnNode(IFEQ, normal));
        keys.instructions.add(new InsnNode(RETURN));
        keys.instructions.add(normal);
        keys.instructions.add(new FrameNode(F_SAME, 0, null, 0, null));
        keys.instructions.add(new VarInsnNode(ALOAD, 0));
        keys.instructions.add(new VarInsnNode(ILOAD, 1));
        keys.instructions.add(new VarInsnNode(ILOAD, 2));
        keys.instructions.add(new MethodInsnNode(INVOKESPECIAL, gui.superName, upstream, "(CI)V", false));
        keys.instructions.add(new InsnNode(RETURN));
        keys.maxStack = keys.maxLocals = 3;
        gui.methods.add(keys);
        // Forge 1.7.10 may not fire a post action event when vanilla closes this
        // screen on Start. Drop stale room edits after the native handler returns.
        for (Object entry : gui.methods) {
            MethodNode method = (MethodNode) entry;
            String buttonDesc = obf ? "(Lbcb;)V" : "(Lnet/minecraft/client/gui/GuiButton;)V";
            if (!method.desc.equals(buttonDesc) || !method.name.equals(obf ? "a" :
                    (runtimeDeobfuscationEnabled ? "func_146284_a" : "actionPerformed"))) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn.getOpcode() == RETURN) method.instructions.insertBefore(insn,
                        new MethodInsnNode(INVOKESTATIC, "io/github/leafyezi233/packetpress/lan/LanGui",
                                "afterNativeAction", "()V", false));
            }
        }
        ClassWriter writer = new ClassWriter(0);
        gui.accept(writer);
        byte[] result = writer.toByteArray();
        editKeysInstalled = true;
        return result;
    }

}
