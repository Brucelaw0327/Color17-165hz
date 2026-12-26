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

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String CFG = "/data/system/oplus_vrr_config.json";
    private static final String TMP_CFG = "/data/system/.oplus_vrr_cfg_tmp";

    private Button toggleButton;
    /** 唯一状态源：配置中 "touch_idle" 是否为 false */
    private boolean configuredOn = false;
    private boolean hasRoot = false;
    private boolean busy = false;
    private boolean resumedOnce = false;
    private boolean warnedIncompatible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F5F6F8"));

        toggleButton = new Button(this);
        toggleButton.setTextSize(16);
        FrameLayout.LayoutParams btnParams = new FrameLayout.LayoutParams(
                dp(220), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        toggleButton.setLayoutParams(btnParams);
        toggleButton.setOnClickListener(v -> toggleGlobal());
        root.addView(toggleButton);

        setContentView(root);
        loadData();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (resumedOnce && !busy) loadData();
        resumedOnce = true;
    }

    private void toggleGlobal() {
        if (busy) return;
        final boolean turningOff = configuredOn;
        SpannableString msg = new SpannableString(turningOff
                ? "关闭全局高刷需要软重启，是否继续？"
                : "开启全局高刷需要软重启并需要先打开本应用，是否继续？");
        msg.setSpan(new AbsoluteSizeSpan(20, true), 0, msg.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        msg.setSpan(new StyleSpan(Typeface.BOLD), 0, msg.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        new AlertDialog.Builder(this)
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认", (d, w) -> runToggle(turningOff))
                .show();
    }

    private void runToggle(boolean turningOff) {
        if (busy) return;
        busy = true;
        toggleButton.setEnabled(false);
        runBg(() -> {
            String err = turningOff ? turnOff() : turnOn();
            runOnUiThread(() -> {
                busy = false;
                toggleButton.setEnabled(true);
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                else loadData();
                updateButton();
            });
        });
    }

    /** 开启：只把 touch_idle 关掉并软重启，拉高刷新率由 loadData 检测配置后执行 */
    private String turnOn() {
        String err = applyConfig(false);
        if (err != null) return "开启失败：" + err;
        configuredOn = true;
        Guard.su("kill -9 $(pidof system_server)");
        return null;
    }

    /** 关闭：停止看守、翻回 touch_idle、恢复原刷新率档位并软重启 */
    private String turnOff() {
        Guard.stopDaemon();
        configuredOn = false;
        String err = applyConfig(true);
        if (err != null) return "关闭失败：" + err;
        String prev = getSharedPreferences("color17165hz", Context.MODE_PRIVATE)
                .getString("customize_before", null);
        if (prev != null && isValidCustomize(prev)) {
            Guard.su("settings put secure " + Guard.CUSTOMIZE_KEY + " " + prev + "; sleep 0.5");
        }
        Guard.su("kill -9 $(pidof system_server)");
        return null;
    }

    private void loadData() {
        runBg(() -> {
            String id = Guard.su("id");
            if (!id.contains("uid=0")) {
                runOnUiThread(() -> {
                    hasRoot = false;
                    toggleButton.setEnabled(false);
                    toggleButton.setText("未获得 root 权限");
                    Toast.makeText(this, "请在 KernelSU Manager 中允许「全局高刷」后重开本应用",
                            Toast.LENGTH_LONG).show();
                });
                Guard.stopDaemon();
                return;
            }
            hasRoot = true;
            String cfg = Guard.su("cat " + CFG);
            configuredOn = cfg.startsWith("[") && isTouchIdleFalse(cfg);
            if (configuredOn) {
                // 必须在拉起看守/执行恢复前记录原档位，否则看守可能先把 customize 改成 2
                String cur = Guard.su("settings get secure " + Guard.CUSTOMIZE_KEY).trim();
                boolean keyMissing = cur.isEmpty() || "null".equalsIgnoreCase(cur);
                if (!keyMissing && !"2".equals(cur) && isValidCustomize(cur)) {
                    getSharedPreferences("color17165hz", Context.MODE_PRIVATE).edit()
                            .putString("customize_before", cur).apply();
                }
                if (!Guard.isDaemonAlive()) Guard.startDaemon();
                String peak = Guard.su("settings get system peak_refresh_rate");
                String cus = Guard.su("settings get secure " + Guard.CUSTOMIZE_KEY);
                if (!keyMissing && Guard.needsRestore(peak, cus)) Guard.restore();
                String afterPeak = Guard.su("settings get system peak_refresh_rate");
                if (!warnedIncompatible && (keyMissing || !Guard.isPeakActive(afterPeak))) {
                    warnedIncompatible = true;
                    runOnUiThread(() -> Toast.makeText(this,
                            "系统配置不兼容，全局高刷可能无法生效（请检查 ColorOS 版本）",
                            Toast.LENGTH_LONG).show());
                }
            } else {
                warnedIncompatible = false;
                Guard.stopDaemon();
            }
            runOnUiThread(this::updateButton);
        });
    }

    private void updateButton() {
        if (!hasRoot) return;
        toggleButton.setText(configuredOn ? "关闭全局高刷" : "开启全局高刷");
        toggleButton.setBackgroundColor(Color.parseColor(configuredOn ? "#2E7D32" : "#1565C0"));
        toggleButton.setTextColor(Color.WHITE);
    }

    /** 返回 null 表示成功，否则返回错误原因；enable=true 时把 touch_idle 设为 true，否则设为 false */
    private String applyConfig(boolean enable) {
        String cfg = Guard.su("cat " + CFG);
        if (!cfg.startsWith("[")) return "无法读取配置文件";
        String updated = rewriteConfig(cfg, enable);
        if (updated == null) return "JSON 结构异常";

        String writeCmd = "chown system:system " + TMP_CFG + " && "
                + "chmod 660 " + TMP_CFG + " && "
                + "restorecon " + TMP_CFG + " && "
                + "mv -f " + TMP_CFG + " " + CFG + " && echo APPLY_OK";
        String err = Guard.suWithInput("cat > " + TMP_CFG, updated);
        if (!err.isEmpty()) return "写入临时文件失败：" + err;
        String res = Guard.su(writeCmd);
        if (!res.contains("APPLY_OK")) {
            return "应用配置失败：" + res;
        }
        return null;
    }

    private static boolean isValidCustomize(String v) {
        return v != null && v.matches("[0-9]+(\\.[0-9]+)?");
    }

    private static boolean isTouchIdleFalse(String json) {
        Matcher m = Pattern.compile("\"touch_idle\"\\s*:\\s*(true|false)").matcher(json);
        return m.find() && "false".equals(m.group(1));
    }

    /** 最小改动：仅设置 touch_idle 布尔值，其余字段全部不动 */
    private static String rewriteConfig(String json, boolean enable) {
        try {
            new JSONArray(json);
            Matcher m = Pattern.compile("(\"touch_idle\"\\s*:\\s*)(true|false)").matcher(json);
            if (!m.find()) return null;
            return m.replaceFirst("$1" + enable);
        } catch (Exception e) {
            return null;
        }
    }

    private void runBg(Runnable r) {
        new Thread(r).start();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
