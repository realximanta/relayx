# M1 — Android foundation

The foundation is implemented on [PR #1](https://github.com/realximanta/relayx/pull/1). The home screen and library diagnostics work without credentials. Diagnostics calls TDLib for the loaded library version and commit. Authentication and messaging belong to M2 and M3.

| Verification | Observed result |
| --- | --- |
| Gradle | Verified the 8.10.2 distribution SHA-256 against Gradle's published value. Generated the wrapper using that distribution. Wrapper JAR SHA-256 is 2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046. The wrapper launched 8.10.2. |
| Source generation | Generated the official Java API from the locked TDLib checkout. Compiled it with JDK 17 in the tdlib module. |
| App lint and unit tests | Local lintDebug passed. Both JVM tests passed (2 executed, 0 failures). Debug instrumentation Kotlin compiled. These checks ran against the genuine bindings while the native build ran separately, with the native packaging prerequisite excluded. |
| Dependency audit | OSV returned zero findings for 94 resolved release runtime Maven dependencies and both pinned source commits on December 12, 2026. |
| Hosted setup | CI runs 48938673640 and 48938745585 exposed an unavailable sdkmanager and obsolete SDK tools package. The workflow now explicitly installs platform-tools. |
| Native acceptance | Clean local and GitHub source builds produced byte-identical Java bindings and JNI libraries for both ABIs (all six SHA-256 entries matched). Local assembleDebug and assembleDebugAndroidTest passed. Both packaged JNI checksums and 16 KB APK alignment passed. Hosted run 48940199553 built both ABIs, then Maven Central returned HTTP 429 before emulator startup. CI now tries Google’s Central mirror. Emulator results and screenshot are pending. See the Android CI check and its verification artifact. A physical arm64 smoke test is still outstanding. |

Package com.relayx.app, signing environment variables and owner-operated manual release workflow are preserved. Development version 0.1.0 remains a foundation build.
