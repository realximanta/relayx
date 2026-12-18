# RelayX: can this build ship?

**Not on the strength of unit tests alone.** A release candidate needs a reviewed commit, passing Android checks on that same code, a physical-device run with owner-controlled accounts, and separate approval to publish. This checklist does not authorize signing with production keys, creating a tag, publishing an APK, or messaging anyone. The canonical numbered milestones are in [ROADMAP.md](ROADMAP.md); the M2 hotfix is not another milestone.

## What counts as evidence?

| Level | What it establishes | What it does not establish |
|---|---|---|
| Source present or compiled | A feature exists; a successful compilation checks its types for that build. | That the APK starts or that Telegram accepts an operation. |
| JVM tests | Reducers, capability checks, file policies and account boundaries behave for the exercised inputs. | Keystore, microphone, permission dialogs, rendering or network delivery on Android. |
| Instrumentation on API 35 x86_64 | The reported scenario executed in an emulator, against its actual APKs. | arm64 startup, low-end device performance or real-account interoperability. |
| Physical device + owner test accounts | The recorded feature worked on that device, OS, build and connection. | Coverage of other devices, private states, all supported chat types or subsequent commits. |

[STATUS.md](STATUS.md) records earlier runs and standalone test results. M1 emulator results or a green M2 hotfix check do not validate the final M3–M8 APK. For each gate record the candidate SHA, CI URL or private test record, APK SHA-256, device/ABI/API, test counts (including skipped), and PASS / FAIL / NOT RUN. Recheck any changed component on the replacement candidate.

## Test the release candidate

Use two accounts you control (A and B), plus Saved Messages or a private test conversation. Sign in locally; never post OTPs, passwords, bot tokens, API hashes, message exports, account IDs or private screenshots to a PR. Synthetic fixtures are sufficient for CI. If a test needs a second account, a server-supplied ad or a permission you don't have, mark it **not run**, not passed.

| Gate | Try this | Required result |
|---|---|---|
| M1: installation and native library | Fresh-install on API 35 x86_64 and physical arm64-v8a; open **Library diagnostics**, rotate and reopen. | App starts on both; reported TDLib revision matches `scripts/native.lock`. Verify minimum API 26 separately before claiming support on it. |
| M2: sign-in, restart, removal | Cancel before credentials; add A and B; switch twice, force-stop, reopen. Log out **one disposable test account only**. | No stuck pending entry; accounts restore independently. The other account stays signed in. The removed account's local profile and private files are no longer accessible. Logout is not a storage reset for all accounts. |
| M3: chat list | Open Bots / Channels / Contacts & Non-contacts; search a group by name; load older rows; compare pinned/unread and archived state to Telegram. Go offline; switch A→B with a search pending. | Groups are discoverable without a fourth tab. Empty, cached and failed states remain distinguishable; no A results appear under B. |
| M4: messages and attachments | Send a unique test message to Saved Messages; verify from another signed-in client. Repeat for reply, permitted edit/delete, forwarding and reactions in a disposable test chat. Pick a small photo or document, cancel once, retry; deny then permit microphone for a test voice note. | Actual server acceptance and delivery are distinguishable from a pending send; no false success offline or extra copy on retry. Denied permissions do not prevent text use. Protected items cannot be exported. No real third-party recipient is needed. |
| M4: channels and bots | Open a channel/bot that actually receives sponsored content. Check labels, visibility, destination preview and reporting controls. | No unlabelled or concealed required ad. Unsupported sponsored formats block the timeline rather than providing an ad-free view. Don't click or report ads merely to exercise tests; verify click/report paths with synthetic tests instead. |
| M5: customization | Change theme/accent/text size/reduced motion; choose default and per-chat wallpapers. Restart, switch accounts, and return to the original chat. Try an emoji shortcut with the optional artwork on/off. | Visual preferences persist as intended; a per-chat or per-account override never appears in another account. Large text remains usable; reduced motion is respected. Shortcuts send the same Unicode regardless of artwork. |
| M6: profiles and links | Open own and visible peer profiles, Saved Messages, privacy and device screens. Use a disposable privacy change only if willing to restore it. Tap a normal link, inspect its displayed destination, cancel, then open a trusted page. | Telegram controls what can be seen and changed. Hidden details stay hidden; permission failures are explicit. Cancel does not navigate. No automatic join, bot start or message send. |
| M6: alerts and developer tools | With alerts initially off, enable for A only; deny/allow Android permission where applicable. Check a public repository without a token. Optional: use one read-only token or your own bot identity check. | No automatic credential collection, cross-account notifications, message text in alerts, persistent token storage or interference with bot delivery. Foreground alerts are **not** process-death/background push. |
| M7: offline, load and cleanup | On a lower-memory physical device: page through a long chat, pick/cancel media, return to latest, switch accounts, toggle airplane mode and reconnect. Repeat 3 times, including one process restart. Record cold launch, visible stalls, app memory and storage size before/after. | No crash, persistent growth across equivalent cycles, stale account rows, pending-send duplication or inaccessible controls. Distinguish TDLib's offline cache from remote search and delivery. Record measured numbers, not an FPS claim from an emulator. |
| M8: evidence and owner decision | Check automated artifacts below and reproduce one full sign-in → inbox → conversation → optional media → restart → logout run. Check TalkBack focus order, large text, rotation and one-handed/back navigation across the same flow. | Every gate has a result for this SHA. No open release blockers, unsupported scope disguised as complete, or sensitive data in artifacts. Record owner decision separately. |

