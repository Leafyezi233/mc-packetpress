package io.github.leafyezi233.packetpress;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.CorruptedFrameException;

import java.util.Arrays;

/**
 * One vanilla packet body per invocation. Never share a compression dictionary
 * across packets, directions or clients. The vanilla VarInt21 length is outside.
 */
final class Frames {
    static final int MIN = 256;
    static final int MAX = (1 << 21) - 1;
    // Canonical VarInt(-1), which cannot be a registered Minecraft packet ID.
    private static final int PREFIX = 5;
    private static final int LEVEL = 1;

    private Frames() {}

    static boolean marked(ByteBuf in) {
        int i = in.readerIndex();
        return in.readableBytes() >= PREFIX && in.getInt(i) == -1 && in.getByte(i + 4) == 15;
    }

    // null means keep the original buffer. This method never consumes its input.
    static ByteBuf compress(ByteBuf in) {
        int size = in.readableBytes();
        if (size < MIN || size > MAX) return null;
        boolean heap = in.hasArray();
        byte[] src = heap ? in.array() : new byte[size];
        int offset = heap ? in.arrayOffset() + in.readerIndex() : 0;
        if (!heap) in.getBytes(in.readerIndex(), src);

        int bound = (int) Zstd.compressBound(size);
        byte[] dst = new byte[PREFIX + bound];
        long written = Zstd.compressByteArray(dst, PREFIX, bound, src, offset, size, LEVEL, true);
        if (Zstd.isError(written) || written + PREFIX >= size) return null;

        Arrays.fill(dst, 0, PREFIX - 1, (byte) 0xff);
        dst[PREFIX - 1] = 15;
        return Unpooled.wrappedBuffer(dst, 0, PREFIX + (int) written);
    }

    // Caller already identified the prefix. Never reinterpret a corrupt compressed
    // body as an ordinary packet, and check all bounds before allocating the output.
    static ByteBuf decompress(ByteBuf in) {
        int size = in.readableBytes();
        int data = in.readerIndex() + PREFIX;
        int n = size - PREFIX;
        if (n < 9 || size > MAX || (in.getByte(data + 4) & 4) == 0) {
            throw badFrame();
        }
        boolean heap = in.hasArray();
        byte[] src = heap ? in.array() : new byte[n];
        int offset = heap ? in.arrayOffset() + data : 0;
        if (!heap) in.getBytes(data, src);
        try {
            long declared = Zstd.getFrameContentSize(src, offset, n);
            if (declared < MIN || declared > MAX || declared <= size
                    || Zstd.findFrameCompressedSize(src, offset, n) != n) {
                throw badFrame();
            }
            byte[] raw = new byte[(int) declared];
            long actual = Zstd.decompressByteArray(raw, 0, raw.length, src, offset, n);
            if (actual != declared) throw badFrame();
            return Unpooled.wrappedBuffer(raw);
        } catch (ZstdException e) {
            throw badFrame();
        }
    }

    private static CorruptedFrameException badFrame() {
        return new CorruptedFrameException("Invalid PacketPress Z1 frame");
    }

    // Exercise the *same* Java/native methods as the live codec before advertising
    // support. Old modpacks may already provide incompatible JNI classes.
    static void selfTest() {
        ByteBuf plain = Unpooled.wrappedBuffer(new byte[512]);
        ByteBuf packed = null;
        ByteBuf decoded = null;
        try {
            packed = compress(plain);
            if (packed == null || !marked(packed)) throw new IllegalStateException("encode");
            decoded = decompress(packed);
            if (!plain.equals(decoded)) throw new IllegalStateException("decode");
        } finally {
            if (decoded != null) decoded.release();
            if (packed != null) packed.release();
            plain.release();
        }
    }
}
