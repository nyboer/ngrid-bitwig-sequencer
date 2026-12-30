package com.buchla.launchpadseq;

/**
 * MIDI/SysEx details for the Novation Launchpad Mini [MK3], per Novation's Programmer's Reference Manual.
 * Grid pad note numbers run 11-88 (bottom-left to top-right, +1 per column, +10 per row).
 * Top row round buttons are CC 91-98 (Up, Down, Left, Right, Session, Drums, Keys, User).
 * A 9th "Modifier Column" runs down the right edge, one button per grid row, CC 19-89
 * (row 0/bottom = CC19, +10 per row up to row 7/top = CC89), plus CC99 at the top-right
 * corner beside the CC91-98 row.
 */
final class LpProtocol {

    private LpProtocol() {
    }

    static final int SYSEX_DEVICE_ID = 0x0D;

    static final int CC_OCTAVE_UP = 91;
    static final int CC_OCTAVE_DOWN = 92;
    static final int CC_LEFT = 93;
    static final int CC_RIGHT = 94;
    static final int CC_SESSION = 95;
    static final int CC_DRUMS = 96;
    static final int CC_KEYS = 97;
    static final int CC_USER = 98;

    static final int NOTE_STATUS = 0x90;
    /** LED Note-On on channel 2: the pad flashes between this color and its last static one. */
    static final int NOTE_STATUS_FLASH = NOTE_STATUS + 1;
    /** LED Note-On on channel 3: the pad pulses. (Channel 1 = static.) */
    static final int NOTE_STATUS_PULSE = NOTE_STATUS + 2;
    static final int CC_STATUS = 0xB0;

    /** Grid pad note number for a pad at (rowFromBottom, col), both 0-7. */
    static int gridNote(int rowFromBottom, int col) {
        return 11 + col + 10 * rowFromBottom;
    }

    /** Modifier Column CC number for the given grid row (0-7). */
    static int modifierColumnCC(int rowFromBottom) {
        return 19 + 10 * rowFromBottom;
    }

    static byte[] dawMode(boolean enable) {
        return new byte[]{
            (byte) 0xF0, 0x00, 0x20, 0x29, 0x02, (byte) SYSEX_DEVICE_ID,
            0x10, (byte) (enable ? 1 : 0),
            (byte) 0xF7
        };
    }

    static final int LAYOUT_SESSION = 0x00; // only selectable in DAW mode
    static final int LAYOUT_DRUMS = 0x04; // Custom mode 1
    static final int LAYOUT_KEYS = 0x05; // Custom mode 2
    /** Every button and LED, including CC95-98, is host-controlled, over the MIDI (not DAW) port. */
    static final int LAYOUT_PROGRAMMER = 0x7F;

    /** Asks which layout is active; the reply is LAYOUT_REPLY_PREFIX + layout byte. */
    static byte[] queryLayout() {
        return new byte[]{
            (byte) 0xF0, 0x00, 0x20, 0x29, 0x02, (byte) SYSEX_DEVICE_ID, 0x00, (byte) 0xF7
        };
    }

    static final String LAYOUT_REPLY_PREFIX = "f0002029020d00";

    static byte[] selectLayout(int layout) {
        return new byte[]{
            (byte) 0xF0, 0x00, 0x20, 0x29, 0x02, (byte) SYSEX_DEVICE_ID,
            0x00, (byte) layout,
            (byte) 0xF7
        };
    }
}
