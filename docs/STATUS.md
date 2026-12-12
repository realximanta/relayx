# Project status

M1 foundation implemented on feat/m1-foundation. Verification is pending. The home screen and diagnostics route are credential-free. Diagnostics queries the loaded TDLib for its version and source revision. Authentication starts at M2.

The upstream Gradle 8.10.2 wrapper JAR matches the published SHA-256 (2db75c40782f5e8ba1fc278a5574bab070adccb2d21ca5a6e5ed840888448046). The wrapper checks the official binary distribution SHA-256. The local build attempt stopped during distribution download with Network is unreachable. This environment lacks an Android SDK, NDK and emulator. No local Android test passes or device screenshot are claimed.

CI builds pinned TDLib and OpenSSL, checks both APK ABI payloads, runs lint, JVM and x86_64 emulator tests, captures the home screen and audits the resolved runtime dependencies against OSV. See the PR checks and verification artifact for results. Arm64 runtime testing remains a device acceptance item. The manual signed APK workflow retains the existing secret names, version checks and owner-operated release process.

[CI run 48938673640](https://github.com/realximanta/relayx/actions/runs/48938673640) passed wrapper setup, then stopped at SDK setup because sdkmanager was absent from PATH. Added explicit Android SDK provisioning before the native build. Android tests executed in this run: 0.
