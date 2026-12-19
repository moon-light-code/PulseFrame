# PulseFrame

**PulseFrame** is a real-time Android performance HUD and telemetry overlay designed to install as a standard APK on unrooted and rooted Android 10+ devices, powered by **Shizuku** for privileged metrics.

## Features

- **Real-Time FPS & Frame Time**: Live frame-rate sampling via Shizuku (`SurfaceFlinger --latency` and `--timestats`) with kernel sysfs fallback.
- **CPU, GPU, RAM & Thermal Telemetry**: Multi-SoC auto-detection across Snapdragon (Adreno), Mali/Tensor, MediaTek, and Exynos hardware nodes, plus Android API & `dumpsys` fallbacks (`BatteryManager`, `ActivityManager`, `thermalservice`).
- **Shizuku Integration**: Built-in `UserService` (`UID 2000` shell or `UID 0` root) with one-tap permission setup inside app settings—no custom ROM integration required.
- **Customizable Floating Overlay**: Position presets or draggable placement, custom fonts, colors, transparency, corner radius, split layout, and tap/long-press gestures.
- **Per-App Auto-Enable & CSV Analytics**: Automatically toggle the overlay and record per-app or global CSV performance sessions with interactive graphs and image/CSV export.

## Getting Started

1. Download **`PulseFrame-release.apk`** or **`PulseFrame-debug.apk`** from the [**Releases**](https://github.com/moon-light-code/PulseFrame/releases) page (or from **Actions** artifacts).
2. Install the APK on your Android 10+ device (`minSdk 29`).
3. Start **Shizuku** (via Wireless Debugging or Root).
4. Open **PulseFrame**, tap **Shizuku Service** under **Shizuku & Permissions**, and grant permission.
5. Tap **Display Over Other Apps** to grant overlay permission, then enable **PulseFrame Overlay**.

## Building with Gradle

```bash
gradle assembleDebug assembleRelease
```

APKs are generated under `build/outputs/apk/debug/` and `build/outputs/apk/release/`, and are automatically built in GitHub Actions on every push.

## License

Licensed under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
