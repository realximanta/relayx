# RelayX

An independent Android client for Telegram, with a developer-focused dashboard and extensive local customization. Built with Kotlin, Jetpack Compose and official TDLib. Not affiliated with Telegram.

**Status:** M1 and M2 merged; M2 cancellation hotfix and CI optimization under review. Messaging is not implemented yet. Do not distribute a functional release until the roadmap acceptance gates pass.

- [Product roadmap](docs/ROADMAP.md)
- [Owner setup and signed releases](docs/SETUP.md)
- [Agent instructions](AGENTS.md)
- [Development prompts](docs/AGENT_PROMPTS.md)

Architecture: backend-free by default; direct Telegram and GitHub connections. No custom telemetry, credential relay or advertising SDK. Respect Telegram's server-side entitlements and required sponsored channel messages.

Official references: [TDLib](https://github.com/tdlib/td), [Telegram API](https://core.telegram.org/api), [API terms](https://core.telegram.org/api/terms).

## Development checks

Routine pushes to main and PRs run Fast CI (no native compilation, no emulator). Native dependencies are pinned, content-addressed and attested in native-only Git refs; see [setup](docs/SETUP.md#3-local-development-and-ci). Android instrumentation is manually dispatched at runtime acceptance gates. Signed release publishing remains owner-controlled. See [status](docs/STATUS.md) for actual verification results.
