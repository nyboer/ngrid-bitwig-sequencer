# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A Bitwig Studio controller extension (Java, built against `com.bitwig:extension-api`) that turns a
Novation Launchpad Mini [MK3] into a hardware step sequencer for editing note-grid clips directly -
add/remove/edit notes on the device without touching the mouse. It is a from-scratch extension, not
a fork of Bitwig's own bundled Launchpad scripts.

## Build

```
mvn package
```

Produces `target/LaunchpadStepSequencer.bwextension` (a renamed jar; see the
`copy-rename-maven-plugin` step in `pom.xml`). Requires JDK 21+. `com.bitwig:extension-api:25` is
resolved from `https://maven.bitwig.com` (or the local `~/.m2` cache if already present). There is
no test suite, linter, or CI in this repo - build success plus manual verification in Bitwig is the
whole feedback loop.

## Install / manual test loop

```
cp target/LaunchpadStepSequencer.bwextension "$HOME/Documents/Bitwig Studio/Extensions/"
```

Then in Bitwig: Settings > Controllers > remove and re-add "Launchpad Mini MK3" (or restart Bitwig)
to pick up a new build. There's no way to test this outside Bitwig with real hardware attached - the
build-install-reload-poke-the-hardware loop is the actual development cycle.

If it fails to load or misbehaves, check `~/Library/Logs/Bitwig/BitwigStudio.log` - Bitwig logs
extension stack traces there (search for the extension's class package,
`com.buchla.launchpadseq`). This is the fastest way to see what actually broke; don't guess from the
Bitwig UI alone.

## Architecture

Four files under `src/main/java/com/buchla/launchpadseq/`:

- **`LaunchpadSeqExtensionDefinition`** - `ControllerExtensionDefinition` boilerplate: extension
  metadata, MIDI port auto-detection names, and instantiates `LaunchpadSeqExtension`. Registered via
  `src/main/resources/META-INF/services/com.bitwig.extension.ExtensionDefinition` (a one-line
  ServiceLoader file naming the definition class - Bitwig discovers extensions this way, not via any
  manifest).
- **`LpProtocol`** - pure hardware/protocol constants and SysEx byte-builders for the Launchpad Mini
  MK3 (grid note numbering, Modifier Column CC numbering, DAW-mode/layout SysEx). No Bitwig API
  usage, no state.
