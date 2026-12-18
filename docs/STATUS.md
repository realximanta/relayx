# M4 — Messaging and media (implementation, Android acceptance pending)

Conversation opens only through its active account session. The thread uses native TDLib history snapshots and updates, supports capability-checked message actions, and renders server-confirmed sending state. Scoped media import, user-initiated microphone recording, private downloads and playback never require broad storage access. Protected material is not exported. Channels/bots are gated on sponsored content that RelayX can render; unsupported formats block the timeline rather than silently hiding required ads.

Standalone verification against the official API 35/Compose classpath and pinned generated TDLib: **7 thread, 19 media and 5 sponsor/privacy JVM tests passed**. Two Compose conversation scenarios are authored, not claimed as device-tested. Real Telegram delivery, attachments/microphone, sponsored impressions on actual channels, and owner-run account switching remain acceptance gates. No live credentials were used.

The M2 Fast CI rerun passed after the matching attested bundle was published. That run covered native reuse, lint, JVM tests, dependency audit and signed-configuration-free debug APK assembly for the M2 hotfix commit. It does not verify these newer M3/M4 commits.

---

# M3 — Chat engine (implementation, Android acceptance pending)

M3 introduces a real TDLib chat directory scoped to each active account, with separate main and archive paging, username/name search, native ordering, unread and mute state, and an inbox with exactly three browse categories. Groups remain reachable through search. Changing accounts discards the previous screen state and closes chat handles tied to that view.

Verified locally against the unmodified generated bindings for the pinned TDLib revision: **18 standalone JVM tests passed** (directory, reducer, controller, and account transport). Four Compose inbox scenarios were added; those have not yet been run on an emulator. Standalone JVM verification is not an Android APK build, a real Telegram login, or device acceptance. The separate M2 hotfix is still a gate for release.

---

# M2 hotfix — authentication cancellation and CI optimization (merged; Fast CI verified)

Base main: ccfe8b77ea6e705ca4fb1c51f9affcbd97fe682c (M2 merged).

## Observed baseline

