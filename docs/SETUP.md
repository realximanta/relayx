# Owner setup (Windows PowerShell)

## 1. Telegram app credentials

Open https://my.telegram.org, sign in to your own Telegram account, choose API development tools and create an application named RelayX (Android platform if available). Record the API ID and API hash. Use your own application credentials, not another client's. See https://core.telegram.org/api/obtaining_api_id.

In GitHub: Settings > Secrets and variables > Actions. Under Variables add TELEGRAM_API_ID (positive integer). Under Secrets add TELEGRAM_API_HASH (32 hex characters). Do not paste either into code or commit local properties. The API hash is embedded in the client APK by necessity and can be extracted; Actions secrets protect the build input, not the distributed binary. Never embed bot tokens, GitHub tokens or session credentials in an APK.

## 2. Generate a release keystore manually

Install JDK 17 and open PowerShell. Run outside the repository:

    $dir = Join-Path $env:USERPROFILE 'RelayXSigning'
    New-Item -ItemType Directory -Force $dir | Out-Null
    $key = Join-Path $dir 'relayx-release.jks'
    keytool -genkeypair -v -keystore $key -storetype JKS -alias relayx -keyalg RSA -keysize 3072 -validity 10000
    keytool -list -v -keystore $key -alias relayx
    [Convert]::ToBase64String([IO.File]::ReadAllBytes($key)) | Set-Clipboard

Enter strong passwords when prompted. If keytool is missing, add JDK bin to PATH or invoke it via $env:JAVA_HOME. Do not overwrite an existing key. Back up the original JKS and passwords securely; future updates need the same key. Base64 is NOT encryption.

Create these four repository Actions secrets:
- RELAYX_KEYSTORE_BASE64: paste the clipboard value
- RELAYX_KEYSTORE_PASSWORD: keystore password
- RELAYX_KEY_ALIAS: relayx (or the alias chosen)
- RELAYX_KEY_PASSWORD: private key password

Clear clipboard after adding the Base64 value: Set-Clipboard -Value ''. Never commit the keystore or Base64 file.

## 3. Local development and CI

Use JDK 17, Android SDK platform 35, build-tools 35.0.0 and the committed Gradle 8.10.2 wrapper. Native dependencies are published as a native archive in the same repository at refs/heads/native-bundles/<content-sha256> under a SHA-256 content version, calculated by scripts/native-id.sh from native.lock, the source build script, identity and verification scripts and the native build workflow. Application Kotlin/UI changes do not change it. No Git tag or app release is created by native publication.

### Native retrieval (Linux/WSL)

Install Git and a current GitHub CLI with attestation verification support. Authenticate with a GitHub token, without committing it. From the repository root:

    export GH_TOKEN="$(gh auth token)"
    bash scripts/restore-native.sh
    ./gradlew :app:lintDebug :app:testDebugUnitTest :app:assembleDebug :app:writeAuditInventory
    python3 scripts/audit.py app/build/audit/runtime.tsv

The restore script downloads the exact native archive version, verifies GitHub-hosted build provenance from the repository's native-build workflow, checks the pinned input manifest, per-file SHA-256, ELF machine type and 16 KiB LOAD alignment. It refuses missing/mismatched/untrusted bundles. For Android Studio on Windows copy the complete verified native-dist directory from WSL to the checkout and use gradlew.bat. Never download random TDLib binaries. Each version is a separate orphan branch containing a split archive (40 MiB parts) and metadata, retained independently of Actions artifact/cache expiry. Keep required refs; never force-push or delete them. Public repository reads also work for fork PRs.

### Actions workflows

| Workflow | Trigger | Purpose |
| --- | --- | --- |
| Fast CI | main pushes, PRs | lint, JVM tests, debug APK, native payload and dependency audit; 15-minute cap |
| Native dependencies | manual or native input changes on main | build pinned official sources for both ABIs; attestation + durable native-only Git branch; 90-minute cap |
| Android instrumentation | manual only | complete emulator suite and screenshot/XML; 20-minute cap |
| Build signed release APK | manual on main | existing reviewed version release only; 20-minute cap |

First-time bootstrap: the owner-pushed fix/m2-auth-ci-optimization branch can publish the initial attested native bundle on its native-input push, because the workflow is not on main yet. No PR event or fork can publish trusted artifacts. Fast CI may fail quickly before the first publication completes; rerun the failed job once the native package is available. The verifier pins the bootstrap ref to the immutable native publication source commit e5e6f0520ad8bb4a99a338287850fcf5e8766ba5; later changes to that branch cannot satisfy this exception. Remove the exception when a replacement native version is published from main. Publication requires the repository's workflow token to have contents:write. If the bundle is missing after bootstrap, run Native dependencies from reviewed main; ordinary CI must not compile it.

After the workflow is registered on the default branch, select Actions > Android instrumentation > Run workflow and choose the reviewed candidate branch. Run only once per meaningful milestone or runtime fix, not on every commit. Download instrumentation-verification and inspect screenshots and all XML. Native-build reports and Fast CI reports are separate; emulator failures cannot suppress the dependency audit. The GitHub connector cannot dispatch new workflows directly.

Native development only: Ubuntu x86_64 with Android SDK/NDK and CMake from scripts/native.lock, JDK 17, Ninja, gperf, PHP CLI, Perl, libssl-dev and zlib1g-dev. Run scripts/build-tdlib.sh only when intentionally producing native inputs; publish via the trusted Native dependencies workflow. For release builds always retrieve a verified package, not an unverified local build.

## 4. Manual release

Only after M6 and owner approval:
1. Update app versionName/versionCode; merge verified code. Create and publish a GitHub Release with a matching vMAJOR.MINOR.PATCH tag on the reviewed commit (example: v1.0.0). No APK attached yet.
2. Open Actions > Build signed release APK > Run workflow on main. Enter the exact existing tag.
3. Workflow validates release and credentials, checks out the tag, builds/tests the signed release, verifies APK signature and versionName, computes SHA-256, and uploads APK/checksum to that existing release. Existing assets are not overwritten. Download the APK from Releases.
4. Inspect logs and install on a test device. For changes create a new version/tag; never move a published tag or replace the keystore.

The workflow runs only manually; no auto-tag or auto-release. It requires repository Actions permissions and a usable signed release source at the tag. Do not use a tag containing unreviewed changes.
