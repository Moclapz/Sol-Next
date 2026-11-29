# Sol Next — Coding Assistant & Contributor Guide

- **Author**: `重阳 (Chongyang)` (strictly `重阳` / `Chongyang` across all public files).
- **License**: Fully open-sourced under **Sol Next Source-Available License v1.0 (written consent required for derivative works)** (`LICENSE` + `NOTICE`). Secondary development and community extensions are warmly welcomed — please retain attribution to `重阳 (Chongyang)`.
- **Platform Scope**: Android 10–16 (API 29–36) only. HarmonyOS is not supported.
- **Extensibility**: Public plugin & secondary-development SPIs live in `sol-core/src/main/kotlin/ai/sol/next/core/open/SolExtensionSdk.kt`.
- **Release Hardening**: Release builds keep `app/proguard-rules.pro` R8 rules and `rust/sol-kernel/src/shield.rs` integrity utilities active while keeping debug/test builds frictionless.
- **Public Docs & Paper**: Public promotional docs stay focused on product experience (never publish plaintext paper copies; the paper in `paper/sol-next-paper.enc.json` is AES-256-GCM encrypted and unlocked via password from the author).
- **Security**: Never commit API keys, keystores, or plaintext secrets (`0` Python files; pure Rust + Kotlin).
