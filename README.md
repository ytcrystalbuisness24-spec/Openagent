<div align="center">

<img src="https://website-eight-lilac-65.vercel.app/logo.png" alt="Openagent Logo" width="112">

# Openagent

### By **Hypron Technologies** (`ai.openagt` · `v1.3.0`)

[![Release v1.3.0](https://img.shields.io/badge/Release-v1.3.0-2563EB?style=for-the-badge)](https://github.com/ytcrystalbuisness24-spec/Openagent/releases/tag/v1.3.0)
[![Android API 24-36](https://img.shields.io/badge/Android-7.0_to_16+-10B981?style=for-the-badge)](https://website-eight-lilac-65.vercel.app/)
[![License GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-7C3AED?style=for-the-badge)](LICENSE)
[![Zero Ads](https://img.shields.io/badge/Ads-0%25_Ad--Free-00B4D8?style=for-the-badge)](docs/privacy.html)

**An ad-free, on-device Android AI coding studio uniting all 6 real CLI workspaces — Antigravity, Codex, Claude Code, OpenCode, DeepSeek Harness, and Cursor CLI (`cursor-agent`) — plus Jarvis Live, built-in offline Termux Linux, Termux:X11 desktop, Termux:API, Local Browser, 25k+ Plugin Hub, and Offline Wi-Fi / Bluetooth Connect to PC.**

[Official Website](https://website-eight-lilac-65.vercel.app/) · [Download v1.3.0 APK](https://github.com/ytcrystalbuisness24-spec/Openagent/releases/download/v1.3.0/Openagent-v1.3.0.apk) · [Commands Guide](https://website-eight-lilac-65.vercel.app/commands) · [Privacy Policy](https://website-eight-lilac-65.vercel.app/privacy) · [Terms of Service](https://website-eight-lilac-65.vercel.app/terms)

<br />

<img src="docs/assets/openagent-hero-banner.png" alt="Openagent v1.3.0 — 6 AI CLI Workspaces + Termux Linux" width="100%" />

</div>

---

## Live Preview & Visual Tour

> **Watch the v1.3.0 Showcase Video:** [Openagent v1.3.0 Showcase MP4](https://website-eight-lilac-65.vercel.app/assets/openagent-v130-showcase.mp4)

<p align="center">
  <img src="docs/assets/openagent-cursor-providers.png" alt="Real Cursor CLI + Custom API Providers + Keystore Vault" width="49%" />
  <img src="docs/assets/openagent-features-grid.png" alt="Offline Connect to PC & 25,000+ Multi-Agent Plugin Hub" width="49%" />
</p>

---

## What's New in v1.3.0

1. **100% Real Original Cursor CLI (`cursor-agent`):**
   - Integrated directly into Openagent's unified 6-CLI selector, Chat screen, Settings, and Termux PTY (`$PATH` includes `~/.local/bin`).
   - Install live via `curl https://cursor.com/install -fsS | bash`, authenticate with **Cursor Free/Pro OAuth (`NO_OPEN_BROWSER=1 cursor-agent login` via Chrome Custom Tabs)** or **`CURSOR_API_KEY`**, and stream real ANSI stdout/stderr output inside Openagent.
2. **DeepSeek Harness (`dsh`) Install Fix:**
   - Upgraded bundled offline Termux toolchain from `nodejs-lts` to **`nodejs` (`>= 24.9.0`)** + **`pnpm`**, with offline `pnpm-latest.tgz` extraction in `install.sh` and resilient offline APT fallback in `cliutil` / `dsh`.
3. **Custom API Providers + Presets + Hardware Keystore Vault:**
   - One-tap **1-Click Presets** in **Settings → Custom API Providers**: **Gemini API, OpenAI, Anthropic, Groq, NVIDIA NIM, xAI, GitHub Models**, plus **Ollama (Local)** inside Settings only.
   - Injects `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`, `CURSOR_API_KEY`, and `DEEPSEEK_API_KEY` dynamically into every Termux PTY spawn and CLI session.
   - Includes a one-tap **"Clear All API Keys & Reset Local Data"** action.
4. **Offline Wi-Fi / Hotspot & Bluetooth Connect to PC + 25,000+ Plugin Hub:**
   - Pair Android and desktop locally with QR & 6-digit PIN (`LocalDeviceBridge`, zero internet relay required) and search 25,000+ Codex, Claude Code, Antigravity, OpenCode, DeepSeek, and Cursor skills/MCPs with instant SQLite FTS4 indexing.
5. **Play Store Compliance & Privacy Hardening:**
   - Clean `Constants.PRIVACY_POLICY_URL` & `TERMS_URL` links in Settings → About, R8-minified Play AAB configuration (`targetSdk 36`), zero ads SDKs, zero `AD_ID`.

---

## Key Capabilities

- **6 Real CLI Workspaces + Jarvis Live:**
  - **Antigravity** (`agy` with Google OAuth + Official Gemini API Key), **Codex** (`codex` + ChatGPT OAuth), **Claude Code** (`claude` + free sign-up & API key), **OpenCode** (`opencode`), **DeepSeek Harness** (`dsh`), and **Cursor CLI** (`cursor-agent`).
- **Built-In Offline Termux Linux Environment (0 MB Extra Download):**
  - Bundled Termux rootfs (`bootstrap-aarch64` / `x86_64`) and core toolchain (`bash`, `zsh`, `git`, `python`, `pip`, `nodejs`, `npm`, `pnpm`, `openssh`, `ripgrep`, `curl`, `zip`, `unzip`, `termux-api`, `Termux:X11`).
- **Guest Workspace & Android Keystore AES-256-GCM BYOK:**
  - Starts cleanly in Guest Workspace mode with zero forced cloud login walls.
- **All Android Devices (Android 7.0 – 16+):**
  - Supports `arm64-v8a` and `x86_64`, 16 KB page-size alignment, Android 7–16+ compatibility.

---

## License & Support

- **License:** [GNU General Public License v3.0 (GPL-3.0)](LICENSE) · [Attribution Notice](NOTICE)
- **Repository:** [github.com/ytcrystalbuisness24-spec/Openagent](https://github.com/ytcrystalbuisness24-spec/Openagent)
- **Support:** [hyprontech.pvt.ltd@gmail.com](mailto:hyprontech.pvt.ltd@gmail.com)
