# Scripts (`scripts/`)

Part of [AgentLAN](../README.md) · [Documentation](../docs/README.md)

| Script | Purpose |
| --- | --- |
| `env.sh` | Android build helper: points Gradle, JDK and SDK caches at `.local/`, falls back to common JDK 17 / Android SDK locations, and adds platform-tools and the JDK to `PATH`. |

Use from the repository root: `source scripts/env.sh`, then `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Requires JDK 17 and Android SDK platform 37 with build-tools 36.0.0; export `JAVA_HOME`/`ANDROID_HOME` first if they live elsewhere. Pi launcher scripts live in [`hosts/pi/scripts`](../hosts/pi/scripts) ([hosts/pi/README.md](../hosts/pi/README.md)); full commands are in [docs/install.md](../docs/install.md) and [docs/testing.md](../docs/testing.md). Original code; MIT (see [LICENSE](../LICENSE)).
