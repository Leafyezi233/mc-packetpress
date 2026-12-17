package io.github.leafyezi233.packetpress.lan;

import java.lang.reflect.Field;
import java.io.IOException;
import java.util.Map;
import java.util.WeakHashMap;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;

public final class LanGui {
    static final Map<Object, Selection> screens = new WeakHashMap<Object, Selection>();

    public static void register() {
        MinecraftForge.EVENT_BUS.register(new LanGui());
    }
    @SubscribeEvent
    @SuppressWarnings("unchecked")
    public void open(GuiScreenEvent.InitGuiEvent.Post event) {
        if (!LanOptions.installed) return;
        try {
            Object gui = GuiScreenEvent.class.getField("gui").get(event);
            if (!gui.getClass().getName().equals("net.minecraft.client.gui.GuiShareToLan")) return;
            int width = field(gui, "field_146294_l", "width").getInt(gui);
            int height = field(gui, "field_146295_m", "height").getInt(gui);
            if (height < 177 || width < 160 || event.buttonList.isEmpty()) return;
            Object first = event.buttonList.get(0);
            Class<?> button = field(first, "field_146127_k", "id").getDeclaringClass();
            int port = LanOptions.fixedPort();
            Selection s = new Selection(port == 0 ? 25565 : port);
            s.button = button.getConstructor(int.class, int.class, int.class, int.class, int.class, String.class)
                .newInstance(0x5050, width / 2 - 75, 126, 150, 20, s.caption());
            if (height >= 201 && LanTransformer.editKeysInstalled && LanTransformer.roomNameInstalled) {
                s.nameButton = button.getConstructor(int.class, int.class, int.class, int.class, int.class, String.class)
                    .newInstance(0x5051, width / 2 - 75, 149, 150, 20, s.nameCaption());
                event.buttonList.add(s.nameButton);
            }
            event.buttonList.add(s.button);
            screens.put(gui, s);
        } catch (ReflectiveOperationException | IOException e) {
            System.err.println("[PacketPress LAN] Port selector unavailable: " + e.getMessage());
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void click(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        LanOptions.clear();
        try {
            Object gui = GuiScreenEvent.class.getField("gui").get(event);
            Selection s = screens.get(gui);
            if (s == null) return;
            Object button = GuiScreenEvent.ActionPerformedEvent.class.getField("button").get(event);
            if (button == s.button) {
                event.setCanceled(true);
                s.fixed = !s.fixed;
                s.nameFocused = false;
                if (s.nameButton != null) field(s.nameButton, "field_146126_j", "displayString").set(s.nameButton, s.nameCaption());
                field(button, "field_146126_j", "displayString").set(button, s.caption());
            } else if (button == s.nameButton) {
                event.setCanceled(true);
                s.nameFocused = !s.nameFocused;
                field(s.nameButton, "field_146126_j", "displayString").set(s.nameButton, s.nameCaption());
            } else {
                int id = field(button, "field_146127_k", "id").getInt(button);
                if (id == 101 && s.fixed) {
                    int selected = s.port();
                    if (selected == 0) {
                        event.setCanceled(true);
                        LanOptions.NEXT_PORT.remove();
                        field(s.button, "field_146126_j", "displayString").set(s.button, "Port must be 1024-65535");
                    } else LanOptions.NEXT_PORT.set(selected);
                } else LanOptions.NEXT_PORT.remove();
                if (id == 101 && !event.isCanceled() && !s.name.trim().isEmpty())
                    LanOptions.NEXT_NAME.set(s.name.trim());
            }
        } catch (ReflectiveOperationException e) {
            LanOptions.clear();
        }
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public void after(GuiScreenEvent.ActionPerformedEvent.Post event) {
        LanOptions.clear();
    }
    public static void afterNativeAction() { LanOptions.clear(); }
    static Field field(Object instance, String srg, String mcp) throws NoSuchFieldException {
        try { return instance.getClass().getField(srg); }
        catch (NoSuchFieldException e) { return instance.getClass().getField(mcp); }
    }
    /** Handle only digit entry and backspace in this mod's own LAN screen. */
    public static boolean key(Object screen, char typed, int keyCode) {
        Selection state = screens.get(screen);
        if (state == null) return false;
        if (state.nameFocused) {
            if (!state.editName(typed, keyCode)) return false;
            try {
                field(state.nameButton, "field_146126_j", "displayString").set(state.nameButton, state.nameCaption());
            } catch (ReflectiveOperationException e) {
                state.nameFocused = false;
                state.name = "";
            }
            return true;
        }
        if (!state.fixed || !state.edit(typed, keyCode)) return false;
        try {
            field(state.button, "field_146126_j", "displayString").set(state.button, state.caption());
        } catch (ReflectiveOperationException e) {
            // Keep the actual requested value in sync with the displayed control.
            state.fixed = false;
        }
        return true;
    }
    static final class Selection {
        String digits;
        boolean typed;
        boolean fixed;
        Object button;
        Object nameButton;
        String name = "";
        boolean nameFocused;
        String nameCaption() {
            String preview = name.length() > 12 ? name.substring(0, 10) + "..." : name;
            if (nameFocused) return "Room: " + preview + "_";
            return "Room: " + (preview.isEmpty() ? "Default" : preview);
        }
        boolean editName(char c, int keyCode) {
            if (keyCode == 14) {
                if (!name.isEmpty()) name = name.substring(0, name.length() - 1);
                return true;
            }
            if (c < ' ' || Character.isISOControl(c) || Character.isSurrogate(c)) return false;
            if (c != '[' && c != ']' && c != '§' && name.length() < 24) name += c;
            return true;
        }
        Selection(int port) { this.digits = Integer.toString(port); }
        boolean edit(char c, int key) {
            if (key == 14) {
                digits = digits.isEmpty() ? "" : digits.substring(0, digits.length() - 1);
            } else if (c >= '0' && c <= '9') {
                if (!typed) digits = "";
                if (digits.length() < 5) digits += c;
            } else return false;
            typed = true;
            return true;
        }
        int port() {
            if (digits.isEmpty()) return 0;
            int n = Integer.parseInt(digits);
            return n >= 1024 && n <= 65535 ? n : 0;
        }
        String caption() {
            return fixed ? "LAN Port: " + digits + (LanTransformer.editKeysInstalled ? " (type)" : "") : "LAN Port: Auto";
        }
    }
}
