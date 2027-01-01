# Yazdum

[![Release](https://img.shields.io/github/v/release/mehrovich/yaz?include_prereleases&style=flat-square&color=38BDF8)](https://github.com/mehrovich/yaz/releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue?style=flat-square)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(arm64)-3DDC84?style=flat-square)](https://github.com/mehrovich/yaz/releases/latest)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen?style=flat-square)](CONTRIBUTING.md)

Fast, privacy-first **Persian & English Speech-to-Text** for Android & Desktop — with a minimal floating dictation dock that appears only when a text input is focused, powered by Telegram's **TinyASR** (34 MB offline streaming), **Whisper**, **FastConformer**, and optional **Live / Gemini / Groq** engines.

> **فارسی:** اپلیکیشن سریع و حریم‌خصوصی‌محور تبدیل گفتار به متن (فارسی و انگلیسی) برای اندروید و دسکتاپ — با داک شناور مینیمال که فقط روی فیلدهای متنی ظاهر می‌شود، بدون هیچ‌گونه ردیابی و با پشتیبانی کامل از مدل آفلاین **TinyASR** تلگرام (حجم ۳۴ مگابایت).

---

## Features

- **100% On-Device Streaming (`TinyASR`):** ~34 MB INT4 Zipformer Persian pack (`fa.tzf`) & ~29 MB bilingual English+Persian (`en-fa.tzf`) with built-in Silero VAD, punctuation, and zero cloud calls.
- **More Engines:** FastConformer Persian, Whisper (Turbo / Small / Base via `sherpa-onnx`), System Live, plus optional Gemini & Groq API keys.
- **Minimal Floating Slim Dock:** Appears strictly when an editable text input is focused, with an auto-scrolling transcript bubble and sleek pill controls.
- **Zero-Shift Live Transcript:** Smooth auto-scroll viewport with direct inline editing and Continue/Append recording.
- **Zero Tracking:** Completely free of analytics, telemetry, or third-party tracking SDKs.
- **In-App Update Checker:** Checks GitHub Releases directly from `Settings → About → Check for Updates`.

## Download

Grab the latest APK from [GitHub Releases](https://github.com/mehrovich/yaz/releases).

> **Note about Google Play Protect:** Because Yazdum is distributed directly via GitHub Releases (not Google Play), Android may show an *"App from unknown source / Play Protect"* warning on install. Tap **More details → Install anyway**. The full source code is open and auditable in this repository.

## Building from Source

1. Install **Android SDK** (API 35) and **JDK 17**.
2. Clone the repository:
   ```bash
   git clone https://github.com/mehrovich/yaz.git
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
- No audio, transcript text, usage telemetry, or personal identifiers are ever collected or sent anywhere.

## Credits

- [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) & [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr) (Apache-2.0)
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0)

## License

Licensed under the [Apache License 2.0](LICENSE).
