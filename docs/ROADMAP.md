# Product specification and roadmap

RelayX is an independent, native Android Telegram client with a developer dashboard. Default architecture: direct official TDLib connection; no RelayX backend. Kotlin, Compose Material 3, coroutines/Flow, account-isolated storage, Android Keystore, Room only for app-owned data and DataStore for preferences. Use a pinned, reproducible official TDLib build (generated Java bindings and matching JNI for arm64-v8a and x86_64; consider armeabi-v7a after testing). No invented Maven coordinates or fake native integration.

## Scope
- Authentication: phone number, supported login code delivery, 2FA, session management, multiple accounts without an arbitrary client cap; respect server limits and test isolation.
- Exactly three top-level inbox folders: Bots, Channels, Contacts & Non-contacts (private user chats); group access via search/deep links or a clearly documented secondary route, pending owner review. No silent loss of conversations.
- Messaging: native-feeling composer with emoji picker, typing indicators, attachment sheet, text, formatting, replies, edit/delete, forwards, reactions, photos, videos, files, voice notes, permissions, progress, retries, read state, and supported stickers/custom emoji.
- Profiles: Telegram-style photo gallery, name, username, permitted bio and numeric user ID below name; only data the authenticated account is authorized to see. Own profile editing, privacy settings and session controls.
- UI: animated navigation, fast global search, app/chats wallpapers (global and per-chat), themes, icons, font/size and local notification customization. Use licensed emoji artwork for iOS-like appearance; do not redistribute proprietary Apple assets without permission. Preserve Unicode/emoji sequences and custom emoji entities.
- Free local enhancements, no paid RelayX tier. Never fake premium status, bypass server entitlements, hide required sponsored channel messages, interfere with read receipts or other Telegram API terms. Display server-rejected features accurately.
- Offline: TDLib cache, bounded media cache, explicit download controls and offline state, secure deletion at logout. Notifications: supported push integration with correct background delivery, account identity, mute preferences, deduplication and Android notification permission; clearly disclose any optional push provider.
- Developer dashboard: bot conversations and notification history, local alert categorization, opt-in analytics based on actual data, Bot API reachability only for manually connected owner-authorized tokens (no getUpdates/webhook takeover), GitHub repositories/workflows/deployments using user-authorized read-only credentials. No fabricated metrics. No Render dependency unless separately approved.
- Browser: in-app link opening via hardened Custom Tabs or isolated WebView, safe schemes, no token or credential injection, external browser choice. 
- Settings: parity matrix against supported Telegram options (account, notifications, privacy/security, chat appearance, data/storage, devices, language, accessibility); do not promise server-only features or copy proprietary assets.
- Security: per-account encrypted TDLib database keys via Android Keystore, app-private files, no logs/analytics of OTPs, 2FA passwords, tokens or message content; no cloud backup of sessions. Biometric lock, safe intent/deep-link routing, no broad permissions. Bot/GitHub credentials added locally by explicit consent.

## Milestones
M1: reproducible Gradle wrapper and official native TDLib build, architecture, branding, navigation, CI and JNI smoke tests.
M2: real Telegram authorization state machine, error handling, 2FA, multiple account isolation and logout, test credentials supplied by owner only.
M3: real chat folders, message timeline/composer, attachments/emoji/reactions, search, paging and offline operation; channel compliance.
M4: profiles and own account editing, settings parity matrix, wallpaper, themes, accessible animated UI and safe browser.
M5: notification delivery and bot alert inbox, analytics, GitHub dashboard and credential handling. No third-party backend by default.
M6: end-to-end security, emulator/device QA, accessibility/performance, dependency scan, signed APK workflow verification, privacy notice and owner approval before public release.

See AGENTS.md for acceptance gates. Release tags are manually created by the owner only.
