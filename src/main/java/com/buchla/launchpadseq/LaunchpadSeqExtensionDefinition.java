package com.buchla.launchpadseq;

import com.bitwig.extension.api.PlatformType;
import com.bitwig.extension.controller.AutoDetectionMidiPortNamesList;
import com.bitwig.extension.controller.ControllerExtension;
import com.bitwig.extension.controller.ControllerExtensionDefinition;
import com.bitwig.extension.controller.api.ControllerHost;

import java.util.UUID;

public class LaunchpadSeqExtensionDefinition extends ControllerExtensionDefinition {
    private static final UUID DRIVER_ID = UUID.fromString("8f3e6f2a-9d3a-4b7b-8b1a-6b1a6f2d9a41");

    @Override
    public String getName() {
        return "Launchpad Step Sequencer";
    }

    @Override
    public String getAuthor() {
        return "Peter Nyboer";
    }

    @Override
    public String getVersion() {
        return "0.3.0";
    }

    @Override
    public UUID getId() {
        return DRIVER_ID;
    }

    @Override
    public String getHardwareVendor() {
        return "Novation";
    }

    @Override
    public String getHardwareModel() {
        return "Launchpad Mini MK3";
    }

    @Override
    public int getRequiredAPIVersion() {
        return 18;
    }

    @Override
    public int getNumMidiInPorts() {
        return 2;
    }

    @Override
    public int getNumMidiOutPorts() {
        return 2;
    }

    @Override
    public void listAutoDetectionMidiPortNames(final AutoDetectionMidiPortNamesList list,
                                                final PlatformType platformType) {
        // The device exposes two separate MIDI port pairs: "DAW" (port 0 - Session page grid/CC
        // control and LEDs, plus all SysEx) and plain "MIDI" (port 1 - the User page, which runs in
        // Programmer mode, and Drums/Keys note-performance data; see hardwareNoteInput). Input names
        // taken directly from Bitwig's own bundled LaunchPadMiniMk3ExtensionDefinition; the second
        // output's name follows the same pattern.
        final String[] inputNames = new String[2];
        final String[] outputNames = new String[2];

        switch (platformType) {
            case WINDOWS:
                inputNames[0] = "LPMiniMK3 MIDI";
                inputNames[1] = "MIDIIN2 (LPMiniMK3 MIDI)";
                outputNames[0] = "LPMiniMK3 MIDI";
                outputNames[1] = "MIDIOUT2 (LPMiniMK3 MIDI)";
                break;
            case MAC:
            case LINUX:
            default:
                inputNames[0] = "Launchpad Mini MK3 LPMiniMK3 DAW Out";
                inputNames[1] = "Launchpad Mini MK3 LPMiniMK3 MIDI Out";
                outputNames[0] = "Launchpad Mini MK3 LPMiniMK3 DAW In";
                outputNames[1] = "Launchpad Mini MK3 LPMiniMK3 MIDI In";
                break;
        }

        list.add(inputNames, outputNames);
    }

    @Override
    public ControllerExtension createInstance(final ControllerHost host) {
        return new LaunchpadSeqExtension(this, host);
    }
}
