
# RescueCircle 🛟
### Kotlin | Firebase Auth + Firestore | OSMdroid (OpenStreetMap) | Offline-capable SOS

Emergency app with two sides:
- **Users** — live location sharing, one-tap / crash / shake / gesture SOS, incident reports, hotlines.
- **Admins (responders)** — dashboard of SOS requests and reports, live tracking, routing and turn-by-turn navigation to the incident.

---

## ⚡ Quick Setup

### Step 1 — Firebase Console
1. Go to https://console.firebase.google.com
2. Create project → Add Android app → Package: `com.rescuecircle`
3. Download `google-services.json` → put it in `app/` (git-ignored, never committed)
4. Enable **Authentication → Email/Password**
5. Enable **Firestore Database**
6. Deploy the security rules: `firebase deploy --only firestore:rules` (see `firestore.rules`)

### Step 2 — Local config / secrets (`local.properties`, never committed)
API keys and signing passwords live only in `local.properties` (git-ignored), not in the code. Add `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` there for release builds.
```properties
sdk.dir=/path/to/Android/sdk
OPENROUTESERVICE_API_KEY=...   # optional — routing falls back to OSRM without it
CONTACT_EMAIL=you@example.com  # optional — added to the User-Agent sent to Nominatim / OSM tile / OSRM servers, as their usage policies ask
CMD_SMS_NUMBER=+639...         # optional — the Command Center's number, texted (with the barangay's) when an SOS can't reach the server; blank = not texted
OSRM_BASE_URL=...              # optional — defaults to the public FOSSGIS OSRM server
```
Each value can also be supplied as an environment variable of the same name (CI).

### Step 3 — Build & run
- Android Studio Ladybug (2024.2) or newer, JDK 17
- `./gradlew assembleDebug` · tests: `./gradlew testDebugUnitTest` · coverage: `./gradlew createDebugUnitTestCoverageReport` (HTML in `app/build/reports/coverage/test/debug/`; about 27% of instructions on 2026-10-16, the Android screens being the untested part) · lint: `./gradlew lintDebug` (0 errors)
- User-facing text belongs in `res/values/strings.xml`, not in layouts.
- Device/emulator API 21+. Grant **Location (Allow all the time)**, **SMS**, **Notifications**.

### Approving admin accounts
Admin sign-ups are created with `approved: false` and cannot open the dashboard (or read
user data, per `firestore.rules`) until approved. Approve in the Firebase console:
`admins/{uid}` → set `approved` to `true`.

---

## 🗺️ Maps & Routing

- **Map tiles:** OSMdroid / OpenStreetMap — no Google Maps key. An offline Manila tile set ships
  in `app/src/main/assets/osm_tiles/Manila_Offline.sqlite` and is copied to app storage on first
  launch. Make more with [MOBAC](https://mobac.sourceforge.io/) → export as **OSMdroid SQLite**.
- **Routing** (`routing/RoutingService.kt`): OpenRouteService if a key is set, otherwise
  OSRM via OSMBonusPack. The default OSRM server is a rate-limited public service; for real use,
  self-host OSRM with the Philippines extract from Geofabrik and set `OSRM_BASE_URL`, e.g.
  `http://your-host:5000/route/v1/driving/`.
- **Offline map download** (Settings → Offline map, user and admin): saves Metro Manila (zoom 12–15, about
  1,600 tiles / 24 MB, or down to zoom 16, about 6,000 tiles / 90 MB) into the same tile cache every map
  screen reads. It runs as a foreground service, fetches **2 tiles a second one at a time**, resumes after
  a stop, is Wi-Fi-only by default, and stops at once if the tile server answers 429/403. Note:
  openstreetmap.org's tile policy says bulk download for offline use is not permitted on its servers; this
  is for a demo. For a real release use a tile source that allows offline use (your own server, a paid
  provider) by changing `MapConfig.tileSource` and `OsmTileFetcher`.
- **Offline fallback** (`routing/graph/`): if no router can be reached, the app runs its own **A\*** on a
  road network bundled in the APK (`assets/road_graph/taguig.rcg`, ~0.7 MB, covering the same area as the
  offline map tiles). One-way streets are obeyed; travel times use modest city speeds with no live
  traffic, so ETAs are approximate. Order tried: ORS → OSRM → bundled map → last saved route. The dashboard's
  incident ranking by road time falls back to the bundled map the same way (OSRM table → bundled map → straight-line estimate).
  Rebuild or extend the graph with `tools/build_road_graph.py` (instructions in its header).
  Road data © OpenStreetMap contributors (ODbL).

---

## 🚨 SOS flow (`service/LocationService.kt`)

1. Triggers: SOS button (never rate-limited), crash, shake, gesture, GPS switched off
   (automatic triggers: max 5 per 10 minutes).
2. SMS to each of the user's emergency contacts (up to 3, set in the profile) — works with no internet.
3. Firestore `sos_requests` write, or queued offline and synced when the network returns.

SMS format (one of three rotating templates):
```
Maria, Juan Dela Cruz needs help. Crash detected. Rizal Ave, Santa Cruz, Manila (14.59950, 120.98420) (1/5)
```
If the fix is older than 5 minutes it reads `… (last known, 12 min ago)`; with no fix at all it
says `Location unavailable (no GPS fix)` instead of sending 0,0.
Incoming texts in this format (and legacy `RESCUE|name|lat|lon`) are parsed by `SmsReceiver`
and shown on the map.

---

## 🏗️ Architecture

| Layer | Technology |
|-------|-----------|
| Language | **Kotlin** + coroutines |
| Auth | **Firebase Authentication** (Email/Password) |
| Database | **Firebase Firestore** |
| Maps | **OSMdroid** / OpenStreetMap |
| GPS | FusedLocationProviderClient (5–10 s updates) |
| Offline cache | SharedPreferences (last fix, emergency mode, offline SOS/report queue) |
| SMS | Android SmsManager + BroadcastReceiver |
| Crash detection | Accelerometer (free-fall + impact) |

Location writes are throttled: `live_locations` updates when moved ≥ 10 m or every 60 s;
`location_history` when moved ≥ 25 m or every 5 min (GPS-quality fixes only); the place
name is re-geocoded (Nominatim) only after moving ≥ 50 m.

---

## 🗂️ Firestore Structure

```
users/{uid}                 → profile { displayName, phone, email, bloodType, ... }
users/{uid}/circle/{id}     → { name, phone, latitude, longitude, lastSeen, inEmergency }
admins/{uid}                → { displayName, email, role, approved }
live_locations/{uid}        → latest position (overwritten)
location_history/{uid}/points/{id} → position log
sos_requests/{id}           → { userId, userName, latitude, longitude, reason, status, locationKnown, ... }
reports/{id}                → incident reports
```
`sos_requests.status`: `pending` → `responding` (with `responderName/Lat/Lon`) → `completed`.

---

## 🔧 Crash Detection Tuning (CrashDetector.kt)

| Use case | FREE_FALL_THRESHOLD | IMPACT_THRESHOLD |
|---|---|---|
| Phone drop | 2.0 m/s² | 15.0 m/s² |
| Vehicle crash (current) | 3.0 m/s² | 25.0 m/s² |
| Extreme impact | 4.0 m/s² | 35.0 m/s² |

---

## ✅ Compatibility

| | Version |
|---|---|
| Android Gradle Plugin | 8.7.3 |
| Gradle | 8.9 |
| Kotlin | 1.9.25 |
| Min SDK | 21 (Android 5.0) |
| Compile / Target SDK | 35 (Android 15) |
| JDK | 17 |
