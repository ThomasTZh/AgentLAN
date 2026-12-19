# Scripts (`scripts/`)

| Script | Purpose |
| --- | --- |
| `env.sh` | Bash helper for the Android build. Sets `GRADLE_USER_HOME`, `XDG_DATA_HOME`, `ANDROID_USER_HOME`, `ANDROID_HOME` and `JAVA_HOME` (falling back to common JDK 17 / Android SDK locations under your home directory) and puts Android platform-tools and the JDK on `PATH`. Keeps Gradle/JDK/SDK caches under the repository's gitignored `.local/` directory. |

Use it from the repository root before running the Gradle wrapper:

```sh
source scripts/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Requirements: JDK 17 and an Android SDK with platform 37 and build-tools
36.0.0. Export your own `JAVA_HOME` / `ANDROID_HOME` before sourcing `env.sh`
if they live elsewhere. The Pi host's launcher scripts live with the Pi host in
`hosts/pi/scripts/`; they are documented in
[hosts/pi/README.md](../hosts/pi/README.md). See
[docs/install.md](../docs/install.md) for the full install and test commands.

Original code; MIT-licensed with AgentLAN (see [LICENSE](../LICENSE)).
