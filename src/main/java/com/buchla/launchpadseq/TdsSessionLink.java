package com.buchla.launchpadseq;

import com.bitwig.extension.api.opensoundcontrol.OscConnection;
import com.bitwig.extension.api.opensoundcontrol.OscModule;
import com.bitwig.extension.controller.api.ControllerHost;
import com.bitwig.extension.controller.api.Preferences;
import com.bitwig.extension.controller.api.SettableRangedValue;

import java.io.IOException;

/**
 * Tells the TDS-8 Remotes script/extension (tds8-bitwig-clips repo) about the Session page over OSC:
 * {@code /launchpad/session <active 0|1> <index of the grid's top scene, 0-based>}, to 127.0.0.1.
 * While active, the TDS-8 shows the selected track's clip names for those 8 scenes.
 *
 * Besides every change, the state is repeated every REPEAT_MS, so it doesn't matter which of the two
 * extensions Bitwig starts first, or if a UDP packet is lost. Sending to a port nobody listens on is
 * harmless.
 */
final class TdsSessionLink {

    static final String ADDRESS = "/launchpad/session";
    private static final int DEFAULT_PORT = 8004;
    private static final int REPEAT_MS = 2000;

    private final ControllerHost host;
    private final OscConnection connection;
    private boolean enabled = true;
    private boolean running = true;
    private boolean active = false;
    private int firstScene = 0;

    /** Call from init(): it creates preferences. */
    TdsSessionLink(final ControllerHost host) {
        this.host = host;
        final Preferences prefs = host.getPreferences();

        final SettableRangedValue portSetting =
            prefs.getNumberSetting("OSC port", "TDS-8 Remotes", 1, 65535, 1, "", DEFAULT_PORT);
        final int port = (int) Math.round(portSetting.getRaw());
        // The connection is made once, so a new port needs a restart.
        portSetting.addRawValueObserver(value -> {
            if ((int) Math.round(value) != port) {
                host.restart();
            }
        });
        final OscModule osc = host.getOscModule();
        connection = osc.connectToUdpServer("127.0.0.1", port, osc.createAddressSpace());

        prefs.getEnumSetting("Send Session view to TDS-8", "TDS-8 Remotes", new String[] {"On", "Off"}, "On")
            .addValueObserver(value -> {
                final boolean on = "On".equals(value);
                if (on != enabled) {
                    enabled = on;
                    send(on && active); // turning it off releases the displays
                }
            });

        repeat();
    }

    void setActive(final boolean active) {
        this.active = active;
        sendState();
    }

    void setFirstScene(final int firstScene) {
        this.firstScene = firstScene;
        sendState();
    }

    /** Call from exit(): hands the displays back. */
    void stop() {
        running = false;
        if (enabled) {
            send(false);
        }
    }

    private void repeat() {
        if (running) {
            sendState();
            host.scheduleTask(this::repeat, REPEAT_MS);
        }
    }

    private void sendState() {
        if (enabled) {
            send(active);
        }
    }

    private void send(final boolean activeNow) {
        try {
            connection.sendMessage(ADDRESS, activeNow ? 1 : 0, Math.max(0, firstScene));
        } catch (final IOException e) {
            host.println("TDS-8 session link: " + e.getMessage());
        }
    }
}
