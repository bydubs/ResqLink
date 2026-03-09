# RescueCircle 🛟
### Kotlin | Firebase Auth | OSMdroid (OpenStreetMap) | Offline-capable

---

## ⚡ Quick Setup (3 steps)

### Step 1 — Firebase Console
1. Go to https://console.firebase.google.com
2. Create project → Add Android app → Package: `com.rescuecircle`
3. Download `google-services.json` → put it in `app/` folder (replacing the placeholder)
4. Enable **Authentication → Email/Password**
5. Enable **Firestore Database** (test mode for development)

### Step 2 — Open in Android Studio
- Android Studio **Dolphin (2021.3)** or newer
- Let Gradle sync automatically
- AGP 7.4.2 + Gradle 7.5 + Kotlin 1.8.10

### Step 3 — Run
- Physical device or emulator API 21+
- Grant: **Location (all the time)**, **SMS**, **Phone**

---

## 🗺️ OpenStreetMap Offline Tiles

No Google Maps API key required. OSMdroid uses OpenStreetMap.

For offline areas, push tiles to device:
```bash
adb push your_tiles/ /sdcard/Android/data/com.rescuecircle/files/osm_tiles/
```
Download tiles with [MOBAC](https://mobac.sourceforge.io/) → export as **OSMdroid SQLite**.

---

## 📡 SMS Protocol (works fully offline)

Machine-readable format auto-sent on SOS:
```
RESCUE|DisplayName|14.5995|120.9842
🚨 SOS from DisplayName!
Map: https://www.openstreetmap.org/?mlat=14.5995&mlon=120.9842&zoom=16
Coords: 14.5995, 120.9842
```

---

## 🏗️ Architecture

| Layer | Technology |
|-------|-----------|
| Language | **Kotlin** (+ Java compat) |
| Auth | **Firebase Authentication** (Email/Password) |
| Database | **Firebase Firestore** (circle members, real-time) |
| Maps | **OSMdroid** / OpenStreetMap (NO Google Maps key) |
| GPS | FusedLocationProviderClient (30s interval) |
| Offline cache | SharedPreferences (last GPS, emergency mode) |
| SMS | Android SmsManager + BroadcastReceiver |
| Crash detection | Accelerometer (free-fall + impact algorithm) |

---

## 🗂️ Firestore Structure

```
users/
  {uid}/
    profile/
      info → { displayName, phone, email }
    circle/
      {memberId} → { name, phone, latitude, longitude, lastSeen, inEmergency }
```

---

## 🔧 Crash Detection Tuning (CrashDetector.kt)

| Use case | FREE_FALL_THRESHOLD | IMPACT_THRESHOLD |
|---|---|---|
| Phone drop | 2.0 m/s² | 15.0 m/s² |
| Vehicle crash | 3.0 m/s² | 25.0 m/s² |
| Extreme impact | 4.0 m/s² | 35.0 m/s² |

---

## ✅ Compatibility

| | Version |
|---|---|
| Android Gradle Plugin | 7.4.2 |
| Gradle | 7.5 |
| Kotlin | 1.8.10 |
| Min SDK | 21 (Android 5.0) |
| Target SDK | 33 (Android 13) |
| Android Studio | Dolphin 2021.3+ |
