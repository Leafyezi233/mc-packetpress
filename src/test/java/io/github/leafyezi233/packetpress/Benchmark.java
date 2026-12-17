package io.github.leafyezi233.packetpress;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;

/** Fixed synthetic packet bodies; no replay or player data. This is not a GTNH capture. */
public final class Benchmark {
    private static final Random RANDOM = new Random(1701001);
    private static final int SIZE = 1000, RUNS = 13;
    private static final String[] KINDS = {"small", "machine-like", "zlib", "random"};
    private static final ByteBuf[] SAMPLES = new ByteBuf[SIZE];

    private static int kind(int i) {
        int slot = i % 25;
        return slot < 20 ? 0 : slot < 23 ? 1 : slot == 23 ? 2 : 3;
    }

    private static byte[] body(int i) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        switch (kind(i)) {
            case 0: // frequent small movement/control traffic
                byte[] movement = new byte[18 + RANDOM.nextInt(34)];
                RANDOM.nextBytes(movement);
                movement[0] = 4;
                return movement;
            case 1: // synthetic named values with changing coordinates and counters
                try (DataOutputStream out = new DataOutputStream(bytes)) {
                    out.writeByte(63);
                    out.writeUTF("sample-machines");
                    for (int j = 0; j < 48; j++) {
                        out.writeUTF("tile.machine.electric");
                        out.writeUTF("x"); out.writeInt(i * 16 + j % 16);
                        out.writeUTF("y"); out.writeInt(64);
                        out.writeUTF("z"); out.writeInt(i * 16 + j / 16);
                        out.writeUTF("storedEnergy"); out.writeInt(RANDOM.nextInt(1000000));
                        out.writeUTF("progress"); out.writeShort(RANDOM.nextInt(300));
                    }
                }
                return bytes.toByteArray();
            case 2: // already compressed, synthetic chunk-like low-cardinality data
                bytes.write(33);
                try (DeflaterOutputStream compressor = new DeflaterOutputStream(bytes)) {
                    byte[] terrain = new byte[16384];
                    for (int k = 0; k < terrain.length; k++) terrain[k] = (byte) RANDOM.nextInt(9);
                    compressor.write(terrain);
                }
                return bytes.toByteArray();
            default:
                byte[] entropy = new byte[8192];
                RANDOM.nextBytes(entropy);
                entropy[0] = 63;
                return entropy;
        }
    }

    private static long pass(boolean enabled, Traffic[] stats) {
        long start = System.nanoTime();
        for (int i = 0; i < SAMPLES.length; i++) {
            ByteBuf plain = SAMPLES[i];
            ByteBuf packed = enabled ? Frames.compress(plain) : null;
            ByteBuf wire = packed == null ? plain.retain() : packed;
            ByteBuf restored = enabled && Frames.marked(wire) ? Frames.decompress(wire) : wire.retain();
            if (stats != null) {
                if (!plain.equals(restored)) throw new AssertionError("round trip " + i);
                stats[kind(i)].record(plain.readableBytes(), wire.readableBytes());
                stats[4].record(plain.readableBytes(), wire.readableBytes());
            }
            restored.release();
            wire.release();
        }
        return System.nanoTime() - start;
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < SIZE; i++) SAMPLES[i] = Unpooled.directBuffer().writeBytes(body(i));
        try {
            Traffic[] stats = {new Traffic(), new Traffic(), new Traffic(), new Traffic(), new Traffic()};
            pass(true, stats);
            System.out.println("Synthetic benchmark (packet bodies, excludes outer framing, TCP and AES):");
            for (int i = 0; i < KINDS.length; i++) System.out.println(KINDS[i] + ": " + stats[i]);
            System.out.println("mixed: " + stats[4]);
            for (int i = 0; i < 8; i++) { pass(false, null); pass(true, null); }
            long[] raw = new long[RUNS], compressed = new long[RUNS];
            for (int i = 0; i < RUNS; i++) {
                raw[i] = pass(false, null);
                compressed[i] = pass(true, null);
            }
            Arrays.sort(raw);
            Arrays.sort(compressed);
            System.out.printf(Locale.ROOT,
                    "Median of %d batches of %d bodies: %.3f ms pass-through, %.3f ms encode + decode%n",
                    RUNS, SIZE, raw[RUNS/2] / 1e6, compressed[RUNS/2] / 1e6);
        } finally {
            for (ByteBuf sample : SAMPLES) sample.release();
        }
    }
}
