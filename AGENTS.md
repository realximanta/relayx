# RelayX agent instructions

Read README.md, docs/ROADMAP.md, docs/SETUP.md and docs/AGENT_PROMPTS.md before changing code. Inspect current main and active PRs. Work one milestone per feature branch; open a PR and report actual CI results, test counts, screenshots and blockers. Do not invent tests, fake data, claim successful builds or use unverified dependencies. Maintain docs/STATUS.md after each milestone. Preserve package com.relayx.app and signing contract unless the owner approves a change.

Use native Kotlin/Compose, structured concurrency, official TDLib pinned to a reviewed commit, matching generated bindings and JNI libraries. Verify compatibility, artifact provenance and checksums. Never implement Telegram auth by asking users to forward codes or by routing credentials through a custom backend. No credential, session, signing material or real personal message content in Git, screenshots or logs. Tests use synthetic data; real account acceptance tests are owner-operated.

Follow https://core.telegram.org/api/terms including privacy, independent branding, required sponsored channel messages and server-enforced entitlements. Use licensed assets. Do not bypass premium or server controls. No custom analytics or ads SDK. Direct user consent for GitHub/bot connections, least privilege, and never interfere with existing bot delivery.

Run Fast CI for routine changes and manually dispatch relevant instrumentation at milestone acceptance; fix real failures, document skipped tests and verify XML. Verify all ABI binaries, permissions and release signing workflow before release. Do not create releases, tags, change secrets, rotate signing keys or publish APKs without explicit owner approval. The initial screen is deliberately nonfunctional: replace it with real tested functionality milestone by milestone.

## Development and CI policy (M2 hotfix onward)

- Fast CI is the ordinary push-to-main and pull-request gate: lint, all JVM tests, debug APK compilation, native payload verification and dependency audit. Never build native source or boot an emulator on ordinary commits. Cancel superseded Fast CI runs.
- Native dependencies is the only workflow allowed to compile native source. Run it when the native identity changes or manually when the trusted package is missing. Publish an attested native archive to native-only Git refs (not a GitHub Release or Git tag). No pull-request publisher. The initial owner-pushed hotfix commit is explicitly pinned and trusted for bootstrap only; subsequent native changes must be reviewed and published from main.
- Android instrumentation is manual only. Run once on a meaningful milestone candidate or when native/Android runtime behavior changes; inspect XML and screenshots, not just a green badge. Do not remove or weaken tests. Do not repeatedly poll or rerun while a job is running.
- Native consumers must verify the exact content identity, GitHub build provenance, file checksums and architectures. Missing or untrusted package = fail fast; never silently rebuild or use third-party binaries.
- Signed APK publishing remains owner-dispatched on main for an existing reviewed version tag. Do not create tags or releases, merge, publish an APK, change secrets or sign without explicit approval.
- Report real run durations and results only. Warm-cache target is 2–5 minutes Fast CI and 3–7 minutes instrumentation; cold setup/network can exceed these targets. A failed audit must remain visible independently of emulator outcomes.
