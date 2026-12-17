package io.github.leafyezi233.packetpress;

import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.MessageToMessageDecoder;
import io.netty.handler.codec.MessageToMessageEncoder;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

/** One instance per eligible socket. Accessed exclusively on that socket's Netty event loop. */
final class Session {
    private static final String IN = "packetpress:in";
    private static final String OUT = "packetpress:out";
    private static final AttributeKey<Session> STATE =
            new AttributeKey<Session>("io.github.leafyezi233.packetpress.z1");
    private final Side side;
    final Traffic sent = new Traffic();
    final Traffic received = new Traffic();
    private boolean advertised;
    private boolean connected;
    private boolean listening;
    private boolean confirmed;
    private boolean remoteReady;
    private boolean active;
    private boolean stopped;

    private Session(Side side) {
        this.side = side;
    }

    static int greeting(Side side) {
        return side == Side.CLIENT ? 0x50500143 : 0x50500153; // PP, v1, C or S
    }

    // A single bounded value on the connection. No global player map, no packets
    // queued here: REGISTER / FML completion / peer READY can be delivered out of order.
    static void observe(Channel channel, Side side, PacketPress.Action action, Class<?> managerType) {
        Attribute<Session> state = channel.attr(STATE);
        Session s = state.get();
        if (s == null) {
            // Neither a stale advertisement nor a premature READY may cross LOGIN -> PLAY.
            if (!inPlay(channel, managerType)) return;
            s = new Session(side);
            state.set(s);
        }
        if (s.side != side || (s.stopped && action != PacketPress.Action.STOP)) return;
        switch (action) {
            case ADVERTISE: s.advertised = true; break;
            case CONNECTED: s.connected = true; break;
            case READY: s.remoteReady = true; break;
            case STOP:
                s.stop();
                s.listening = false;
                return;
            default: return;
        }
        if (!s.advertised || !s.connected) return;
        if (!s.listening) {
            if (!inPlay(channel, managerType)) return;
            if (!s.install(channel)) {
                s.stop();
                return;
            }
            s.sendReady(channel);
        }
        s.activateIfReady();
    }

    // 1.7.10 NetworkManager stores its public protocol key under an obfuscated
    // field name. Use its stable Netty name, without creating a duplicate key.
    // Run only during negotiation. Fail closed if a nonstandard stack hides it.
    private static boolean inPlay(Channel channel, Class<?> managerType) {
        try {
            for (Field field : managerType.getFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.getType() == AttributeKey.class) {
                    AttributeKey<?> key = (AttributeKey<?>) field.get(null);
                    if (key != null && "protocol".equals(key.name())) {
                        Object protocol = channel.attr(key).get();
                        return protocol instanceof Enum<?> && "PLAY".equals(((Enum<?>) protocol).name());
                    }
                }
            }
        } catch (IllegalAccessException | RuntimeException | LinkageError e) {
            PacketPress.LOG.warn("Cannot verify PLAY; keeping standard networking.", e);
        }
        return false;
    }

    private boolean install(Channel channel) {
        ChannelPipeline p = channel.pipeline();
        if (p.get(IN) != null || p.get(OUT) != null) return false;
        List<String> names = p.names();
        int splitter = names.indexOf("splitter");
        int prepender = names.indexOf("prepender");
        // Only touch the standard frame boundaries, not a local channel or
        // a stack with another transform already inserted at these boundaries.
        if (splitter < 0 || prepender <= splitter + 1
                || names.indexOf("fml:packet_handler") <= prepender + 1
                || names.indexOf("decoder") != splitter + 1
                || names.indexOf("encoder") != prepender + 1) {
            PacketPress.LOG.info("No compatible frame boundary; using standard networking.");
            return false;
        }
        Inbound in = new Inbound(this);
        Outbound out = new Outbound(this);
        try {
            p.addBefore("decoder", IN, in);
            p.addBefore("encoder", OUT, out);
            return true;
        } catch (RuntimeException e) {
            if (p.get(IN) == in) p.remove(in);
            if (p.get(OUT) == out) p.remove(out);
            PacketPress.LOG.warn("Could not install PacketPress; continuing uncompressed.", e);
            return false;
        }
    }

    private void sendReady(Channel channel) {
        // Forge 1.7.10 sends payload.array(), so this MUST be an exact 4-byte heap buffer.
        ByteBuf hello = Unpooled.buffer(4, 4).writeInt(greeting(side));
        listening = true;
        channel.writeAndFlush(new FMLProxyPacket(hello, PacketPress.CHANNEL))
                .addListener(new ChannelFutureListener() {
                    @Override public void operationComplete(ChannelFuture f) {
                        if (f.isSuccess()) {
                            confirmed = true;
                            activateIfReady();
                        } else {
                            stop();
                            PacketPress.LOG.warn("PacketPress READY failed; sending plain packets.");
                        }
                    }
                });
    }

    private void activateIfReady() {
        if (!active && !stopped && confirmed && remoteReady) {
            active = true;
            PacketPress.LOG.info("PacketPress Z1 active (" + side + ").");
        }
    }

    private void stop() {
        stopped = true;
        active = false;
        // On a local encoder failure the peer can still be sending compressed data.
        // A remote UNREGISTER also disables inbound handling in observe().
    }

    private static final class Inbound extends MessageToMessageDecoder<ByteBuf> {
        private final Session session;
        Inbound(Session session) {
            super(ByteBuf.class);
            this.session = session;
        }

        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            if (!session.listening) {
                out.add(in.retain());
                return;
            }
            ByteBuf plain;
            try {
                plain = Frames.marked(in) ? Frames.decompress(in) : in.retain();
            } catch (CorruptedFrameException e) {
                ctx.close();
                throw e;
            }
            session.received.record(plain.readableBytes(), in.readableBytes());
            out.add(plain);
        }

        @Override public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (session.sent.frames != 0 || session.received.frames != 0) {
                PacketPress.LOG.info("PacketPress " + session.side + " sent: " + session.sent
                        + "; received: " + session.received);
            }
            super.channelInactive(ctx);
        }
    }

    private static final class Outbound extends MessageToMessageEncoder<ByteBuf> {
        private final Session session;
        Outbound(Session session) {
            super(ByteBuf.class);
            this.session = session;
        }

        @Override protected void encode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            ByteBuf packed = null;
            if (session.active) {
                try {
                    packed = Frames.compress(in);
                } catch (RuntimeException | LinkageError e) {
                    session.stop();
                    PacketPress.LOG.warn("Zstd encode failed; sending this and future frames plain.", e);
                }
            }
            ByteBuf wire = packed == null ? in.retain() : packed;
            if (session.listening) session.sent.record(in.readableBytes(), wire.readableBytes());
            out.add(wire);
        }
    }
}
