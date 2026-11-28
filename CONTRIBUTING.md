# Contributing to Sol Next

Thank you for your interest in contributing to **Sol Next**! This project is created and maintained by **Chongyang (重阳)** under the [Apache License 2.0](LICENSE).

## Development Prerequisites

- **JDK 17** (`JAVA_HOME`)
- **Android SDK** (`compileSdk 36`) + **Android NDK `29.0.13846066`** (`ANDROID_HOME`)
- **Rust 2024 Toolchain** with Android cross-compilation targets:
  ```bash
  rustup target add aarch64-linux-android x86_64-linux-android
  ```

## Quick Start & Verification

Before opening a Pull Request, please verify that all Kotlin, Android, and Rust tests pass locally:

```bash
# Run core + Android unit tests and compile Debug APK (zero secrets required)
./gradlew :sol-core:test :app:testDebugUnitTest :app:assembleDebug

# Run zero-dependency Rust 2024 CLI & MCP tests
cargo test && cargo build --release --bins

# Run Rust kernel host unit tests
cargo test --manifest-path rust/sol-kernel/Cargo.toml
```

*(Optional)* To test full offline neural voice weights locally, run `./scripts/fetch-voice-models.sh` before assembling the APK.

## Code Standards & Guardrails

1. **Originality & Licensing**: All contributions must be original work licensed under Apache-2.0. Preserve copyright headers and `NOTICE`.
2. **Zero Secrets**: Never commit API keys, tokens, signing keystores (`*.jks`, `*.keystore`), `sol-models.properties`, or `vault_blob_sealed.rs`.
3. **Zero Python Runtime**: Keep build tooling, kernels, and CLI/MCP strictly in Kotlin and Rust 2024.
4. **Tests First**: Every new engine capability, protocol adapter, or safety guard must ship with deterministic unit tests in `sol-core/src/test` or `app/src/test`.

## Pull Request Process

1. Fork the repository and create a feature branch (`feat/...` or `fix/...`).
2. Keep commits focused with conventional commit prefixes (`feat:`, `fix:`, `perf:`, `docs:`, `test:`).
3. Fill out the Pull Request template clearly including test verification output.
