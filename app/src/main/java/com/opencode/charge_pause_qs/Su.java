package com.opencode.charge_pause_qs;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class Su {
    private Su() {}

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

    public static String get(String key, String def) {
        Result r = run("sh /data/adb/modules/charge_pause/scripts/control.sh state");
        for (String line : r.out.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && line.substring(0, eq).trim().equals(key)) {
                return line.substring(eq + 1).trim();
            }
        }
        return def;
    }

    public static boolean isPaused() {
        return "1".equals(get("paused", "0"));
    }

    public static boolean isAvailable() {
        return "1".equals(get("available", "0"));
    }

    public static Result pause() {
        return run("sh /data/adb/modules/charge_pause/scripts/control.sh pause");
    }

    public static Result resume() {
        return run("sh /data/adb/modules/charge_pause/scripts/control.sh resume");
    }

    public static Result toggle() {
        return isPaused() ? resume() : pause();
    }
}
