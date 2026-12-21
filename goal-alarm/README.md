# Goal Alarm

Android app that rings every 3 hours. The alarm turns off only after 2 minutes
of typing your goal, with at least 3 correct entries.

- Build: `./gradlew assembleRelease` (JDK 17+, Android SDK 35)
- Test: `./gradlew testDebugUnitTest` (also saves screenshots to `app/build/screens`)
- Install: `adb install -r app/build/outputs/apk/release/app-release.apk`

The shutoff rules and schedule are in `Logic.kt`. `AlarmService.kt` runs the alarm.
Keep `app/debug.keystore` safe and out of git: updates need the same key.