[Run 48968584730](https://github.com/realximanta/relayx/actions/runs/48968584730): lint, JVM tests, APK assembly and packaged native checks passed; emulator instrumentation failed in uninitializedNativeClientCanBeCancelledWithoutCredentials (AssertionError). The dependency audit was skipped. Logs show cache miss at 11:27:26 UTC and native checksum step at 11:58:42 UTC, about 31m 16s of native setup/build. Owner-reported job duration 37m 50s; run API wall time 38m 10s (includes setup/teardown). The old artifact contains verification reports, not reusable native binaries.

## Hotfix

Fresh uninitialized cancellation uses Close and validates Ok plus the matching Closed update. Existing or potentially initialized accounts wait for native initialization and use LogOut; initialization failure closes without deleting stored data. A persisted initialization marker and two-phase confirmed-removal guard prevent accidental cleanup when a client closes unexpectedly. Native and JVM regression tests retain the original cancellation assertions and add response checking, cleanup and phase coverage.

## CI architecture

Fast CI replaces Android CI; no native compilation or emulator. A separate Native dependencies workflow publishes a durable content-addressed native-only Git branch bundle with matching Java/JNI, licenses, toolchain/source information, manifest and GitHub artifact attestation. Consumers fail quickly if missing/untrusted. Manual Android instrumentation and signed release publishing reuse the same verified native package. Owner-only bootstrap ref is pinned to 90f87d1dbcf750a826857afe669f6b8d92a99c04 and documented in SETUP.md.

## Verification

Initial native publication attempt [48982252481](https://github.com/realximanta/relayx/actions/runs/48982252481) failed in 10 seconds: GHCR denied workflow credentials before compilation. Distribution changed to durable native-only orphan Git branches, with no registry permissions required. No native compilation occurred in that attempt. A subsequent branch-based bootstrap was superseded to correct workflow expression syntax; the native concurrency group cancels the superseded build. Fast CI runs 48982298867 and 48982412310 failed early before the corrected trusted bundle was available; those runs are not successful performance benchmarks.


The matching bundle was later published. The [Fast CI rerun](https://github.com/realximanta/relayx/actions/runs/48982545499) passed native restore, lint, JVM tests, debug APK assembly, native checks and dependency audit. The owner merged PR #3. Device instrumentation, live login, and release acceptance remain separate gates; no release was published.

---

# M2 — Telegram authentication and accounts (merged; historical implementation report)

Implementation uses the existing pinned TDLib Java/JNI integration. Owner-provided build credentials are required to initiate Telegram login; CI remains credential-free. No account login was performed by the developer.

- Phone and country calling codes from TDLib, code and resend, email login, two-step password and recovery via Telegram.
- Per-account UUID directories in no-backup app storage and random database keys encrypted with account-specific Android Keystore AES-GCM keys. The index stores UUIDs, active selection and removal markers, not phone numbers or passwords.
- Native authorization updates are authoritative; account switching does not fabricate success. Logout uses TDLib and waits for Closed before deleting storage and keys. Pending removal is persisted.
- No arbitrary three-account cap. Multiple TDLib clients are retained in the app process; resource usage with many accounts remains to be measured.
- Unsupported states: new-account registration, QR login, passkeys, store purchase, third-party identity tokens and Firebase-specific verification. These are not simulated. Secret chats are disabled until supported. Real server behavior, offline restore and on-device login/logout remain owner acceptance tests.

## Verification status

Added JVM reducer/error/cancellation-gate tests and Android Keystore isolation/restore/cleanup tests, and a native pre-initialization cancellation test. Not yet executed: Android SDK/NDK and emulator are unavailable in the editing environment. Existing Android CI must verify lint, JVM and instrumentation tests, APK checksums, screenshot and dependency audit. Do not merge until results are reviewed. No release, tag or release APK created.

---

# M1 — Android foundation

The foundation is implemented on [PR #1](https://github.com/realximanta/relayx/pull/1). The home screen and library diagnostics work without credentials. Diagnostics calls TDLib for the loaded library version and commit. Authentication and messaging belong to M2 and M3.

| Verification | Observed result |
| --- | --- |
| Gradle | Verified the 8.10.2 distribution SHA-256 against Gradle's published value. Generated the wrapper using that distribution. Wrapper JAR SHA-256 is 2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046. The wrapper launched 8.10.2. |
| Source generation | Generated the official Java API from the locked TDLib checkout. Compiled it with JDK 17 in the tdlib module. |
| App verification | [Hosted run 48965962606](https://github.com/realximanta/relayx/actions/runs/48965962606) passed lint, debug app and instrumentation APK assembly, both packaged native checksums and both JVM tests. On the API 35 x86_64 emulator, both instrumentation tests passed: the packaged TDLib reported its pinned commit and diagnostics survived activity recreation and returned home. Both result XML files report 2 executed, 0 failures, 0 errors. |
| Dependency audit | OSV returned zero findings for 94 resolved release runtime Maven dependencies and both pinned source commits on December 12, 2026. |
| Hosted setup | CI runs 48938673640 and 48938745585 exposed an unavailable sdkmanager and obsolete SDK tools package. The workflow now explicitly installs platform-tools. |
| Native acceptance | Clean local and GitHub source builds produced byte-identical Java bindings and JNI libraries for both ABIs (all six SHA-256 entries matched). Local assembleDebug and assembleDebugAndroidTest passed. Both packaged JNI checksums and 16 KB APK alignment passed. Hosted run 48940199553 built both ABIs, then Maven Central returned HTTP 429. Google’s Central mirror restored dependency resolution. Run 48965962606 passed the emulator tests but failed to capture the screenshot because the test runner had already removed the app. CI now launches the installed debug app and checks the visible home content before capturing it and starting instrumentation. A physical arm64 smoke test is still outstanding. |

Package com.relayx.app, signing environment variables and owner-operated manual release workflow are preserved. Development version 0.1.0 remains a foundation build.
