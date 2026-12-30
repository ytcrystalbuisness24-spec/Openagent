# Openagent v1.1.0 Changelog (v4 Autonomous Studio & Unified Plugin Hub)

## Highlights
- **Unified Multi-Agent Plugin Hub (25,000+ Lazy Index):**
  - Integrated marketplace indexers and 1-tap installers (`UnifiedPluginHubScreen`, `UnifiedPluginCatalog`, `PluginInstallerService`, `MarketplaceInitializer`) across **OpenAI Codex CLI**, **Claude Code**, **Google Antigravity (`agy`)**, and **DeepSeek Harness (`dsh`)**.
  - Pre-configures default Codex MCP servers (`openaiDeveloperDocs`, `github`, `context7`, `playwright`) in `~/.codex/config.toml`, Claude marketplaces in `~/.claude/`, Antigravity skills/plugins in `~/.gemini/config/`, and DeepSeek Harness `dshmarket` & MCP registries in `cordis.patch.yml` with zero APK bloat (24h cached index).
- **Claude Code Free Sign-Up & Instant API Key:**
  - Added free account sign-up, Anthropic Console API key creation, and direct inline API key / OpenRouter / Universal Key configuration right inside `ClaudeLoginDialog` & `ClaudeStatusPrompt`.
- **Native `/btw` Side-Questions & `/openagent` Guide:**
  - Ask quick `/btw <question>` queries using the current chat context inside a collapsible floating overlay without polluting main agent history.
- **Openagent v4 Autonomous Studio (`app/src/main/java/ai/antigem/v4/`):**
  1. **Parallel Git Worktree Swarm (`SwarmOrchestrator`):** Isolated worktrees for concurrent Architect, UI, and QA agent execution.
  2. **Self-Healing Mobile-to-APK Build Pipeline (`ApkBuildPipeline`):** Builds Gradle/Flutter/Web or GitHub Actions workflows with up to 3 autonomous agent fix passes.
  3. **Persistent Cross-Session Memory & Local RAG (`AgentMemoryDb`):** SQLite + FTS5/FTS4 knowledge database injecting top-3 relevant memory blocks + Memory Manager UI.
  4. **Jarvis Live Screen Co-Pilot (`JarvisScreenCoPilot`):** Multimodal keyframe analysis for screen-guided troubleshooting.
  5. **Visual Node-Based Workflows & Cron Scheduler (`WorkflowScheduler`):** WorkManager-backed triggers (`Cron`, `GitHub`, `Clipboard`, `App Event`) -> `Agent Prompt` -> `Action`.
  6. **Hybrid Smart Model Router (`SmartModelRouter`):** Routes lightweight/offline tasks locally and heavy coding tasks to cloud CLIs.
- **Prompt Queueing, Connect to PC, Built-In Offline Termux Linux & Ad-Free:**
  - Preserved prompt follow-up queueing across all 5 CLIs, Connect to PC (`ConnectPcScreen`), original CLI names & icons, 100% ad-free UI, and bundled offline Termux Linux inside `Openagent-v1.1.0.apk`.
