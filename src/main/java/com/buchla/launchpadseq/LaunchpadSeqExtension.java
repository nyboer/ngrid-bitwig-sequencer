package com.buchla.launchpadseq;

import com.bitwig.extension.controller.ControllerExtension;
import com.bitwig.extension.controller.ControllerExtensionDefinition;
import com.bitwig.extension.controller.api.BooleanValue;
import com.bitwig.extension.controller.api.ClipLauncherSlot;
import com.bitwig.extension.controller.api.ClipLauncherSlotBank;
import com.bitwig.extension.controller.api.ControllerHost;
import com.bitwig.extension.controller.api.CursorTrack;
import com.bitwig.extension.controller.api.MidiIn;
import com.bitwig.extension.controller.api.MidiOut;
import com.bitwig.extension.controller.api.NoteInput;
import com.bitwig.extension.controller.api.NoteStep;
import com.bitwig.extension.controller.api.PinnableCursorClip;
import com.bitwig.extension.controller.api.SceneBank;
import com.bitwig.extension.controller.api.Track;
import com.bitwig.extension.controller.api.TrackBank;
import com.bitwig.extension.controller.api.Transport;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Step sequencer for editing note-grid clips from a Launchpad Mini [MK3]'s 8x8 pad grid.
 *
 * The device's four physical top-row page buttons - Session/Drums/Keys/User (CC95-98) - select
 * one of four independent pages (see the Page enum and enterPage). Everything described below this
 * paragraph (grid layout, Modifier Column, piano modes, etc.) applies only to the User page,
 * which is the sequencer described here and is selected by default. Session is a full 8x8
 * clip/scene launcher (see onSessionPad/renderSessionGrid) - unrelated to the sequencer's own
 * row-7 single-row clip launcher below, which still only exists on the User page. While
 * the Session page is active, Bitwig's clip launcher frames the 8x8 window it covers (updateLauncherFeedback), and
 * playing clips pulse in their own color (sendSlotColor).
 *
 * The User page runs the device in Programmer mode, over its MIDI port; Session uses DAW mode's
 * Session layout, over its DAW port. See enterPage for why.
 *
 * Drums and Keys are deliberately near-empty on our side: pressing those physical buttons makes the
 * device's firmware reconfigure the grid to send real drum-pad/chromatic note-on messages, but -
 * confirmed via hardware testing plus Bitwig's own bundled Launchpad Mini MK3 extension's port
 * declarations - that traffic arrives on the device's separate plain "MIDI" port (getMidiInPort(1)
 * in LaunchpadSeqExtensionDefinition), not the "DAW" port (getMidiInPort(0)). So this class's only
 * job for those two pages is to stay out of the way: send no LED colours (so the device's own native
 * coloring shows through) and leave hardwareNoteInput - a real, non-injection-only NoteInput on that
 * port - to let Bitwig route the traffic to whatever track the user assigns it to.
 *
 * Grid layout (rows counted from the bottom pad row, as in Novation's numbering):
 *   row 7 (top)    - clip launcher slots for the cursor track (8 clips) - colored like the
 *                    Session grid (sendSlotColor): pulsing full track/clip color while playing,
 *                    a steady dimmed version while stopped-with-content, flashing white while
 *                    queued, off if empty.
 *                    The sequencer's edited clip auto-follows whichever slot is actually playing
 *                    (see the isPlaying observer on slotBank in init), not just manual selection -
 *                    so a clip launched by mouse, by the Session page, or by a MIDI-mapped trigger
 *                    all pull the sequencer's view to it the same way. Holding Up (CC91) and
 *                    tapping a clip pad copies that slot's clip (onClipPadCopy); holding Down
 *                    (CC92) and tapping a clip pad pastes the last-copied clip into that slot,
 *                    overwriting whatever's already there (onClipPadPaste) - Up and Down don't
 *                    need to be held together, so copy, release, then hold Down to paste (possibly
 *                    into more than one slot) works. Up/Down no longer shift octave - see row 2.
 *   rows 6-3       - step toggles, 32 steps total (row 6 = steps 0-7, row 5 = 8-15, row 4 =
 *                    16-23, row 3 = 24-31)
 *   rows 2, 1, 0   - shared between the piano and the modifier rows (see modifierRowsActive):
 *                    normally row 2 = one-octave keyboard, black keys (also octave shift at
 *                    columns 0 and 7), row 1 = white keys, row 0 dark. While a step or clip pad
 *                    is held (and no piano key is), the piano disappears and all three become
 *                    modifier rows for the held step (or the whole clip - see below); what they
 *                    edit depends on the current Modifier Column mode (see below). The Modifier
 *                    Column buttons next to them (CC39/29/19) switch along with them: piano-mode
 *                    buttons normally, modifier-mode buttons while a step/clip pad is held.
 *
 * The 9th column past the edge of the 8x8 grid ("Modifier Column", CC 19-89, +10 per row -
 * see LpProtocol) is a set of buttons. The bottom three act as modifier-mode radio buttons
 * only while a step or clip pad is held (see above), one per mode:
 *   - Note Ops (row 2 button, CC39, the default mode): row 2 = recurrence pattern (8 cycles),
 *     row 1 = chance as a 0-8 bar in 12.5% increments, row 0 = note length in 1/16 increments
 *     up to 8/16.
 *   - Note Expressions (row 1 button, CC29): row 2 = timbre, -100..100 and bipolar - each
 *     column alone sets one of 8 values skipping zero (-100,-75,-50,-25,25,50,75,100), and two
 *     adjacent held columns set the midpoint of theirs, e.g. columns 3+4 land on the skipped 0
 *     (see timbreSingleValue). Row 1 = pressure and row 0 = velocity, each a 0-8 bar in 12.5%
 *     increments with the same adjacent-column chording as timbre (see resolveBarValue) - e.g.
 *     columns 3+4 set 56.25%, the midpoint of 50% and 62.5%. Pressure's first column is special:
 *     it normally sets 12.5%, but if pressure is already a low nonzero value (over 0%, under 13%)
 *     a solo press of it clears to 0% instead, since the bar scale can otherwise never reach true
 *     zero (see nextPressureForFirstColumn) - only for a solo press, not as part of a chord.
 *   - The row 0 button (CC19) is reserved; selecting it leaves rows 2-0 blank.
 * Whichever mode is active lights its Modifier Column button white (while a step or clip pad is
 * held); the other two are off.
 *
 * Holding a piano pad and pressing a step pad toggles a note at that pitch on that step
 * - this happens immediately on press. Only this press order works: holding a step first swaps
 * the piano out for the modifier rows, so there's no piano key left to press.
 *
 * Pressing a step pad alone (no piano pad held) does nothing until it's released: on release,
 * if nothing else happened during the hold (no chord placed via a piano pad, no rows 2-0
 * modifier edit), it's treated as a plain tap - clearing the step if it holds any notes, or
 * adding one at the last-used pitch if it's empty. If something did happen during the hold,
 * the release applies no further action, since the hold was clearly used to edit the step
 * rather than to tap it on/off. This is what makes it possible to hold an already-on step
 * just to inspect or edit its modifiers without also toggling it off.
 *
 * Rows 2-0 normally reflect and edit the note(s) on whichever step is currently held down
 * (rows 6/5): if a step holds more than one note, they show/edit the lowest-pitched one, and
 * edits apply to every note in that step. They're blank when no step is held, or the held step
 * has no note actually starting on it - a step a longer note only sustains through (see the dim
 * LED colour under stepPadColor) has nothing of its own to show or edit, same as it has nothing
 * a tap can toggle off (see onStepPad).
 *
 * Holding a clip pad (row 7) instead of a step - with no step held - switches rows 2-0 to
 * whole-clip mode: they show default values (recurrence off, 100% chance, 1/16 length, 0
 * timbre, etc. - see the displayedXxx methods) rather than any particular note's, and any edit
 * applies to every note on the current page (see the view buttons below) - or, in auto-follow
 * view mode, every note in the whole clip, both pages (see editTargetNotes). A held step always takes
 * priority over a held clip pad if both happen to be held at once.
 *
 * Clips are normally 32 steps (2 bars), but two more Modifier Column buttons - CC79 (next to row
 * 6) and CC69 (next to row 5) - extend that. Pressing CC79 alone shows/edits steps 1-32; CC69
 * alone extends the clip to 64 steps (if it wasn't already) and shows/edits steps 33-64 - neither
 * ever shrinks the clip back down, so switching between them never loses anything in 33-64.
 * Holding both down together (a chord, in either press order) turns on auto-follow instead: both
 * buttons light, and the view automatically jumps to whichever page contains the playhead as the
 * clip plays (see the playingStep() observer in init). Pressing either button on its own again -
 * a single press, not part of a chord - turns auto-follow back off and fixes the view on that
 * button's page, including while stopped, so you can always get to either page to program it.
 * Implemented via clip.scrollToStep(), not by resizing the note-grid window itself - the 32
 * physical step pads always address "whatever's currently scrolled into view", so the rest of
 * the step/modifier logic doesn't need to know there's more than 32 steps at all. Loading a clip
 * (or just pressing/holding its pad) keeps whatever page the view buttons picked, falling back to
 * page 1 only if the clip has no second page (see onClipPad). The current page also decides what
 * length a new clip is created at.
 *
 * A fourth Modifier Column button, CC89 (next to row 7), sets an arbitrary clip length: hold it
 * (it lights white while held) and press a step - any step on either page - to end the clip right
 * after that step. Can be tapped repeatedly while still held to try different lengths. This is
 * separate from the CC79/CC69 view buttons above, which only ever set 32 or 64 - CC89 can land
 * anywhere from 1 to 64 steps. While held, step presses do only this; none of their normal
 * tap/hold/combo behaviour runs.
 *
 * CC59 and CC49 (next to rows 4 and 3) shift notes one step left and right respectively, wrapping
 * around (see shiftNotes). With two or more step pads held, only notes starting between the
 * lowest and highest held step move, wrapping within that range; otherwise every note in the clip
 * moves, wrapping within the clip's length. Both buttons light dim grey, white while pressed.
 *
 * Two more Modifier Column buttons, next to the piano rows, pick what a piano pad press actually
 * does - same press/chord pattern as the view buttons (a single press picks a mode, holding both
 * together is a third mode). Like the piano itself, they're only there while no step/clip pad is
 * held. CC39 (next to row 2, black keys, the default) is PIANO_MODE_HOLD - the
 * hold-a-piano-pad-then-press-a-step behaviour described above. CC29 (next to row 1, white keys)
 * is PIANO_MODE_LIVE_STEP: pressing a piano pad immediately toggles that pitch on whatever
 * step the playhead is currently on (jumping the view to that page first if needed), with no step
 * pad involved at all - a live-record-while-playing gesture. It also sounds the pitch as it's
 * pressed, same as PIANO_MODE_PLAY_ALONG below, so entered notes are audible immediately rather
 * than only once the playhead loops back around. Chording both is PIANO_MODE_PLAY_ALONG: pressing
 * a piano pad just plays that note (via a dedicated NoteInput, "Launchpad Seq Play Along" - the
 * user has to select it as a track's input in Bitwig for anything to actually sound, same as any
 * other MIDI controller) and writes nothing to the clip at all. Octave shift (the
 * black-key row's columns 0 and 7) isn't part of this dispatch and works identically in all three
 * modes, so transposition stays consistent regardless of which piano mode is active.
 */
public class LaunchpadSeqExtension extends ControllerExtension {

    private static final int STEP_COUNT = 32; // steps visible at once: rows 6-3, 8 per row
    private static final int GRID_HEIGHT = 128;
    private static final double STEP_SIZE_BEATS = 0.25; // sixteenth notes: 16 steps = 1 bar of 4/4
    private static final int NEW_CLIP_LENGTH_BEATS = 8; // 32 steps, 2 bars
    private static final int LONG_CLIP_LENGTH_BEATS = NEW_CLIP_LENGTH_BEATS * 2; // 64 steps, 4 bars
    // Longest clip this extension creates or views (page 2's end) - also the width of shiftClip's
    // note-grid window, so a shift can reach every note in the clip at once.
    private static final int MAX_CLIP_STEPS = (int) Math.round(LONG_CLIP_LENGTH_BEATS / STEP_SIZE_BEATS);
    private static final int INSERT_VELOCITY = 100;
    private static final int NOTE_CHANNEL = 0;

    private static final int BASE_NOTE = 60; // C3, per Bitwig's convention
    private static final int MIN_OCTAVE_OFFSET = -4;
    private static final int MAX_OCTAVE_OFFSET = 4;

    // Semitone offset from the octave's root for each of the 8 columns; -1 = no pad (no black key there).
    private static final int[] WHITE_KEY_OFFSETS = {0, 2, 4, 5, 7, 9, 11, 12};
    private static final int[] BLACK_KEY_OFFSETS = {-1, 1, 3, -1, 6, 8, 10, -1};

    private static final int ROW_CLIPS = 7;
    private static final int ROW_STEPS_HI = 6; // steps 0-7 (its Modifier Column button is view page 1)
    private static final int ROW_STEPS_LO = 5; // steps 8-15 (its Modifier Column button is view page 2)
    private static final int ROW_STEPS_3 = 4; // steps 16-23
    private static final int ROW_STEPS_4 = 3; // steps 24-31
    // Step rows top to bottom; row i holds steps 8*i through 8*i+7.
    private static final int[] STEP_ROWS = {ROW_STEPS_HI, ROW_STEPS_LO, ROW_STEPS_3, ROW_STEPS_4};
    // The piano and the modifier rows share rows 2-0:
    // the piano shows by default, the modifier rows replace it while a step/clip pad is held -
    // see modifierRowsActive().
    private static final int ROW_BLACK_KEYS = 2;
    private static final int ROW_WHITE_KEYS = 1;
    private static final int ROW_MOD_TOP = 2;
    private static final int ROW_MOD_MID = 1;
    private static final int ROW_MOD_BOTTOM = 0;

    private static final int MODE_NOTE_OPS = 0;
    private static final int MODE_NOTE_EXPRESSIONS = 1;
    private static final int MODE_RESERVED = 2;

    private static final int VIEW_MODE_FIXED = 0;
    private static final int VIEW_MODE_AUTO = 1;
    private static final int VIEW_BUTTON_PAGE_0 = 0;
    private static final int VIEW_BUTTON_PAGE_1 = 1;

    private static final int PIANO_MODE_HOLD = 0; // hold a piano pad, press a step to place it (default)
    private static final int PIANO_MODE_LIVE_STEP = 1; // press a piano pad to place it at the playhead's step
    private static final int PIANO_MODE_PLAY_ALONG = 2; // press a piano pad to just play it, no step writes
    private static final int PIANO_MODE_BUTTON_FIRST = 0; // CC39, black-key row - PIANO_MODE_HOLD
    private static final int PIANO_MODE_BUTTON_SECOND = 1; // CC29, white-key row - PIANO_MODE_LIVE_STEP

    private static final int RECURRENCE_LENGTH = 8;
    private static final int MODIFIER_LEVELS = 8; // columns per bar-style modifier row
    private static final long TAP_THRESHOLD_MS = 300; // below this, a step press+release is a tap

    // Default values shown/applied for whole-clip editing (no held note to read from) and used
    // as the starting point for a fresh note. Chance and length match Bitwig's own note defaults;
    // timbre 0 is confirmed by spec. Pressure and velocity defaults aren't documented anywhere
    // we've found, so these are reasonable assumptions: 0 pressure (no aftertouch applied is the
    // natural "nothing" value), and velocity matching INSERT_VELOCITY (what notes we create
    // actually get).
    private static final double DEFAULT_CHANCE = 1.0;
    private static final double DEFAULT_LENGTH_BEATS = STEP_SIZE_BEATS;
    private static final double DEFAULT_TIMBRE_UI = 0.0;
    private static final double DEFAULT_PRESSURE = 0.0;
    private static final double DEFAULT_VELOCITY = INSERT_VELOCITY / 127.0;

    private static final int STEP_PLAYHEAD_COLOR = ColorLookup.WHITE;
    private static final double SUSTAIN_COLOR_DIM_FACTOR = 0.4; // brightness for steps a note only sustains through
    private static final int KEY_IDLE_COLOR = ColorLookup.TURQUOISE;
    private static final int KEY_HELD_COLOR = ColorLookup.WHITE;
    private static final int CONTROL_IDLE_COLOR = ColorLookup.DIM_GREY;
    private static final int MODE_ACTIVE_COLOR = ColorLookup.WHITE;
    private static final int RECURRENCE_COLOR = ColorLookup.YELLOW;
    private static final int CHANCE_COLOR = ColorLookup.ORANGE;
    private static final int LENGTH_COLOR = ColorLookup.RED;
    private static final int TIMBRE_COLOR = ColorLookup.BLUE;
    private static final int PRESSURE_COLOR = ColorLookup.PURPLE;
    private static final int VELOCITY_COLOR = ColorLookup.GREEN;

    // Which of the device's four physical top-row page buttons (Session/Drums/Keys/User, CC95-98)
    // is currently selected - see the class doc comment and enterPage. USER (today's sequencer) is
    // the default, matching the extension's previous always-on behaviour.
    private enum Page { SESSION, DRUMS, KEYS, USER }
    private static final int PAGE_BUTTON_ACTIVE_COLOR = ColorLookup.GREEN;
    private static final int PAGE_BUTTON_IDLE_COLOR = ColorLookup.DIM_GREY;
    // The layout SysEx and the User page's LEDs travel on different ports, so their arrival order
    // isn't guaranteed; LEDs that beat the layout switch are lost. Repaint once after this delay.
    private static final int USER_PAGE_REPAINT_DELAY_MS = 100;
    private static final int PAGE_RELEASE_TIMEOUT_MS = 500;
    private static final int MAX_LAYOUT_RETRIES = 3;
    private Page pendingPage = null; // page button currently down, not yet acted on
    private int pagePressCount = 0; // lets a stale release timeout recognise itself
    private int layoutRetries = 0;
    private Page currentPage = Page.USER;

    private MidiIn midiIn;
    private MidiOut midiOut; // DAW port: all SysEx, and Session-page LEDs
    private MidiOut programmerMidiOut; // MIDI port: User-page LEDs (Programmer mode)
    private Transport transport;
    // Note-input purely for injecting notes into whatever track's input the user assigns it to,
    // for PIANO_MODE_PLAY_ALONG - never receives real hardware input (see the never-matching mask
    // passed to createNoteInput in init).
    private NoteInput previewNoteInput;
    // Real passthrough note input for the Drums/Keys/User pages' raw firmware-generated note
    // traffic, registered on the device's separate plain "MIDI" port - see the class doc comment.
    // The user assigns this as a track's input in Bitwig, same as previewNoteInput, but this one
    // actually receives hardware input.
    private NoteInput hardwareNoteInput;

    private CursorTrack cursorTrack;
    private ClipLauncherSlotBank slotBank;
    private int bankSize;
    private PinnableCursorClip clip;
    // Second cursor clip on the same track (so it follows the same launcher selection as clip),
    // used only by shiftNotes. clip's window is one 32-step page; this one is MAX_CLIP_STEPS wide
    // and never scrolls, so x here is always the absolute step and a whole-clip shift can see and
    // move notes on both pages without disturbing the visible page.
    private PinnableCursorClip shiftClip;

    // Session page: a full 8x8 clip/scene launcher grid, independent of the sequencer's own
    // single-row row-7 launcher above (cursorTrack/slotBank), which stays User-page-only.
    private TrackBank sessionTrackBank;
    private SceneBank sessionSceneBank;
    private TdsSessionLink tdsSessionLink; // tells the TDS-8 displays about this page and its scroll position
    private final Track[] sessionTracks = new Track[8];
    private final ClipLauncherSlot[][] sessionSlots = new ClipLauncherSlot[8][8]; // [trackIndex][sceneIndex]

    private int octaveOffset = 0;
    private int lastPitch = BASE_NOTE;
    private int playingStep = -1; // absolute step index across the whole clip; -1 = not playing
    private int displayStep = -1; // step currently held, whose modifiers rows 2-0 show/edit; -1 = none
    private int modifierMode = MODE_NOTE_OPS; // which Modifier Column radio button is selected
    private int pianoMode = PIANO_MODE_HOLD; // which of the two piano-mode buttons is selected
    // Which of the two piano-mode buttons (PIANO_MODE_BUTTON_FIRST/SECOND) are currently held, so
    // a chord (both at once) can be told apart from two independent single presses - mirrors
    // heldViewButtons/onViewButtonPress.
    private final Set<Integer> heldPianoModeButtons = new HashSet<>();
    // CC89 (Modifier Column, next to row 7): while held, a step press sets the clip's length to
    // end at that step instead of doing its normal tap/hold/combo thing - see onStepPad.
    private boolean lengthEditHeld = false;
    // CC91/CC92 (Up/Down): while held, a row-7 clip pad press copies/pastes that slot's clip
    // instead of its normal select/launch/create-empty behaviour - see onClipPad.
    private boolean copyHeld = false;
    private boolean pasteHeld = false;
    // CC59/CC49 (Modifier Column, next to rows 4/3): shift notes left/right one step - see
    // shiftNotes. Tracked only so the button lights while held.
    private boolean shiftLeftHeld = false;
    private boolean shiftRightHeld = false;
    // Column of the row-7 clip pad last copied while copyHeld was held, or -1 if nothing's been
    // copied yet this session. Persists across releasing Up, so Up and Down don't need to be held
    // at the same time - copy, let go, then hold Down and paste (possibly repeatedly).
    private int copiedClipSourceCol = -1;
    // Transport position (in beats) at which the clip's current run started - i.e. the last time
    // it was freshly launched or retriggered, not just looped naturally. Re-synced in the
    // playingStep() observer; see currentRecurrenceCycle for why this needs to exist at all.
    private double clipTriggerBeats = 0.0;

    // Which 32-step page of the clip the step/piano/modifier rows currently address: 0 or
    // STEP_COUNT. Kept in sync with clip.scrollToStep() - see setViewOffset.
    private int viewOffset = 0;
    // Fixed (view buttons manually pick the page) or auto (the page follows the playhead while
    // playing) - see onViewButtonPress and the auto-follow check in the playingStep() observer.
    private int viewMode = VIEW_MODE_FIXED;
    // Which of the two view buttons (VIEW_BUTTON_PAGE_0/1) are currently held, so a chord (both
    // held at once) can be told apart from two independent single presses - see onViewButtonPress.
    private final Set<Integer> heldViewButtons = new HashSet<>();
    // The loaded clip's actual current length in beats, tracked from clip.getPlayStop() - used to
    // decide whether there's a second page at all, and to reset viewOffset when a different clip
    // (of possibly different length) gets loaded.
    private double clipLengthBeats = NEW_CLIP_LENGTH_BEATS;

    private final Set<Integer> heldPianoKeys = new HashSet<>();
    private final Set<Integer> heldSteps = new HashSet<>();
    // Clip pads (row 7) currently held, for whole-clip modifier editing - see the class doc comment.
    private final Set<Integer> heldClipPads = new HashSet<>();
    // Accumulator for the recurrence pattern being built up in whole-clip mode: there's no single
    // representative note to read a "current" mask from, unlike single-step editing, so this is
    // its own scratch state, reset to the default (off) each time a fresh clip-pad hold begins.
    private int bulkRecurrenceMask = 0xFF;
    private boolean bulkRecurrenceEnabled = false;
    // Columns currently held in rows 2/1/0 while in Note Expressions mode, for the timbre/pressure/
    // velocity chord gestures (see resolveBarValue and resolveTimbreValue).
    private final Set<Integer> heldTimbreCols = new HashSet<>();
    private final Set<Integer> heldPressureCols = new HashSet<>();
    private final Set<Integer> heldVelocityCols = new HashSet<>();
    // Steps that had a note placed (via a held piano key) or a modifier edited during the
    // current hold - if a step is in here on release, its plain toggle/clear is skipped,
    // since the hold was clearly used to edit it rather than to tap it on/off.
    private final Set<Integer> editedWhileHeld = new HashSet<>();
    // Press timestamp per currently-held step, so a release can tell a quick tap (toggles the
    // step) from a hold used just to look at its modifiers (leaves the step alone either way).
    private final Map<Integer, Long> stepPressedAt = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final Set<Integer>[] occupiedKeysPerStep = new HashSet[STEP_COUNT]; // NoteOn or NoteSustain
    // Subset of occupiedKeysPerStep that's specifically NoteOn (the note actually starts here, not
    // just sustaining through from an earlier step) - used only to dim sustain-only step LEDs, see
    // stepPadColor. Editing logic elsewhere deliberately keeps using occupiedKeysPerStep, since a
    // sustained cell is still a real, editable note.
    @SuppressWarnings("unchecked")
    private final Set<Integer>[] noteOnKeysPerStep = new HashSet[STEP_COUNT];

    // Last palette colour index sent per LED index, so flush() only sends what changed. -1 = never sent.
    private final int[] lastSentColor = new int[100];

    protected LaunchpadSeqExtension(final ControllerExtensionDefinition definition, final ControllerHost host) {
        super(definition, host);
    }

    @Override
    public void init() {
        final ControllerHost host = getHost();

        for (int i = 0; i < STEP_COUNT; i++) {
            occupiedKeysPerStep[i] = new HashSet<>();
            noteOnKeysPerStep[i] = new HashSet<>();
        }
        Arrays.fill(lastSentColor, -1);

        midiIn = host.getMidiInPort(0);
        midiOut = host.getMidiOutPort(0);
        programmerMidiOut = host.getMidiOutPort(1);
        midiIn.setMidiCallback(this::onDawPortMidi);
        // "FF????" never matches anything the Launchpad itself sends (it only ever sends channel
        // voice messages, 0x80-0xEF), so this note input never intercepts our own grid/CC parsing
        // above - it exists purely so sendRawMidiEvent can inject notes for PIANO_MODE_PLAY_ALONG.
        previewNoteInput = midiIn.createNoteInput("Launchpad Seq Play Along", "FF????");
        // Real passthrough for whatever note traffic the Drums/Keys/User pages' firmware generates.
        // Confirmed via hardware testing (and Bitwig's own bundled LaunchPadMiniMk3ExtensionDefinition)
        // that this device exposes a SEPARATE "MIDI" port pair, entirely distinct from the "DAW" port
        // everything else in this class talks to - Drums/Keys note-performance data never reaches
        // port 0's midiIn/onMidi at all, no matter what channel filtering is applied there. Registered
        // on getMidiInPort(1) instead, declared in LaunchpadSeqExtensionDefinition.
        hardwareNoteInput = host.getMidiInPort(1).createNoteInput(
            "Launchpad Seq Input", "8?????", "9?????", "A?????", "D?????");
        // The User page's own pad presses arrive on this port too (Programmer mode), so they have to
        // reach our callback as well, and be kept out of the track - see setHardwareNotesEnabled.
        hardwareNoteInput.setShouldConsumeEvents(false);
        host.getMidiInPort(1).setMidiCallback(this::onMidiPortMidi);
        midiIn.setSysexCallback(this::onSysex);
        host.getMidiInPort(1).setSysexCallback(this::onSysex);

        transport = host.createTransport();
        transport.getPosition().markInterested();

        cursorTrack = host.createCursorTrack("LAUNCHPAD_SEQ_TRACK", "Launchpad Seq", 0, 8, true);

        slotBank = cursorTrack.clipLauncherSlotBank();
        slotBank.setSizeOfBank(Math.min(8, slotBank.getCapacityOfBank()));
        bankSize = slotBank.getSizeOfBank();
        for (int i = 0; i < bankSize; i++) {
            final ClipLauncherSlot slot = slotBank.getItemAt(i);
            slot.hasContent().addValueObserver(v -> host.requestFlush());
            slot.isPlaying().markInterested();
            // Whatever starts this slot playing - a mouse click in Bitwig, a MIDI-mapped launch, or
            // our own Session-page grid (see onSessionPad) - selecting it here keeps the sequencer's
            // cursor clip (which otherwise only follows explicit clip-launcher *selection*, per
            // createLauncherCursorClip's own javadoc) in sync with whatever's actually playing,
            // instead of silently continuing to show whatever was last selected by hand.
            slot.isPlaying().addValueObserver(isPlaying -> {
                if (isPlaying) {
                    slot.select();
                }
                host.requestFlush();
            });
            slot.isPlaybackQueued().markInterested();
            slot.isPlaybackQueued().addValueObserver(v -> host.requestFlush());
            slot.color().addValueObserver((r, g, b) -> host.requestFlush());
        }

        sessionTrackBank = host.createMainTrackBank(8, 0, 8);
        sessionSceneBank = sessionTrackBank.sceneBank();
        tdsSessionLink = new TdsSessionLink(host);
        sessionSceneBank.scrollPosition().addValueObserver(tdsSessionLink::setFirstScene);
        sessionSceneBank.canScrollBackwards().markInterested();
        sessionSceneBank.canScrollForwards().markInterested();
        sessionSceneBank.canScrollBackwards().addValueObserver(v -> host.requestFlush());
        sessionSceneBank.canScrollForwards().addValueObserver(v -> host.requestFlush());
        sessionTrackBank.canScrollBackwards().markInterested();
        sessionTrackBank.canScrollForwards().markInterested();
        sessionTrackBank.canScrollBackwards().addValueObserver(v -> host.requestFlush());
        sessionTrackBank.canScrollForwards().addValueObserver(v -> host.requestFlush());
        for (int t = 0; t < 8; t++) {
            final Track track = sessionTrackBank.getItemAt(t);
            sessionTracks[t] = track;
            track.exists().markInterested();
            track.exists().addValueObserver(v -> host.requestFlush());
            final ClipLauncherSlotBank trackSlots = track.clipLauncherSlotBank();
            // Auto-sized to numScenes=8 from createMainTrackBank above - no setSizeOfBank needed.
            for (int s = 0; s < 8; s++) {
                final ClipLauncherSlot slot = trackSlots.getItemAt(s);
                sessionSlots[t][s] = slot;
                slot.hasContent().markInterested();
                slot.hasContent().addValueObserver(v -> host.requestFlush());
                slot.isPlaying().markInterested();
                slot.isPlaying().addValueObserver(v -> host.requestFlush());
                slot.isPlaybackQueued().markInterested();
                slot.isPlaybackQueued().addValueObserver(v -> host.requestFlush());
                slot.color().addValueObserver((r, g, b) -> host.requestFlush());
            }
        }

        clip = cursorTrack.createLauncherCursorClip(STEP_COUNT, GRID_HEIGHT);
        clip.scrollToKey(0);
        clip.setStepSize(STEP_SIZE_BEATS);
        clip.addNoteStepObserver(this::onNoteStepChanged);
        shiftClip = cursorTrack.createLauncherCursorClip(MAX_CLIP_STEPS, GRID_HEIGHT);
        shiftClip.scrollToKey(0);
        shiftClip.setStepSize(STEP_SIZE_BEATS);
        shiftClip.addNoteStepObserver(step -> { }); // subscribes to note data, so getStep is populated
        clip.playingStep().addValueObserver(v -> {
            // playingStep() is absolute across the whole clip (unlike NoteStep.x(), which is
            // relative to the current scroll window) - confirmed by testing, not just assumed.
            // -1 means this clip isn't currently playing at all.
            if (v >= 0 && (playingStep < 0 || v < playingStep)) {
                final int lastStep = (int) Math.round(clipLengthBeats / STEP_SIZE_BEATS) - 1;
                final boolean naturalWrap = playingStep == lastStep;
                if (!naturalWrap) {
                    // A fresh start from stopped, or a retrigger mid-playback (a jump back from
                    // somewhere other than the clip's actual last step): re-sync the recurrence
                    // phase anchor so this pass counts as the first one again. A natural wrap
                    // (playingStep really did just reach the last step) leaves it alone, since the
                    // pass count should keep advancing continuously through those.
                    clipTriggerBeats = transport.getPosition().get() - v * STEP_SIZE_BEATS;
                }
            }
            if (viewMode == VIEW_MODE_AUTO && clipLengthBeats > NEW_CLIP_LENGTH_BEATS && v >= 0) {
                setViewOffset(v >= STEP_COUNT ? STEP_COUNT : 0);
            }
            playingStep = v;
            host.requestFlush();
        });
        clip.color().addValueObserver((r, g, b) -> host.requestFlush());
        // Only tracks the length passively here - deliberately does NOT also reset the view to
        // match it, since this fires just as much for our own in-place length edits (CC89, CC69)
        // as it does for switching to a different clip. The "reset view when a clip is (re)loaded"
        // behaviour lives in onClipPad instead, where a clip load is actually happening.
        clip.getPlayStop().addValueObserver(beats -> clipLengthBeats = beats);

        midiOut.sendSysex(LpProtocol.dawMode(true));
        enterPage(currentPage);

        host.requestFlush();
    }

    @Override
    public void exit() {
        tdsSessionLink.stop();
        // Leave Programmer mode explicitly first; the device stays stuck in it otherwise.
        midiOut.sendSysex(LpProtocol.selectLayout(LpProtocol.LAYOUT_SESSION));
        midiOut.sendSysex(LpProtocol.dawMode(false));
    }

    @Override
    public void flush() {
        // The page-button LEDs (CC95-98) are ours to light only on the User page (Programmer mode, see
        // flushUserPage). On the other pages the firmware owns them, ignores anything we send, and
        // highlights the right button by itself.
        switch (currentPage) {
            case USER:
                flushUserPage();
                break;
            case SESSION:
                renderSessionGrid();
                break;
            case DRUMS:
            case KEYS:
                break; // send nothing else - the device's own native firmware coloring shows through
        }
    }

    private void flushUserPage() {
        for (int col = 0; col < 8; col++) {
            sendSlotColor(LpProtocol.gridNote(ROW_CLIPS, col), col < bankSize ? slotBank.getItemAt(col) : null);
        }
        for (int i = 0; i < STEP_ROWS.length; i++) {
            for (int col = 0; col < 8; col++) {
                sendColor(LpProtocol.gridNote(STEP_ROWS[i], col), stepPadColor(i * 8 + col));
            }
        }
        final boolean modifierRows = modifierRowsActive();
        for (int col = 0; col < 8; col++) {
            if (modifierRows) {
                sendColor(LpProtocol.gridNote(ROW_MOD_TOP, col), modTopColor(col));
                sendColor(LpProtocol.gridNote(ROW_MOD_MID, col), modMidColor(col));
                sendColor(LpProtocol.gridNote(ROW_MOD_BOTTOM, col), modBottomColor(col));
            } else {
                sendColor(LpProtocol.gridNote(ROW_BLACK_KEYS, col), blackKeyColor(col));
                sendColor(LpProtocol.gridNote(ROW_WHITE_KEYS, col), whiteKeyColor(col));
                sendColor(LpProtocol.gridNote(ROW_MOD_BOTTOM, col), ColorLookup.OFF);
            }
        }
        sendControlColor(LpProtocol.CC_OCTAVE_UP, copyHeld ? MODE_ACTIVE_COLOR : CONTROL_IDLE_COLOR);
        sendControlColor(LpProtocol.CC_OCTAVE_DOWN, pasteHeld ? MODE_ACTIVE_COLOR : CONTROL_IDLE_COLOR);
        if (modifierRows) {
            sendControlColor(LpProtocol.modifierColumnCC(ROW_MOD_TOP), modeButtonColor(MODE_NOTE_OPS));
            sendControlColor(LpProtocol.modifierColumnCC(ROW_MOD_MID), modeButtonColor(MODE_NOTE_EXPRESSIONS));
            sendControlColor(LpProtocol.modifierColumnCC(ROW_MOD_BOTTOM), modeButtonColor(MODE_RESERVED));
        } else {
            sendControlColor(LpProtocol.modifierColumnCC(ROW_BLACK_KEYS), pianoModeButtonColor(PIANO_MODE_BUTTON_FIRST));
            sendControlColor(LpProtocol.modifierColumnCC(ROW_WHITE_KEYS), pianoModeButtonColor(PIANO_MODE_BUTTON_SECOND));
            sendControlColor(LpProtocol.modifierColumnCC(ROW_MOD_BOTTOM), ColorLookup.OFF);
        }
        sendControlColor(LpProtocol.modifierColumnCC(ROW_STEPS_3), shiftLeftHeld ? MODE_ACTIVE_COLOR : CONTROL_IDLE_COLOR);
        sendControlColor(LpProtocol.modifierColumnCC(ROW_STEPS_4), shiftRightHeld ? MODE_ACTIVE_COLOR : CONTROL_IDLE_COLOR);
        sendControlColor(LpProtocol.modifierColumnCC(ROW_STEPS_HI), viewButtonColor(viewOffset == 0));
        sendControlColor(LpProtocol.modifierColumnCC(ROW_STEPS_LO), viewButtonColor(viewOffset == STEP_COUNT));
        sendControlColor(LpProtocol.modifierColumnCC(ROW_CLIPS), lengthEditHeld ? MODE_ACTIVE_COLOR : ColorLookup.OFF);
        // Programmer mode leaves the whole top row to us, so light the page buttons ourselves.
        sendControlColor(LpProtocol.CC_LEFT, ColorLookup.OFF);
        sendControlColor(LpProtocol.CC_RIGHT, ColorLookup.OFF);
        sendControlColor(LpProtocol.CC_SESSION, PAGE_BUTTON_IDLE_COLOR);
        sendControlColor(LpProtocol.CC_DRUMS, PAGE_BUTTON_IDLE_COLOR);
        sendControlColor(LpProtocol.CC_KEYS, PAGE_BUTTON_IDLE_COLOR);
        sendControlColor(LpProtocol.CC_USER, PAGE_BUTTON_ACTIVE_COLOR);
    }

    // Shared by the row-7 clip launcher and the Session grid (both via sendSlotColor): a
    // stopped-but-has-content clip shows a dimmed version of its color so the currently-playing
    // one (full brightness) stands out, mirroring Bitwig's own Session view convention.
    private static final double CLIP_STOPPED_DIM_FACTOR = SUSTAIN_COLOR_DIM_FACTOR; // reuse existing "present but not primary" convention

    private void renderSessionGrid() {
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                final boolean exists = sessionTracks[col].exists().get();
                sendSlotColor(LpProtocol.gridNote(row, col), exists ? sessionSlots[col][7 - row] : null);
            }
        }
        sendControlColor(LpProtocol.CC_OCTAVE_UP, scrollAffordanceColor(sessionSceneBank.canScrollBackwards()));
        sendControlColor(LpProtocol.CC_OCTAVE_DOWN, scrollAffordanceColor(sessionSceneBank.canScrollForwards()));
        sendControlColor(LpProtocol.CC_LEFT, scrollAffordanceColor(sessionTrackBank.canScrollBackwards()));
        sendControlColor(LpProtocol.CC_RIGHT, scrollAffordanceColor(sessionTrackBank.canScrollForwards()));
    }

    private int scrollAffordanceColor(final BooleanValue canScroll) {
        return canScroll.get() ? CONTROL_IDLE_COLOR : ColorLookup.OFF;
    }

    /** Queued = flashing white over the dimmed color, playing = pulsing full color,
     * stopped-with-content = steady dimmed color, empty (or null, i.e. no such slot) = off. Queued
     * is checked first so relaunching an already-playing clip shows too. Shared by the row-7 clip
     * launcher and the Session grid so both read the same at a glance. */
    private void sendSlotColor(final int note, final ClipLauncherSlot slot) {
        if (slot == null || !slot.hasContent().get()) {
            sendColor(note, ColorLookup.OFF);
            return;
        }
        final float r = slot.color().red();
        final float g = slot.color().green();
        final float b = slot.color().blue();
        final int dimmed = ColorLookup.nearestPaletteIndex(
            (float) (r * CLIP_STOPPED_DIM_FACTOR),
            (float) (g * CLIP_STOPPED_DIM_FACTOR),
            (float) (b * CLIP_STOPPED_DIM_FACTOR));
        if (slot.isPlaybackQueued().get()) {
            sendFlashingColor(note, ColorLookup.WHITE, dimmed);
        } else if (slot.isPlaying().get()) {
            sendPulsingColor(note, ColorLookup.nearestPaletteIndex(r, g, b));
        } else {
            sendColor(note, dimmed);
        }
    }

    /** Both view buttons light in auto-follow mode; otherwise only whichever matches the current page. */
    private int viewButtonColor(final boolean isCurrentPage) {
        if (viewMode == VIEW_MODE_AUTO) {
            return MODE_ACTIVE_COLOR;
        }
        return isCurrentPage ? MODE_ACTIVE_COLOR : ColorLookup.OFF;
    }

    /** Both piano-mode buttons light in play-along mode; otherwise only whichever matches the current mode. */
    private int pianoModeButtonColor(final int button) {
        if (pianoMode == PIANO_MODE_PLAY_ALONG) {
            return MODE_ACTIVE_COLOR;
        }
        final int expectedMode = button == PIANO_MODE_BUTTON_FIRST ? PIANO_MODE_HOLD : PIANO_MODE_LIVE_STEP;
        return pianoMode == expectedMode ? MODE_ACTIVE_COLOR : ColorLookup.OFF;
    }

    /**
     * Which of the 8 recurrence cycles is "currently playing", taken as the transport's absolute
     * position - relative to clipTriggerBeats, i.e. when the clip's current run actually started -
     * modulo the clip's own length (in "bars", one bar being one clip length). There's no direct
     * API for a note's actual recurrence-cycle counter, so this is deliberately an approximation:
     * mostly a stateless read of where the main playhead is (so it can't accumulate drift the way
     * an incremental counter did in an earlier version - see git history), but anchored to the
     * clip's last (re)trigger so it stays in phase across retriggers, which a purely stateless
     * transport-position-modulo-length calculation doesn't know about at all.
     */
    private int currentRecurrenceCycle() {
        final double beats = transport.getPosition().get();
        final int bar = (int) Math.floor((beats - clipTriggerBeats) / clipLengthBeats);
        return ((bar % RECURRENCE_LENGTH) + RECURRENCE_LENGTH) % RECURRENCE_LENGTH;
    }

    private void setViewOffset(final int offset) {
        if (offset == viewOffset) {
            return;
        }
        viewOffset = offset;
        clip.scrollToStep(offset);
        refreshVisibleSteps();
        getHost().requestFlush();
    }

    /**
     * Rebuilds occupiedKeysPerStep/noteOnKeysPerStep for the whole current view window by
     * directly querying every cell, instead of clearing them and waiting on addNoteStepObserver
     * to repopulate. addNoteStepObserver only fires for a given (channel, x, y) address when its
     * reported value actually changes - so after scrollToStep() moves a different absolute step
     * into relative position x, if that step's occupied/empty state happens to match whatever was
     * last reported at that same x on the previous page, no callback ever arrives, and a merely
     * cleared entry stays incorrectly empty until something else touches that exact cell. Pulling
     * ground truth here instead of waiting for a push avoids that gap; addNoteStepObserver still
     * handles incremental updates once the window is settled (including edits made with the mouse
     * in Bitwig's own clip editor).
     */
    private void refreshVisibleSteps() {
        for (int x = 0; x < STEP_COUNT; x++) {
            occupiedKeysPerStep[x].clear();
            noteOnKeysPerStep[x].clear();
            for (int y = 0; y < GRID_HEIGHT; y++) {
                final NoteStep step = clip.getStep(NOTE_CHANNEL, x, y);
                if (step.state() != NoteStep.State.Empty) {
                    occupiedKeysPerStep[x].add(y);
                    if (step.state() == NoteStep.State.NoteOn) {
                        noteOnKeysPerStep[x].add(y);
                    }
                }
            }
        }
    }

    /**
     * Whether rows 2-0 (and their Modifier Column buttons, CC39/29/19) currently show the modifier
     * rows rather than the piano. They do while a step or clip pad is held - except when a piano
     * key is already held, since piano-key-then-step is the note-placing gesture and the held key
     * has to stay where it is until it's released.
     */
    private boolean modifierRowsActive() {
        return (displayStep >= 0 || !heldClipPads.isEmpty()) && heldPianoKeys.isEmpty();
    }

    private int modeButtonColor(final int mode) {
        return modifierMode == mode ? MODE_ACTIVE_COLOR : ColorLookup.OFF;
    }

    private int modTopColor(final int col) {
        if (modifierMode == MODE_NOTE_OPS) {
            return recurrenceColor(col);
        }
        if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            return timbreColor(col);
        }
        return ColorLookup.OFF;
    }

    private int modMidColor(final int col) {
        if (modifierMode == MODE_NOTE_OPS) {
            return chanceColor(col);
        }
        if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            return pressureColor(col);
        }
        return ColorLookup.OFF;
    }

    private int modBottomColor(final int col) {
        if (modifierMode == MODE_NOTE_OPS) {
            return lengthColor(col);
        }
        if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            return velocityColor(col);
        }
        return ColorLookup.OFF;
    }

    /** The step whose modifier note (lowest pitch) rows 2-0 are showing, or null if none. Keyed
     * off noteOnKeysPerStep, not occupiedKeysPerStep - a step that only has a longer note's
     * sustain passing through it (not actually starting there) has nothing of its own to show or
     * edit, same as it has nothing a tap can toggle off (see onStepPad). Reading/writing a
     * NoteStep at a sustain-only address isn't meaningful and was the source of stale/incorrect
     * step LEDs when a modifier row was edited while holding such a step. */
    private NoteStep displayedModifierNote() {
        if (displayStep < 0 || noteOnKeysPerStep[displayStep].isEmpty()) {
            return null;
        }
        final int lowestY = Collections.min(noteOnKeysPerStep[displayStep]);
        return clip.getStep(NOTE_CHANNEL, displayStep, lowestY);
    }

    private int recurrenceColor(final int col) {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            if (note == null) {
                return ColorLookup.OFF;
            }
            // No pattern applied yet (the default) shows as fully off, not as an all-on pattern -
            // only an actually-applied mask lights anything here.
            final boolean on = note.isRecurrenceEnabled() && ((note.recurrenceMask() >> col) & 1) != 0;
            return recurrenceCellColor(on, col);
        }
        if (!heldClipPads.isEmpty()) {
            final boolean on = bulkRecurrenceEnabled && ((bulkRecurrenceMask >> col) & 1) != 0;
            return recurrenceCellColor(on, col);
        }
        return ColorLookup.OFF;
    }

    private int recurrenceCellColor(final boolean on, final int col) {
        final boolean playhead = playingStep >= 0 && col == currentRecurrenceCycle();
        if (playhead) {
            return on ? ColorLookup.PALE_YELLOW : ColorLookup.WHITE;
        }
        return on ? RECURRENCE_COLOR : ColorLookup.OFF;
    }

    /** Chance 0-1, from the held step's lowest note, the whole-clip default, or null if neither
     * a step nor a clip pad is held. */
    private Double displayedChance() {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            return note == null ? null : (note.isChanceEnabled() ? note.chance() : DEFAULT_CHANCE);
        }
        return heldClipPads.isEmpty() ? null : DEFAULT_CHANCE;
    }

    private int chanceColor(final int col) {
        final Double chance = displayedChance();
        if (chance == null) {
            return ColorLookup.OFF;
        }
        final int level = (int) Math.round(chance * MODIFIER_LEVELS);
        return col < level ? CHANCE_COLOR : ColorLookup.OFF;
    }

    private Double displayedLengthBeats() {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            return note == null ? null : note.duration();
        }
        return heldClipPads.isEmpty() ? null : DEFAULT_LENGTH_BEATS;
    }

    private int lengthColor(final int col) {
        final Double lengthBeats = displayedLengthBeats();
        if (lengthBeats == null) {
            return ColorLookup.OFF;
        }
        final int level = (int) Math.round(lengthBeats / STEP_SIZE_BEATS);
        return col < level ? LENGTH_COLOR : ColorLookup.OFF;
    }

    private Double displayedTimbreUi() {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            return note == null ? null : note.timbre() * 100.0;
        }
        return heldClipPads.isEmpty() ? null : DEFAULT_TIMBRE_UI;
    }

    private int timbreColor(final int col) {
        final Double uiValue = displayedTimbreUi();
        if (uiValue == null) {
            return ColorLookup.OFF;
        }
        return isTimbreColumnLit(uiValue, col) ? TIMBRE_COLOR : ColorLookup.OFF;
    }

    /**
     * A single column, left to right, sets one of 8 evenly-spaced values skipping zero: -100,
     * -75, -50, -25, 25, 50, 75, 100 (so there's a wider-than-usual gap between columns 3 and 4).
     * Holding two adjacent columns together sets the midpoint of their two single-press values -
     * e.g. columns 3 and 4 together land exactly on the skipped 0.
     */
    private static double timbreSingleValue(final int col) {
        final int slot = col < 4 ? col : col + 1; // slots 0-8 are -100..100 in steps of 25; slot 4 (0) is skipped
        return -100 + 25.0 * slot;
    }

    /** Finds whichever of the 8 single-press values or 7 adjacent-chord midpoints is closest to
     * the given value, and reports whether that representation would light the given column. */
    private static boolean isTimbreColumnLit(final double uiValue, final int col) {
        int nearestSingleCol = 0;
        double nearestSingleDiff = Double.MAX_VALUE;
        for (int c = 0; c < MODIFIER_LEVELS; c++) {
            final double diff = Math.abs(timbreSingleValue(c) - uiValue);
            if (diff < nearestSingleDiff) {
                nearestSingleDiff = diff;
                nearestSingleCol = c;
            }
        }
        int nearestChordLo = 0;
        double nearestChordDiff = Double.MAX_VALUE;
        for (int c = 0; c < MODIFIER_LEVELS - 1; c++) {
            final double mid = (timbreSingleValue(c) + timbreSingleValue(c + 1)) / 2.0;
            final double diff = Math.abs(mid - uiValue);
            if (diff < nearestChordDiff) {
                nearestChordDiff = diff;
                nearestChordLo = c;
            }
        }
        if (nearestSingleDiff <= nearestChordDiff) {
            return col == nearestSingleCol;
        }
        return col == nearestChordLo || col == nearestChordLo + 1;
    }

    private Double displayedPressure() {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            return note == null ? null : note.pressure();
        }
        return heldClipPads.isEmpty() ? null : DEFAULT_PRESSURE;
    }

    private int pressureColor(final int col) {
        final Double pressure = displayedPressure();
        if (pressure == null) {
            return ColorLookup.OFF;
        }
        final int level = (int) Math.round(pressure * MODIFIER_LEVELS);
        return col < level ? PRESSURE_COLOR : ColorLookup.OFF;
    }

    private Double displayedVelocity() {
        if (displayStep >= 0) {
            final NoteStep note = displayedModifierNote();
            return note == null ? null : note.velocity();
        }
        return heldClipPads.isEmpty() ? null : DEFAULT_VELOCITY;
    }

    private int velocityColor(final int col) {
        final Double velocity = displayedVelocity();
        if (velocity == null) {
            return ColorLookup.OFF;
        }
        final int level = (int) Math.round(velocity * MODIFIER_LEVELS);
        return col < level ? VELOCITY_COLOR : ColorLookup.OFF;
    }

    /** Every note that rows 2-0 currently edit: all notes in the held step, or (if no step is
     * held) while a clip pad is held, all notes on the current page - or, in auto-follow view mode,
     * all notes in the whole clip, both pages (read via shiftClip, whose window spans the whole
     * clip at absolute step positions). Empty if neither is held. Only cells where a note actually
     * starts count (noteOnKeysPerStep / NoteOn, not sustain) - a longer note's sustain cells at
     * other x's aren't separate notes and writing to them (e.g. setDuration) doesn't hit a
     * meaningful NoteStep. */
    private List<NoteStep> editTargetNotes() {
        final List<NoteStep> notes = new ArrayList<>();
        if (displayStep >= 0) {
            for (final int y : noteOnKeysPerStep[displayStep]) {
                notes.add(clip.getStep(NOTE_CHANNEL, displayStep, y));
            }
        } else if (!heldClipPads.isEmpty() && viewMode == VIEW_MODE_AUTO) {
            final int clipSteps = Math.min(MAX_CLIP_STEPS, (int) Math.round(clipLengthBeats / STEP_SIZE_BEATS));
            for (int x = 0; x < clipSteps; x++) {
                for (int y = 0; y < GRID_HEIGHT; y++) {
                    final NoteStep note = shiftClip.getStep(NOTE_CHANNEL, x, y);
                    if (note.state() == NoteStep.State.NoteOn) {
                        notes.add(note);
                    }
                }
            }
        } else if (!heldClipPads.isEmpty()) {
            for (int x = 0; x < STEP_COUNT; x++) {
                for (final int y : noteOnKeysPerStep[x]) {
                    notes.add(clip.getStep(NOTE_CHANNEL, x, y));
                }
            }
        }
        return notes;
    }

    /** Marks the held step as edited, so releasing it doesn't also toggle it off. No-op in
     * whole-clip mode, which has no equivalent tap/hold gesture to protect. */
    private void markEdited() {
        if (displayStep >= 0) {
            editedWhileHeld.add(displayStep);
        }
    }

    /** For the 8x8 grid, which is note-addressed. */
    private void sendColor(final int index, final int paletteColor) {
        sendColorViaStatus(LpProtocol.NOTE_STATUS, index, paletteColor);
    }

    /** Like sendColor, but the device itself fades the pad up and down until the next plain
     * sendColor to it. No timer needed on our side. */
    private void sendPulsingColor(final int index, final int paletteColor) {
        sendColorViaStatus(LpProtocol.NOTE_STATUS_PULSE, index, paletteColor);
    }

    /** The device alternates the pad between two colors until the next plain sendColor to it: the
     * base color goes out as a static message, then the flash color on the flashing channel. */
    private void sendFlashingColor(final int index, final int flashColor, final int baseColor) {
        final int message = baseColor << 16 | LpProtocol.NOTE_STATUS_FLASH << 8 | flashColor;
        if (lastSentColor[index] == message) {
            return;
        }
        lastSentColor[index] = message;
        ledOut().sendMidi(LpProtocol.NOTE_STATUS, index, baseColor);
        ledOut().sendMidi(LpProtocol.NOTE_STATUS_FLASH, index, flashColor);
    }

    /** For CC-addressed controls (top row, Modifier Column) - lighting these needs a CC message,
     * not a Note-On; unlike Programmer mode, Session/DAW mode doesn't accept either for a given
     * index interchangeably. */
    private void sendControlColor(final int index, final int paletteColor) {
        sendColorViaStatus(LpProtocol.CC_STATUS, index, paletteColor);
    }

    private void sendColorViaStatus(final int status, final int index, final int paletteColor) {
        // The status byte is part of the cached value because its channel selects static vs. pulsing:
        // a pad going from playing to stopped may keep the same colour but still needs re-sending.
        final int message = status << 8 | paletteColor;
        if (lastSentColor[index] == message) {
            return;
        }
        lastSentColor[index] = message;
        ledOut().sendMidi(status, index, paletteColor);
    }

    /** Programmer mode (User page) takes LEDs on the MIDI port, Session layout on the DAW port. */
    private MidiOut ledOut() {
        return currentPage == Page.USER ? programmerMidiOut : midiOut;
    }

    private int stepPadColor(final int x) {
        // playingStep() is absolute across the whole clip, unlike note addressing (x), which is
        // relative to the current scroll window - so it needs the view offset added back in.
        if (x + viewOffset == playingStep) {
            return STEP_PLAYHEAD_COLOR;
        }
        if (!noteOnKeysPerStep[x].isEmpty()) {
            // A note actually starts here: full clip colour.
            return ColorLookup.nearestPaletteIndex(clip.color().red(), clip.color().green(), clip.color().blue());
        }
        if (!occupiedKeysPerStep[x].isEmpty()) {
            // A longer note from an earlier step is only sustaining through here: same hue, dimmer,
            // so the step it actually started on stands out.
            return ColorLookup.nearestPaletteIndex(
                (float) (clip.color().red() * SUSTAIN_COLOR_DIM_FACTOR),
                (float) (clip.color().green() * SUSTAIN_COLOR_DIM_FACTOR),
                (float) (clip.color().blue() * SUSTAIN_COLOR_DIM_FACTOR));
        }
        return ColorLookup.DIM_GREY;
    }

    private int blackKeyColor(final int col) {
        if (col == 0) {
            return octaveShiftColor(-octaveOffset);
        }
        if (col == 7) {
            return octaveShiftColor(octaveOffset);
        }
        final int offset = BLACK_KEY_OFFSETS[col];
        if (offset < 0) {
            return ColorLookup.OFF;
        }
        return heldPianoKeys.contains(pitchForOffset(offset)) ? KEY_HELD_COLOR : KEY_IDLE_COLOR;
    }

    private int octaveShiftColor(final int magnitude) {
        if (magnitude <= 0) {
            return ColorLookup.OFF;
        }
        if (magnitude == 1) {
            return ColorLookup.YELLOW;
        }
        if (magnitude == 2) {
            return ColorLookup.ORANGE;
        }
        return ColorLookup.RED;
    }

    private int whiteKeyColor(final int col) {
        final int offset = WHITE_KEY_OFFSETS[col];
        return heldPianoKeys.contains(pitchForOffset(offset)) ? KEY_HELD_COLOR : KEY_IDLE_COLOR;
    }

    private int pitchForOffset(final int offset) {
        return BASE_NOTE + octaveOffset * 12 + offset;
    }

    private void onNoteStepChanged(final NoteStep step) {
        if (step.channel() != NOTE_CHANNEL) {
            return;
        }
        final int x = step.x();
        if (x < 0 || x >= STEP_COUNT) {
            return;
        }
        final int y = step.y();
        if (step.state() == NoteStep.State.Empty) {
            occupiedKeysPerStep[x].remove(y);
            noteOnKeysPerStep[x].remove(y);
        } else {
            occupiedKeysPerStep[x].add(y);
            if (step.state() == NoteStep.State.NoteOn) {
                noteOnKeysPerStep[x].add(y);
            } else {
                noteOnKeysPerStep[x].remove(y); // NoteSustain: a note continues through here, doesn't start here
            }
        }
        getHost().requestFlush();
    }

    /** DAW port: Session-page traffic, plus page-button presses made while on Session/Drums/Keys. */
    private void onDawPortMidi(final int status, final int data1, final int data2) {
        final boolean isPageButton = (status & 0xF0) == LpProtocol.CC_STATUS
            && data1 >= LpProtocol.CC_SESSION && data1 <= LpProtocol.CC_USER;
        if (currentPage != Page.USER || isPageButton) {
            onMidi(status, data1, data2);
        }
    }

    /** MIDI port: everything on the User page (Programmer mode). On Drums/Keys this port carries
     * performance notes, which hardwareNoteInput delivers to the track without our help. */
    private void onMidiPortMidi(final int status, final int data1, final int data2) {
        if (currentPage == Page.USER) {
            onMidi(status, data1, data2);
        }
    }

    private void onMidi(final int status, final int data1, final int data2) {
        final int type = status & 0xF0;

        if (type == LpProtocol.NOTE_STATUS || type == 0x80) {
            final boolean isOn = type == LpProtocol.NOTE_STATUS && data2 > 0;
            handleNote(data1, isOn);
        } else if (type == LpProtocol.CC_STATUS) {
            handleControl(data1, data2 > 0);
        }
    }

    private void handleNote(final int note, final boolean isOn) {
        if (note < 11 || note > 88) {
            return;
        }
        final int row = (note - 11) / 10;
        final int col = (note - 11) % 10;
        if (col > 7) {
            return;
        }
        if (currentPage == Page.SESSION) {
            onSessionPad(row, col, isOn);
            return;
        }
        if (currentPage != Page.USER) {
            return; // DRUMS/KEYS: no-op here - onMidi's channel filter already excludes their traffic
        }

        switch (row) {
            case ROW_CLIPS:
                if (col < bankSize) {
                    onClipPad(col, isOn);
                }
                break;
            case ROW_STEPS_HI:
                onStepPad(col, isOn);
                break;
            case ROW_STEPS_LO:
                onStepPad(col + 8, isOn);
                break;
            case ROW_STEPS_3:
                onStepPad(col + 16, isOn);
                break;
            case ROW_STEPS_4:
                onStepPad(col + 24, isOn);
                break;
            case ROW_MOD_TOP:
            case ROW_MOD_MID:
            case ROW_MOD_BOTTOM:
                onSharedRowPad(row, col, isOn);
                break;
            default:
                break;
        }
    }

    /**
     * Rows 2-0 are either the piano or the modifier rows, depending on modifierRowsActive(). A
     * press goes to whichever is showing. A release goes to both: the overlay can come or go while
     * a pad is down (e.g. a step released while a modifier pad is still held), and each side
     * ignores releases for pads it never saw pressed, so neither ends up with a stuck held pad.
     */
    private void onSharedRowPad(final int row, final int col, final boolean isOn) {
        if (!isOn || modifierRowsActive()) {
            if (row == ROW_MOD_TOP) {
                onModTopPad(col, isOn);
            } else if (row == ROW_MOD_MID) {
                onModMidPad(col, isOn);
            } else {
                onModBottomPad(col, isOn);
            }
        }
        if (!isOn || !modifierRowsActive()) {
            if (row == ROW_BLACK_KEYS) {
                if (col == 0) {
                    if (isOn) {
                        shiftOctave(-1);
                    }
                } else if (col == 7) {
                    if (isOn) {
                        shiftOctave(1);
                    }
                } else if (BLACK_KEY_OFFSETS[col] >= 0) {
                    onPianoPad(BLACK_KEY_OFFSETS[col], isOn);
                }
            } else if (row == ROW_WHITE_KEYS) {
                onPianoPad(WHITE_KEY_OFFSETS[col], isOn);
            }
        }
    }

    private void onModTopPad(final int col, final boolean isOn) {
        if (modifierMode == MODE_NOTE_OPS) {
            if (isOn) {
                onRecurrencePad(col);
            }
        } else if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            onTimbrePad(col, isOn);
        }
    }

    private void onModMidPad(final int col, final boolean isOn) {
        if (modifierMode == MODE_NOTE_OPS) {
            if (isOn) {
                onChancePad(col);
            }
        } else if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            onPressurePad(col, isOn);
        }
    }

    private void onModBottomPad(final int col, final boolean isOn) {
        if (modifierMode == MODE_NOTE_OPS) {
            if (isOn) {
                onLengthPad(col);
            }
        } else if (modifierMode == MODE_NOTE_EXPRESSIONS) {
            onVelocityPad(col, isOn);
        }
    }

    private void handleControl(final int cc, final boolean isOn) {
        // Page switching works from any page, regardless of what else is currently held.
        if (cc >= LpProtocol.CC_SESSION && cc <= LpProtocol.CC_USER) {
            onPageButton(switch (cc) {
                case LpProtocol.CC_SESSION -> Page.SESSION;
                case LpProtocol.CC_DRUMS -> Page.DRUMS;
                case LpProtocol.CC_KEYS -> Page.KEYS;
                default -> Page.USER;
            }, isOn);
            return;
        }

        if (currentPage == Page.SESSION) {
            if (!isOn) {
                return;
            }
            if (cc == LpProtocol.CC_OCTAVE_UP) {
                sessionSceneBank.scrollBy(-1);
            } else if (cc == LpProtocol.CC_OCTAVE_DOWN) {
                sessionSceneBank.scrollBy(1);
            } else if (cc == LpProtocol.CC_LEFT) {
                sessionTrackBank.scrollBy(-1);
            } else if (cc == LpProtocol.CC_RIGHT) {
                sessionTrackBank.scrollBy(1);
            }
            return;
        }
        if (currentPage != Page.USER) {
            return; // DRUMS/KEYS: no CCs are meaningful here
        }

        if (cc == LpProtocol.modifierColumnCC(ROW_STEPS_HI)) {
            onViewButtonPress(VIEW_BUTTON_PAGE_0, isOn);
            return;
        }
        if (cc == LpProtocol.modifierColumnCC(ROW_STEPS_LO)) {
            onViewButtonPress(VIEW_BUTTON_PAGE_1, isOn);
            return;
        }
        // CC39/29/19 are shared the same way rows 2-0 are (see onSharedRowPad): modifier-mode
        // radio buttons while the modifier rows are showing, piano-mode buttons otherwise.
        if (!modifierRowsActive() || !isOn) {
            if (cc == LpProtocol.modifierColumnCC(ROW_BLACK_KEYS)) {
                onPianoModeButtonPress(PIANO_MODE_BUTTON_FIRST, isOn);
                return;
            }
            if (cc == LpProtocol.modifierColumnCC(ROW_WHITE_KEYS)) {
                onPianoModeButtonPress(PIANO_MODE_BUTTON_SECOND, isOn);
                return;
            }
            if (cc == LpProtocol.modifierColumnCC(ROW_MOD_BOTTOM)) {
                return;
            }
        }
        if (cc == LpProtocol.modifierColumnCC(ROW_STEPS_3)) {
            shiftLeftHeld = isOn;
            if (isOn) {
                shiftNotes(-1);
            }
            getHost().requestFlush();
            return;
        }
        if (cc == LpProtocol.modifierColumnCC(ROW_STEPS_4)) {
            shiftRightHeld = isOn;
            if (isOn) {
                shiftNotes(1);
            }
            getHost().requestFlush();
            return;
        }
        if (cc == LpProtocol.modifierColumnCC(ROW_CLIPS)) {
            lengthEditHeld = isOn;
            getHost().requestFlush();
            return;
        }
        if (cc == LpProtocol.CC_OCTAVE_UP) {
            copyHeld = isOn;
            getHost().requestFlush();
            return;
        }
        if (cc == LpProtocol.CC_OCTAVE_DOWN) {
            pasteHeld = isOn;
            getHost().requestFlush();
            return;
        }
        if (!isOn) {
            return;
        }
        if (cc == LpProtocol.modifierColumnCC(ROW_MOD_TOP)) {
            setModifierMode(MODE_NOTE_OPS);
        } else if (cc == LpProtocol.modifierColumnCC(ROW_MOD_MID)) {
            setModifierMode(MODE_NOTE_EXPRESSIONS);
        } else if (cc == LpProtocol.modifierColumnCC(ROW_MOD_BOTTOM)) {
            setModifierMode(MODE_RESERVED);
        }
    }

    /**
     * Changes page when a page button is released, not when it's pressed, so the device sees both
     * halves of the press in the same layout. Don't move this back to the press: switching mid-press
     * left the User page dark every other time on real hardware. If no release arrives, switches
     * anyway after a timeout.
     */
    private void onPageButton(final Page page, final boolean isOn) {
        if (!isOn) {
            pendingPage = null;
            enterPage(page);
            return;
        }
        pendingPage = page;
        final int press = ++pagePressCount;
        getHost().scheduleTask(() -> {
            if (pendingPage != null && press == pagePressCount) {
                pendingPage = null;
                enterPage(page);
            }
        }, PAGE_RELEASE_TIMEOUT_MS);
    }

    /** Checks the device really is in Programmer mode while on the User page, and retries if not. */
    private void onSysex(final String data) {
        final String message = data.toLowerCase();
        final int at = LpProtocol.LAYOUT_REPLY_PREFIX.length();
        if (!message.startsWith(LpProtocol.LAYOUT_REPLY_PREFIX) || message.length() < at + 2) {
            return;
        }
        final int layout = Integer.parseInt(message.substring(at, at + 2), 16);
        if (currentPage != Page.USER || layout == LpProtocol.LAYOUT_PROGRAMMER || layoutRetries >= MAX_LAYOUT_RETRIES) {
            return;
        }
        layoutRetries++;
        selectProgrammerLayout();
    }

    /**
     * Switches to a page and puts the device in the matching layout. Runs for every page-button press,
     * even for the page we're already on: outside Programmer mode the firmware changes layout by
     * itself on each press (User goes to its "Custom mode 3"), which needs correcting every time.
     *
     * User runs in Programmer mode because that's the only layout where the page-button LEDs
     * (CC95-98) are ours: Novation's manual reserves them in Session layout, so there the User button
     * can never light. The flip side is that the firmware does nothing on its own in Programmer mode,
     * so leaving it for Drums/Keys means selecting their layouts here.
     */
    private void enterPage(final Page page) {
        layoutRetries = 0;
        final boolean leavingProgrammerMode = currentPage == Page.USER && page != Page.USER;
        currentPage = page;
        setHardwareNotesEnabled(page != Page.USER);
        updateLauncherFeedback();
        tdsSessionLink.setActive(page == Page.SESSION);
        switch (page) {
            case USER -> selectProgrammerLayout();
            case SESSION -> {
                midiOut.sendSysex(LpProtocol.dawMode(true));
                midiOut.sendSysex(LpProtocol.selectLayout(LpProtocol.LAYOUT_SESSION));
            }
            case DRUMS -> {
                if (leavingProgrammerMode) {
                    midiOut.sendSysex(LpProtocol.selectLayout(LpProtocol.LAYOUT_DRUMS));
                }
            }
            case KEYS -> {
                if (leavingProgrammerMode) {
                    midiOut.sendSysex(LpProtocol.selectLayout(LpProtocol.LAYOUT_KEYS));
                }
            }
        }
        repaintAll();
    }

    private void selectProgrammerLayout() {
        midiOut.sendSysex(LpProtocol.selectLayout(LpProtocol.LAYOUT_PROGRAMMER));
        getHost().scheduleTask(() -> {
            if (currentPage == Page.USER) {
                repaintAll();
                midiOut.sendSysex(LpProtocol.queryLayout()); // answered in onSysex
            }
        }, USER_PAGE_REPAINT_DELAY_MS);
    }

    /** Forgets what was last sent, since a layout change makes that cache stale. */
    private void repaintAll() {
        Arrays.fill(lastSentColor, -1);
        getHost().requestFlush();
    }

    /** Lets notes on the MIDI port through to the assigned track (Drums/Keys), or filters them all
     * out (User, where they're the sequencer's own pad presses). -1 = filtered. */
    private void setHardwareNotesEnabled(final boolean enabled) {
        final Object[] table = new Object[128];
        for (int i = 0; i < table.length; i++) {
            table[i] = enabled ? i : -1;
        }
        hardwareNoteInput.setKeyTranslationTable(table);
    }

    /** Shows Bitwig's own framed rectangle around the 8x8 tracks/scenes the Session grid currently
     * covers, only while the Session page is active - the other pages don't use that window. */
    private void updateLauncherFeedback() {
        final boolean show = currentPage == Page.SESSION;
        sessionTrackBank.setShouldShowClipLauncherFeedback(show);
        sessionSceneBank.setIndication(show);
    }

    /**
     * A single press (from no view button held) fixes the view to that button's page, turning
     * off auto-follow if it was on. Holding both down at once - a chord, in either order - turns
     * auto-follow on instead. Releases don't change anything by themselves; only a fresh press
     * does, so letting go of one button after a chord doesn't fall back to "fixed" on the other.
     */
    private void onViewButtonPress(final int button, final boolean isOn) {
        if (!isOn) {
            heldViewButtons.remove(button);
            return;
        }
        heldViewButtons.add(button);
        if (heldViewButtons.size() == 2) {
            viewMode = VIEW_MODE_AUTO;
        } else if (heldViewButtons.size() == 1) {
            viewMode = VIEW_MODE_FIXED;
            if (button == VIEW_BUTTON_PAGE_1) {
                clip.getPlayStop().set(LONG_CLIP_LENGTH_BEATS);
                clip.getLoopLength().set(LONG_CLIP_LENGTH_BEATS);
            }
            setViewOffset(button == VIEW_BUTTON_PAGE_0 ? 0 : STEP_COUNT);
        }
        getHost().requestFlush();
    }

    /**
     * Same press/chord pattern as onViewButtonPress: a single press (from neither held) fixes the
     * piano mode to that button's mode; holding both down at once (a chord, either order) switches
     * to PIANO_MODE_PLAY_ALONG instead.
     */
    private void onPianoModeButtonPress(final int button, final boolean isOn) {
        if (!isOn) {
            heldPianoModeButtons.remove(button);
            return;
        }
        heldPianoModeButtons.add(button);
        if (heldPianoModeButtons.size() == 2) {
            setPianoMode(PIANO_MODE_PLAY_ALONG);
        } else if (heldPianoModeButtons.size() == 1) {
            setPianoMode(button == PIANO_MODE_BUTTON_FIRST ? PIANO_MODE_HOLD : PIANO_MODE_LIVE_STEP);
        }
    }

    private void setPianoMode(final int mode) {
        if (mode == pianoMode) {
            return;
        }
        if (pianoMode == PIANO_MODE_PLAY_ALONG) {
            // Stop anything left sounding from play-along mode before leaving it, so a key that's
            // still physically held when the mode changes doesn't turn into a stuck note.
            for (final int y : heldPianoKeys) {
                previewNoteInput.sendRawMidiEvent(0x80, y, 0);
            }
        }
        pianoMode = mode;
        getHost().requestFlush();
    }

    private void setModifierMode(final int mode) {
        modifierMode = mode;
        heldTimbreCols.clear();
        heldPressureCols.clear();
        heldVelocityCols.clear();
        getHost().requestFlush();
    }

    private void shiftOctave(final int delta) {
        octaveOffset = Math.max(MIN_OCTAVE_OFFSET, Math.min(MAX_OCTAVE_OFFSET, octaveOffset + delta));
        getHost().requestFlush();
    }

    /** While CC91 (Up) is held, a press copies that slot's clip (remembered in copiedClipSourceCol)
     * instead of selecting/launching it; a press on a still-empty slot is ignored, since there's
     * nothing to copy. Returns true if the press was consumed as a copy, so onClipPad can skip its
     * normal behaviour entirely for it. */
    private boolean onClipPadCopy(final int col, final boolean isOn) {
        if (!copyHeld) {
            return false;
        }
        if (isOn && slotBank.getItemAt(col).hasContent().get()) {
            copiedClipSourceCol = col;
            getHost().requestFlush();
        }
        return true;
    }

    /** While CC92 (Down) is held, a press pastes whatever's in copiedClipSourceCol into that slot
     * (via replaceInsertionPoint().copySlotsOrScenes, which overwrites the slot's existing content
     * if any) instead of selecting/launching it. Does nothing if nothing's been copied yet. Returns
     * true if the press was consumed as a paste, so onClipPad can skip its normal behaviour. */
    private boolean onClipPadPaste(final int col, final boolean isOn) {
        if (!pasteHeld) {
            return false;
        }
        if (isOn && copiedClipSourceCol >= 0) {
            final ClipLauncherSlot source = slotBank.getItemAt(copiedClipSourceCol);
            final ClipLauncherSlot target = slotBank.getItemAt(col);
            target.replaceInsertionPoint().copySlotsOrScenes(source);
        }
        return true;
    }

    private void onClipPad(final int col, final boolean isOn) {
        if (onClipPadCopy(col, isOn) || onClipPadPaste(col, isOn)) {
            return;
        }
        if (isOn) {
            if (heldClipPads.isEmpty() && displayStep < 0) {
                bulkRecurrenceMask = 0xFF;
                bulkRecurrenceEnabled = false;
            }
            heldClipPads.add(col);
            final ClipLauncherSlot slot = slotBank.getItemAt(col);
            if (slot.hasContent().get()) {
                slot.select();
                slot.launch();
            } else {
                final int newClipLength = viewOffset == STEP_COUNT ? LONG_CLIP_LENGTH_BEATS : NEW_CLIP_LENGTH_BEATS;
                slot.createEmptyClip(newClipLength);
                slot.select();
                getHost().scheduleTask(() -> {
                    clip.setStepSize(STEP_SIZE_BEATS);
                    shiftClip.setStepSize(STEP_SIZE_BEATS);
                }, 50);
            }
            // Keep the view on whatever page the view buttons picked, once the retarget has settled -
            // only falling back to page 1 if the (re)loaded clip has no second page at all. Pressing a
            // clip pad (including just holding it for whole-clip editing) must not move the page by
            // itself, or whole-clip edits would land on a page the user didn't pick. Delayed the same way
            // setStepSize above is, since reading clip state immediately after select()/createEmptyClip()
            // can still reflect the previous clip. Always refreshes the step/key mirror too, even if
            // the target page happens to match the page already shown - setViewOffset only does that
            // as a side effect of an actual page change, but this is a different clip's data now
            // regardless, so the mirror needs rebuilding either way.
            getHost().scheduleTask(() -> {
                final int newOffset = clipLengthBeats > NEW_CLIP_LENGTH_BEATS ? viewOffset : 0;
                if (newOffset == viewOffset) {
                    refreshVisibleSteps();
                    getHost().requestFlush();
                } else {
                    setViewOffset(newOffset);
                }
            }, 50);
        } else {
            heldClipPads.remove(col);
        }
        getHost().requestFlush();
    }

    /** Session page: launches a clip slot on press. Deliberately doesn't replicate onClipPad's
     * empty-slot createEmptyClip behaviour - that exists there because the row-7 launcher doubles
     * as "pick which clip the sequencer edits"; this grid is a pure launcher. */
    private void onSessionPad(final int row, final int col, final boolean isOn) {
        if (!isOn) {
            return;
        }
        final int trackIndex = col;
        final int sceneIndex = 7 - row; // row 7 (top) = scene 0
        if (!sessionTracks[trackIndex].exists().get()) {
            return;
        }
        sessionSlots[trackIndex][sceneIndex].launch();
    }

    private void onStepPad(final int x, final boolean isOn) {
        if (lengthEditHeld) {
            if (isOn) {
                setClipLengthToStep(x);
            }
            return;
        }
        if (isOn) {
            heldSteps.add(x);
            displayStep = x;
            editedWhileHeld.remove(x);
            stepPressedAt.put(x, System.currentTimeMillis());
            if (pianoMode == PIANO_MODE_HOLD && !heldPianoKeys.isEmpty()) {
                for (final int y : heldPianoKeys) {
                    clip.toggleStep(NOTE_CHANNEL, x, y, INSERT_VELOCITY);
                }
                editedWhileHeld.add(x);
            }
        } else {
            heldSteps.remove(x);
            final Long pressedAt = stepPressedAt.remove(x);
            final boolean wasEdited = editedWhileHeld.remove(x);
            final boolean wasTap = pressedAt != null
                && System.currentTimeMillis() - pressedAt < TAP_THRESHOLD_MS;
            if (wasTap && !wasEdited) {
                if (!noteOnKeysPerStep[x].isEmpty()) {
                    // A note actually starts here: a tap clears it.
                    clip.clearStepsAtX(NOTE_CHANNEL, x);
                } else if (occupiedKeysPerStep[x].isEmpty()) {
                    // Genuinely empty: a tap adds one.
                    clip.toggleStep(NOTE_CHANNEL, x, lastPitch, INSERT_VELOCITY);
                }
                // Otherwise this step only has a longer note sustaining through it from an earlier
                // step - leave it alone. A note can only be toggled off from its actual start step.
            }
            if (displayStep == x) {
                displayStep = heldSteps.isEmpty() ? -1 : heldSteps.iterator().next();
            }
        }
        getHost().requestFlush();
    }

    /** Sets the clip's length (both play-stop and loop length) so it ends right after the given
     * step. Can be called repeatedly while CC89 is held to try different lengths. */
    /**
     * Moves notes one step left (direction -1) or right (+1), wrapping around: a note pushed off
     * one end of the region comes back in at the other. The region is the range between the
     * lowest and highest held step pads (inclusive) when two or more are held, otherwise the whole
     * clip (capped at MAX_CLIP_STEPS). Only notes that start inside the region move; sustain
     * passing through it from an earlier note doesn't count. Uses moveStep, so each note keeps all
     * its own properties (velocity, chance, timbre, etc.).
     *
     * moveStep onto a cell that already holds a note isn't something we want to rely on, so moves
     * are ordered per pitch such that every target is already empty (or just vacated) when its
     * note arrives - see the loop below. The one case with no such order is a pitch whose every
     * cell in the region is full; its positions wouldn't change anyway, so it's left alone.
     */
    private void shiftNotes(final int direction) {
        final int start;
        final int end;
        if (heldSteps.size() >= 2) {
            start = Collections.min(heldSteps) + viewOffset;
            end = Collections.max(heldSteps) + viewOffset;
            // The held steps were clearly used for this, not tapped - don't toggle them on release.
            editedWhileHeld.addAll(heldSteps);
        } else {
            start = 0;
            end = Math.min(MAX_CLIP_STEPS, (int) Math.round(clipLengthBeats / STEP_SIZE_BEATS)) - 1;
        }
        final int width = end - start + 1;
        if (width < 2) {
            return;
        }
        for (int y = 0; y < GRID_HEIGHT; y++) {
            final Set<Integer> pending = new HashSet<>(); // note starts at this pitch not yet moved
            for (int x = start; x <= end; x++) {
                if (shiftClip.getStep(NOTE_CHANNEL, x, y).state() == NoteStep.State.NoteOn) {
                    pending.add(x);
                }
            }
            if (pending.isEmpty() || pending.size() == width) {
                continue;
            }
            final Set<Integer> occupied = new HashSet<>(pending);
            while (!pending.isEmpty()) {
                Integer movable = null;
                for (final int x : pending) {
                    if (!occupied.contains(wrapStep(x + direction, start, width))) {
                        movable = x;
                        break;
                    }
                }
                // Can't be null: pending isn't the full region, so some note has an empty target.
                final int x = movable;
                final int target = wrapStep(x + direction, start, width);
                shiftClip.moveStep(NOTE_CHANNEL, x, y, target - x, 0);
                pending.remove(x);
                occupied.remove(x);
                occupied.add(target);
            }
        }
        getHost().requestFlush();
    }

    private static int wrapStep(final int x, final int start, final int width) {
        return start + Math.floorMod(x - start, width);
    }

    private void setClipLengthToStep(final int localX) {
        final double newLength = (localX + viewOffset + 1) * STEP_SIZE_BEATS;
        clip.getPlayStop().set(newLength);
        clip.getLoopLength().set(newLength);
    }

    private void onRecurrencePad(final int col) {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        final int newMask;
        final boolean enable;
        if (displayStep >= 0) {
            final NoteStep reference = displayedModifierNote();
            final int currentMask = reference.isRecurrenceEnabled() ? reference.recurrenceMask() : 0xFF;
            newMask = currentMask ^ (1 << col);
            enable = newMask != 0xFF;
        } else {
            bulkRecurrenceMask ^= (1 << col);
            newMask = bulkRecurrenceMask;
            enable = newMask != 0xFF;
            bulkRecurrenceEnabled = enable;
        }
        for (final NoteStep note : targets) {
            note.setRecurrence(RECURRENCE_LENGTH, newMask);
            note.setIsRecurrenceEnabled(enable);
        }
        markEdited();
        getHost().requestFlush();
    }

    private void onChancePad(final int col) {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        final double newChance = (col + 1) / (double) MODIFIER_LEVELS;
        final boolean enable = newChance < 1.0;
        for (final NoteStep note : targets) {
            note.setChance(newChance);
            note.setIsChanceEnabled(enable);
        }
        markEdited();
        getHost().requestFlush();
    }

    private void onLengthPad(final int col) {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        final double newLength = (col + 1) * STEP_SIZE_BEATS;
        for (final NoteStep note : targets) {
            note.setDuration(newLength);
        }
        markEdited();
        getHost().requestFlush();
    }

    private void onTimbrePad(final int col, final boolean isOn) {
        // Only applies on press, not release: releasing one button of a chord would otherwise
        // recompute against whatever's still held (a single column), overwriting the chord's
        // midpoint with that column's own value instead of leaving the chorded value in place.
        if (isOn) {
            heldTimbreCols.add(col);
            applyTimbreFromHeldCols();
        } else {
            heldTimbreCols.remove(col);
        }
    }

    /**
     * Applies a timbre value once the held columns in row 2 form a valid gesture: any single
     * held column (its own value, per {@link #timbreSingleValue}), or two adjacent held columns
     * (the midpoint of their two values - e.g. columns 3 and 4 together set 0). Any other
     * combination is ignored, so a user building up to a chord doesn't apply a stray value along
     * the way.
     */
    private void applyTimbreFromHeldCols() {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        final Double uiValue = resolveTimbreValue();
        if (uiValue == null) {
            return;
        }
        final double newTimbre = uiValue / 100.0;
        for (final NoteStep note : targets) {
            note.setTimbre(newTimbre);
        }
        markEdited();
        getHost().requestFlush();
    }

    /** Null if the currently-held columns in row 2 don't form a valid timbre gesture. */
    private Double resolveTimbreValue() {
        if (heldTimbreCols.size() == 1) {
            return timbreSingleValue(heldTimbreCols.iterator().next());
        }
        if (heldTimbreCols.size() == 2) {
            final int[] cols = heldTimbreCols.stream().mapToInt(Integer::intValue).sorted().toArray();
            if (cols[1] - cols[0] == 1) {
                return (timbreSingleValue(cols[0]) + timbreSingleValue(cols[1])) / 2.0;
            }
        }
        return null;
    }

    /**
     * Shared by pressure and velocity: a single held column sets its own 1-8 bar value (12.5%,
     * 25%, ... 100%), and two adjacent held columns set the midpoint of theirs - e.g. columns 3
     * and 4 (50% and 62.5%) together set 56.25%. Same chord pattern as timbre, just against the
     * plain unipolar bar scale instead of timbre's bipolar one. Null if the held columns don't
     * form a valid single-press or adjacent-chord gesture.
     */
    private Double resolveBarValue(final Set<Integer> heldCols) {
        if (heldCols.size() == 1) {
            return barSingleValue(heldCols.iterator().next());
        }
        if (heldCols.size() == 2) {
            final int[] cols = heldCols.stream().mapToInt(Integer::intValue).sorted().toArray();
            if (cols[1] - cols[0] == 1) {
                return (barSingleValue(cols[0]) + barSingleValue(cols[1])) / 2.0;
            }
        }
        return null;
    }

    private static double barSingleValue(final int col) {
        return (col + 1) / (double) MODIFIER_LEVELS;
    }

    private void onPressurePad(final int col, final boolean isOn) {
        // Only applies on press - see the comment in onTimbrePad for why.
        if (isOn) {
            heldPressureCols.add(col);
            applyPressureFromHeldCols();
        } else {
            heldPressureCols.remove(col);
        }
    }

    private void applyPressureFromHeldCols() {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        // The first-column zero-toggle (see nextPressureForFirstColumn) only applies to a solo
        // press of that column - as part of a chord it should behave like any other column, using
        // its normal 12.5% value for the midpoint calculation.
        //
        // Deliberately an if/else, not a ternary: nextPressureForFirstColumn() returns a primitive
        // double and resolveBarValue() returns a nullable Double, and a ternary mixing those two
        // types forces the whole expression to unbox the Double side unconditionally (Java's
        // binary numeric promotion), throwing NPE the moment resolveBarValue legitimately returns
        // null instead of ever reaching the null check below.
        final Double newPressure;
        if (heldPressureCols.equals(Set.of(0))) {
            newPressure = nextPressureForFirstColumn();
        } else {
            newPressure = resolveBarValue(heldPressureCols);
        }
        if (newPressure == null) {
            return;
        }
        for (final NoteStep note : targets) {
            note.setPressure(newPressure);
        }
        markEdited();
        getHost().requestFlush();
    }

    /**
     * The first pressure column normally sets 12.5%, the bottom of the plain 1-8 bar scale - but
     * that scale can never reach true 0%. If the currently-shown pressure is already a low nonzero
     * value (over 0% and under 13%), pressing it again clears it to 0% instead, so there's a way to
     * reach zero at all.
     */
    private double nextPressureForFirstColumn() {
        final Double current = displayedPressure();
        final double currentUi = current == null ? 0.0 : current * 100.0;
        return currentUi > 0 && currentUi < 13 ? 0.0 : 1.0 / MODIFIER_LEVELS;
    }

    private void onVelocityPad(final int col, final boolean isOn) {
        // Only applies on press - see the comment in onTimbrePad for why.
        if (isOn) {
            heldVelocityCols.add(col);
            applyVelocityFromHeldCols();
        } else {
            heldVelocityCols.remove(col);
        }
    }

    private void applyVelocityFromHeldCols() {
        final List<NoteStep> targets = editTargetNotes();
        if (targets.isEmpty()) {
            return;
        }
        final Double newVelocity = resolveBarValue(heldVelocityCols);
        if (newVelocity == null) {
            return;
        }
        for (final NoteStep note : targets) {
            note.setVelocity(newVelocity);
        }
        markEdited();
        getHost().requestFlush();
    }

    private void onPianoPad(final int offset, final boolean isOn) {
        final int y = pitchForOffset(offset);
        // heldPianoKeys tracks physical press state for LED feedback in every mode, regardless of
        // what that press actually does functionally below.
        if (isOn) {
            heldPianoKeys.add(y);
            lastPitch = y;
        } else if (!heldPianoKeys.remove(y)) {
            return; // release of a pad pressed while it was a modifier pad - see onSharedRowPad
        }

        if (pianoMode == PIANO_MODE_HOLD) {
            if (isOn) {
                for (final int x : heldSteps) {
                    clip.toggleStep(NOTE_CHANNEL, x, y, INSERT_VELOCITY);
                    editedWhileHeld.add(x);
                }
            }
        } else if (pianoMode == PIANO_MODE_LIVE_STEP) {
            if (isOn) {
                recordNoteAtPlayhead(y);
            }
            previewNoteInput.sendRawMidiEvent(isOn ? 0x90 : 0x80, y, isOn ? INSERT_VELOCITY : 0);
        } else { // PIANO_MODE_PLAY_ALONG
            previewNoteInput.sendRawMidiEvent(isOn ? 0x90 : 0x80, y, isOn ? INSERT_VELOCITY : 0);
        }

        getHost().requestFlush();
    }

    /**
     * Toggles a note at the pitch y on whatever step the playhead is currently on. If the playhead
     * isn't in the currently-shown page, jumps the view to the page it's actually in first, so the
     * newly (or no longer) placed note is visible where it landed rather than silently written
     * off-screen. Does nothing if the clip isn't playing - there's no "current step" to place at.
     */
    private void recordNoteAtPlayhead(final int y) {
        if (playingStep < 0) {
            return;
        }
        if (playingStep < viewOffset || playingStep >= viewOffset + STEP_COUNT) {
            setViewOffset(playingStep >= STEP_COUNT ? STEP_COUNT : 0);
        }
        clip.toggleStep(NOTE_CHANNEL, playingStep - viewOffset, y, INSERT_VELOCITY);
    }
}
