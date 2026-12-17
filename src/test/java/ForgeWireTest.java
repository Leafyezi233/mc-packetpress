import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.LoadController;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.IFMLSidedHandler;
import cpw.mods.fml.common.eventhandler.EventBus;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.NetworkEventFiringHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.handshake.NetworkDispatcher;
import cpw.mods.fml.common.network.handshake.FMLHandshakeMessage;
import cpw.mods.fml.common.DummyModContainer;
import cpw.mods.fml.common.ModMetadata;
import cpw.mods.fml.common.discovery.ASMDataTable;
import cpw.mods.fml.common.network.internal.NetworkModHolder;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import io.github.leafyezi233.packetpress.PacketPress;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;
import javax.crypto.spec.SecretKeySpec;

/**
 * Offline fixture. Official server classes use the default package, hence no package here.
 * Real codecs: fc/fd (length), ez/fa (packets), eh/ei (encryption), iz/gr (custom payload).
 * --forge-check also exercises upstream FML registration, dispatcher and event buses.
 * Player lifecycle and final game-thread delivery are simulated, not a live login.
 */
public final class ForgeWireTest {
    private static int checks;
    private static final String CHANNEL = "PktPress|Z1";
    private static final byte[] EXAMPLE = new byte[8192];
    private static final PacketPress MOD = new PacketPress();
    private static EventBus bus;
    private static EventBus messages;

    private static java.lang.reflect.Field field(Class<?> type, String name) throws Exception {
        java.lang.reflect.Field value = type.getDeclaredField(name);
        value.setAccessible(true);
        return value;
    }

