<div align="center">
  <img src="docs/media/v020/sol-next-3d-fox-logo.jpg" alt="Sol Next — 3D Research Spirit Fox Brand Emblem" width="112" />
</div>

# Sol Next

**An Open-Source Rust 2024 + Kotlin Mobile AI Agent & Clean-Room On-Device Systems Stack for Android 10–16 (`v0.2.0`)**  
*Android 10–16 Only (HarmonyOS is not supported) · Native Rust 2024 + Kotlin · Jetpack Compose · AGSL 120Hz · Material 3*

[![CI](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml/badge.svg)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![Rust 2024](https://img.shields.io/badge/built%20with-Rust%202024%20%2B%20Kotlin-dea584?style=flat-square&logo=rust&logoColor=white)](https://github.com/chongyangzhang92-hub/Sol-Next)
[![Release](https://img.shields.io/badge/release-v0.2.0--beta-2563eb?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0)
[![Tests](https://img.shields.io/badge/tests-459%2F459%20passing%20%C2%B7%200%20lint-16a34a?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![ARM64 APK](https://img.shields.io/badge/ARM64%20APK-42%20MB%20(-57%20MB)-0284c7?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0)
[![License](https://img.shields.io/badge/license-Source--Available%20(Consent%20Required)-d97706?style=flat-square)](LICENSE)

[简体中文](README.md) · [Homepage](https://chongyangzhang92-hub.github.io/Sol-Next/) · [Live Demo Page](https://chongyangzhang92-hub.github.io/Sol-Next/demo.html) · [🔒 Encrypted Paper Portal (Password From Author)](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html) · [Security](SECURITY.md) · [BYOK Guide](docs/guides/BYOK_SETUP.md) · [Changelog](CHANGELOG.md)

> [!TIP]
> **Recommended Setup for Full Speed & Best Value**: We recommend the **official direct DeepSeek API** (`https://api.deepseek.com/v1`)—after entering your API key, tap **Fetch Models**, select **Flash** (or **Chat** if Flash is unavailable), and set **thinking intensity to the lowest level**. The public edition ships with **zero embedded API keys (pure BYOK)** and also supports OpenAI, Anthropic, Gemini, and local Ollama under *Settings → Model & API Providers*.

---

## `v0.2.0` Live On-Device UI Showcase

<div align="center">
  <img src="docs/media/v020/sol-next-v020-showcase-banner.png" alt="Sol Next v0.2.0 5-Panel Live Android Showcase: Home + 3D Dynamic Island, 3D Pet Gallery, Rust 64-bit Hi-Res EQ, Pure Compose Canvas Offline Map, OKLCH + APCA Optics Themes" width="100%" />
  <br/>
  <sub>▲ Unretouched 5-panel live Android captures from <code>v0.2.0</code>: Home Workspace &amp; 3D Dynamic Island · 3D Living Companion Gallery · Rust 64-bit Hi-Res EQ Console · Pure Compose Canvas Quadtree Map · OKLCH + APCA Optics Theme Studio</sub>
</div>

<br/>

<div align="center">
<table>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v020/01-home-dynamic-island.png" alt="Home Workspace with 3D Strolling Dynamic Island" width="190"/><br/><sub><b>Home &amp; 3D Dynamic Island</b><br/>3D Research Fox &amp; Strolling Pill</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/04-3d-pet-gallery.png" alt="4 Tactile 3D Companions Gallery" width="190"/><br/><sub><b>3D Living Pet Gallery</b><br/>Fox · Capybara · Black Cat · Jellyfish</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/06-hires-64bit-eq.png" alt="Rust 64-bit 10-Band Parametric EQ Console" width="190"/><br/><sub><b>Rust 64-bit Hi-Res EQ</b><br/>10-Band RBJ · BS2B · LUFS Meter</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/07-native-canvas-map.png" alt="Pure Compose Canvas Quadtree Offline Map" width="190"/><br/><sub><b>Pure Canvas Offline Map</b><br/>Zero WebView / Leaflet · 156 POIs</sub></td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v020/08-office-dag-spreadsheet.png" alt="Topological DAG 48-Function Office Spreadsheet" width="190"/><br/><sub><b>DAG Office Spreadsheet</b><br/>48 Excel Functions · WPS Interop</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/09-oklch-optics-themes.png" alt="OKLCH + APCA WCAG 3.0 Optics Theme Studio" width="190"/><br/><sub><b>OKLCH + APCA Themes</b><br/>12 Original Themes · WCAG AAA ≥ 7:1</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/13-sensevoice-pro-asr.png" alt="On-Device SenseVoice-Small Pro ASR & System TTS" width="190"/><br/><sub><b>SenseVoice-Small Pro ASR</b><br/>Rust Fbank/VAD · 155 ms on ARM64</sub></td>
    <td align="center" width="25%"><img src="docs/media/v020/10-battery-kalman.png" alt="1D Kalman Filter Battery Internal Resistance Diagnostics" width="190"/><br/><sub><b>1D Kalman Battery Lab</b><br/>Internal Resistance &amp; Health Trend</sub></td>
  </tr>
</table>
</div>

<details>
<summary>▶ Expand 5 More Real-Device Captures (Expanded Capybara Dynamic Island · 3D Pet Focus Center · Hi-Res 32-bit Player · Bluetooth LDAC/LHDC Monitor · Spatial 3D Liquid-Glass Settings)</summary>

<br/>

<div align="center">
<table>
  <tr>
    <td align="center" width="20%"><img src="docs/media/v020/02-dynamic-island-capybara.png" alt="Expanded 3D Dynamic Island switched to Cloud Capybara" width="155"/><br/><sub><b>Live Island Switch</b><br/>Expanded 3D Capybara</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/03-3d-pet-center.png" alt="3D Living Pet Center Hero with Focus Timer" width="155"/><br/><sub><b>3D Pet Focus Center</b><br/>Spirit Fox · Focus Timer</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/05-hires-audio-player.png" alt="Hi-Res 32-bit Float Media Player" width="155"/><br/><sub><b>Hi-Res 32-bit Player</b><br/>Bit-Perfect USB-C DAC</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/11-bluetooth-hires.png" alt="Bluetooth LDAC / LHDC / aptX Live Codec Monitor" width="155"/><br/><sub><b>Bluetooth Codec Hub</b><br/>LDAC / LHDC / aptX Live</sub></td>
    <td align="center" width="20%"><img src="docs/media/v020/12-spatial-3d-settings.png" alt="VisionOS-Inspired Spatial 3D Liquid-Glass Settings" width="155"/><br/><sub><b>Spatial 3D Settings</b><br/>120Hz AGSL Liquid Glass</sub></td>
  </tr>
</table>
</div>

</details>

---

## Acknowledgments — To Every User, Google, and the Pioneer of Virtual-Display Execution

> In everyday life, meaningful systems engineering is quiet and practical: a multi-step phone task that completes swiftly rather than dragging on for a minute, a light API bill that remains sustainable day after day, and a voice readout that falls silent the moment you press a volume key.
>
> **To every real-world user who tested early builds from `v0.1.0-beta` to `v0.2.0` and offered honest feedback: thank you.** We also extend humble gratitude to **Google & the Android / Jetpack Compose / AGSL / Material 3 open-source ecosystem**, pay sincere respect to **the author of Mika**, pioneer of background virtual-display mobile execution, and thank the global **Rust, Kotlin, ONNX Runtime, and Alibaba SenseVoice** open-source communities.
>
> — **Chongyang (重阳)**

---

## 1. Beyond Demo Toys: Practical Trade-Offs for Daily Android Use

Evaluating mobile AI agents outside curated video clips exposes two recurring pain points:

1. **High Wall-Clock Latency**: Routine cross-app flows often take tens of seconds or over a minute, making manual tapping faster than waiting on the agent;
2. **Unsustainable Cloud Token Burn**: Routing everyday local tasks—spreadsheets, QR decoding, offline maps, audio utilities, diagnostics—through repeated cloud LLM round-trips drives up cost and latency.

**Sol Next** follows a strict systems principle: **execute everything deterministic locally in zero-token native Rust/JVM code; reserve cloud LLMs for genuinely open-ended cross-app planning on an isolated background virtual display.**

| Dimension | Typical Mobile Agents on the Market | **Sol Next `v0.2.0` (Measured Daily-Driver Engineering)** |
| :--- | :--- | :--- |
| **Execution Speed** | Tens of seconds to over a minute for routine cross-app flows | Unedited **26.2 s** real-device run across 20 cross-app steps (including 2 human safety approvals) + **unbounded parallel multi-agent tasks** |
| **Cloud Token Cost** | Steep token burn per run across routine utilities | **54 pure-JVM zero-token offline tools** + **Knowledge-to-Skill compiler**, sharply cutting daily cloud token consumption |
| **Screen Intrusion** | Locks or hijacks the foreground screen while running | **Isolated background virtual display** + tap-to-expand / 1-tap closeable 3D strolling Dynamic Island & pet-synced floating window |
| **Voice & Footprint** | Metered cloud speech APIs or bulky bundled models | Clean-room Rust Fbank/VAD + on-demand **SenseVoice-Small Pro** (**155 ms / 52.6× real-time on ARM64**) + zero-footprint built-in Android TTS, **slimming ARM64 APK from 99 MB to 42 MB (-57 MB)** |
| **Safety & Privacy** | Opaque cloud relays or missing high-risk confirmation | **Fail-closed human confirmation** + **zero embedded keys (BYOK / Local Ollama)** + **E2EE remote desktop coding bridge**, native Rust 2024 + Kotlin (0 Python) |

---

## 2. Task-Handling & Engineering Leap Over `v0.1.0-beta`

| Capability | `v0.1.0-beta` (First Public Beta) | **`v0.2.0` (Current Release)** |
| :--- | :--- | :--- |
| **Parallel Orchestration** | Primarily single-lane sequential task execution | **Unbounded parallel multi-agent tasks** running concurrently without blocking one another |
| **Skill Reuse** | General prompts & built-in actions | **Knowledge-to-Skill compiler** distilling user knowledge & SOPs into reusable low-token skills |
| **Remote Coding Bridge** | Local desktop CLI (`sol-cli`) & `stdio` MCP | Adds **E2EE remote desktop coding bridge** for encrypted phone-to-workstation coding workflows |
| **Zero-Token Offline Tools** | Core local helpers | **54 pure-JVM zero-token offline core tools + 32 original templates** (DAG office suite, offline map, QR, DSP, hardware lab) |
| **Voice Stack & APK Size** | Bundled heavy voice assets (~352 MB; 99 MB ARM64 pre-decoupling) | Self-developed Rust frontend + on-demand SenseVoice-Small Pro + built-in Android TTS default → **42 MB ARM64 APK (-57 MB)** |
| **Automated Verification** | Baseline build & core checks | **459 / 459 automated tests passing** across Rust / `sol-core` / Android `app`, **0 lint errors** |

---

## 3. Clean-Room Self-Developed On-Device Engines & Verified Benchmarks

> [!NOTE]
> **Honest Platform Boundary**: Sol Next retains standard platform runtime foundations (**AndroidX, Jetpack Compose, OkHttp, ML Kit, ONNX Runtime**) rather than reinventing OS primitives. Every domain engine listed below is implemented clean-room in Rust 2024 or Kotlin with **ZERO ZXing, ZERO `sherpa-onnx`, ZERO Leaflet, and ZERO third-party color palettes**. All numbers come from verifiable local or on-device benchmarks.

### Benchmark Summary

| Self-Developed Engine | Core Implementation | Measured Benchmark | Removed External Dependency |
| :--- | :--- | :--- | :--- |
| **64-bit Hi-Res Audio DSP** | Zero-crate Rust 2024 (`hires_audio_dsp.rs`) | **`0.084 ms / 1024-frame @ 192 kHz`** (**63× real-time**)<br/>Flat EQ **THD+N < -100 dB** | Zero third-party Rust audio crates |
| **Rust Acoustic Frontend + SenseVoice Pro** | Rust Kaldi Fbank/LFR/CMVN + Boll VAD + ONNX Runtime | Frontend 10 s audio **`1.491 ms`** (**>6,700× real-time**); VAD **`1.47 µs/frame`**<br/>Live ARM64 **`155 ms`** (`RTF = 0.019`, **52.6× real-time**) | **Zero `sherpa-onnx`**<br/>ARM64 APK **99 MB → 42 MB** |
| **Quadtree Offline Map Engine** | Pure Jetpack Compose Canvas GPU tile pipeline | L1 16 MB + L2 100 MB disk LRU, `z-1..z-3` fallback, 156 offline POIs | **Zero WebView / Zero Leaflet** |
| **ISO/IEC 18004 QR Codec** | Clean-room Kotlin `SolQrEngine` (V1–V40 + RS + BM/Chien/Forney) | **160 / 160 matrices OpenCV cross-verified byte-exact** | **Zero ZXing** |
| **OKLCH + APCA Optics Engine** | Perceptual OKLCH + WCAG 3.0 APCA + AGSL 120Hz shaders | 12 original themes, all 96 palettes pass **APCA `\|Lc\| ≥ 75`** & **WCAG AAA ≥ 7:1** | **Zero third-party palettes** |
| **DAG Office Suite** | Pure Kotlin `SolOpenOfficeEngine` (Kahn + Kosaraju SCC) | **48 real Excel/WPS functions**, 3 native vector chart types + PDF export, 5 original PPT themes | **Zero external office JARs** · WPS interop |

### 3.1 Zero-Dependency Rust 2024 64-bit Hi-Res Audio Engine (`hires_audio_dsp.rs` + `SolHiResAudioPipeline`)
- Written from scratch in Rust 2024 with **zero third-party crates**.
- Full pipeline: `MediaCodec` → 64-bit Double 10-band RBJ Parametric EQ → BS2B headphone crossfeed → M/S stereo width → ITU-R BS.1770-4 LUFS loudness metering → 4× Cubic Hermite oversampled True-Peak Limiter → 24-bit TPDF dither → 1024-pt Radix-2 FFT → WSOLA pitch-preserving time-stretch → `AudioTrack(ENCODING_PCM_FLOAT)` + **Android 14+ Bit-Perfect USB-C DAC negotiation**.
- Measured performance: **`0.084 ms / 1024-frame @ 192 kHz`** (**63× faster than real-time**), flat EQ **THD+N < -100 dB**.

### 3.2 Self-Developed Rust Acoustic Frontend + SenseVoice-Small Pro On-Device ASR (Zero `sherpa-onnx`)
- Zero-dependency Rust 2024 **Kaldi 80-bin Log-Mel Fbank + LFR(7,6) + CMVN** (**`1.491 ms`** for 10 s audio, **>6,700× real-time**) paired with an adaptive **Boll spectral-subtraction VAD** (**`1.47 µs/frame`**).
- Drives Alibaba **SenseVoice-Small INT8** on-demand via standard ONNX Runtime with **5 on-device supercharges**: (1) 75 Hz rumble filter & AGC conditioning, (2) XNNPACK multi-core execution, (3) 650 ms pseudo-streaming partial transcripts, (4) custom hotword corrector, and (5) multimodal emotion → 3D pet state sync.
- Live ARM64 verified: **`155 ms`** (`RTF = 0.019`, **52.6× real-time**). Complemented by **6 BYOK Cloud ASR providers**, Android System ASR fallback, and zero-footprint built-in Android TTS default — **slimming the ARM64 APK from 99 MB down to 42 MB (-57 MB)**.

### 3.3 Pure Compose Canvas Quadtree Offline Map Engine (Zero WebView / Zero Leaflet)
- Native GPU tile renderer built directly on Jetpack Compose `Canvas`.
- L1 16 MB RAM + L2 100 MB disk LRU cache, `z-1..z-3` parent-tile fallback during panning/zooming, and velocity-based tile prefetching.
- Ships with **156 built-in offline landmarks**, WGS-84 ↔ GCJ-02 geodesy, Vincenty ellipsoid distance, Douglas-Peucker polyline simplification, and hardware `ColorMatrix` night navigation mode.

### 3.4 Zero-Dependency ISO/IEC 18004 QR Codec (`SolQrEngine`, Zero ZXing)
- Complete Versions 1–40 encoder/decoder with GF(256) Reed-Solomon error correction and 8-mask N1–N4 penalty scoring.
- Berlekamp-Massey / Chien / Forney error-correcting decoder cross-verified against OpenCV (**160 / 160 matrices byte-exact**), plus styled rounded-module and center-badge rendering.

### 3.5 OKLCH + APCA (WCAG 3.0) Optics Theme Engine + AGSL 120Hz Shaders + Spatial 3D Liquid-Glass UI
- **12 original Sol Next themes** across **96 palettes**, all verified at **APCA `|Lc| ≥ 75`** and **WCAG AAA ≥ 7:1**.
- Linear-light **2700K–6500K Planckian blackbody warmth** eye-care curve.
- Android 13+ `RuntimeShader` AGSL liquid aurora and harmonic shaders at 120Hz, VisionOS-inspired Spatial 3D Liquid-Glass UI, and the **3D Research Spirit Fox** identity.

### 3.6 Topological DAG Office Suite (`SolOpenOfficeEngine` · Zero External JARs · Bidirectional WPS Interop)
- Kahn topological evaluation + Kosaraju SCC cycle detection (`#CIRC!`).
- **48 real Excel/WPS functions** (`XLOOKUP`, `INDEX`/`MATCH`, `IRR`, `NPV`, `SUMIF`, `VLOOKUP`, `PMT`, `STDEV`, etc.).
- **3 native vector chart types** (bar / line / pie) + PDF vector chart export, **5 original PPT themes**, Markdown tables/code blocks/watermarks, and bidirectional WPS compatibility.

### 3.7 3D Living Companions & Strolling Dynamic Island (`灵狐·朔 / 云豚·悠 / 玄猫·墨 / 浮光水母·汐`)
- **8 zero-halo 3D tactile renders** (**341 KB** total), real-time **±22°** 3D perspective touch tilt, and Pixar squash-and-stretch spring physics.
- Strolling 3D Dynamic Island (tap to expand / 1-tap closeable), closeable pet-synced floating window, Muse-style Goals, and Human-in-the-Loop approval guardrails.

### 3.8 Electrochemical Diagnostics, Bluetooth Hi-Res Monitor, Car Casting & 54 Offline Tools
- **1D Kalman Filter** battery internal resistance & health diagnostics.
- Live **Bluetooth LDAC / LHDC / aptX / AAC / SBC** codec inspection.
- Multi-protocol car-display casting.
- **54 pure-JVM zero-token offline core tools** + **32 original templates**.

---

## 4. Live On-Device Demo (Auto-Plays Inline · 26.2 s · 20-Step Cross-App Flow)

<div align="center">
  <img src="docs/media/demo/sol-next-demo-preview.gif" alt="Sol Next 26.2s Live On-Device Demo" width="280" />
  <br/>
  <sub>▲ Unaccelerated 26.2 s real Android handset run (20 cross-app steps + 2 human safety confirmations)</sub>
</div>

<details>
<summary>▶ Expand scrubbable HD MP4 player</summary>

https://github.com/user-attachments/assets/4262a5d1-2993-46b8-aebd-5c29f3fddd08

</details>

<sub>Mirrors: [Official Player](https://chongyangzhang92-hub.github.io/Sol-Next/demo.html) · [GitHub Release MP4 (760 KB)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4) · [China CDN MP4](https://webui.67-230-181-51.sslip.io/assets/sol-public/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4)</sub>

<div align="center">
<table>
  <tr>
    <td align="center" width="25%"><img src="docs/media/v930/final_06_light_expanded_pip.png" alt="Background Virtual Display" width="180"/><br/><sub>Background Virtual Display</sub></td>
    <td align="center" width="25%"><img src="docs/media/v931/volume_key_instant_stop.png" alt="Volume-Key Instant Mute" width="180"/><br/><sub>Hands-Free Readout · Instant Mute</sub></td>
    <td align="center" width="25%"><img src="docs/media/v920/05-ai-call-dial.png" alt="Offline Voice & AI Call" width="180"/><br/><sub>Offline Voice &amp; AI Call Assist</sub></td>
    <td align="center" width="25%"><img src="docs/media/v940/03_quick_model_switch.png" alt="Model & Gateway Studio" width="180"/><br/><sub>One-Tap Model Switching</sub></td>
  </tr>
</table>
</div>

---

## 5. Encrypted Research Paper Portal (Password Required From Original Author)

All viewing paths for the companion research monograph by **Chongyang (重阳)** are **AES-256-GCM encrypted** (**All Rights Reserved**). **Please contact the original author to request the decryption password**:
- **Encrypted Online Reader**: [paper.html](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)
- **Request Password From Author**: [`paper/README.md`](paper/README.md) · Email `chongyangzhang92@gmail.com` · [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) · [GitHub Issues](https://github.com/chongyangzhang92-hub/Sol-Next/issues)

---

## 6. Release Download & Verification (`v0.2.0`)

- **Platform Support**: **Android 10–16 (API 29–36) only** (**HarmonyOS is not supported**).
- **Latest GitHub Release**: [`v0.2.0`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.2.0) (ARM64 APK slimmed to **42 MB** with on-demand SenseVoice-Small Pro download; zero embedded API keys).
- **Signing Cert SHA-256**: `d7a6fed0ff42843a20329944f2b1741060048610546df6cf2ad8179cfe335478`
- **ARM64 SHA-256 (`Sol-Next-v0.2.0-arm64.apk`, 43,624,801 bytes · ~41.6 MB)**: `d07b7f1707dfdbe1d71e4b7c9fdcc695563411c5dd7ee10334f857587f558dba`
- **Universal SHA-256 (`Sol-Next-v0.2.0-universal.apk`, 76,479,129 bytes · ~72.9 MB)**: `52dc3fd512eae671473d1d1057119b01eeff370bc8c4a5717096009be84eace1`

<details>
<summary>▶ Archived v0.1.0-beta Checksums</summary>

- **GitHub Release**: [`v0.1.0-beta`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta)
- **ARM64 SHA-256**: `34223166ae4d006c4f23971d30c6c6932917f0bba51bff462c90cf881d1f124f` (`352201275` bytes)
- **Universal SHA-256**: `711dbc34e8028d94d8a59e63c622aedc6eb9615f1f9529ee2042466e963254ab` (`392765319` bytes)

</details>

---

## 7. Open Source & Gratitude

**Sol Next** is published under the [Sol Next Source-Available License v1.0](LICENSE) (All Rights Reserved): **personal non-commercial use, official build installation, and reading/studying the source code are free and welcome**; however, **any secondary/derivative development, modification, redistribution, integration, or commercial use strictly requires prior written consent from the author 重阳 (Chongyang)** (contact `chongyangzhang92@gmail.com` or [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions), and retain attribution per [NOTICE](NOTICE)). Deepest gratitude to everyone who respects original authorship and builds with goodwill.

The companion research paper is archived in encrypted form ([online reader](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)); readers are welcome to contact the author via `chongyangzhang92@gmail.com` or [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) for the access password.
