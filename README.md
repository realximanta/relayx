# RelayX

An independent Android client for Telegram, with a developer-focused dashboard and extensive local customization. Built with Kotlin, Jetpack Compose and official TDLib. Not affiliated with Telegram.

**Status:** Development preview. RelayX includes account-scoped chats, messaging and media, and local customization. Do not distribute a release until the automated and owner-device acceptance gates pass.

- [Product roadmap](docs/ROADMAP.md)
- [Owner setup and signed releases](docs/SETUP.md)
- [Agent instructions](AGENTS.md)
- [Development prompts](docs/AGENT_PROMPTS.md)
- [Release readiness checklist](docs/RELEASE_READINESS.md)

Architecture: backend-free by default; direct Telegram and GitHub connections. No custom telemetry, credential relay or advertising SDK. Respect Telegram's server-side entitlements and required sponsored channel messages.

Official references: [TDLib](https://github.com/tdlib/td), [Telegram API](https://core.telegram.org/api), [API terms](https://core.telegram.org/api/terms).
