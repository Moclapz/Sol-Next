# Optional Offline On-Device Voice Weights (`sol_neural_voice`)

Official Release APKs from [GitHub Releases](https://github.com/chongyangzhang92-hub/Sol-Next/releases) already bundle all uncompressed zero-copy `mmap` neural voice weights (~295 MB):
- **TEN-VAD (16 ms)** + **GTCRN Denoise**
- **X-ASR 160 ms** Bilingual Streaming ASR (`encoder.int8.onnx` is 148 MB, exceeding GitHub's 100 MB single-file limit)
- **Matcha-TTS 3-Step + Vocos** Fast Streaming TTS (`RTF = 0.066` on ARM64)

When building from source, the app compiles and runs cleanly out of the box without these binary weights (gracefully falling back to system TTS/STT). To bundle the full offline neural voice suite into your local source build, run:

```bash
./scripts/fetch-voice-models.sh
./gradlew :app:assembleDebug
```
