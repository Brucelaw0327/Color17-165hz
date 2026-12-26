/*
 * Copyright (C) 2026 brucelaw0327
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.brucelaw0327.color17165hz;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 全局高刷看守的共享逻辑：命令、判定与 root 执行 */
final class Guard {

    static final String ON_VALUE = "1";
    static final String CUSTOMIZE_KEY = "oplus_customize_screen_refresh_rate";

    // 先切标准刷新率档位(=2)避开切桌面时的 120Hz 投票，再用 peak=1 触发 165Hz
    static final String RESTORE_CMD =
            "settings put secure " + CUSTOMIZE_KEY + " 2; sleep 0.4; "
                    + "settings put system peak_refresh_rate " + ON_VALUE;

    private static final String MARK = "/data/local/tmp/color17165hz_guard.on";
    private static final String PIDF = "/data/local/tmp/color17165hz_guard.pid";
    private static final String SCRIPT = "/data/local/tmp/color17165hz_guard.sh";

    // 独立于 App 进程的 root 看守循环，避免 ColorOS Hans 冻结后台进程后失效；
    // 应用卸载后数据目录消失，看守自动退出
    private static final String DAEMON_SCRIPT =
            "#!/system/bin/sh\n"
            + "echo $$ > " + PIDF + "\n"
            + "while [ -f " + MARK + " ] && [ -d /data/user/0/com.brucelaw0327.color17165hz ]; do\n"
            + "  peak=$(settings get system peak_refresh_rate)\n"
            + "  cus=$(settings get secure " + CUSTOMIZE_KEY + ")\n"
            + "  need=0\n"
            + "  [ \"$cus\" = \"2\" ] || need=1\n"
            + "  if echo \"$peak\" | grep -Eq '^[0-9]+(\\.[0-9]+)?$'; then\n"
            + "    awk -v p=\"$peak\" 'BEGIN{exit !(p>0 && p<60)}' || need=1\n"
            + "  else\n"
            + "    need=1\n"
            + "  fi\n"
            + "  if [ \"$need\" = \"1\" ]; then\n"
            + "    " + RESTORE_CMD + "\n"
            + "  fi\n"
            + "  sleep 3\n"
            + "done\n"
            + "rm -f " + PIDF + "\n";

    /** 启动独立于 App 进程的 root 看守循环（由本应用开关触发） */
    static void startDaemon() {
        synchronized (LOCK) {
            stopDaemonLocked();
            if (!suWithInput("cat > " + SCRIPT, DAEMON_SCRIPT).isEmpty()) return;
            su("chmod 700 " + SCRIPT + " && touch " + MARK);
            for (int i = 0; i < 3 && !isDaemonAlive(); i++) {
                su("nohup sh " + SCRIPT + " >/dev/null 2>&1 < /dev/null &");
                sleepMs(2500);
            }
        }
    }

    static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    static void stopDaemon() {
        synchronized (LOCK) {
            stopDaemonLocked();
        }
    }

    private static void stopDaemonLocked() {
        su("rm -f " + MARK);
        String pid = su("cat " + PIDF + " 2>/dev/null").trim();
        if (pid.matches("\\d+")) {
            su("kill " + pid + " 2>/dev/null");
        }
        su("rm -f " + PIDF);
    }

    static boolean isDaemonAlive() {
        String out = su("[ -f " + MARK + " ] && [ -f " + PIDF + " ] "
                + "&& kill -0 $(cat " + PIDF + ") 2>/dev/null && echo YES");
        return "YES".equals(out.trim());
    }

    private static final Object LOCK = new Object();

    private Guard() {}

    static boolean isPeakActive(String peak) {
        try {
            float v = Float.parseFloat(peak.trim());
            return v > 0 && v < 60;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean needsRestore(String peak, String customize) {
        return !isPeakActive(peak) || !"2".equals(customize.trim());
    }

    /** 幂等恢复，序列化避免与看守服务并发写 settings */
    static void restore() {
        synchronized (LOCK) {
            su(RESTORE_CMD);
            try { Thread.sleep(400); } catch (InterruptedException ignored) {}
            String peak = su("settings get system peak_refresh_rate");
            String customize = su("settings get secure " + CUSTOMIZE_KEY);
            if (needsRestore(peak, customize)) {
                su(RESTORE_CMD);
            }
        }
    }

    static String su(String cmd) {
        return suWithInput(cmd, null);
    }

    static String suWithInput(String cmd, String input) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true).start();
            if (input != null) {
                p.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
                p.getOutputStream().close();
            }
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("Failed to write while dumping service")) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            reader.close();
            p.waitFor();
            return sb.toString().trim();
        } catch (Exception e) {
            return "ERR: " + e.getMessage();
        }
    }
}
