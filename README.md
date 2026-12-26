# Color17-165hz（Color17全局高刷）

一个面向 ColorOS 17 的极简全局高刷开关，通过 KernelSU 的 root 权限调整系统刷新率策略，使屏幕保持 165Hz。

> **非官方项目**，与 OPPO / 一加 / ColorOS 官方无关，不使用其商标标识。仅用于你自己拥有并已授权 root 的设备。

## 原理

- 只修改 `/data/system/oplus_vrr_config.json` 中 `touch_idle` 的布尔值（`false` = 开启，`true` = 关闭），不改版本号、不写应用包名名单、不做整份备份；
- 打开应用检测到 `touch_idle == false` 时，才执行：
  ```sh
  settings put secure oplus_customize_screen_refresh_rate 2; sleep 0.4
  settings put system peak_refresh_rate 1
  ```
  并拉起一个独立 root 看守，每 3 秒检查刷新率是否被打回；
- 配置修改需要软重启 `system_server` 才会生效，因此开关操作都会执行 `kill -9 $(pidof system_server)`。

## 行为说明

- **开启**：点击「开启全局高刷」→ 确认 → 只翻 `touch_idle` 并软重启；**软重启后需手动打开一次本应用**，才会恢复 165Hz 并拉起看守。
- **关闭**：点击「关闭全局高刷」→ 确认 → 停止看守、翻回 `touch_idle: true`、写回首次记录的原 `oplus_customize_screen_refresh_rate`、软重启，回到系统默认 60Hz 档。
- **卸载 / 清除数据**：应用数据被清除后，看守会因数据目录消失而自动退出；但系统配置与刷新率设置不会被自动回滚，建议卸载前先点「关闭全局高刷」。

## 适用与风险

- 已在 `PLQ110`（ColorOS 17 / Android 17）+ KernelSU 上实测；其他机型或系统版本可能不适用，OTA 后私有配置可能变化而失效（应用会提示「系统配置不兼容」）。
- 需要完整 root 权限；`kill -9 system_server` 会中断当前系统任务，操作前请保存工作。
- 修改系统私有配置可能违反保修或系统条款，请自行评估，**风险自担**。
- 请仅从可信来源获取 APK 并核对签名，避免二次打包。

## 构建

需要 Android SDK（build-tools 35+、platform 37）与 JDK，然后用 `aapt2` / `javac` / `d8` / `zipalign` / `apksigner` 编译打包；签名用的 keystore 不随仓库提供，请自行生成并妥善保管，不要把密码写进仓库脚本。

```sh
# 1. 编译 Java
javac -source 8 -target 8 -encoding UTF-8 \
  -cp "$ANDROID_HOME/platforms/android-37/android.jar" \
  -d out/build/classes \
  src/com/brucelaw0327/color17165hz/*.java

# 2. 转 dex
"$ANDROID_HOME/build-tools/35.0.0/d8" --min-api 28 \
  --output out/build/dex out/build/classes/com/brucelaw0327/color17165hz/*.class

# 3. 链接资源并合入 dex
"$ANDROID_HOME/build-tools/35.0.0/aapt2" link \
  -o out/build/unsigned.apk \
  -I "$ANDROID_HOME/platforms/android-37/android.jar" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 28 --target-sdk-version 37 \
  --compile-sdk-version-code 37 --compile-sdk-version-name 17
# 将 out/build/dex/classes.dex 以 STORED/DEFLATED 方式加入 out/build/unsigned.apk

# 4. 对齐并用你自己的 keystore 签名
"$ANDROID_HOME/build-tools/35.0.0/zipalign" -f -p 4 out/build/unsigned.apk out/build/aligned.apk
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign \
  --ks your-release.jks --out out/app-release.apk out/build/aligned.apk
```

## 许可

[GPL-3.0-or-later](LICENSE)
