package io.github.leafyezi233.packetpress;

import com.github.luben.zstd.Zstd;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.CorruptedFrameException;
import java.util.Random;

public final class FrameTests {
    private static int assertions;
    static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }

    static void roundTrip(int length, boolean direct, boolean random) {
        byte[] data = new byte[length];
        if (random) new Random(548L + length).nextBytes(data);
        ByteBuf backing = direct ? Unpooled.directBuffer(length + 8) : Unpooled.buffer(length + 8);
        backing.writeZero(8).writeBytes(data);
        ByteBuf source = backing.slice(3, length + 5).readerIndex(5);
        ByteBuf compressed = Frames.compress(source);
        check(source.readerIndex() == 5 && source.refCnt() == 1, "consumed input");
        if (length < Frames.MIN || length > Frames.MAX || random) {
            check(compressed == null, "expected raw");
        } else {
            check(compressed != null && compressed.readableBytes() < length, "not profitable");
            ByteBuf carrier = direct ? Unpooled.directBuffer() : Unpooled.buffer();
            carrier.writeZero(9).writeBytes(compressed).readerIndex(9);
            ByteBuf slice = carrier.slice(3, carrier.writerIndex() - 3).readerIndex(6);
            check(Frames.marked(slice), "missing marker");
            ByteBuf plain = Frames.decompress(slice);
            check(source.equals(plain), "payload mismatch");
            check(slice.readerIndex() == 6 && slice.refCnt() == 1, "mutated compressed source");
            plain.release();
            carrier.release();
            compressed.release();
        }
        backing.release();
    }

    static void reject(ByteBuf frame) {
        try {
            Frames.decompress(frame);
            throw new AssertionError("invalid envelope accepted");
        } catch (CorruptedFrameException expected) {
            check(frame.refCnt() == 1, "decoder consumed input");
        } finally {
            frame.release();
        }
    }

    static ByteBuf envelope(byte[] raw, boolean checksum) {
        byte[] bytes = new byte[(int) Zstd.compressBound(raw.length)];
        long n = Zstd.compress(bytes, raw, 1, checksum);
        return Unpooled.buffer().writeInt(-1).writeByte(15).writeBytes(bytes, 0, (int) n);
    }

    public static void main(String[] args) {
        Frames.selfTest();
        for (int length : new int[] {0, 1, 127, 255, 256, 257, 4096, 65536, Frames.MAX, Frames.MAX + 1}) {
            for (boolean direct : new boolean[] {true, false}) {
                roundTrip(length, direct, false);
                roundTrip(length, direct, true);
            }
        }
        ByteBuf valid = envelope(new byte[4096], true);
        reject(valid.copy(0, 5));
        reject(valid.copy(0, valid.readableBytes() - 1));
        reject(valid.copy().writeByte(0));
        reject(valid.copy().setByte(valid.writerIndex() - 1, valid.getByte(valid.writerIndex() - 1) ^ 1));
        reject(envelope(new byte[Frames.MAX + 1], true));
        reject(envelope(new byte[4096], false));
        valid.release();

        EmbeddedChannel local = new EmbeddedChannel(new ChannelDuplexHandler());
        Session.observe(local, Side.CLIENT, PacketPress.Action.CONNECTED, Object.class);
        Session.observe(local, Side.CLIENT, PacketPress.Action.ADVERTISE, Object.class);
        check(local.pipeline().get("packetpress:in") == null, "local transport unexpectedly hooked");
        local.finish();

        Traffic traffic = new Traffic();
        traffic.record(400, 100);
        traffic.record(100, 100);
        check(traffic.toString().contains("1/2") && traffic.toString().contains("60.0%"), "statistics");
        System.out.println("FrameTests: " + assertions + " checks passed");
    }
}
