# Branding and demo seed run, 30 November 2026

Device: M2101K6G (Redmi Note 10 Pro), Android 13. Build: debug APK from `main` at `a8998e3`
("place the mark on splash, onboarding, auth and about", #94), installed with `adb install -r`
after `pm clear` so the first-run flow and the first-run consent gate were exercised from scratch.

## What was exercised

1. Cold start, splash with the adopted app mark (`163b01b`, #85).
2. First-run consent gate, then onboarding welcome and the four-item baseline questionnaire.
3. Guest session, then the full-screen sign-in screen reached by logging out with data kept.
4. About screen with the mark and version 0.1.2.
5. Demo history: `adb shell am broadcast -n com.mindurset.app/.seed.DemoSeedReceiver -a
   com.mindurset.app.DEBUG_SEED --ez confirm true` (#92) wrote 38 check-ins and 12 journal entries
   across thirty days, which the mood calendar renders as day dots (#93).

## Files

| File | Proves |
| --- | --- |
| `20261130-splash-mark.png` | The mark renders on the cold-start splash |
| `20261130-consent-gate.png` | The consent gate blocks the first check-in before agreement |
| `20261130-onboarding-mark.png` | The mark and the three-part onboarding copy render at the top of the welcome screen |
| `20261130-onboarding-baseline-saved.png` | The baseline questionnaire completes and confirms before the app opens |
| `20261130-home-empty.png` | The empty home state, before any seeded history |
| `20261130-auth-login.png` | The sign-in screen renders the mark inside the auth card, with the guest path still available |
| `20261130-about-mark.png` | The About screen carries the mark, the version and the licence statements |
| `20261130-home-seeded.png` | Home after the seed: 38 check-ins and 12 journal entries, today's mood row filled |
| `20261130-profile-weekly-trend.png` | Profile with the weekly mood trend over seeded days |
| `20261130-insights-weekly-trend.png` | Seven-day trend chart with the per-day dots legend |
| `20261130-insights-monthly-effort.png` | Monthly calendar, November 2026, with a dot per check-in, finished reframe or finished action and the mood breakdown |

## Limit

Screenshots are of the debug build pointed at the deployed Worker for the Companion path; the
calendar, home and profile screens read local Room data only. The seed writer is declared in
`app/src/debug/AndroidManifest.xml`, so a release build contains neither the receiver nor the plan.
