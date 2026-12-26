# Stadia Studio TV (Android TV Companion App)

Lightweight (~41 KB) native Android TV companion app (`com.stadiastudio.tv`) styled after [`wizardwiener/StadiaRumble`](https://github.com/wizardwiener/StadiaRumble) for Google Stadia Controllers running **`v4.6-studio`** firmware. Zero Gradle dependency — builds directly with `aapt2`, `javac`, `d8`, `zipalign`, and `apksigner`.

## Features

- **Controller Visualizer:** Real-time vector Stadia controller (`Clearly White`, `Wasabi`, `Just Black`, `Founder's`) showing every button, `L2`/`R2` percentage bars, live moving thumbsticks `(X, Y)`, and glowing rumble motor rings. *(Ignores Android TV synthetic `FLAG_FALLBACK` D-Pad events so moving `LS` in menus doesn't falsely light up the D-Pad.)*
- **Rumble Test:** Independent Left (Strong) and Right (Weak) motor bars + **`Pulse 1.4s`** / **`Stop`** using direct `0xA6 0x5A` packets (falls back to Android `VibratorManager`).
- **Hardware Tuning (`0xA5 0x5A`):** Live firmware control over **LED Ring Mode (`0–3`)**, **Global Rumble Gain (`0–100%`)**, **Stick Sensitivity Curve (`Linear` / `Smooth` / `Aggressive`)**, **Button Layout (`Xbox ↔ Nintendo`)**, and **Hardware Turbo (~15.6 Hz per button)** — saved per controller MAC in `SharedPreferences`.
- **Stick Circularity Test:** Side-by-side 36-sector radial radar for `LS` and `RS` with live outer rim trace and average circularity error %.
- **Multi-Controller Support:** Clean single **`Switch Pad`** button in the header (scales to 4+ bonded controllers) showing `#1/2 <MAC>` and live Battery % (`0x180F`) + polling rate (Hz).
- **Combos Cheat-Sheet:** Quick reference for all built-in controller button combos.
- **TV Navigation:** Use D-Pad/A/Back or **`L1` / `R1`** to switch tabs.

## Why `/dev/hidrawX` (`HIDRAW+GATT`) Is Used

Android 12 blocks third-party apps from calling `BluetoothGatt.writeCharacteristic()` on the restricted HID-over-GATT service (`0x1812`), returning `queued=false`. On rooted Android TV devices, `StadiaGattBridge.java` writes atomic 9-byte Report ID `0x03` packets (`0x03` + 8-byte `0xA5/0xA6 0x5A` payload) directly to the exact `/dev/hidrawX` node matched by `HID_UNIQ=<MAC>` — guaranteeing strict per-controller isolation with zero cross-writes. BLE GATT remains open only to read live Battery Level (`0x180F` / `0x2A19`). On non-rooted devices, it falls back automatically to standard `BluetoothGatt` / `VibratorManager`.

## Build From Source (Linux)

Requires **JDK 17+** and **Android SDK** (`build-tools` and `platforms/android-30+`):

```bash
chmod +x build.sh
./build.sh
```

Environment variables (optional):
- `ANDROID_SDK_ROOT` (default: `$HOME/android-sdk`)
- `ANDROID_BUILD_TOOLS` (auto-picks latest installed version)
- `ANDROID_PLATFORM_JAR` (auto-picks latest installed `android-<api>/android.jar`)
- `JAVA_HOME` (auto-detects `$HOME/jdk17` or `javac` in `PATH`)
- `KEYSTORE_PATH` (default: `./debug.keystore`, auto-generated if missing)

Produces `StadiaStudioTV.apk` in this directory.

## Install via ADB

```bash
adb connect <TV_IP>:5555
adb install -r StadiaStudioTV.apk
adb shell pm grant com.stadiastudio.tv android.permission.BLUETOOTH_CONNECT
adb shell am start -n com.stadiastudio.tv/.MainActivity
```

## Credits

- UI design & companion studio concept inspired by [`wizardwiener/StadiaRumble`](https://github.com/wizardwiener/StadiaRumble) *(derived from [`aisk/WinStadia`](https://github.com/aisk/WinStadia))*
- Upstream firmware mod base: [`kleinerluki/stadia-xbox-v4-mod`](https://github.com/kleinerluki/stadia-xbox-v4-mod)
- Base Xbox firmware: [`wxl0055/stadia-xbox-controller-firmware`](https://github.com/wxl0055/stadia-xbox-controller-firmware)
- Android TV port & `0xA5/0xA6 0x5A` firmware control channel: [`@knives69`](https://github.com/knives69) & **Antigravity (Orchestrator Neon High)**
