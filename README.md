# KeeMASH Kiosk

[![platform](https://img.shields.io/badge/android-5.0%2B%20(API%2021)-3DDC84)](https://developer.android.com/) [![build](https://img.shields.io/badge/build-no%20Gradle%20(aapt2%20%2B%20d8)-FF6A00)](build.sh) [![license](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

Android kiosk dashboard for the **KeeMASH** smart-home mesh (ESP32-S3 nodes + a PC agent). Designed to run full-screen, 24/7, on an old 1 GB Lenovo tablet (Android 5-era): everything is drawn on a single custom `View`, with reused `Paint` objects and no per-frame allocations.

| Home | L2 · AI contact | Keyboard bridge |
|---|---|---|
| ![Home](docs/home-page.png) | ![L2](docs/l2-page.png) | ![Keyboard](docs/keyboard-page.png) |

## Pages

| # | Page | What it shows |
|---|---|---|
| 1 | **HOME** | smart-home meters: Kheater climate (effective/zone/fallback source), weather strip, 24h graph, mesh **СИСТЕМА** health strip (node0 uptime, children online, routes, worst RTT, stale tags), control tiles with per-tile busy/echo states |
| 2 | **MASH** | PC resource monitor: CPU/RAM/GPU/PCIe meters, thermals, rolling load chart |
| 3 | **MESH** | per-node sensor cards from the mesh root, ACT buttons, two-tap **REBOOT NODE0** |
| 4 | **LOG** | tail of the root's RAM log ring |
| 5 | **ГРАФ** | 24h climate history (persistent ring buffer, survives reboots) |
| 6 | **MASH3** | distributed-compute coordinator status (Pi + hosted providers, budget ledger) |
| 7 | **КАРТА** | live state of every system entry point |
| 8 | **L2** | AI contact with live house context (chat through the PC agent; model picker with a *no-training-models-only* privacy filter; per-request EUR ledger) |
| 9 | **КЛАВ** | wireless keyboard bridge: type on the tablet, text streams into the laptop's focused field; take/replace/clipboard actions |

## Data sources

- **mesh root (node0, HTTPS self-signed)** — `/tasks`, `/sensors`, `/nodes`, `/climate`, `/log`, `/cmd` (commands ack `{"ok":true,"id":N}`; real state arrives later via `/sensors`)
- **PC agent (`:8088`)** — `/api/kiosk` compact poll (~2 s), `/api/weather` proxy (open-meteo, TLS relayed for old stacks), `/api/mash3`, `/api/l2`, `/api/kb` (keyboard bridge: probe, sel, type, key, replace, clip)
- **standalone mode** — with the PC off the app backs off to sparse probes and keeps working from the mesh directly

## Build & install

No Gradle, no Android Studio — a plain `aapt2 → javac → d8 → zipalign → apksigner` pipeline:

```bash
# requirements: Android SDK build-tools (aapt2, d8, zipalign, apksigner) on PATH, JDK 8+
./build.sh                 # -> build/mash-kiosk.apk (dev keystore is generated on first run)
adb install -r build/mash-kiosk.apk
adb shell am start -n com.mash.kiosk/.MainActivity
```

The app is a device-owner candidate: with owner rights it pins itself into lock-task mode (toggleable status bar via the in-app settings, opened by a long-press on the "MASH" title corner).

## Engineering notes

- **Density-robust rail**: the 9-button page rail shrinks adaptively (`railBtnH`) — on a 4/3 dp-scale screen a fixed-height rail overflows and clips the last button off-screen.
- **Per-keystroke streaming**: the keyboard bridge diffs the draft against what the laptop already has and streams only the delta (~30-40 ms per POST on LAN); backspaces are batched as `{"key":"backspace","count":n}`.
- **Wrapped-once chat bubbles**: L2 messages wrap once and cache the line list; re-wrapping every frame was the hot path of `onDraw` on the 1 GB tablet.
- **Freshness-driven UI**: every source keeps its own clock; pages switch to mesh-only content the moment the PC agent stops answering, without any polling threads beyond the two schedulers.

## License

[MIT](LICENSE) © kennet-one. The companion PC agent and ESP32 firmware live in the KeeMASH workspace.
