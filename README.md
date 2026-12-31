# Yaz

[![Release](https://img.shields.io/github/v/release/sillvrman/yaz?include_prereleases&style=flat-square&color=229ED9)](https://github.com/sillvrman/yaz/releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(arm64)-3DDC84?style=flat-square)](https://github.com/sillvrman/yaz/releases/latest)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen?style=flat-square)](CONTRIBUTING.md)

Fast, privacy-first **Persian & English Speech-to-Text** for Android — with a floating voice button that appears only when a text input is focused, powered by Telegram's **TinyASR** (34 MB offline streaming), **Whisper**, **FastConformer**, and optional **Live / Gemini / Groq** engines.

> **فارسی:** اپلیکیشن سریع و حریم‌خصوصی‌محور تبدیل گفتار به متن (فارسی و انگلیسی) برای اندروید — با حباب شناوری که فقط روی فیلدهای متنی ظاهر می‌شود و پشتیبانی کامل از مدل آفلاین **TinyASR** تلگرام (حجم ۳۴ مگابایت).

---

## Features

- **100% On-Device Streaming (`TinyASR`):** ~34 MB INT4 Zipformer Persian pack (`fa.tzf`) & ~29 MB bilingual English+Persian (`en-fa.tzf`) with built-in Silero VAD, punctuation, and zero cloud calls.
- **More Engines:** FastConformer Persian, Whisper (Turbo / Small / Base via `sherpa-onnx`), System Live, plus optional Gemini & Groq API keys.
- **Smart Floating Mic:** Appears strictly when an editable text input is focused (whether the keyboard is open or closed). Tap for a sleek Nothing OS × Telegram dictation bar, or hold-and-slide to cancel like Telegram voice notes.
- **Zero-Shift Live Transcript:** Fixed-height streaming viewport with smooth auto-scroll so text never jumps while speaking.
- **Pixel × Telegram Adaptive Icon:** Supports Android Material You themed monochrome icons.
- **Privacy & Open Analytics:** Optional, toggleable **Aptabase** integration that **never** sends audio or transcribed text. Set your key in `AppConfig.kt` to enable it.
- **In-App Update Checker:** Checks GitHub Releases directly from `Settings → About → Check for Updates`.

## Download

Grab the latest APK from [GitHub Releases](https://github.com/sillvrman/yaz/releases).

> **Note about Google Play Protect:** Because Yaz is distributed directly via GitHub Releases (not Google Play), Android may show an *"App from unknown source / Play Protect"* warning on install. Tap **More details → Install anyway**. The full source code is open and auditable in this repository.

## Building from Source

1. Install **Android SDK** (API 35) and **JDK 17**.
2. Clone the repository:
   ```bash
   git clone https://github.com/sillvrman/yaz.git
   cd yaz
   ```
3. Build a debug APK (falls back to debug signing automatically if `keystore.properties` is not present):
   ```bash
   ./gradlew assembleDebug
   ```
4. *(Optional)* To rebuild `app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so`, compile [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) for `aarch64-linux-android` with `--features c-api` and link with `app/src/main/cpp/tinyasr_jni.c`.

## Contributing

PRs, issues, and feature requests are welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) to get started.

## Privacy

- All offline models run **100% locally** on your device.
- No audio, transcript text, or personal identifiers are ever collected.
- Anonymous usage analytics (via [Aptabase](https://aptabase.com)) are disabled unless `APTABASE_APP_KEY` is configured and can be toggled off anytime in **Settings → General → Anonymous Analytics**.

## Credits

- [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) & [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr) (Apache-2.0)
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0)

## License

Licensed under the [Apache License 2.0](LICENSE).
