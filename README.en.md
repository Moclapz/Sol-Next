# Sol Next

**Beyond Demo Toys: A Production-Grade, Fast & Token-Efficient Open-Source Android AI Agent (`v0.1.0-beta` · First Public Beta)**  
*Android 10–16 Only (HarmonyOS is not supported) · Native Rust 2024 + Kotlin · Jetpack Compose · Material 3*

[![CI](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml/badge.svg)](https://github.com/chongyangzhang92-hub/Sol-Next/actions/workflows/ci.yml)
[![Rust 2024](https://img.shields.io/badge/built%20with-Rust%202024%20%2B%20Kotlin-dea584?style=flat-square&logo=rust&logoColor=white)](https://github.com/chongyangzhang92-hub/Sol-Next)
[![Release](https://img.shields.io/badge/release-v0.1.0--beta%20(Public%20Beta)-2563eb?style=flat-square)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta)
[![License](https://img.shields.io/badge/license-Apache--2.0-059669?style=flat-square)](LICENSE)

[简体中文](README.md) · [Scholarly Homepage](https://chongyangzhang92-hub.github.io/Sol-Next/) · [🔒 Encrypted Paper Portal (Password From Author)](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html) · [Security](SECURITY.md) · [Changelog](CHANGELOG.md)

> [!TIP]
> **Recommended Setup for Full Speed & Best Value**: We recommend the **official direct DeepSeek API** (`https://api.deepseek.com/v1`)—after entering your API key, tap **Fetch Models**, select **Flash** (or **Chat** if Flash is unavailable), and set **thinking intensity to the lowest level**. Public edition ships with zero embedded API keys (pure BYOK).

---

## Acknowledgments — To Every User, Google, and the Pioneer of Virtual-Display Execution

> In everyday life, meaningful systems engineering is quiet and practical: a multi-step phone task that completes swiftly rather than dragging on for a minute, a light API bill that remains sustainable day after day, and a voice readout that falls silent the moment you press a volume key.
>
> **To every real-world user who tested early builds and offered honest feedback: thank you.** We also extend humble gratitude to **Google & the Android / Jetpack Compose / Material 3 open-source ecosystem**, and pay sincere respect to **the author of Mika**, pioneer of background virtual-display mobile execution.
>
> — **Chongyang (重阳)**

---

## 1. Why Most Mobile AI Agents Today Still Feel Like Unusable Toys

Evaluating existing mobile AI agents in real daily usage—beyond edited showcase clips—reveals two persistent flaws shared across most offerings on the market today:

1. **Painfully Slow Execution**: Routine multi-step cross-app tasks frequently drag on for tens of seconds or over a minute, making manual tapping dramatically faster than waiting on the agent;
2. **Prohibitive Token Consumption**: Heavy cloud token burn per step makes everyday repeated usage economically impractical, quickly generating steep API bills.

Because they are **both slow and expensive**, the vast majority of mobile agents on the market remain **novelty demo toys rather than dependable daily tools**.

---

## 2. Sol Next's Decisive Product Advantages (Android 10–16 Only · HarmonyOS Not Supported)

| Dimension | Typical Mobile Agents on the Market | **Sol Next `v0.1.0-beta` (Daily-Driver Grade)** |
| :--- | :--- | :--- |
| **Wall-Clock Speed** | Sluggish; tens of seconds to over a minute for routine cross-app flows | **Rapid Execution**: Unedited **26.2 s** real-device run across 20 cross-app steps (including two human safety approvals); brisk everyday responsiveness |
| **Cloud Token Cost** | Steep token burn per run; unaffordable for frequent daily use | **Ultra-Low Token Cost**: Drastically lowers cloud token expenditure across both novel and everyday tasks |
| **Screen Intrusion** | Locks or hijacks the main screen while running | **Isolated Background Virtual Display**: Completes cross-app tasks quietly in the background without occupying your main display |
| **Voice & Commute UX** | Relies on metered cloud speech APIs with high latency | **Built-in Offline Low-Latency Voice & Readout**: Works without cloud speech APIs, masks sensitive OTPs/cards, and mutes immediately on volume-key press |
| **Safety & Privacy** | Opaque cloud relays or missing high-risk confirmation | **Fail-Closed Human Confirmation + Zero Embedded Keys (BYOK / Local Ollama)**: Native Rust 2024 + Kotlin (zero Python), plus desktop CLI & `stdio` MCP server |

> *Confidentiality Notice: All underlying technical principles, internal methods, and technical roadmaps are archived research notes and are NOT disclosed in this repository or any public promotional material.*

---

## 3. Live On-Device Demo (Auto-Plays Inline · 26.2 s · 20-Step Cross-App Flow)

<div align="center">
  <img src="docs/media/demo/sol-next-demo-preview.gif" alt="Sol Next 26.2s Live On-Device Demo" width="280" />
  <br/>
  <sub>▲ Unaccelerated 26.2 s real Android handset run (20 cross-app steps + 2 human safety confirmations)</sub>
</div>

<details>
<summary>▶ Expand scrubbable HD MP4 player</summary>

https://github.com/user-attachments/assets/4262a5d1-2993-46b8-aebd-5c29f3fddd08

</details>

<sub>Mirrors: [Official Player](https://chongyangzhang92-hub.github.io/Sol-Next/#demos) · [GitHub Release MP4 (760 KB)](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4) · [China CDN MP4](https://webui.67-230-181-51.sslip.io/assets/sol-public/v0.1.0-beta/Sol-Next-v0.1.0-beta-demo.mp4)</sub>

---

## 4. Encrypted Research Paper Portal (Password Required From Original Author)

All viewing paths for the companion research monograph by **Chongyang (重阳)** are **AES-256-GCM encrypted** (**All Rights Reserved**). **You must contact the original author to obtain the decryption password**:
- **Encrypted Online Reader**: [paper.html](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)
- **Request Password From Author**: [`paper/README.md`](paper/README.md) · [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) · [GitHub Issues](https://github.com/chongyangzhang92-hub/Sol-Next/issues)

---

## 5. First Public Beta Release (`v0.1.0-beta`)

- **GitHub Release**: [`v0.1.0-beta`](https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v0.1.0-beta) · [ARM64 APK](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-arm64.apk) · [Universal APK](https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v0.1.0-beta/Sol-Next-v0.1.0-beta-universal.apk)
- **Signing Cert SHA-256**: `d7a6fed0ff42843a20329944f2b1741060048610546df6cf2ad8179cfe335478`
- **ARM64 SHA-256**: `34223166ae4d006c4f23971d30c6c6932917f0bba51bff462c90cf881d1f124f` (`352201275` bytes)
- **Universal SHA-256**: `711dbc34e8028d94d8a59e63c622aedc6eb9615f1f9529ee2042466e963254ab` (`392765319` bytes)

---

## 6. Open Source & Gratitude

**Sol Next** is **100% fully open-sourced** under the [Apache License 2.0](LICENSE) — we warmly **encourage you to download, fork, optimize, build secondary developments upon, and share it widely**, and sincerely hope more developers join in building derivative projects so truly helpful AI benefits everyone (simply keep attribution to **重阳 / Chongyang** per [NOTICE](NOTICE)). Deepest gratitude to everyone who spreads love and kindness.

The companion research paper is archived in encrypted form ([online reader](https://chongyangzhang92-hub.github.io/Sol-Next/paper.html)); readers are warmly welcome to contact the author via [GitHub Discussions](https://github.com/chongyangzhang92-hub/Sol-Next/discussions) for the access password.
