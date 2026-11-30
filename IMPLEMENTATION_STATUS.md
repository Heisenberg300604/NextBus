# SmartTransit implementation status

Last updated: 2026-12-01 · Branch `smarttransit` · App version 3.0.0 (versionCode 3)

## Scope decisions

| Topic | Decision | Source |
|---|---|---|
| Requirements | No separate requirements document was provided or found in the repository; the task prompt was treated as the specification | Repository search |
| Backend | **No backend database.** Everything is stored on the device (Room + DataStore). Supabase, server auth and Row Level Security were deliberately not built | Owner instruction: "dont have to use a database just use local storage" |
| Product name | User-facing name is **SmartTransit**. Package/application id stays `com.ncs.nextbus`, and internal class names (e.g. `NextBusApplication`) are unchanged | Prompt |
| Pilot data | Fictional Delhi-NCR sample data (12 routes, 71 stops), clearly labelled; no licensed dataset bundled | `docs/DATA_SOURCES.md` |

## Done

**Passenger**
- Anonymous use; local profile, favourites, saved journeys, recent searches, trip history.
- Bilingual fuzzy stop search: English, Hindi (nukta- and chandrabindu-tolerant), aliases, typos, and route numbers; matching routes are listed and open directly.
- Journey results flag suspended routes and show driver-reported delays.
- Route pages show suspension banners and alerts; Home shows active alerts.
- ETAs include reported delays, in both Demo (added on top of the simulator) and Live (projected from GPS plus the timetable).
- Alert notifications only for favourite routes and severe network-wide alerts. Each alert notifies once, never while staff are signed in, and the user can turn them off (Android 13+ permission request).
- Passenger trips (`trips` table, `TripManager`) are separate from driver `service_runs`.
- Driver contact details are removed from all passenger screens. SOS includes them only if that run's driver opted in.

**Driver**
- Staff sign-in, assigned buses, start/end service run.
- Rules: one active run per driver and per bus, not on suspended routes, only assigned buses.
- Delay reports: 5/10/15/30 min; traffic/breakdown/diversion/other; note up to 140 characters. Idempotent through a client request id that is kept across retries.
- Live runs: `DriverTrackingService`, a `location` foreground service with a persistent notification. Each fix is authorised (own active Live run only); the service stops when the run ends or authorisation fails, and resumes when the console reopens.
- Consent toggle for SOS contact sharing (default off), audited.

**Control room**
- Fleet (freshness counts, runs waiting for GPS), alerts (publish/remove), routes (suspend with reason/resume), delay feed, analytics, audit log.

**Platform**
- Roles enforced in the data layer (`AuthRepository.authorize`).
- PBKDF2 PIN hashes, lockout after 5 failures, Keystore AES-GCM session with 12 h expiry.
- No self-registration or role change in the app.
- Demo/Live modes. Simulator at 1× or 30×. Simulated buses are always labelled "Simulated", never "Live". All records are stamped with their mode.
- Room v2 with a tested v1→v2 auto-migration (user data kept, driver PII columns dropped); no destructive fallback.
- Offline outbox with idempotency keys, ordered delivery, exponential backoff, kept rejected items, and a WorkManager worker with a network constraint. It is honestly **inactive** while no server is configured, and the UI says "Not uploaded: no server is configured".
- Backups exclude the database and the session file.
- English and Hindi strings for every new screen; loading, empty, error, permission-denied and success states; test tags for UI tests.
- README, `docs/DATA_SOURCES.md`, `local.properties.example`, GitHub Actions CI (`.github/workflows/android.yml`).

## Commands run and results

All runs used the local toolchain (JDK 17+, Gradle 9.8.1, AGP 9.5.1) and the `Medium_Phone_API_36.0` emulator.

