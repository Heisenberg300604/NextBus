# SmartTransit

A bus companion for the Delhi-NCR pilot, for three kinds of user:

- **Passengers** (anonymous) find direct buses, follow them live and get service alerts.
- **Drivers** run service runs, share GPS and report delays.
- The **control room** monitors the fleet, publishes alerts, suspends routes and reviews an audit log.

Built with Kotlin, Jetpack Compose and Material 3. The Android package stays `com.ncs.nextbus`.

SmartTransit runs **entirely on the device, with no backend database**. Everything is stored locally in
Room and DataStore. The data layer has clean interfaces, so a server can be plugged in later; see
[IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

> **The bundled network is fictional sample data.** Stops sit at real Delhi-NCR landmarks with approximate
> coordinates, but routes `ST1` to `ST12`, timetables, buses and staff are invented. See
> [docs/DATA_SOURCES.md](docs/DATA_SOURCES.md).

| Driver console | Control room | Live run, as passengers see it |
|---|---|---|
| ![Driver console](docs/screenshots/driver-console.jpg) | ![Control room](docs/screenshots/control-room.jpg) | ![Live bus with reported delay](docs/screenshots/live-bus-delay.jpg) |

## Demo and Live modes

You switch between these in **Profile → Data source**. The active mode is shown on Home, the map and both staff consoles.

| | Demo (default) | Live |
|---|---|---|
| Buses shown | The simulated fleet (82 buses) at **1×** or **30×** speed | Only buses whose driver has an active service run sharing GPS **on this device** |
| Label on each bus | **Simulated** | **Live** / *Updated 2 min ago* / *Offline* |
| Driver GPS | Never collected | Collected by a foreground service while the run is active |
| Upload queue | Never used: demo records stay local | Every operation is queued with an idempotency key |

Every operational record (runs, delays, alerts, route status) is stamped with its mode. The two modes never mix.

## What each role can do

**Passenger** (no account needed)
- Search for a stop in English or Hindi, by alias ("Rajiv Chowk"), with typos ("conaught"), or by route number ("ST4").
- See journey results with the next buses, ride time, fare, suspended routes and driver-reported delays.
- Follow a bus with a stop-by-stop timeline and ETAs that include reported delays.
- See service alerts on Home and route pages. Notifications are sent only for favourite routes and severe network-wide alerts, once per alert.
- Keep favourites, saved journeys, recent searches and personal trip history (trip history is separate from drivers' service runs).
- Use SOS: call 112, share the trip, or alert emergency contacts. The driver's contact is included only if that driver opted in.

**Driver**
- See assigned buses, then start or end a service run (one per driver and one per bus; not allowed on suspended routes).
- In Live mode, GPS is shared through a location foreground service with a persistent notification, only during the run.
- Report a delay of 5, 10, 15 or 30 minutes, with the reason traffic, breakdown, diversion or other, and an optional note. A retried report is never duplicated.
- Choose whether to share their name and number in SOS messages (off by default).

**Control room**
- **Fleet:** freshness counts, and runs still waiting for GPS.
- **Alerts:** publish for one route or all routes, with a severity; remove alerts.
- **Routes:** suspend with a reason shown to passengers, and resume.
- **Delays:** the feed of delay reports.
- **Analytics:** on-time %, average delay, reports by reason, most delayed route.
- **Audit log:** every sign-in, failed sign-in and administrative action, with actor, action, target and time.

### Demo staff accounts

Accounts are provisioned by the seeded roster. The app cannot create accounts or change roles.

| Role | Staff IDs | PIN |
|---|---|---|
| Driver (D1xx drives route STxx) | `D101` … `D112` | `2468` |
| Control room | `CR01`, `CR02` | `1357` |

Sign in from **Profile → Staff sign-in**. A Driver or Control tab then appears in the bottom bar.

## Security and privacy

- **Authorisation is enforced in the data layer.** Every privileged repository method calls `AuthRepository.authorize(permission)`. That check re-validates session expiry, that the account still exists and is active, and that its stored role grants the permission. Drivers can only run their assigned buses and only record GPS for their own run. Hiding a button is never the only check.
- **PINs:** PBKDF2-HMAC-SHA256 with a per-account salt, compared in constant time. After 5 failed attempts the account is locked out for 60 seconds. Failed attempts are audited.
- **Sessions:** a random token, encrypted with AES-256-GCM using a key held in the Android Keystore. Sessions expire after 12 hours.
- **Passenger location** never leaves the device and is never uploaded. Location is requested only for "nearby" and for drivers' Live runs, and the app explains why in each case.
- **Backups exclude** the database (staff credentials, runs, GPS, audit) and the session file.
- **No secrets in the APK.** The Maps key comes from the git-ignored `local.properties`. There is no backend credential at all.

The limits of a device-only design (anyone with the phone can switch modes, and staff and passengers share one device) are listed in [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md).

## Architecture

```
Compose screens ──▶ ViewModels (StateFlow<UiState>, Channel events)
                         │
            use cases: journey search, stop search, nearby, arrivals, trips, fleet analytics
                         │
Repositories (interfaces)                       Local implementation
  TransitRepository                              Room, seeded from SeedNetwork (versioned)
  LiveBusRepository / ScheduleRepository         Demo: simulator · Live: driver GPS runs
  AuthRepository                                 Room staff table + Keystore session
  DriverRepository / ControlRoomRepository       Room via OperationsStore, audited
  ServiceInfoRepository                          active alerts + route status
  OperationsRemote  ◀── plug a backend in here   UnconfiguredOperationsRemote
       ▲
  outbox (Room) ── SyncEngine ── WorkManager (network-constrained, exponential backoff)
```

- **Room v2** adds the staff, assignment, service run, GPS, delay, alert, route status, audit and outbox tables. The v1→v2 auto-migration keeps all user data and drops the driver name and phone columns from `buses`. It is tested in `MigrationTest`.
- **Sync:** operations are deleted from the outbox only after the server accepts them. Order is preserved; retryable failures back off; rejected items are kept and shown. Conflicts: route status is last-writer-wins by timestamp, and older updates are refused. Alerts and delay reports are append-only (removal is a tombstone). An ended run is final.

## Tech stack

| Area | Choice |
|---|---|
| Language | Kotlin 2.4 (AGP 9 built-in Kotlin) |
| UI | Jetpack Compose, Material 3, type-safe Navigation Compose |
| DI | Hilt (KSP), hilt-work |
| Local data | Room 2.8 (schema exported to `app/schemas`), DataStore |
| Background | WorkManager 2.12, location foreground service |
| Maps and location | Maps Compose, Fused Location Provider |
| Tests | JUnit 4, coroutines-test, Turbine; Room MigrationTestHelper, Compose UI tests |
| Build | Gradle 9.8, version catalog, R8 for release, GitHub Actions CI |

`compileSdk`/`targetSdk` 36, `minSdk` 24. AndroidX releases that need compileSdk 37 are held back (see `gradle/libs.versions.toml`).

## Getting started

1. Install Android Studio with SDK Platform 36 and use JDK 17 or newer.
2. Optional: copy `local.properties.example` to `local.properties` and set `MAPS_API_KEY` to see map tiles. Without it, every map screen falls back to a live list.
3. Build and check:

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug   # build, 108 unit tests, lint
./gradlew connectedDebugAndroidTest                   # 12 instrumented tests (needs an emulator/device)
```

Debug builds install as `com.ncs.nextbus.debug`, alongside a release install.

## Project structure

```
app/src/main/java/com/ncs/nextbus/
├── core/
│   ├── model/          transit, live, journey, user and operations domain models
│   ├── data/
│   │   ├── auth/       PIN hashing, Keystore session store, AuthRepository, audit logger
│   │   ├── ops/        OperationsStore (Room), driver, control room and service info repositories
│   │   ├── sync/       outbox, SyncEngine, WorkManager worker, OperationsRemote
│   │   ├── database/   Room entities, DAOs, migration spec
│   │   ├── seed/       Delhi-NCR sample network and staff roster
│   │   └── simulator/  deterministic bus simulator
│   ├── domain/         journey search, fuzzy stop search, fleet analytics, trips, fares
│   ├── notifications/  service alert notifier
│   └── designsystem/   theme and shared components (mode banner, alert card, …)
├── feature/            home, search, bus, route, stop, map, saved, profile, sos,
│                       staff (sign-in), driver (console + tracking service), controlroom
└── navigation/         type-safe routes and role-aware top-level tabs
```

## License

MIT
