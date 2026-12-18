# Prompts for Codex, Claude and other agents

Use one milestone per session, after the preceding PR is reviewed and merged. Follow the optimized CI policy in AGENTS.md: ordinary changes use Fast CI; native builds occur only for changed native inputs or deliberate package bootstrap; manually dispatch instrumentation once per relevant acceptance gate. Never repeatedly poll running jobs or rebuild native dependencies for Kotlin/UI changes. Missing trusted artifact is a blocker, not a reason to compile in Fast CI. Prepend the common instruction:

> Work in https://github.com/realximanta/relayx. Fetch current main and read AGENTS.md, README.md, docs/ROADMAP.md, docs/SETUP.md and docs/STATUS.md. Implement the requested milestone on a new feature branch, test it, push commits and open a PR. Report actual test counts, CI logs, screenshots and limitations. Never expose secrets, fabricate features or publish releases. Keep package and signing contract. Update STATUS.md and documentation.

## M1 — Foundation and real TDLib
Generate and commit the genuine verified Gradle wrapper. Pin official TDLib commit and build its Java bindings and JNI from matching source for arm64-v8a/x86_64 in reproducible CI; verify library loading on emulator. Add architecture, navigation, launcher icon, theme, typed transport interface, tests and CI cache. No mock login as real functionality. Audit dependency versions and patch known vulnerabilities.

## M2 — Authentication and accounts
Implement TDLib auth updates, phone/code/2FA/other supported auth states, rate-limit and recovery states; never log credentials. Account-specific encrypted database keys and paths, account switching with no arbitrary three-account cap, offline restore and logout cleanup. Tests for state transitions, account isolation, cancellation and process recreation. Owner performs real sign-in testing.

## M3 — Messaging
Implement real TDLib chat sync, the three approved inbox tabs, message paging/search, read/typing status, send/reply/edit/delete/forward/reactions and media/voice attachments via scoped access. Build emoji picker and supported custom emoji, preserve Unicode. Handle offline cache, retry and upload progress; support sponsored channel messages and relevant Telegram API terms. Test actual update ordering, errors and media flows.

## M4 — Profiles, settings and design
Implement Telegram-style contact/non-contact profiles, numeric user ID below name, authorized bio/photos, own profile editing and privacy settings. Deliver smooth animations, accessible UI, global and per-chat wallpaper, custom local themes, licensed iOS-like emoji option, safe in-app browser. Document settings parity and server-only exclusions. Test UI screenshots, privacy and configuration persistence.

## M5 — Developer dashboard and notifications
Implement account-aware background notifications and bot alert filtering, opt-in measurable bot analytics with authorized manual tokens, never take over webhook/polling. Add GitHub read-only authorized repository, workflow and deployment monitoring. Implement secure local token storage, disconnect and errors. No backend unless approved. Test notification deduplication, data isolation, rate limits and permission denial.

## M6 — Production readiness
Audit Telegram API compliance, privacy/permissions, secure session/cache storage, TLS/deep links, dependency vulnerabilities, JNI ABIs, app performance and accessibility. Run full lint/unit/instrumentation tests and verify XML, screenshots and actual device acceptance checklist. Validate signed release workflow in a safe non-publishing test; provide privacy notice and release checklist. Do not tag, release, or publish APK without owner approval.
