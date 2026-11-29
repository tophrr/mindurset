# Instrumented run, 29 November 2026

Device: M2101K6G, Android 13 (user 10). Command: `adb shell am instrument -w -r com.mindurset.app.test/androidx.test.runner.AndroidJUnitRunner`.

```
OK (23 tests)
```

23 tests passed, 0 failed, 0 skipped. Classes: 9 (5 DAO/Room integration, 2 repository, 1 Compose trend, 1 Compose crisis, plus consent).

## Known tooling anomaly

`./gradlew :app:connectedDebugAndroidTest` reports BUILD FAILED while its own JUnit XML records 23 tests, 0 failures, 0 errors, 0 skipped and the HTML summary says 100% successful. Running the same instrumentation directly with `am instrument` returns `OK (23 tests)`. The Gradle task therefore fails after the tests, not in them; `enableUnitTestCoverage = true` on the debug build is the most likely seam and was not rooted out in the time available. CI does not run connected tests today, so nothing is gated on this, but anyone who adds them will hit it.
