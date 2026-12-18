# <img src="docs/media/hero.svg" width="100%" alt="RelayX · Independent Telegram client for Android">

Switch Telegram accounts without mixing their inboxes. Pick a wallpaper for one conversation without changing the rest. RelayX is a native Android client built with Kotlin, Jetpack Compose, and the official [TDLib](https://github.com/tdlib/td). It connects directly to Telegram; there’s no RelayX server between you and your chats.

**Development preview.** Live sign-in and media delivery still need testing on a physical device. [What’s been verified →](docs/STATUS.md)

## A look inside

<picture>
  <source media="(prefers-reduced-motion: no-preference)" srcset="docs/media/tour.gif">
  <img src="docs/media/tour-still.png" width="100%" alt="Illustrated tour of the RelayX inbox, messaging, and appearance controls">
</picture>

An illustrated tour with sample content, not a recording of a live account. **[Watch the MP4](docs/media/relayx-tour.mp4)** · [View the still](docs/media/tour-still.png)

![Accounts: separate inboxes for each account](docs/media/cards-accounts.svg)

Switch accounts to see that account’s chats, unread counts, and archive. Browse bots, channels, and contacts, or search for a group by name.

![Messaging: conversations and media](docs/media/cards-messaging.svg)

Send a photo, document, or voice note from a conversation. When you lose your connection, you can still read history that’s already cached on your phone.

![Appearance: make each chat your own](docs/media/cards-appearance.svg)

Give one chat its own wallpaper. Change the app’s accent, text size, and theme, or turn on reduced motion. Emoji shortcuts send ordinary Unicode, regardless of the artwork you choose.

## Privacy and limits

- Links show their destination before opening. GitHub and bot checks are optional, manual, and read-only.
- There’s no custom telemetry or advertising SDK. RelayX still respects Telegram’s sponsored messages and Premium restrictions. If a sponsored format can’t be displayed, use the official client for that chat.
- Alerts require RelayX to be running. They aren’t background push notifications.

## Build and verify

Start with the **[setup guide](docs/SETUP.md)** for JDK 17, the Android SDK, and your own Telegram app credentials. Fast CI verifies the native TDLib bundle against its pinned inputs. A green build isn’t a signed release: publishing is manual and follows the [release checklist](docs/RELEASE_READINESS.md).

[Roadmap](docs/ROADMAP.md) · [CI evidence](docs/CI-EVIDENCE.md) · [Contributor instructions](AGENTS.md) · [Development prompts](docs/AGENT_PROMPTS.md)

<sub>Independent project. Not affiliated with Telegram. Built on the [Telegram API](https://core.telegram.org/api) under its [terms of service](https://core.telegram.org/api/terms).</sub>
