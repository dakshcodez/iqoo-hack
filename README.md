# GharParakh

An offline, on-device AI inspector for new flats, built for the iQOO Builders Cup (Smart Living track).

Knock on a tile and the phone tells you whether it sounds hollow. Point the camera at a wall and it marks cracks and damp-like patches. At the end, the phone produces a defect report signed with a hardware-backed key that your fingerprint unlocks, and a second phone can check that nobody changed it afterwards. Everything runs on the phone, with no network.

**Status:** Round 2 prototype, in progress.

- How we work and what matters: [CLAUDE.md](CLAUDE.md)
- How it is built: [ARCHITECTURE.md](ARCHITECTURE.md)
- What we decided and why: [DECISIONS.md](DECISIONS.md)
- What we measured: [docs/validation.md](docs/validation.md)
- Licences and attribution: [docs/licenses.md](docs/licenses.md)

## Build

Requirements: Android Studio (it provides the SDK and a JDK), an Android phone on Android 10 or later with USB debugging on.

```bash
export JAVA_HOME=/opt/android-studio/jbr   # or Android Studio's bundled JDK on your OS
./gradlew installDebug
```

Team: Daksh and Prakartii.
