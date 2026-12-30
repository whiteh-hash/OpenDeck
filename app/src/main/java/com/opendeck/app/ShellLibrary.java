package com.opendeck.app;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Guest-side scripts installed under {@code files/kali/scripts} and bind-mounted
 * read/write into the session at {@code /opendeck}. They are the entry points the
 * Android side drives through {@link GuestExecutor}: desktop (VNC), audio bridge,
 * Kali tool profiles and first-boot customization.
 */
public final class ShellLibrary {
    private ShellLibrary() {}

    public static final String DESKTOP = "desktop.sh";
    public static final String AUDIO = "audio.sh";
    public static final String PROFILES = "profiles.sh";
    public static final String FIRSTBOOT = "firstboot.sh";

    public static Map<String, String> scripts() {
        Map<String, String> scripts = new LinkedHashMap<>();
        scripts.put(DESKTOP, desktop());
        scripts.put(AUDIO, audio());
        scripts.put(PROFILES, profiles());
        scripts.put(FIRSTBOOT, firstboot());
        return scripts;
    }

    /** Starts a VNC server on the Kali session; the app connects to 127.0.0.1:port. */
    static String desktop() {
        return "#!/bin/bash\n"
            + "# OpenDeck guest-side desktop launcher: X + VNC for the Android viewer.\n"
            + "set -eu\n"
            + "PORT=\"${1:-5901}\"\n"
            + "GEOMETRY=\"${2:-1280x720}\"\n"
            + "DISPLAY_NO=$((PORT - 5900))\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "if ! command -v vncserver >/dev/null 2>&1; then\n"
            + "  echo '[opendeck] installing tigervnc + openbox (needs network)...'\n"
            + "  apt-get update\n"
            + "  apt-get install -y --no-install-recommends tigervnc-standalone-server tigervnc-common openbox xterm dbus-x11\n"
            + "fi\n"
            + "mkdir -p \"$HOME/.vnc\"\n"
            + "if [ ! -x \"$HOME/.vnc/xstartup\" ]; then\n"
            + "  cat > \"$HOME/.vnc/xstartup\" <<'XSTART'\n"
            + "#!/bin/sh\n"
            + "unset SESSION_MANAGER\n"
            + "exec openbox-session\n"
            + "XSTART\n"
            + "  chmod +x \"$HOME/.vnc/xstartup\"\n"
            + "fi\n"
            + "vncserver -kill \":$DISPLAY_NO\" >/dev/null 2>&1 || true\n"
            + "vncserver \":$DISPLAY_NO\" -geometry \"$GEOMETRY\" -depth 24 -rfbport \"$PORT\" -localhost yes -SecurityTypes None -nopw\n"
            + "for _ in $(seq 1 50); do\n"
            + "  if (exec 3<>\"/dev/tcp/127.0.0.1/$PORT\") 2>/dev/null; then exec 3>&-; echo \"VNC_READY $PORT $GEOMETRY\"; exit 0; fi\n"
            + "  sleep 0.2\n"
            + "done\n"
            + "echo 'VNC server did not open the port' >&2\n"
            + "exit 1\n";
    }

    /** Streams the PulseAudio sink monitor as raw PCM to the app's audio bridge. */
    static String audio() {
        return "#!/bin/bash\n"
            + "# OpenDeck guest audio bridge: pulseaudio sink monitor -> Android AudioTrack.\n"
            + "set -eu\n"
            + "PORT=\"${1:-4790}\"\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "if ! command -v pulseaudio >/dev/null 2>&1; then\n"
            + "  echo '[opendeck] installing pulseaudio (needs network)...'\n"
            + "  apt-get update\n"
            + "  apt-get install -y --no-install-recommends pulseaudio pulseaudio-utils\n"
            + "fi\n"
            + "pulseaudio --check || pulseaudio --daemonize=yes --exit-idle-time=-1\n"
            + "pactl load-module module-null-sink sink_name=opendeck >/dev/null 2>&1 || true\n"
            + "pactl set-default-sink opendeck || true\n"
            + "echo \"AUDIO_STREAMING $PORT\"\n"
            + "exec parec --device=opendeck.monitor --format=s16le --rate=44100 --channels=2 > \"/dev/tcp/127.0.0.1/$PORT\"\n";
    }

    /** Installs a Kali tool metapackage profile: headless | top10 | default | everything. */
    static String profiles() {
        return "#!/bin/bash\n"
            + "# OpenDeck tool profiles: headless | top10 | default | everything\n"
            + "set -eu\n"
            + "PROFILE=\"${1:-headless}\"\n"
            + "case \"$PROFILE\" in headless|top10|default|everything) ;; *) echo \"unknown profile: $PROFILE\" >&2; exit 2 ;; esac\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "echo \"[opendeck] installing kali-linux-$PROFILE ...\"\n"
            + "apt-get update\n"
            + "apt-get install -y --no-install-recommends \"kali-linux-$PROFILE\"\n"
            + "echo \"PROFILE_DONE $PROFILE\"\n";
    }

    /** First-boot customization applied right after the rootfs is activated. */
    static String firstboot() {
        return "#!/bin/bash\n"
            + "# OpenDeck first-boot customization\n"
            + "set -eu\n"
            + "printf 'OpenDeck - Kali Linux on Android (PRoot)\\n' > /etc/motd\n"
            + "cat > /etc/profile.d/opendeck.sh <<'EOF'\n"
            + "export TERM=xterm-256color\n"
            + "export PAGER=less\n"
            + "export EDITOR=nano\n"
            + "EOF\n"
            + "echo FIRSTBOOT_DONE\n";
    }
}