    private static void forgeInit(ModMetadata meta) throws Exception {
        // Supply only the launcher context the offline test lacks. FML's event transformer,
        // registries, listener generation and dispatch all come from the official jar.
        Loader.injectData("7", "10", "99", "99", "1.7.10", "9.05", new java.io.File("."),
                Collections.emptyList());
        Loader loader = Loader.instance();
        LoadController controller = new LoadController(loader);
        field(LoadController.class, "activeContainer").set(controller, new DummyModContainer(meta));
        field(Loader.class, "modController").set(loader, controller);
        Object side = java.lang.reflect.Proxy.newProxyInstance(IFMLSidedHandler.class.getClassLoader(),
                new Class<?>[] {IFMLSidedHandler.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("getSide")) return Side.SERVER;
                    if (method.getName().equals("fireNetRegistrationEvent")) {
                        // No actual player handler in this fixture. Keep the FML registration payload
                        // and dispatcher intact and substitute only the side-specific player type.
                        @SuppressWarnings("unchecked")
                        java.util.Set<String> names = (java.util.Set<String>) arguments[2];
                        ((EventBus) arguments[0]).post(new FMLNetworkEvent.CustomPacketRegistrationEvent<>(
                                (ej) arguments[1], names, (String) arguments[3], (Side) arguments[4], fb.class));
                        return null;
                    }
                    throw new AssertionError("Unexpected server access: " + method.getName());
                });
        field(FMLCommonHandler.class, "sidedDelegate").set(FMLCommonHandler.instance(), side);
        MOD.init(new FMLInitializationEvent());
        bus = FMLCommonHandler.instance().bus();
        NetworkRegistry registry = NetworkRegistry.INSTANCE;
        for (Side s : Side.values()) check(registry.channelNamesFor(s).contains(CHANNEL), "no channel on " + s);
        NetworkEventFiringHandler handler = registry.getChannel(CHANNEL, Side.SERVER)
                .pipeline().get(NetworkEventFiringHandler.class);
        Object channel = field(NetworkEventFiringHandler.class, "eventChannel").get(handler);
        messages = (EventBus) field(FMLEventChannel.class, "eventBus").get(channel);
        check(bus != null && messages != null, "FML registration missing");
    }


    private static void check(boolean ok, String reason) {
        checks++;
        if (!ok) throw new AssertionError(reason);
    }

    // Vanilla ej lacks the public channel() accessor that Forge adds to NetworkManager.
    public static final class ForgeManager extends ej {
        private final Channel channel;
        public ForgeManager(boolean client, Channel channel) {
            super(client);
            this.channel = channel;
        }
        public Channel channel() { return channel; }
    }

    private static ft payload(boolean client, String name, byte[] data) {
        if (!client) return new gr(name, data);
        // The server jar strips the CLIENT-only C17 constructor. Use its real read method.
        et body = new et(Unpooled.buffer());
        try {
            body.a(name);
            body.writeShort(data.length).writeBytes(data);
            iz packet = new iz();
            packet.a(body);
            return packet;
        } finally {
            body.release();
        }
    }

    private static final class Endpoint {
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelDuplexHandler());
        final ej manager;
        final Side side;
        final boolean client;
        Endpoint(boolean client, boolean encrypted) throws Exception {
            this(client, encrypted, true);
        }

        Endpoint(final boolean client, boolean encrypted, boolean inPlay) throws Exception {
            this.client = client;
            this.side = client ? Side.CLIENT : Side.SERVER;
            this.manager = Boolean.getBoolean("packetpress.test.patched") ?
                    new ej(client) : new ForgeManager(client, channel);
            ChannelPipeline p = channel.pipeline();
            // Delegate only the FML proxy -> packet conversion; no fake vanilla codec.
            p.addFirst("fml:packet_handler", new ChannelDuplexHandler() {
                @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    if (msg instanceof FMLProxyPacket) {
                        FMLProxyPacket proxy = (FMLProxyPacket) msg;
                        msg = client ? payload(true, proxy.channel(), proxy.payload().array())
                                     : proxy.toS3FPacket();
                        proxy.payload().release();
                    }
                    ctx.write(msg, promise);
                }
            });
            p.addFirst("encoder", new fa(ej.h));
            p.addFirst("prepender", new fd());
            p.addFirst("decoder", new ez(ej.h));
            p.addFirst("splitter", new fc());
            manager.channelActive(p.context("fml:packet_handler"));
            manager.a(eo.d); // LOGIN
            if (encrypted) manager.a(new SecretKeySpec(new byte[16], "AES"));
            if (inPlay) play();
        }

        void play() {
            manager.a(eo.b);
            if (bus == null) return;
            // The real dispatcher reads REGISTER and delivers custom packets, and converts
            // outbound READY to C17 / S3F. Skip game bootstrap (requires a world and player).
            NetworkDispatcher dispatcher = client ? new NetworkDispatcher(manager) {
                @Override public void handlerAdded(ChannelHandlerContext ctx) {}
            } : new NetworkDispatcher(manager, null) {
                @Override public void handlerAdded(ChannelHandlerContext ctx) {}
            };
            channel.pipeline().replace("fml:packet_handler", "fml:packet_handler", dispatcher);
        }

        void advertiseTo(Endpoint peer, java.util.Set<String> names) {
            check(channel.writeOutbound(FMLHandshakeMessage.makeCustomChannelRegistration(names)), "no REGISTER");
            check(!peer.channel.writeInbound(Unpooled.wrappedBuffer(takeWire())), "REGISTER leaked");
            peer.channel.runPendingTasks();
            peer.channel.checkException();
        }

        void register(String operation, String name) {
            FMLNetworkEvent.CustomPacketRegistrationEvent<fb> event =
                    new FMLNetworkEvent.CustomPacketRegistrationEvent<>(manager, Collections.singleton(name),
                            operation, side, fb.class);
            if (bus == null) MOD.registration(event); else bus.post(event);
            channel.runPendingTasks();
        }

        void connect() {
            if (client) {
                FMLNetworkEvent.ClientConnectedToServerEvent event =
                        new FMLNetworkEvent.ClientConnectedToServerEvent(manager, "MODDED");
                if (bus == null) MOD.clientConnected(event); else bus.post(event);
            } else {
                FMLNetworkEvent.ServerConnectionFromClientEvent event =
                        new FMLNetworkEvent.ServerConnectionFromClientEvent(manager);
                if (bus == null) MOD.serverConnected(event); else bus.post(event);
            }
            channel.runPendingTasks();
            channel.checkException();
        }

        void ready(byte[] bytes) {
            FMLProxyPacket packet = new FMLProxyPacket(Unpooled.wrappedBuffer(bytes), CHANNEL);
            try {
                if (client) {
                    FMLNetworkEvent.ClientCustomPacketEvent event =
                            new FMLNetworkEvent.ClientCustomPacketEvent(manager, packet);
                    if (messages == null) MOD.clientReady(event); else messages.post(event);
                } else {
                    FMLNetworkEvent.ServerCustomPacketEvent event =
                            new FMLNetworkEvent.ServerCustomPacketEvent(manager, packet);
                    if (messages == null) MOD.serverReady(event); else messages.post(event);
                }
                channel.runPendingTasks();
            } finally {
                packet.payload().release();
            }
        }

        byte[] takeWire() {
            ByteBuf b = (ByteBuf) channel.readOutbound();
            check(b != null, "missing outbound data");
            try {
                byte[] bytes = new byte[b.readableBytes()];
                b.readBytes(bytes);
                return bytes;
            } finally {
                b.release();
            }
        }

        byte[] send(byte[] body) {
            check(channel.writeOutbound(payload(client, "SampleMod", body)), "empty output");
            return takeWire();
        }

        byte[] receive(byte[] wire, String expectedName) {
            int cut = Math.max(1, wire.length / 3);
            // A socket may split the length field or deliver only part of the encrypted body.
            check(!channel.writeInbound(Unpooled.wrappedBuffer(wire, 0, 1)), "partial header");
            check(!channel.writeInbound(Unpooled.wrappedBuffer(wire, 1, cut)), "partial body");
            check(channel.writeInbound(Unpooled.wrappedBuffer(wire, 1 + cut, wire.length - cut - 1)), "missing packet");
            return read(expectedName);
        }

        byte[] read(String expectedName) {
            ft packet = (ft) channel.readInbound();
            if (bus != null && CHANNEL.equals(expectedName)) {
                check(packet instanceof FMLProxyPacket, "custom packet bypassed dispatcher");
                FMLProxyPacket proxy = (FMLProxyPacket) packet;
                check(proxy.getOrigin() == manager && proxy.getTarget() == side, "wrong dispatcher");
                check(expectedName.equals(proxy.channel()), "wrong proxy channel");
                byte[] bytes = new byte[proxy.payload().readableBytes()];
                proxy.payload().readBytes(bytes);
                proxy.payload().release();
                return bytes;
            }
            check(client ? packet instanceof gr : packet instanceof iz, "wrong packet type");
            et data = new et(Unpooled.buffer());
            try {
                packet.b(data);
                check(expectedName.equals(data.c(20)), "changed channel");
                byte[] body = new byte[data.readUnsignedShort()];
                data.readBytes(body);
                check(!data.isReadable(), "trailing packet bytes");
                return body;
            } finally {
                data.release();
            }
        }

        void finish() {
            check(!channel.finish(), "unconsumed packets");
        }
    }

    @SuppressWarnings("unchecked") // 1.7.10's official obfuscated attribute field is raw
    private static void login(boolean encrypted) throws Exception {
        Endpoint server = new Endpoint(false, encrypted, false);
        Endpoint reference = new Endpoint(false, encrypted, false);
        Endpoint client = new Endpoint(true, encrypted, false);
        // No external account or session service: compare the vanilla login-success packet only.
        com.mojang.authlib.GameProfile game = new com.mojang.authlib.GameProfile(
                new java.util.UUID(1, 2), "Fixture");
        for (Endpoint e : new Endpoint[] {server, reference, client}) {
            check(e.channel.attr(ej.d).get() == eo.d, "not in LOGIN");
            check(e.channel.pipeline().get("packetpress:in") == null, "premature login transform");
        }
        // A synthetic early burst must not activate while the protocol is still LOGIN.
        server.register("REGISTER", CHANNEL);
        server.ready(new byte[] {80, 80, 1, 67});
        server.connect();
        check(server.channel.readOutbound() == null, "READY during LOGIN");
        check(server.channel.pipeline().get("packetpress:in") == null, "hooked LOGIN");
        check(server.channel.writeOutbound(new js(game)), "login packet missing");
        check(reference.channel.writeOutbound(new js(game)), "reference login packet missing");
        byte[] wire = server.takeWire();
        check(Arrays.equals(reference.takeWire(), wire), "login bytes changed");
        check(client.channel.writeInbound(Unpooled.wrappedBuffer(wire)), "no login result");
        check(client.channel.readInbound() instanceof js, "incorrect login packet type");
        server.play();
        client.play();
        check(server.channel.attr(ej.d).get() == eo.b, "PLAY not entered");
        server.connect();
        check(server.channel.readOutbound() == null, "cached LOGIN advertisement");
        if (bus == null) server.register("REGISTER", CHANNEL);
        else client.advertiseTo(server, NetworkRegistry.INSTANCE.channelNamesFor(Side.CLIENT));
        check(Arrays.equals(new byte[] {80, 80, 1, 83}, client.receive(server.takeWire(), CHANNEL)),
                "READY did not follow LOGIN to PLAY");
        check(server.send(EXAMPLE).length > EXAMPLE.length, "cached LOGIN readiness");
        server.finish();
        client.finish();
        reference.finish();
    }

    private static void unpaired(boolean client, String advert, boolean encrypted) throws Exception {
        Endpoint a = new Endpoint(client, encrypted);
        Endpoint vanilla = new Endpoint(client, encrypted);
        Endpoint b = new Endpoint(!client, encrypted);
        if (bus == null) a.register("REGISTER", advert);
        else b.advertiseTo(a, Collections.singleton(advert));
        a.connect();
        check(a.channel.readOutbound() == null, "probe sent to unadvertised peer");
        check(a.channel.pipeline().get("packetpress:in") == null, "handler attached to unadvertised peer");
        byte[] original = vanilla.send(EXAMPLE);
        byte[] wire = a.send(EXAMPLE);
        check(Arrays.equals(original, wire), "unpaired wire changed");
        check(Arrays.equals(EXAMPLE, b.receive(wire, "SampleMod")), "ordinary peer failed");
        check(Arrays.equals(EXAMPLE, a.receive(b.send(EXAMPLE), "SampleMod")), "ordinary return failed");
        a.finish();
        b.finish();
        vanilla.finish();
    }

    private static void paired(boolean encrypted) throws Exception {
        Endpoint client = new Endpoint(true, encrypted);
        Endpoint server = new Endpoint(false, encrypted);
        if (bus == null) {
            client.register("REGISTER", CHANNEL);
            server.register("REGISTER", CHANNEL);
        } else {
            server.advertiseTo(client, NetworkRegistry.INSTANCE.channelNamesFor(Side.SERVER));
            client.advertiseTo(server, NetworkRegistry.INSTANCE.channelNamesFor(Side.CLIENT));
            client.advertiseTo(server, NetworkRegistry.INSTANCE.channelNamesFor(Side.CLIENT)); // repeat
        }
        check(client.channel.readOutbound() == null && server.channel.readOutbound() == null, "premature handshake");
        server.connect();
        server.connect();
        byte[] serverHello = server.takeWire();
        check(server.channel.readOutbound() == null, "duplicate READY");
        client.ready(client.receive(serverHello, CHANNEL)); // server READY before local connection event
        server.ready(new byte[] {80, 80, 1, 83}); // reflected server greeting
        server.ready(new byte[] {80, 80, 2, 67}); // unknown version
        byte[] before = server.send(EXAMPLE);
        check(before.length > EXAMPLE.length, "enabled before peer READY");
        check(Arrays.equals(EXAMPLE, client.receive(before, "SampleMod")), "pre-READY bytes");
        client.connect();
        server.ready(server.receive(client.takeWire(), CHANNEL));

        byte[] compressible = server.send(EXAMPLE);
        check(compressible.length < 120, "server did not compress");
        check(Arrays.equals(EXAMPLE, client.receive(compressible, "SampleMod")), "server -> client");
        byte[] reverse = client.send(EXAMPLE);
        check(reverse.length < 120, "client did not compress");
        check(Arrays.equals(EXAMPLE, server.receive(reverse, "SampleMod")), "client -> server");

        byte[] small = {1, 2, 3, 4};
        byte[] noise = new byte[20000];
        new Random(12013).nextBytes(noise);
        byte[] a = server.send(small), b = server.send(noise), c = server.send(EXAMPLE);
        check(a.length < 30 && b.length > noise.length && b.length < noise.length + 25, "raw frame sizes");
        check(client.channel.writeInbound(Unpooled.wrappedBuffer(a, b, c)), "coalesced stream");
        check(Arrays.equals(small, client.read("SampleMod")), "small raw");
        check(Arrays.equals(noise, client.read("SampleMod")), "noise raw");
        check(Arrays.equals(EXAMPLE, client.read("SampleMod")), "compressed after raw");

        if (bus == null) server.register("UNREGISTER", CHANNEL);
        else {
            check(client.channel.writeOutbound(payload(true, "UNREGISTER",
                    CHANNEL.getBytes(java.nio.charset.StandardCharsets.US_ASCII))), "no UNREGISTER");
            check(!server.channel.writeInbound(Unpooled.wrappedBuffer(client.takeWire())), "UNREGISTER leaked");
            server.channel.runPendingTasks();
        }
        server.ready(new byte[] {80, 80, 1, 67});
        byte[] stopped = server.send(EXAMPLE);
        check(stopped.length > EXAMPLE.length, "unregister ignored");
        check(Arrays.equals(EXAMPLE, client.receive(stopped, "SampleMod")), "after unregister");
        System.out.println("Forge wire: AES=" + encrypted + ", same S3F packet " + before.length + " -> "
                + compressible.length + " bytes; reverse " + reverse.length + " bytes");
        server.finish();
        client.finish();
    }

    private static void orderings(boolean client) throws Exception {
        byte[] ready = {80, 80, 1, (byte) (client ? 83 : 67)};
        for (String order : new String[] {"ACR", "ARC", "CAR", "CRA", "RAC", "RCA"}) {
            Endpoint a = new Endpoint(client, false);
            boolean advertised = false, connected = false, hello = false;
            for (int index = 0; index < order.length(); index++) {
                switch (order.charAt(index)) {
                    case 'A': a.register("REGISTER", CHANNEL); advertised = true; break;
                    case 'C': a.connect(); connected = true; break;
                    case 'R': a.ready(ready); break;
                    default: throw new AssertionError(order);
                }
                if (advertised && connected && !hello) {
                    check(a.takeWire().length > 4, "no READY: " + order);
                    hello = true;
                }
                check(a.channel.readOutbound() == null, "unexpected negotiation traffic: " + order);
                if (!advertised || !connected) {
                    check(a.channel.pipeline().get("packetpress:in") == null, "premature install: " + order);
                }
                boolean compressed = a.send(EXAMPLE).length < EXAMPLE.length;
                check(compressed == (index == 2), "wrong activation step: " + order + " at " + index);
            }
            a.register("UNREGISTER", CHANNEL);
            a.register("REGISTER", CHANNEL);
            a.ready(ready);
            a.connect();
            check(a.channel.readOutbound() == null, "resurrected READY after UNREGISTER");
            check(a.send(EXAMPLE).length > EXAMPLE.length, "resurrected after UNREGISTER");
            a.finish();
        }
        Endpoint stopped = new Endpoint(client, true);
        stopped.register("UNREGISTER", CHANNEL);
        stopped.ready(ready);
        stopped.connect();
        stopped.register("REGISTER", CHANNEL);
        check(stopped.channel.readOutbound() == null, "ignored early UNREGISTER");
        check(stopped.channel.pipeline().get("packetpress:in") == null, "hooked after early UNREGISTER");
        stopped.finish();
    }

    private static void incompatible() throws Exception {
        Endpoint client = new Endpoint(true, false);
        client.channel.pipeline().addBefore("decoder", "other-transform", new ChannelDuplexHandler());
        client.register("REGISTER", CHANNEL);
        client.connect();
        check(client.channel.readOutbound() == null, "advertised readiness with another transform");
        check(client.channel.pipeline().get("packetpress:in") == null, "hooked incompatible stack");
        client.finish();
    }

    public static void main(String[] args) throws Exception {
        Mod mod = PacketPress.class.getAnnotation(Mod.class);
        check("*".equals(mod.acceptableRemoteVersions()), "non-optional mod");
        check(args[0].equals(mod.version()), "version drift");
        // The standalone harness does not run FMLLaunchHandler; set its logging side only.
        java.lang.reflect.Field logSide = cpw.mods.fml.relauncher.FMLRelaunchLog.class.getDeclaredField("side");
        logSide.setAccessible(true);
        logSide.set(null, Side.SERVER);
        ModMetadata meta = new ModMetadata();
        meta.modId = mod.modid();
        meta.name = mod.name();
        meta.version = mod.version();
        if (Boolean.getBoolean("packetpress.test.patched")) forgeInit(meta);
        NetworkModHolder holder = new NetworkModHolder(new DummyModContainer(meta),
                PacketPress.class, mod.acceptableRemoteVersions(), new ASMDataTable());
        holder.testVanillaAcceptance();
        for (Side side : Side.values()) {
            check(holder.acceptsVanilla(side), "Forge rejected vanilla " + side);
            check(holder.check(Collections.singletonMap("other", "1"), side), "Forge requires remote mod");
        }
        for (boolean aes : new boolean[] {false, true}) {
            login(aes);
            unpaired(true, "OtherMod", aes);
            unpaired(false, "OtherMod", aes);
            unpaired(true, "PktPress|Z2", aes);
        }
        orderings(false);
        orderings(true);
        incompatible();
        paired(false);
        paired(true);
        System.out.println("ForgeWireTest: " + checks + " checks passed, patched manager="
                + Boolean.getBoolean("packetpress.test.patched"));
    }
}
