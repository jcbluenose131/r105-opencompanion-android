# R105 OpenCompanion

> Native 64-bit (`arm64-v8a`) Android companion app for the discontinued **LG 360 CAM (`LG-R105`)** — designed for modern Android 15 / 16 devices (including **Samsung Galaxy S25 Ultra / One UI 7 & 8**) that can no longer run LG's legacy 32-bit companion app.

## Key Capabilities

- **Pure 64-bit Jetpack Compose App (`minSdk 29`, `targetSdk 35`)**: Zero 32-bit native `.so` binaries; installs natively on Galaxy S25 Ultra without Play Store dependency.
- **Direct Open Spherical Camera (OSC) Control on Port `6624`**:
  - Dual-network `WifiNetworkSpecifier` / `CompanionDeviceManager` support (`LGR105_*.OSC`, default passphrase `00` + last 6 chars) keeps **5G mobile data active** while connected to the camera.
  - Automatic RTC `dateTimeZone` clock synchronization immediately on connect.
  - Full capture controls: 16MP 360° photo, 360° 5.1-channel video recording, EV compensation, 5-second live preview peek (automatically stopped before recording to prevent overheating), optional seam guide overlay, and physical volume-key shutter.
- **20-Minute Anti-Stop Watchdog & Safe Guards**:
  - Configurable auto-split/re-record watchdog (default `19m15s`) before the R105's 20-minute recording limit.
  - Low-battery (`<= 7%`) safe-stop guard to cleanly finalize MP4 headers.
  - `connectedDevice` Foreground Service with lock-screen quick remote notification (`Record/Stop`, `Photo`, `Disconnect`).
- **On-Device OpenGL ES 3.0 360° Viewer & Samsung Gallery Integration**:
  - Smooth spherical pan, pinch-to-zoom, and **Little Planet** stereographic toggle.
  - Verifies/injects `GPano:ProjectionType="equirectangular"` XMP and optional phone GPS EXIF, then saves atomically via `MediaStore` (`IS_PENDING`) into `Pictures/R105_360/` so **Samsung Gallery opens 360° panoramas natively**.
- **Built-in Mock R105 Mode**: Loopback HTTP OSC server (`127.0.0.1`) for offline UI/viewer verification without hardware.

## Quick Install on Samsung Galaxy S25 Ultra (One UI 7 / 8)

1. Download **`R105-OpenCompanion-v1.0.0-arm64.apk`** from [Releases](../../releases).
2. Temporarily disable Samsung **Auto Blocker** if prompted (`Settings → Security and privacy → Auto Blocker`), install the APK, and re-enable Auto Blocker afterwards.
3. For long continuous recordings:
   - `Settings → Battery → Background usage limits → Never sleeping apps` → add **R105 OpenCompanion**.
   - Advanced Wi-Fi settings → disable **Switch to mobile data** when connecting manually to `LGR105_*.OSC`.
4. Power on LG-R105 (hold Power 1s), perform a fast mouse-style double-click on **Power + Shutter** together (the blue LED flashes once to confirm Wi-Fi AP is active — no continuous blinking needed), and tap Connect inside the app.

For desktop dual-fisheye MP4 stitching, Spatial Media V2 (`sv3d`/`st3d`) injection, `16:9` / `9:16` / `1:1` reframing, and the zero-install microSD web remote, see the companion desktop project: [`jcbluenose131/r105-revive`](https://github.com/jcbluenose131/r105-revive).

## License & Acknowledgments

Licensed under **GNU General Public License v3.0 (GPL-3.0)**. See [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE).
Adapted OpenGL ES 3.0 360° panorama viewer, Wi-Fi `CompanionDeviceManager` / `NetworkSpecifier` binding, `GPano` XMP injection, and `MediaSaver` patterns from [`simoneluconi/Revive360`](https://github.com/simoneluconi/Revive360) (GPL-3.0). LG-R105 OSC protocol behavior cross-referenced with [`ozenc/LG-R105-Camera-App`](https://github.com/ozenc/LG-R105-Camera-App) and [`RuhanSA079/LGE_R105_Python`](https://github.com/RuhanSA079/LGE_R105_Python).
