# Verification before a release

**Fast CI** runs on pull requests and main pushes, without production account or signing credentials. It restores the pinned, attested native bundle; audits dependencies; runs lint and JVM tests; checks that actual JUnit XML contains the critical suites; assembles the debug APK; and verifies both JNI libraries. A passing branch build is not a device test.

**Android instrumentation** is manual so ordinary pull requests do not wait for emulator setup. On GitHub open **Actions → Android instrumentation → Run workflow**, choose the test branch, and run it. The workflow starts a clean API 35 x86_64 emulator, launches the debug app, and executes the connected suite. The results gate rejects empty, skipped, failed, malformed, or missing required suite results. The screenshot is of a fresh signed-out installation only. No production chat, account, signing material, or secret is needed here.

The result checker can also run locally after Gradle tests:

    python3 scripts/qa/verify_results.py jvm app/build/test-results/testDebugUnitTest
    python3 scripts/qa/verify_results.py device app/build/outputs/androidTest-results/connected

For a **release candidate**, first merge reviewed changes with the owner's approval. Record the exact commit on main. Confirm a successful Fast CI push run for it and manually run Android instrumentation on main while that commit is still current. Record the run links and finish owner-operated acceptance on a physical device. If main moves, verify the new candidate or intentionally use a previously verified commit; passing checks on a feature branch or a different SHA do not authorize a release.

Building/signing a public APK is a separate, owner-approved operation. The existing manual release workflow only accepts an already-published semantic-version tag on reviewed main history, checks that each of the two workflow runs passed on the exact tag commit, and then accesses the signing inputs. Missing verification blocks signing; rerun the failed check or test a new candidate rather than bypass it. A green automated check does not grant permission to publish and is not evidence of a real Telegram sign-in.
