# Vox STT

Fast, privacy-first **Persian & English Speech-to-Text** for Android — with a floating voice button that appears only when a text input is focused, powered by Telegram's **TinyASR** (34 MB offline streaming), **Whisper**, **FastConformer**, and optional **Live / Gemini / Groq** engines.

> **فارسی:** اپلیکیشن سریع و حریم‌خصوصی‌محور تبدیل گفتار به متن (فارسی و انگلیسی) برای اندروید — با حباب شناوری که فقط روی فیلدهای متنی ظاهر می‌شود و پشتیبانی کامل از مدل آفلاین **TinyASR** تلگرام (حجم ۳۴ مگابایت).

---

## Features

- **100% On-Device Streaming (`TinyASR`):** ~34 MB INT4 Zipformer Persian pack (`fa.tzf`) & ~29 MB bilingual English+Persian (`en-fa.tzf`) with built-in Silero VAD, punctuation, and zero cloud calls.
- **More Engines:** FastConformer Persian, Whisper (Turbo / Small / Base via `sherpa-onnx`), System Live, plus optional Gemini & Groq API keys.
- **Smart Floating Mic:** Appears strictly when an editable text input is focused (whether the keyboard is open or closed). Tap for a sleek Nothing OS × Telegram dictation bar, or hold-and-slide to cancel like Telegram voice notes.
- **Zero-Shift Live Transcript:** Fixed-height streaming viewport with smooth auto-scroll so text never jumps while speaking.
- **Privacy & Open Analytics:** Optional, toggleable **Aptabase** integration that **never** sends audio or transcribed text. Set your key in `AppConfig.kt` to enable it.
- **In-App Update Checker:** Checks GitHub Releases directly from `Settings → About → Check for Updates`.

## Building from Source

1. Install **Android SDK** (API 35) and **JDK 17**.
2. Clone the repository:
   ```bash
   git clone https://github.com/sillvrman/vox-stt.git
   cd vox-stt
   ```
3. Build a debug or release APK (falls back to debug signing if `keystore.properties` is not present):
   ```bash
   ./gradlew assembleDebug
   ```
4. *(Optional)* To rebuild `app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so`, compile [`dkaraush/tinyasr`](https://github.com/dkaraush/tinyasr) for `aarch64-linux-android` with `--features c-api` and link with `app/src/main/cpp/tinyasr_jni.c`.

## Privacy

- All offline models run **100% locally** on your device.
- No audio, transcript text, or personal identifiers are ever collected.
- Anonymous usage analytics (via [Aptabase](https://aptabase.com)) are disabled unless `APTABASE_APP_KEY` is configured and can be toggled off anytime in **Settings → General → Anonymous Analytics**.

## Credits

- [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) & [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr) (Apache-2.0)
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0)

## License

Licensed under the [Apache License 2.0](LICENSE).
