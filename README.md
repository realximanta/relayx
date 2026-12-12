# RelayX

An independent Android client for Telegram, with a developer-focused dashboard and extensive local customization. Built with Kotlin, Jetpack Compose and official TDLib. Not affiliated with Telegram.

**Status:** M1 foundation merged; M2 authentication and account management implementation is under review. Messaging is not implemented yet. Do not distribute a functional release until the roadmap acceptance gates pass.

- [Product roadmap](docs/ROADMAP.md)
- [Owner setup and signed releases](docs/SETUP.md)
- [Agent instructions](AGENTS.md)
- [Development prompts](docs/AGENT_PROMPTS.md)

Architecture: backend-free by default; direct Telegram and GitHub connections. No custom telemetry, credential relay or advertising SDK. Respect Telegram's server-side entitlements and required sponsored channel messages.

Official references: [TDLib](https://github.com/tdlib/td), [Telegram API](https://core.telegram.org/api), [API terms](https://core.telegram.org/api/terms).
