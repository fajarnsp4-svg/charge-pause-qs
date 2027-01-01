package com.opencode.charge_pause_qs;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

public final class Su {
    private Su() {}

    private static final String CTL = "/data/adb/modules/charge_pause/scripts/control.sh";
    private static final String OVERLAY_FLAG = "/data/adb/modules/charge_pause/state/overlay_enabled";
    private static final String BAT = "/sys/class/power_supply/battery";

    private static final String SNAPSHOT_CMD =
            "sh " + CTL + " state; "
            + "echo overlay=$(cat " + OVERLAY_FLAG + " 2>/dev/null); "
            + "echo capacity=$(cat " + BAT + "/capacity 2>/dev/null); "
            + "echo current_now=$(cat " + BAT + "/current_now 2>/dev/null)";

    public static final class State {
        public final boolean available;
        public final boolean paused;
        public final boolean overlay;
        public final String capacity;
        public final String currentMa;

        State(boolean available, boolean paused, boolean overlay, String capacity, String currentMa) {
            this.available = available;
            this.paused = paused;
            this.overlay = overlay;
            this.capacity = capacity;
            this.currentMa = currentMa;
        }
    }

    public static final class Result {
        public final int code;
        public final String out;
        public Result(int code, String out) { this.code = code; this.out = out; }
    }

    public static Result run(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroy();
                return new Result(-1, sb.toString());
            }
            return new Result(p.exitValue(), sb.toString());
        } catch (Exception e) {
            return new Result(-1, String.valueOf(e.getMessage()));
        }
    }

    /** Satu pemanggilan su untuk seluruh status + flag overlay + baterai. */
    public static State readState() {
        return parse(run(SNAPSHOT_CMD).out);
    }

    /** Satu pemanggilan su: eksekusi toggle lalu baca status final. */
    public static State toggleAndRead(boolean wantPause) {
        String verb = wantPause ? "pause" : "resume";
        return parse(run("sh " + CTL + " " + verb + " >/dev/null 2>&1; " + SNAPSHOT_CMD).out);
    }

    private static State parse(String out) {
        boolean available = false;
        boolean paused = false;
        boolean overlay = false;
        String capacity = "?";
        String currentMa = "";
        for (String line : out.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            switch (k) {
                case "available": available = "1".equals(v); break;
                case "paused": paused = "1".equals(v); break;
                case "overlay": overlay = "1".equals(v); break;
                case "capacity": capacity = v.isEmpty() ? "?" : v; break;
                case "current_now":
                    try {
                        long raw = Long.parseLong(v);
                        currentMa = String.valueOf(Math.abs(raw) > 10000 ? raw / 1000 : raw);
                    } catch (NumberFormatException ignored) {}
                    break;
                default: break;
            }
        }
        return new State(available, paused, overlay, capacity, currentMa);
    }
}
