# Contributing to Yaz

Thank you for your interest in contributing to **Yaz**! Contributions, bug reports, translations, and feature ideas are all welcome.

## How to Contribute

1. **Fork** the repository on GitHub.
2. **Clone** your fork:
   ```bash
   git clone https://github.com/<your-username>/yaz.git
   cd yaz
   ```
3. **Create a branch** for your change:
   ```bash
   git checkout -b feat/your-feature-name
   ```
4. **Build & test locally** (Android SDK API 35, JDK 17):
   ```bash
   ./gradlew assembleDebug
   ```
   > Note: `release.jks` and `keystore.properties` are not committed. Debug signing is used automatically if they are absent.
5. **Commit and push** your branch:
   ```bash
   git commit -m "feat: short description of change"
   git push origin feat/your-feature-name
   ```
6. **Open a Pull Request** against `main` with a clear description and screenshots if the UI changed.

## Guidelines

- Keep PRs focused and small.
- Respect user privacy: never log or transmit audio or transcript text.
- Match the existing **Nothing OS × Telegram** matte monochrome UI aesthetic.
- For UI changes, test on a physical Android device when possible.

## Reporting Bugs

Please open an issue using the **Bug Report** template and include your device model, Android version, active engine (`TinyFA`, `FastFA`, `Live`, etc.), and steps to reproduce.