| Command | Result |
|---|---|
| Baseline (commit `e52afb7`, before this work): `assembleDebug testDebugUnitTest lintDebug assembleRelease` | Passed at the end of the previous milestone: 60 tests, 0 lint issues. Not re-run, to save disk |
| `./gradlew testDebugUnitTest` (phase 1) | Passed: 103 tests, 0 failures |
| `./gradlew assembleDebug testDebugUnitTest assembleDebugAndroidTest` (phase 2) | Passed: 108 tests |
| `./gradlew lintDebug` | 0 errors; 4 warnings (UseKtx ×3, UnusedResources ×1), all fixed |
| `./gradlew connectedDebugAndroidTest` | Passed: 12/12 (MigrationTest 1, OperationsStoreTest 5, StaffFlowsTest 6) |
| Final: `./gradlew assembleDebug testDebugUnitTest lintDebug assembleRelease connectedDebugAndroidTest` | **Passed** (exit 0): 108 unit tests, 0 failures; 12/12 instrumented tests; lint 0 issues; R8 release APK 2.96 MB (unsigned); debug APK 24.8 MB |

**Manual check on the emulator** (debug build):
- **Onboarding and Home:** Demo banner shows, Connaught Place is the fallback stop, simulated buses are labelled.
- **Control room (CR01):** 82 simulated buses on the feed; published an ST3 alert, and it appeared on passenger Home; suspended ST2 with a reason.
- **Driver (D101), Demo mode:** started a run and reported a 15-minute breakdown delay.
- **Driver (D101), Live mode:**
  - The location permission dialog appeared, and the foreground service started with type `location` (`dumpsys`).
  - Emulator GPS fixes were projected onto ST1. The passenger live map showed only that bus, labelled **Live**, with "10 min late" and "Driver reports +10 min · Traffic" after a delay report.
  - Ending the run stopped the service.
  - The outbox showed "5 updates saved on this device. Not uploaded: no server is configured."
- **Fixed during the manual check:**
  - First launch was slow because staff PIN hashing blocked Home; it now runs in the background.
  - Routes were sorted as text (ST1, ST10 …).
  - "Moving at 0 km/h" appeared when a GPS fix had no speed.

## Not done or blocked

| Item | Status and reason | Next step |
|---|---|---|
| Supabase / server database, server-side RLS, Realtime | **Not built, on purpose** (owner chose local-only). Authorisation is enforced in the app's data layer only, so a rooted device or a modified APK can bypass it | Implement `OperationsRemote` and a remote `AuthRepository`; add RLS policies that mirror `RolePolicy`; the outbox payloads in `core/data/sync/Sync.kt` are the API contract |
| Multi-device operation | Driver, control room and passengers share **one device's** database. A driver's Live run is visible to passengers only on the same phone | Needs the backend above |
| Admin provisioning UI | Accounts come from the seeded roster only; no admin screen | Provision through the backend's admin process |
| Real Delhi GTFS data | Not bundled: licence acceptance and registration are the owner's decision | Follow `docs/DATA_SOURCES.md` |
| Map tiles | Not checked: no `MAPS_API_KEY` on this machine; list fallback checked instead | Add a key to `local.properties` |
| Release build on a device | R8 release builds; it was not installed because the emulator has the original v1.0 app with a different signing key | Install on a clean device and click through |
| Background location | Not requested (the foreground service is started while the app is visible). Android may refuse to restart tracking from the background after process death; the console resumes it when reopened | Acceptable for the pilot; revisit with a backend |
| PIN strength | 4-digit demo PINs are brute-forceable offline if the database is extracted (it is app-private and excluded from backups). Online guessing is rate-limited | Use real credentials from a backend |
| Anyone can switch Demo/Live | It is a device setting; staff and passenger use one device | Tie mode to the deployment, not a toggle, once there is a backend |
| CI | Workflow added but has not run yet (it runs on the next push to GitHub) | Check the first run in the Actions tab |

## Resuming work

- Last good commit: see `git log` on branch `smarttransit`.
- Build: `./gradlew assembleDebug testDebugUnitTest lintDebug`.
- Device tests: `./gradlew connectedDebugAndroidTest` (needs an emulator).
