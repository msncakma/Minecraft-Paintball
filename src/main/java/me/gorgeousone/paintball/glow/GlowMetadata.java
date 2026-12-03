package me.gorgeousone.paintball.glow;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

final class GlowMetadata {
    private static final int GLOW = 0x40;
    private static final int INVISIBLE = 0x20;
    private static final int FLAGS_INDEX = 0;

    private Byte original;
    private boolean injected;

    static byte outgoing(byte flags, boolean eligible) {
        return eligible && (flags & INVISIBLE) == 0 ? (byte) (flags | GLOW) : flags;
    }

    static <T> int flagsPosition(List<T> entries, ToIntFunction<T> index, Function<T, Object> value) {
        for (int i = 0; i < entries.size(); i++) {
            T entry = entries.get(i);
            if (index.applyAsInt(entry) == FLAGS_INDEX && value.apply(entry) instanceof Byte) return i;
        }
        return -1;
    }

    static <T> List<T> replaceFlags(List<T> entries, int position, T replacement) {
        List<T> copy = new ArrayList<>(entries);
        copy.set(position, replacement);
        return copy;
    }

    static byte withoutGlow(byte flags) {
        return (byte) (flags & ~GLOW);
    }

    void accepted(byte original, byte sent) {
        this.original = original;
        injected = (original & GLOW) == 0 && (sent & GLOW) != 0;
    }

    Byte original() {
        return original;
    }

    Byte refresh(boolean eligible, byte baseline) {
        byte desired = outgoing(baseline, eligible);
        byte current = injected ? (byte) (baseline | GLOW) : baseline;
        return current == desired ? null : desired;
    }

    boolean isInjected() {
        return injected;
    }
}
