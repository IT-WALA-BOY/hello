# Goal Alarm

Android app that rings every 3 hours. To turn it off, type your goal the number
of times you chose (3 by default), then tap OK.
**Turn off now** skips it in one tap and logs it as skipped.

- Build: `./gradlew assembleRelease` (JDK 17+, Android SDK 35)
- Test: `./gradlew testDebugUnitTest` (also saves screenshots to `app/build/screens`)
- Install: `adb install -r app/build/outputs/apk/release/app-release.apk`

The shutoff rules and schedule are in `Logic.kt`. `AlarmService.kt` runs the alarm.
Keep `app/debug.keystore` safe and out of git: updates need the same key.
