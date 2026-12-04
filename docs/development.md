# Development

## Requirements

- Android SDK with platform 36.
- [mise](https://mise.jdx.dev/). `mise install` installs Java 21 from `mise.toml`.
- For device tests: an Android emulator, API 35 with Google APIs.

## Tests

```sh
./gradlew testDebugUnitTest       # JVM tests: MIME, Gmail client, sync engine, schedule, screen state
scripts/e2e-emulator.sh           # device tests on a running emulator
```

`scripts/e2e-emulator.sh` sends two SMS and a call to the emulator. Then it runs the device tests. These tests use the real SMS, call log and calendar databases of the emulator, and a fake Gmail.

> **Warning:** Do not run `./gradlew connectedDebugAndroidTest` on your own phone. After the tests, Gradle removes the app, and this deletes the settings and the backup position. The scripts run only on an emulator. If a phone is also connected, they select the emulator with `ANDROID_SERIAL`.

A test with the real Gmail needs your own OAuth client. Do it by hand on your phone.

## Screenshots

```sh
scripts/readme-screenshots.sh     # on a running emulator
```

The script installs the app with fake demo data (`alex@example.com`), turns on airplane mode so that no backup starts, and saves light and dark screenshots in `docs/images/`. It removes the app data on the emulator.

## Code map

All paths are in `app/src/main/java/se/niska/smsbackup/`.

| Path | Content |
|---|---|
| `sync/SyncEngine.kt` | Main logic: positions, parallel uploads, threads, errors. No Android code. |
| `sync/SyncWorker.kt` | One backup run (WorkManager). |
| `sync/Scheduler.kt`, `sync/SchedulePlan.kt` | When a backup runs. |
| `mime/` | Makes the RFC 822 email from an SMS or MMS. |
| `gmail/` | Gmail REST calls (labels, insert) and the token cache. |
| `auth/` | Google sign-in and error texts. |
| `source/` | Readers for SMS, MMS, call log and contacts. |
| `calendar/` | Call to event, and write to the calendar. |
| `data/AppStore.kt` | Settings and backup state (DataStore). |
| `ui/` | The screen. `HomeState.kt` has the screen logic without Android code. |

## Principles

- Keep logic in plain Kotlin with small interfaces (`sync/Ports.kt`), so that JVM tests can check it without a device.
- For a bug: first write a test that fails, then fix the bug.
- Do not commit keys, OAuth files, `local.properties` or `mise.local.toml`. The `.gitignore` file blocks them.
