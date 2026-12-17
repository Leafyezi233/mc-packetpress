package io.github.leafyezi233.packetpress;

import java.util.Locale;

/** Per direction, per connection, event-loop confined. Never records payloads or addresses. */
final class Traffic {
    long frames;
    long compressed;
    long plainBytes;
    long wireBytes;

    void record(int plain, int wire) {
        frames++;
        if (wire < plain) compressed++;
        plainBytes += plain;
        wireBytes += wire;
    }

    @Override
    public String toString() {
        double saving = plainBytes == 0 ? 0 : 100.0 * (plainBytes - wireBytes) / plainBytes;
        return String.format(Locale.ROOT, "%d/%d compressed, %d -> %d body bytes (%.1f%% saved)",
                compressed, frames, plainBytes, wireBytes, saving);
    }
}
