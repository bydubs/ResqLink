# RescueCircle / ResQLink App

## Setup Instructions for Teammates

### Prerequisites
- Android Studio (latest)
- JDK 17+
- Git

### Getting Started

1. **Clone the repository**
   ```bash
   git clone <your-repo-url>
   cd <repo-folder>
   ```

2. **Add your own `google-services.json`**
   > ⚠️ This file is NOT committed to GitHub for security reasons.
   - Go to [Firebase Console](https://console.firebase.google.com/)
   - Download `google-services.json` from your project settings
   - Place it in `app/google-services.json`

3. **Open in Android Studio**
   - File → Open → select the project folder
   - Wait for Gradle sync to finish

4. **Run the app**
   - Connect a device or start an emulator
   - Click the ▶ Run button

### Project Structure
```
app/src/main/
├── java/com/rescuecircle/   ← RescueCircle Kotlin source files
│   ├── adapter/             ← RecyclerView adapters
│   ├── model/               ← Data models
│   ├── receiver/            ← Broadcast receivers
│   ├── service/             ← Background services
│   ├── ui/                  ← Activities (Login, Main, Register, etc.)
│   └── utils/               ← Utility classes
├── java/com/example/labubu/ ← Malulu Java source files
└── res/
    ├── layout/              ← XML UI layouts
    ├── drawable/            ← Icons and backgrounds
    └── values/              ← Colors, strings, themes
```

### ⚠️ Important Notes
- Never commit `google-services.json` — it contains private API keys
- Never commit `local.properties` — it contains your local SDK path
- Always pull before pushing: `git pull origin main`
