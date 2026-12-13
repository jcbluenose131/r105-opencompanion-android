# R105 OpenCompanion

> Native 64-bit (`arm64-v8a`) Android companion app for the discontinued **LG 360 CAM (`LG-R105`)** — designed for modern Android 15 / 16 devices (including **Samsung Galaxy S25 Ultra / One UI 7 & 8**) that can no longer run LG's legacy 32-bit companion app.

## Key Capabilities

- **Pure 64-bit Jetpack Compose App (`minSdk 29`, `targetSdk 35`, `v2.2.0`)**: Five bottom tabs (**遙控 Capture · 相簿 Gallery · 縫合 Stitch · 剪輯 Flat Cut · 工具 Tools**), zero 32-bit native `.so` binaries; installs natively on Galaxy S25 Ultra without Play Store dependency.
- **Direct Open Spherical Camera (OSC) Control on Port `6624`**:
  - Dual-network `WifiNetworkSpecifier` / `CompanionDeviceManager` support (`LGR105_*.OSC`, default passphrase `00` + last 6 chars) keeps **5G mobile data active** while connected to the camera, plus a Quick Settings Tile (`連線 R105`).
  - Automatic `captureMode` switching (`image` ↔ `video`), automatic RTC `dateTimeZone` clock synchronization on connect, manual ISO/shutter/WB/EV controls, offline blind recording (Wi-Fi can turn off after starting video), and stable **HTTP MJPEG Live Preview (`1280×768`)** with experimental UDP `1234` toggle in Tools.
- **On-Device GPU Dual-Fisheye Stitching, Album One-Tap Playback & Quaternion Reframe**:
  - **Aligned 194° / 14° / 0.4925 Feathered Stitch & Plain-Chinese UI (`v2.2.0`)**: Optical defaults synchronized with Desktop `R105-Revive Studio v1.2.0` (`fovDeg = 194°`, `blendWidthDeg = 14°`, `frontRadius/backRadius = 0.4925` to eliminate dark bezel rim vignetting) alongside plain Traditional Chinese labels for flat video cutting and 360° metadata tagging.
  - **One-Tap Stitch & Play**: Tap any raw dual-fisheye MP4 in the Wi-Fi Camera Gallery (`/media/e/...`) or OTG/local Storage Access Framework (SAF) tab to stream-download, GPU-stitch (`OpenGL ES 3.0` → `2560×1280` `24 Mbps` Equirectangular + Spatial Media V2 `st3d`/`sv3d` + `5.1 AAC` passthrough or Stereo), and open straight into the interactive **360° / Little Planet** OpenGL player.
  - **Quaternion SLERP Keyframe Reframe**: Place keyframes along a 360° video (timestamp, Yaw/Pitch/FOV, Little Planet toggle, Smoothstep or Linear easing) and hardware-transcode flat `9:16`, `16:9`, or `1:1` Stereo 48kHz AAC clips straight to `Movies/R105_Reframe/`.
  - **20-Minute Anti-Stop Watchdog & Safe Guards**: Configurable auto-split/re-record watchdog (default `19m15s`), low-battery (`<= 7%`) safe-stop guard, Android 15 `mediaProcessing` / `connectedDevice` Foreground Services with lock-screen quick remote notification.
  - **Samsung Gallery Integration**: Verifies/injects `GPano:ProjectionType="equirectangular"` XMP + phone GPS EXIF and saves atomically into `Pictures/R105_360/` for native 360° viewing in Samsung Gallery.
- **Built-in Mock R105 Mode**: Loopback HTTP OSC server (`127.0.0.1`) for offline UI/viewer verification without hardware.

## Quick Install on Samsung Galaxy S25 Ultra (One UI 7 / 8)

1. Download **`R105-OpenCompanion-v2.2.0-arm64.apk`** from [Releases v2.2.0](https://github.com/jcbluenose131/r105-opencompanion-android/releases/tag/v2.2.0) (can upgrade directly over `v2.1.0`; uninstall older versions first only if switching signing keys).
2. Temporarily disable Samsung **Auto Blocker** if prompted (`Settings → Security and privacy → Auto Blocker`), install the APK, and re-enable Auto Blocker afterwards.
3. For long continuous recordings:
   - `Settings → Battery → Background usage limits → Never sleeping apps` → add **R105 OpenCompanion**.
   - Advanced Wi-Fi settings → disable **Switch to mobile data** when connecting manually to `LGR105_*.OSC`.
4. Power on LG-R105 (hold Power 1s), perform a fast mouse-style double-click on **Power + Shutter** together (the blue LED flashes once to confirm Wi-Fi AP is active — no continuous blinking needed), and tap Connect inside the app.

For desktop dual-fisheye MP4 stitching, Spatial Media V2 (`sv3d`/`st3d`) injection, `16:9` / `9:16` / `1:1` reframing, and the zero-install microSD web remote, see the companion desktop project: [`jcbluenose131/r105-revive`](https://github.com/jcbluenose131/r105-revive).

## License & Acknowledgments

Licensed under **GNU General Public License v3.0 (GPL-3.0)**. See [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE).
Adapted OpenGL ES 3.0 360° panorama viewer, Wi-Fi `CompanionDeviceManager` / `NetworkSpecifier` binding, `GPano` XMP injection, and `MediaSaver` patterns from [`simoneluconi/Revive360`](https://github.com/simoneluconi/Revive360) (GPL-3.0). LG-R105 OSC protocol behavior cross-referenced with [`ozenc/LG-R105-Camera-App`](https://github.com/ozenc/LG-R105-Camera-App) and [`RuhanSA079/LGE_R105_Python`](https://github.com/RuhanSA079/LGE_R105_Python).
