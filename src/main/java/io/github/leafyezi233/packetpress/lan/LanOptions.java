package io.github.leafyezi233.packetpress.lan;

import java.io.IOException;

public final class LanOptions {
    static volatile boolean installed;
    static final ThreadLocal<String> NEXT_NAME = new ThreadLocal<String>();
    public static String takeName(String original) {
        String name = NEXT_NAME.get();
        NEXT_NAME.remove();
        return name == null || name.isEmpty() ? original : name;
    }
    static void clear() {
        NEXT_PORT.remove();
        NEXT_NAME.remove();
    }
    static final ThreadLocal<Integer> NEXT_PORT = new ThreadLocal<Integer>();
    public static int takePort() {
        Integer port = NEXT_PORT.get();
        NEXT_PORT.remove();
        return port == null ? 0 : port;
    }
    private LanOptions() {}
    public static final String PORT_PROPERTY = "packetpress.lan.port";

    public static int fixedPort() throws IOException {
        String raw = System.getProperty(PORT_PROPERTY, "auto");
        if ("auto".equalsIgnoreCase(raw)) return 0;
        try {
            if (!raw.matches("[0-9]{1,5}")) throw new IllegalArgumentException();
            int port = Integer.parseInt(raw);
            if (port >= 1024 && port <= 65535) return port;
        } catch (IllegalArgumentException ignored) {}
        throw new IOException(PORT_PROPERTY + " must be auto or a port in 1024–65535");
    }
}
