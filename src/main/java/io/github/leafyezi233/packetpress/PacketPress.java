package io.github.leafyezi233.packetpress;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(modid = "packetpress", name = "PacketPress", version = "0.1.0-alpha.4-lan",
        acceptedMinecraftVersions = "[1.7.10]", acceptableRemoteVersions = "*")
public final class PacketPress {
    static final String CHANNEL = "PktPress|Z1";
    static final Logger LOG = LogManager.getLogger("PacketPress");

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (FMLCommonHandler.instance().getSide().isClient()) {
            io.github.leafyezi233.packetpress.lan.LanGui.register();
        }
        try {
            Frames.selfTest();
        } catch (LinkageError | RuntimeException e) {
            LOG.warn("Zstd unavailable; keeping standard Forge networking.", e);
            return;
        }
        NetworkRegistry.INSTANCE.newEventDrivenChannel(CHANNEL).register(this);
        FMLCommonHandler.instance().bus().register(this);
        LOG.info("PacketPress Z1 available; waiting for compatible peers.");
    }

    @SubscribeEvent
    public void registration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (!event.registrations.contains(CHANNEL)) return;
        if ("REGISTER".equals(event.operation)) {
            dispatch(event, event.side, Action.ADVERTISE);
        } else if ("UNREGISTER".equals(event.operation)) {
            dispatch(event, event.side, Action.STOP);
        }
    }

    @SubscribeEvent
    public void clientConnected(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        if (!event.isLocal && "MODDED".equals(event.connectionType)) {
            dispatch(event, Side.CLIENT, Action.CONNECTED);
        }
    }

    @SubscribeEvent
    public void serverConnected(FMLNetworkEvent.ServerConnectionFromClientEvent event) {
        if (!event.isLocal) dispatch(event, Side.SERVER, Action.CONNECTED);
    }

    @SubscribeEvent
    public void clientReady(FMLNetworkEvent.ClientCustomPacketEvent event) {
        ready(event, Side.CLIENT);
    }

    @SubscribeEvent
    public void serverReady(FMLNetworkEvent.ServerCustomPacketEvent event) {
        ready(event, Side.SERVER);
    }

    private void ready(FMLNetworkEvent.CustomPacketEvent<?> event, Side side) {
        if (!CHANNEL.equals(event.packet.channel())) return;
        ByteBuf data = event.packet.payload();
        if (data.readableBytes() == 4 && data.getInt(data.readerIndex()) == Session.greeting(side.isClient() ? Side.SERVER : Side.CLIENT)) {
            dispatch(event, side, Action.READY);
        }
    }

    enum Action { ADVERTISE, CONNECTED, READY, STOP }

    private static void dispatch(FMLNetworkEvent<?> event, final Side side, final Action action) {
        try {
            // The official Forge universal jar exposes an obfuscated manager type;
            // FML remaps it at launch. Resolve just the public Forge names at runtime.
            final Object manager = FMLNetworkEvent.class.getField("manager").get(event);
            final Channel channel = (Channel) manager.getClass().getMethod("channel").invoke(manager);
            if (channel == null || !channel.isActive()) return;
            Runnable task = new Runnable() {
                @Override public void run() {
                    if (!channel.isActive()) return;
                    Session.observe(channel, side, action, manager.getClass());
                }
            };
            if (channel.eventLoop().inEventLoop()) task.run();
            else channel.eventLoop().execute(task);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warn("PacketPress handshake unavailable; no new compression enabled.", e);
        }
    }
}
