# ngrid Manual

For Bitwig Studio and Novation Launchpad Mini MK3.

The ngrid sequencer acts on a track of MIDI clips to sequence and modify notes. 
Select a clip, add notes with the piano keyboard and step sequencer, and edit notes with operators and expressions.  

Rows are numbered the way Novation numbers them: **row 7 at the top**, **row 0 at the
bottom**. The grid is 8x8; the 9th column just to the right of the grid is the
**Modifier Column** - eight extra buttons, one per row, that don't light up as part of
the grid itself but act as mode switches and hold-buttons for the features below.

## Install
Put the LaunchpadStepSequencer.bwextension file in your Bitwig Extensions folder (Documents/Bitwig/Extensions).
In Bitwig’s settings/controllers, add a Novation Launchpad Mini MK3 controller and select "Launchpad Step Sequencer by Peter Nyboer vx.x.x"
![bitwig settings screenshot](bitwig_controllers_screen.png)

## Callouts
![callouts for ngrid sequencer](callouts.jpg)


## The rows

| Row | Function |
|---|---|
| 7 (top) | **Clip launcher** - 8 clip slots for the currently selected track |
| 6 | **Step toggle**, steps 1-8 |
| 5 | **Step toggle**, steps 9-16 |
| 4 | **Step toggle**, steps 17-24 |
| 3 | **Step toggle**, steps 25-32 |
| 2 | **Piano, black keys** (one octave); columns 1 and 8 are octave shift, not notes - *or* **Modifier row** - top |
| 1 | **Piano, white keys** (one octave) - *or* **Modifier row** - middle |
| 0 (bottom) | *Dark* - *or* **Modifier row** - bottom |

The bottom three rows are shared between the piano and the modifier rows. Normally they show
the piano. While you **hold a step** (or a clip pad), the piano disappears and all three rows
become modifier rows for the held step; let go and the piano comes back. What the modifier
rows control depends on the current **Modifier Column mode** (see below) - Note Ops or Note
Expressions editing.

## Clip launcher (row 7)

Press an empty pad to create and select a new one-bar clip. Press a pad that already
has a clip to select and launch it.

**Hold** a clip pad to apply Note Operator and Expression values to many notes at once. Which
notes depends on the view buttons (see "View buttons" below): with **page 1** or **page 2**
selected, every note on that page; with **auto-follow** on, every note in the whole clip.
Pressing or holding a clip pad never changes which page you're viewing.

**Copy and paste clips** with the Up/Down buttons (top row, left of Session): hold **Up** and tap
a clip pad to copy that clip (nothing happens if the pad is empty); hold **Down** and tap a clip
pad to paste the last-copied clip into it, replacing whatever's already there. Up and Down don't
need to be held at the same time - copy, let go, then hold Down whenever you're ready to paste
(and paste into more than one pad if you like). While either is held, tapping a clip pad only
copies or pastes - it doesn't also select or launch the clip.

Pads are colored the same way as the Session page's clip grid: the currently playing
clip pulses in its own color, clips with content that aren't playing show a steady, dimmer
version of that color, an about-to-launch (queued) clip flashes white, and an empty
slot is unlit. The sequencer always edits whichever clip is actually playing on the
track, no matter how it was launched - clicking play with the mouse, launching it from
the Launchpad's Session page, or triggering it over MIDI all pull the step view to that
clip automatically.

## Session page

Press **Session** for an 8x8 clip launcher: columns are tracks, rows are scenes. Tap a pad to
launch its clip; the arrow buttons scroll by one track or scene. While this page is active,
Bitwig's clip launcher draws a box around the tracks and scenes the grid currently covers.
Playing clips pulse in their own color and queued clips flash white. Press **User** (lit green while the
sequencer is active) to return to the sequencer.