- **`ColorLookup`** - named palette-index constants and an RGB-to-nearest-palette-index matcher
  (ported from Bitwig's own bundled Launchpad script's colour-matching algorithm, since Bitwig
  doesn't expose it as a library call).
- **`TdsSessionLink`** - tells the TDS-8 Remotes script/extension (`../tds8-bitwig-clips`) when the
  Session page is active and which scene is at the top of its grid, over OSC
  (`/launchpad/session <active> <first scene>`, UDP 8004), so the TDS-8 displays can show the
  selected track's clip names for the same 8 scenes. The receiver is in that repo; keep both in step.
- **`LaunchpadSeqExtension`** - everything else: the `ControllerExtension` lifecycle (`init`/
  `flush`/`exit`), the grid-to-clip mapping, all input handling, and all LED rendering. This is a
  single class by design (state is small enough that splitting it up would mostly add indirection);
  it's organized top-to-bottom as constants, fields, lifecycle methods, `flush()` and colour
  helpers, then input handlers, roughly grid-row by grid-row. Read the class doc comment at the top
  first - it's the source of truth for current grid layout and interaction rules, kept in sync with
  the code as features are added.

## Non-obvious things worth knowing before changing anything

- **The device layout depends on the page** (`enterPage`). Session page: DAW mode + Session layout
  (0), LEDs and presses on the DAW port (port 0). User page: Programmer mode (layout 0x7F), LEDs and
  presses on the MIDI port (port 1). Both use the same grid note/CC numbering and the same palette
  LED messages (note/CC on channel 1 = static, 2 = flashing, 3 = pulsing; velocity = palette index -
  see `ColorLookup`). All SysEx goes to the DAW port. RGB LED SysEx works only in Programmer mode or a
  Lighting Custom Mode.
- **Grid pad note numbers**: `11 + col + 10*row`, row 0 = bottom, col 0 = left (`LpProtocol.gridNote`).
  Top control row (Up/Down/Left/Right/Session/Drums/Keys/User) is CC 91-98. Session/Drums/Keys/User
  (95-98) switch the extension's own software `Page` (see below) and reliably deliver CC presses in
  DAW mode - confirmed by reading Bitwig's own bundled Launchpad Mini MK3 extension, which binds real
  functionality to all of them, not just Up/Down. Left/Right (93/94) are wired up for Session-page
  track scrolling; whether they *light* reliably via `sendControlColor` (like Up/Down already do) is
  unconfirmed on real hardware - CC99 (Modifier Column corner button) remains unused. The "Modifier
  Column" - a 9th column past the 8x8 grid - is CC `19 + 10*row`, one button per row, User-page-only.
  `LpProtocol.modifierColumnCC` is the formula; don't hardcode these numbers elsewhere.
- **Four-page model**: the device's Session/Drums/Keys/User buttons (CC95-98) select one of four
  independent pages (`LaunchpadSeqExtension.Page`, `enterPage`) - User (the sequencer described
  elsewhere in this doc) is the only page the rest of this doc's grid-layout description applies to.
  Session is a full 8x8 clip/scene launcher (`onSessionPad`, `renderSessionGrid`, backed by a
  separate `sessionTrackBank`/`sessionSceneBank` - unrelated to the sequencer's own single-row row-7
  launcher, which is still User-page-only). Session and User (including its Programmer
  mode and green page button) are both confirmed working on real hardware.
  - **Layout SysEx is re-sent on *every* Session/User press, not just page changes.** Outside
    Programmer mode the firmware switches layout by itself on each physical press (User enters its
    own "Custom mode 3"). Confirmed on hardware: gating the SysEx behind an actual page change left a
    second consecutive User press dark, with notes leaking to `hardwareNoteInput`'s track.
  - **User runs in Programmer mode so that its page button can light.** Novation's manual says the
    Session/Drums/Keys/User LEDs (CC95-98) are "not available for control by the DAW" in Session
    layout, which matches hardware testing (zero response; timing tricks and heartbeats don't help).
    Programmer mode gives them to the host, so `flushUserPage` lights all four. Consequences: the
    firmware no longer changes layout by itself when leaving User, so `enterPage` selects the
    Drums/Keys layouts (4/5); User-page pads arrive on port 1 as notes, so
    `onPageButton` switches on button *release* so the device never changes layout mid-press
    (switching on press left User dark every other time on real hardware); `onSysex` reads the
    layout back and retries; `setHardwareNotesEnabled(false)` filters them out of the track; and `exit()` must leave
    Programmer mode explicitly.
  - **Drums/Keys note traffic arrives on a second, separate MIDI port**, not the "DAW" port
    (`getMidiInPort(0)`) everything else in this class talks to. Confirmed both by hardware testing
    (no console output at all from a temporary trace on port 0 while pressing Drums/Keys pads, ruling
    out a channel-filtering problem on that port) and by Bitwig's own bundled
    `LaunchPadMiniMk3ExtensionDefinition`, which declares a second input port name,
    `"Launchpad Mini MK3 LPMiniMK3 MIDI Out"` (Mac/Linux) / `"MIDIIN2 (LPMiniMK3 MIDI)"` (Windows) -
    this project's `LaunchpadSeqExtensionDefinition` now declares the same second port
    (`getNumMidiInPorts() == 2`), and `hardwareNoteInput` (a real, non-injection-only `NoteInput`) is
    registered on `getMidiInPort(1)` with Bitwig's own plain wildcard masks
    (`"8?????","9?????","A?????","D?????"`) - safe to use unmodified since this port is structurally
    separate from the grid/session port, unlike an earlier (reverted) attempt at channel-0 exclusion
    on port 0, which was solving a problem that didn't exist there. No code-side note
    handling is needed for Drums/Keys: `onMidiPortMidi` ignores port 1 except on the User page, and
    Bitwig's host-level routing delivers the notes to whatever track uses that NoteInput.
  - **Correction to earlier work**: an early version of this fix assumed Drums arrives on MIDI
    channel 8, based on reading `launchpadmini3/layers/DrumLayer.java` in
    `/Users/peternyboer/Documents/GitHub/bitwig-extensions` - that file turned out to belong to
    `LaunchpadXControllerExtension` (the Launchpad **X**, a different model), not
    `LaunchpadMiniMk3ControllerExtension` (the actual Mini MK3 this project targets, which has no
    Drums/Keys note-routing logic at all in its own script - just cosmetic mode-tracking). Don't
    trust `layers/DrumLayer.java` or `LaunchpadXControllerExtension`/`LaunchPadXExtensionDefinition`
    for Mini MK3 behavior again - use the `LaunchPadMiniMk3ExtensionDefinition`/
    `LaunchpadMiniMk3ControllerExtension` pair specifically.
- **`ControllerHost.println`/`errorln` write to Bitwig's Control Surface Console (View menu), not
  `BitwigStudio.log`** - only uncaught exceptions land in the log file. Don't assume a temporary
  `println` trace will show up there; check the console window in Bitwig itself, or have the user do
  so and report back.
- **`ControllerHost.createCursorTrack`**: the extension calls the 5-arg overload
  (`id, name, numSends, numScenes, shouldFollowSelection`), not the deprecated 3-arg one - Bitwig
  throws on any deprecated API call by default, which kills `init()`. `numScenes` also isn't
  optional in practice: passing 0 makes `clipLauncherSlotBank()` return null (already hit this once).
- **Grid layout is currently** (User page only - see "Four-page model" above): row 7 (top) = clip
  launcher slots; rows 6/5/4/3 = the 32 step toggles (8 per row); rows 2/1/0 are shared
  (`modifierRowsActive`): normally row 2/1 = a one-octave piano (black/white keys, columns 0 and 7
  of row 2 repurposed as octave shift) with row 0 dark, and CC39/29 = piano-mode buttons; while a
  step or clip pad is held (and no piano key is), rows 2/1/0 become modifier rows whose function
  depends on the Modifier Column mode (Note Ops: recurrence/chance/length; Note Expressions:
  timbre/pressure/velocity; a third mode is reserved and currently does nothing), and CC39/29/19
  become those mode buttons. CC59/49 (next to rows 4/3) shift notes left/right with wraparound
  (`shiftNotes`, via a second 64-step-wide cursor clip, `shiftClip`, so whole-clip shifts reach
  both pages). Check the class doc comment for anything more specific than this -
  row/mode assignments are exactly the kind of thing that drifts from a summary like this one.
- **Step "hold" is a tap/hold state machine, not a plain toggle-on-press.** A step pad's on/off
  toggle fires on *release*, and only if the release was quick (under `TAP_THRESHOLD_MS`) *and*
  nothing else happened during the hold (no chord placed via a piano key, no modifier-row edit) -
  see `editedWhileHeld` and `stepPressedAt` in `onStepPad`. This exists specifically so you can hold
  an already-on step to inspect/edit its modifiers without also toggling it off; it went through a
  couple of iterations to get right, so don't simplify it back to "toggle on press" without
  re-reading why.
- **Multi-note steps**: rows 2/1/0 always show/edit the *lowest-pitched note that actually starts on
  the held step* - never a step that only has a longer note sustaining through it (`noteOnKeysPerStep`,
  not `occupiedKeysPerStep`; see `displayedModifierNote`/`editTargetCells`) - and edits apply to every
  such note on that step.
- **`occupiedKeysPerStep`/`noteOnKeysPerStep`** (which (step, pitch) cells currently hold a note, and
  which of those are the note's actual start vs. just sustain, respectively) are kept in sync two ways:
  incrementally via Bitwig's `addNoteStepObserver` callback for live edits (including ones made with
  the mouse in Bitwig's own clip editor), and rebuilt from scratch via `refreshVisibleSteps()` (a
  direct `clip.getStep()` pull) any time the view's identity changes - `scrollToStep()` in
  `setViewOffset`, or loading a different clip in `onClipPad`. The pull exists because
  `addNoteStepObserver` only fires when a given (channel, x, y) address's *reported value* changes -
  after scrolling moves a different absolute step into relative position x, if that step's
  occupied/empty state happens to coincidentally match what was last reported at that same x on the
  previous page, no callback ever arrives, silently leaving a cleared entry wrong until something else
  happens to touch that exact cell. Found via a real bug report: a step's LED could stay dark forever
  after paging away and back, despite the note genuinely being there.

## Reference material used while building this

- `/Users/peternyboer/Documents/GitHub/bitwig-api-flat/BitwigAPI25.txt` - the full Bitwig Extension
  API (all interfaces/javadoc) flattened into one text file for fast lookup. Check the version
  matches the `extension-api` dependency version in `pom.xml` before trusting a signature from it.
- `/Users/peternyboer/Documents/GitHub/bitwig-extensions` - Bitwig's own bundled-extensions
  monorepo, including their official Launchpad Mini MK3/X/Pro implementations under
  `src/main/java/com/bitwig/extensions/controllers/novation/`. Useful as a working reference for
  protocol details and confirmed-correct palette colours (`commonsmk3/ColorLookup.java`,
  `RgbState.java`), but it's built on Bitwig's own internal `com.bitwig.extensions.framework`
  (dependency injection, `HardwareSurface`, layers) which this project deliberately does not depend
  on - this project talks to MIDI directly instead, which is simpler for a single bespoke
  controller. Don't import from that framework.
- Novation's "Launchpad Mini [MK3] Programmer's reference manual" (official PDF) is the primary
  source for the SysEx/MIDI protocol details baked into `LpProtocol` and `ColorLookup`.