**Known limits to resolve or explicitly defer before launch:** current notifications depend on RelayX running and the selected account; there is no verified process-death push delivery. Developer checks are manual read-only lookups, not continuous GitHub/bot analytics. Unsupported sponsored formats can prevent opening a conversation. The app is not a full replacement for all official Telegram features (including unsupported authorization states and secret chats). Local visual changes never grant server-side Premium entitlements. Do not advertise biometric lock or platform/language parity solely because they appear on the roadmap.

## Verify binaries, dependencies and signing without publishing

1. On the candidate SHA, check **Fast CI** uses the attested native bundle for its exact inputs; no substitution of an unverified cache or rebuilding native code for every Kotlin-only change. Inspect the Gradle wrapper checksum, `scripts/native.lock`, generated bindings, and both JNI payloads. If attestation or restore fails, stop and repair the native gate.
2. Require lint, JVM tests, dependency inventory, a successful audit response, and debug APK assembly. The audit checks resolved release Maven coordinates plus the TDLib/OpenSSL source revisions; “could not contact the service” is not zero findings. Review licenses (including artwork). Compare the final *merged APK manifest* with expected permissions, exported components, cleartext and backup policy; do not use only the source manifest as evidence.
3. Run **Android instrumentation** on the candidate branch/SHA. Confirm the workflow used the candidate, check the per-suite XML for executed, failed, errored and skipped tests, and inspect a synthetic screenshot. Capture only synthetic data. The manual instrumentation workflow and Fast CI are separate gates; a green compilation alone does not satisfy both.
4. Verify the actual candidate APK, using SDK Build Tools 35.0.0. Examples below use a Linux shell with Android SDK configured, after verified `native-dist` has been restored. Change `APK` to the artifact actually being checked.

   ```sh
   APK=app/build/outputs/apk/debug/app-debug.apk
   TOOLS="$ANDROID_HOME/build-tools/35.0.0"
   python3 scripts/check-apk.py "$APK"
   "$TOOLS/zipalign" -c -P 16 -v 4 "$APK"
   "$TOOLS/apksigner" verify --verbose --print-certs "$APK"
   "$TOOLS/aapt" dump badging "$APK"
   "$TOOLS/aapt" dump permissions "$APK"
   sha256sum "$APK"
   ```

   Confirm package `com.relayx.app`, expected version name/code, and exactly `arm64-v8a` and `x86_64` TDLib JNI libraries. Compare APK SHA-256 **and** signing-certificate SHA-256 separately: the first identifies the file, the second identifies the signer. A debug certificate cannot establish production signer continuity.
5. Rehearse release packaging **offline from publication**, using a throwaway signer and non-production test inputs if the rehearsal needs signing. Check that the resulting APK validates against that disposable certificate. Do not use distribution secrets or publish/upload the rehearsal APK. Do not click the publishing workflow to test it. For a real update, compare the final certificate with the known, privately recorded distribution certificate and confirm a higher version code; do not uninstall a real copy to mask an update failure.
6. Only after all required gates are green **and the owner explicitly approves the exact release**, follow [SETUP.md](SETUP.md) step 4. The manual release workflow expects an existing reviewed tag and published release; it is not a draft-build or testing shortcut. Do not rotate keys, generate a tag, upload an APK or alter secrets to clear this checklist.

### Decision record (copy into a private QA note)

    Candidate SHA / APK SHA-256:
    Fast CI / audit run / lint and JVM counts:
    Instrumentation SHA / XML counts / API / ABI:
    Physical arm64 model / Android version / owner acceptance:
    Remaining failures or deferred features:
    Non-publishing signing rehearsal / certificate continuity:
    Decision: BLOCKED / APPROVED FOR SPECIFIED RELEASE by owner on:
