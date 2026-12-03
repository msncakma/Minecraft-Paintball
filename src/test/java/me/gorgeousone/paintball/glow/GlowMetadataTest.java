package me.gorgeousone.paintball.glow;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class GlowMetadataTest {
    private static final byte FLAGS = (byte) 0x83;
    private static final byte GLOWING_FLAGS = (byte) 0xC3;

    @Test
    public void rewriteCopiesOnlyTheFlagsEntryAndPreservesTheOriginalForOtherRecipients() {
        Entry health = new Entry(9, 20.0f);
        Entry sharedFlags = new Entry(0, FLAGS);
        List<Entry> original = List.of(health, sharedFlags);
        int position = GlowMetadata.flagsPosition(original, entry -> entry.index, entry -> entry.value);
        Entry changed = new Entry(0, GlowMetadata.outgoing(FLAGS, true));

        List<Entry> rewritten = GlowMetadata.replaceFlags(original, position, changed);
        assertSame(health, rewritten.get(0));
        assertSame(changed, rewritten.get(1));
        assertSame(sharedFlags, original.get(1));
        assertEquals(GLOWING_FLAGS, changed.value);
        assertEquals(FLAGS, GlowMetadata.outgoing(FLAGS, false));
    }

    @Test
    public void missingOrNonByteFlagsAreIgnored() {
        List<Entry> metadata = List.of(new Entry(0, "invalid"), new Entry(1, FLAGS));
        assertEquals(-1, GlowMetadata.flagsPosition(metadata, entry -> entry.index, entry -> entry.value));
    }

    @Test
    public void refreshAddsAndRevertsOnceWithLatestRecipientFlags() {
        GlowMetadata state = new GlowMetadata();
        assertEquals(Byte.valueOf(GLOWING_FLAGS), state.refresh(true, FLAGS));
        state.accepted(FLAGS, GLOWING_FLAGS);
        assertNull(state.refresh(true, state.original()));

        byte updated = 0x03;
        state.accepted(updated, GlowMetadata.outgoing(updated, true));
        assertEquals(Byte.valueOf(updated), state.refresh(false, state.original()));
        state.accepted(updated, updated);
        assertNull(state.refresh(false, state.original()));
    }

    @Test
    public void glowAlreadyOwnedByAnotherSourceSurvivesLossOfEligibility() {
        GlowMetadata state = new GlowMetadata();
        assertNull(state.refresh(true, GLOWING_FLAGS));
        state.accepted(FLAGS, GLOWING_FLAGS);
        // The next ordinary packet carries a glow bit from another source.
        state.accepted(GLOWING_FLAGS, GlowMetadata.outgoing(GLOWING_FLAGS, true));
        assertFalse(state.isInjected());
        assertNull(state.refresh(false, state.original()));
    }

    @Test
    public void invisibleFlagPreventsPaintballOutlineAndPreservesExternalGlow() {
        byte invisible = (byte) (FLAGS | 0x20);
        byte externallyGlowing = (byte) (invisible | 0x40);
        assertEquals(invisible, GlowMetadata.outgoing(invisible, true));
        assertEquals(externallyGlowing, GlowMetadata.outgoing(externallyGlowing, true));
    }

    private static final class Entry {
        final int index;
        final Object value;

        Entry(int index, Object value) {
            this.index = index;
            this.value = value;
        }
    }
}
