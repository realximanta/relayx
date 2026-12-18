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

## 3. Local development

Use JDK 17 and the committed Gradle 8.10.2 wrapper. Build the native inputs on Ubuntu x86_64 (on Windows use WSL2 with a Linux SDK and JDK). Install a C++ compiler, make, gperf, PHP CLI, Perl, libssl-dev, zlib1g-dev, Git and Android SDK command-line tools. From the repository root:

    export ANDROID_HOME=/absolute/path/to/linux/android-sdk
    source scripts/native.lock
    sdkmanager 'platforms;android-35' 'build-tools;35.0.0' "ndk;$NDK" "cmake;$CMAKE"
    scripts/build-tdlib.sh
    ./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
    ./gradlew :app:connectedDebugAndroidTest

Use an API 26+ arm64-v8a or x86_64 device for instrumentation. For Android Studio on Windows copy the complete generated native-dist directory to the Windows checkout, install SDK platform 35 and run .\gradlew.bat there. Rebuild native-dist whenever the native lock or script changes. Output includes the Java API, JNI binaries, third-party license notices and SHA-256 manifest. Open Library diagnostics to read the version and source revision directly from the packaged native library. No credentials are needed in M1.

## 4. Manual release

Only after M8 acceptance and explicit owner approval. Review the [release readiness checklist](RELEASE_READINESS.md) before beginning:
1. Update app versionName/versionCode; merge verified code. Create and publish a GitHub Release with a matching vMAJOR.MINOR.PATCH tag on the reviewed commit (example: v1.0.0). No APK attached yet.
2. Open Actions > Build signed release APK > Run workflow on main. Enter the exact existing tag.
3. Workflow validates release and credentials, checks out the tag, builds/tests the signed release, verifies APK signature and versionName, computes SHA-256, and uploads APK/checksum to that existing release. Existing assets are not overwritten. Download the APK from Releases.
4. Inspect logs and install on a test device. For changes create a new version/tag; never move a published tag or replace the keystore.

The workflow runs only manually; no auto-tag or auto-release. It requires repository Actions permissions and a usable signed release source at the tag. Do not use a tag containing unreviewed changes.
