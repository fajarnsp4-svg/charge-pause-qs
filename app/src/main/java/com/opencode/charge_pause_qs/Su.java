package com.opencode.charge_pause_qs;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class Su {
    private Su() {}

    private static final String CTL = "/data/adb/modules/charge_pause/scripts/control.sh";
    private static final String STATE_DIR = "/data/adb/modules/charge_pause/state";
    private static final String OVERLAY_FLAG = STATE_DIR + "/overlay_enabled";
    private static final String OVERLAY_HISTORY = STATE_DIR + "/overlay_history";
    private static final String BAT = "/sys/class/power_supply/battery";

    private static final String EXTRAS =
            "echo overlay=$(cat " + OVERLAY_FLAG + " 2>/dev/null); "
            + "echo capacity=$(cat " + BAT + "/capacity 2>/dev/null); "
            + "echo current_now=$(cat " + BAT + "/current_now 2>/dev/null)";

    // Satu snapshot status + sampel ke overlay_history (di-reset WebUI saat toggle dinyalakan).
    private static final String SNAPSHOT_AND_LOG =
            "SNAP=$(sh " + CTL + " status); printf '%s\\n' \"$SNAP\"; "
            + "MA=$(printf '%s\\n' \"$SNAP\" | sed -n 's/^bat_ma=//p'); "
            + "CAP=$(printf '%s\\n' \"$SNAP\" | sed -n 's/^bat_capacity=//p'); "
            + "printf '%s,%s,%s\\n' \"$(date +%s)\" \"$MA\" \"$CAP\" >> " + OVERLAY_HISTORY + " 2>/dev/null; "
            + "tail -n 600 " + OVERLAY_HISTORY + " > " + OVERLAY_HISTORY + ".tmp 2>/dev/null && "
            + "mv " + OVERLAY_HISTORY + ".tmp " + OVERLAY_HISTORY + " 2>/dev/null; "
            + "tail -n 60 " + OVERLAY_HISTORY + " 2>/dev/null; ";

    public static final class State {
        private final Map<String, String> v;
        public final List<Float> history;
        State(Map<String, String> v, List<Float> history) { this.v = v; this.history = history; }

        public String get(String key, String def) {
            String s = v.get(key);
            return s == null || s.isEmpty() ? def : s;
        }
        public boolean flag(String key) { return "1".equals(v.get(key)); }
        public boolean available() { return flag("available"); }
        public boolean paused() { return flag("paused"); }
        public boolean overlay() { return flag("overlay"); }

        public String capacity() { return get("bat_capacity", get("capacity", "?")); }

        /** Arus baterai dalam mA; + = baterai menyuap sistem, - = sedang diisi. */
        public String batMa() {
            String s = v.get("bat_ma");
            if (s != null && !s.isEmpty()) return s;
            String raw = v.get("current_now");
            try {
                long n = Long.parseLong(raw);
                return String.valueOf(Math.abs(n) > 10000 ? n / 1000 : n);
            } catch (Exception ignored) {}
            return "?";
        }

        public String tempC() {
            String t = v.get("temp_bat");
            if (t == null || t.isEmpty()) return "?";
            try { return String.format(java.util.Locale.US, "%.1f", Double.parseDouble(t) / 10.0); }
            catch (NumberFormatException ignored) { return t; }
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

    /** Satu pemanggilan su, cepat (~30 ms) untuk tile. */
    public static State readState() {
        return parse(run("sh " + CTL + " state; " + EXTRAS).out);
    }

    /** Satu pemanggilan su: toggle lalu baca status final. */
    public static State toggleAndRead(boolean wantPause) {
        String verb = wantPause ? "pause" : "resume";
        return parse(run("sh " + CTL + " " + verb + " >/dev/null 2>&1; " + EXTRAS).out);
    }

    /** Snapshot lengkap + tulis sampel ke overlay_history untuk overlay mengambang. */
    public static State readSnapshotLog() {
        return parse(run(SNAPSHOT_AND_LOG + EXTRAS).out);
    }

    public static void setOverlayFlag(boolean on) {
        run("mkdir -p " + STATE_DIR + " && printf '%s\\n' '" + (on ? "1" : "0") + "' > " + OVERLAY_FLAG);
    }

    private static State parse(String out) {
        Map<String, String> v = new HashMap<>();
        List<Float> history = new ArrayList<>();
        for (String line : out.split("\n")) {
            line = line.trim();
            // CSV overlay_history: detik,bat_ma,capacity
            String[] csv = line.split(",");
            if (csv.length >= 2 && csv[0].matches("\\d+")) {
                try { history.add(Float.parseFloat(csv[1])); continue; }
                catch (NumberFormatException ignored) {}
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            if (k.matches("[a-z_0-9]+")) v.put(k, line.substring(eq + 1).trim());
        }
        return new State(v, history);
    }
}