If you use a TDS-8 display strip with **TDS-8 Remotes** (tds8-bitwig-clips), it shows the selected
track's clip names while the Session page is active: display 1 is the grid's top row, display 8 the
bottom row, and the names follow as you scroll. Settings: **TDS-8 Remotes -> Send Session view to
TDS-8** and **OSC port** (8004, the same as the TDS-8 controller's listen port).

## Step toggles (rows 6 to 3)

Rows 6 to 3 show step toggles for the current page, 8 steps per row: steps 1-32 or 33-64.
By default a new clip is 32 steps (2 bars); press the *page 2* button to extend a clip to 64 steps (4 bars) and view the second page.

- **Tap** a step to toggle it. The step is
  cleared it if it has a note, or one is added at the last pitch you used.
- **Hold** a piano key and press a step: adds/removes a note with that
  pitch on that step. The piano key has to go down first - holding a step first swaps the
  piano out for the modifier rows. Let go of the piano key while still holding the step and
  the modifier rows appear for that step.
- **Hold** a step pad by itself: the piano is replaced by the modifier rows, showing
  that step's current modifiers: recurrence/chance/length or timbre/pressure/velocity,
  depending on mode. With the pad held, you can edit the note modifiers with the bottom
  three rows, and switch between Note Ops and Note Expressions with the Modifier Column
  buttons next to them.

If a step holds a note longer than one step, the pads it sustains through light in a
dimmer version of the clip's color. Tapping a dimmer "sustain" pad does nothing, and
holding one shows no modifiers to edit either - only the pad the note actually starts
on can be tapped or held to work with it.

While a clip is playing, the step currently under the playhead lights white.

## Piano (rows 2 and 1)

At the bottom of the grid is a one octave piano keyboard. Row 2 is the black keys, row 1 is the
white keys. It's hidden while a step or clip pad is held (the modifier rows take its place). 
The behavior depends on the **piano mode** (see Piano Modes below). By default,
holding a key and pressing a step places a note as described above.

The two end pads of the black-key row (columns 1 and 8) aren't notes - they shift the
octave down/up. They light yellow/orange/red for one/two/three octaves of shift in
that direction, and go dark at no shift. Octave shift always works the same way
regardless of which piano mode is active.

### Piano modes

These pick what pressing a piano key actually does. Same press/chord pattern as the
view buttons above:

- **Mode 1 (default): Hold mode** - hold a piano key and press a step to place
  a note there, as described under Step toggles.
- **Mode 2: Live-step mode** - pressing a piano key immediately toggles that
  pitch on whatever step the playhead is currently on (jumping the view to that page
  first if needed). No step pad needed - useful for recording live while the clip
  plays. Also sounds the note as you press it (same as Play-along mode below, and
  with the same "Launchpad Seq Play Along" input requirement) so you can hear what
  you're entering.
- **Hold both together: Play-along mode** - pressing a piano key just plays the
  note (you'll need to select "Launchpad Seq Play Along” or “All Ins" as a track's input in Bitwig
  to actually hear anything) and writes nothing to the clip.

## Modifier Column

The 8 buttons down the right edge, one per row. From top to bottom:

| Button (CC) | Row it sits next to | Function |
|---|---|---|
| CC89 | row 7 (clips) | Set clip length |
| CC79 | row 6 | View: page 1 (steps 1-32) |
| CC69 | row 5 | View: page 2 (steps 33-64) |
| CC59 | row 4 | Shift notes left one step |
| CC49 | row 3 | Shift notes right one step |
| CC39 | row 2 | Piano mode: Hold - *while a step is held:* Modifier mode: Note Ops |
| CC29 | row 1 | Piano mode: Live-step - *while a step is held:* Modifier mode: Note Expressions |
| CC19 | row 0 | *Unused* - *while a step is held:* reserved, not currently used |

The bottom three buttons change function along with the rows next to them: piano-mode
buttons normally, modifier-mode buttons while a step or clip pad is held.

### Modifier mode: Note Ops / Note Expressions

Hold a step (or clip pad), then press one of these. They're a radio-button pair - pressing
one selects it and lights it white; the other goes dark. The mode you pick sticks after you let
go of the step. They decide what the bottom three rows  display and edit for the held step (or the
whole clip, if a clip pad is held instead):

**Note Ops (default):**
- Row 2 - **recurrence pattern** (yellow): which of 8 playback cycles the note fires
  on. Each column toggles one cycle in the pattern.
- Row 1 - **chance** (orange): a 0-8 bar in 12.5% steps, from 0% up to 100%.
- Row 0 - **note length** (red): in 1/16-step increments, from 1/16 up to 8/16 of a
  bar.

**Note Expressions:**
- Row 2 - **timbre** (blue): bipolar, -100 to +100. Each column alone sets one of 8
  values that skip zero (-100, -75, -50, -25, 25, 50, 75, 100); holding two adjacent
  columns together lands on the midpoint between them (e.g. the two middle columns
  together give exactly 0).
- Row 1 - **pressure** (purple): a 0-8 bar in 12.5% steps, same adjacent-column
  chording as timbre for in-between values. The first column is special: pressing it
  alone normally sets 12.5%, but if pressure is already low and nonzero, pressing it
  alone instead clears it to 0% - the only way to reach true zero on this bar.
- Row 0 - **velocity** (green): a 0-8 bar in 12.5% steps, same chording as pressure.

In both modes, the bottom three rows reflect and edit whichever step is currently held (using its
lowest-pitched note if it holds a chord, and applying edits to every note on that
step). They go blank when nothing is held or the held step is empty. Holding a clip
pad instead switches to whole-clip editing, described above.

The last modifier button is reserved for a future third mode and currently does
nothing.

### View buttons: 32 vs. 64-step clips

A new clip defaults with 32 steps (2 bars). These two buttons let you work with longer, 64-step (4-bar)
clips:

- **Page 1**: view/edit steps 1-32.
- **Page 2**: extends the clip to 64 steps if it wasn't already, and views/edits
  steps 33-64. Switching back to page 1 never shrinks the clip or loses anything in
  33-64.
- **Hold both together**: turns on **auto-follow** - both buttons light, and the view
  automatically jumps to whichever half the playhead is currently in as the clip
  plays. Press a page button to turn auto-follow back off and lock the
  view to that button's page.

### Shifting notes

The buttons next to rows 4 and 3 move notes one step earlier (row 4, left) or later
(row 3, right). Notes wrap around: a note pushed off one end comes back in at the other.

- **Nothing held**: every note in the clip shifts, wrapping around the clip's length - both
  pages of a 64-step clip, not just the one you're looking at.
- **Hold two steps** and press a shift button: only the notes that start between those two
  steps (inclusive) shift, wrapping within that range. Keep holding the steps and press
  again to keep shifting. Releasing the steps afterwards doesn't toggle them.

Each note keeps its pitch, length, velocity, and all its modifiers when it moves.

### Clip length

Hold the top most modifier button and press any step, on either page, to end the
clip right after that step. This sets an arbitrary length from 1 to 64 steps rather
than just 32 or 64. You can tap different steps repeatedly while still holding clip length to
try different lengths before letting go.

