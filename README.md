<div align="center">

<img src="https://website-eight-lilac-65.vercel.app/logo.png" alt="Openagent Logo" width="112">

# Openagent

### By **Hypron Technologies** (`ai.openagt` · Stable `v1.3.1` · Beta `v3.0.0-beta.1`)

[![Release v1.3.1](https://img.shields.io/badge/Stable-v1.3.1-2563EB?style=for-the-badge)](https://github.com/ytcrystalbuisness24-spec/Openagent/releases/tag/v1.3.1)
[![Beta v3.0.0-beta.1](https://img.shields.io/badge/Beta-v3.0.0--beta.1-7C3AED?style=for-the-badge)](https://github.com/ytcrystalbuisness24-spec/Openagent/releases/tag/v3.0.0-beta.1)
[![Android API 24-36](https://img.shields.io/badge/Android-7.0_to_16+-10B981?style=for-the-badge)](https://website-eight-lilac-65.vercel.app/)
[![License GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-7C3AED?style=for-the-badge)](LICENSE)
[![Zero Ads](https://img.shields.io/badge/Ads-0%25_Ad--Free-00B4D8?style=for-the-badge)](docs/privacy.html)

**An ad-free, on-device Android AI coding studio uniting all 5 original CLI workspaces — Antigravity, Codex, Claude Code, OpenCode, and DeepSeek Harness — plus Jarvis Live, built-in offline Termux Linux, Termux:X11 desktop, Termux:API, Local Browser, and native Connect to PC.**

[Official Website](https://website-eight-lilac-65.vercel.app/) · [Download v1.3.1 APK](https://github.com/ytcrystalbuisness24-spec/Openagent/releases/download/v1.3.1/Openagent-v1.3.1.apk) · [Commands Guide](https://website-eight-lilac-65.vercel.app/commands) · [Privacy Policy](https://website-eight-lilac-65.vercel.app/privacy) · [Terms of Service](https://website-eight-lilac-65.vercel.app/terms)

<br />

<img src="docs/assets/openagent-hero-banner.png" alt="Openagent — 5 AI CLI Workspaces + Termux Linux" width="100%" />

</div>

---

## Live Preview & Visual Tour

> **Watch the Showcase Video:** [Openagent Showcase MP4](https://website-eight-lilac-65.vercel.app/assets/openagent-v130-showcase.mp4)

<p align="center">
  <img src="docs/assets/openagent-features-grid.png" alt="Native Connect to PC & 5 AI CLI Workspaces" width="90%" />
</p>

---

## What's New in v3.0.0-beta.1 (Beta) & v1.3.1 (Stable)

0. **Cross-Platform v3.0.0-beta.1 (Android · Windows · Linux) & Complete Openagent Identity:**
   - **Auto-Detecting Website Downloads:** Automatically detects Windows, Linux, Android ARM64, or Android x86_64 visitors on `website-eight-lilac-65.vercel.app`.
   - **Antigravity Gemini API Key Bridge & Quota Separation:** Directly links **Settings → Custom API Providers** to Antigravity's Keystore-backed `AgyProvider` socket auth, keeping **Google OAuth (5h/7d quota)** separate from **Gemini API Key billing**.
   - **Windows & Linux Fixes:** Fixed `QueueFiles` atomic replacement, NTFS symlink containment, `dsh` `pnpm` `exec format error` (`ENOEXEC`), and unlocked `arm64` + `x86_64` Android support.
   - **Full Openagent Rebranding:** Purged remaining `"AntiGem"` strings across agent prompts, slash commands, Go bridge logs, and Desktop so every AI agent identifies as **Openagent**.

1. **Native Connect to PC & Clean Drawer Navigation:**
   - Restored the clean native Connect to PC experience and pinned **Connect to PC** directly inside the left hamburger drawer right alongside **Mini Apps** and **Accounts**.
   - Removed extra top-level Settings/bridge cards so Openagent keeps its crisp native layout throughout.
2. **DeepSeek Harness (`dsh`) Install Fix:**
   - Upgraded bundled offline Termux toolchain from `nodejs-lts` to **`nodejs` (`>= 24.9.0`)** + **`pnpm`**, with offline `pnpm-latest.tgz` extraction in `install.sh` and resilient offline APT fallback in `cliutil` / `dsh`.
3. **100% Openagent Rebranding Across Prompts & Runtime:**
   - Replaced legacy `"AntiGem"` identifiers across global context prompts, Jarvis skill/MCP instructions, STEM guides, Go bridge webproxy/dsh/term environment variables, and UI labels with **Openagent**.
4. **Custom API Providers + Presets + Hardware Keystore Vault:**
   - One-tap **1-Click Presets** in **Settings → Custom API Providers**: **Gemini API, OpenAI, Anthropic, Groq, NVIDIA NIM, xAI, GitHub Models**, plus **Ollama (Local)** inside Settings only.
   - Injects `OPENAI_API_KEY`, `OPENAI_BASE_URL`, `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`, and `DEEPSEEK_API_KEY` dynamically into Termux PTY sessions, with one-tap **"Clear All API Keys & Reset Local Data"**.
5. **Play Store Compliance & Privacy Hardening:**
   - Clean `Constants.PRIVACY_POLICY_URL` & `TERMS_URL` links in Settings → About, R8-minified Play AAB configuration (`targetSdk 36`), zero ads SDKs, zero `AD_ID`.

---

## Key Capabilities

- **5 Original CLI Workspaces + Jarvis Live:**
  - **Antigravity** (`agy` with Google OAuth + Official Gemini API Key), **Codex** (`codex` + ChatGPT OAuth), **Claude Code** (`claude` + free sign-up & API key), **OpenCode** (`opencode`), and **DeepSeek Harness** (`dsh`).
- **Built-In Offline Termux Linux Environment (0 MB Extra Download):**
  - Bundled Termux rootfs (`bootstrap-aarch64` / `x86_64`) and core toolchain (`bash`, `zsh`, `git`, `python`, `pip`, `nodejs`, `npm`, `pnpm`, `openssh`, `ripgrep`, `curl`, `zip`, `unzip`, `termux-api`, `Termux:X11`).
- **Guest Workspace & Android Keystore AES-256-GCM BYOK:**
  - Starts cleanly in Guest Workspace mode with zero forced cloud login walls.
- **All Platforms & All Devices (Android · Windows · Linux):**
  - **Android:** `arm64-v8a` phones/tablets (`Openagent-v3.0.0-beta.1.apk`), rooted Ubuntu Chroot (`-chroot.apk`), and `x86_64` tablets/Chromebooks/emulators (`-x86_64.apk`).
  - **Windows & Linux Desktop:** Native Compose Desktop app (`Openagent-Desktop` `.zip`/`.msi` for Windows, `.deb`/`.tar.gz` for Linux) + cross-compiled Go Bridge binaries (`windows/amd64`, `windows/arm64`, `linux/amd64`, `linux/arm64`).

---

## License & Support

- **License:** [GNU General Public License v3.0 (GPL-3.0)](LICENSE) · [Attribution Notice](NOTICE)
- **Repository:** [github.com/ytcrystalbuisness24-spec/Openagent](https://github.com/ytcrystalbuisness24-spec/Openagent)
- **Support:** [hyprontech.pvt.ltd@gmail.com](mailto:hyprontech.pvt.ltd@gmail.com)
