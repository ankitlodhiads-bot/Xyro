# Xyro — Offline Personal AI Phone Assistant (Android)

**Xyro** is a native Kotlin Android AI assistant that understands **Hindi (Devanagari)**, **English**, and **Hinglish** completely **offline** (no API key required).

## Features
- **Device Controls**: Torch/flashlight (`"light chalu kar do"`, `"टॉर्च बंद करो"`), volume, mute, brightness, Do Not Disturb, auto-rotate, battery status, alarms, timers.
- **23 System Settings Shortcuts**: Wi-Fi, Bluetooth, Mobile Data, Hotspot, Airplane Mode, Location/GPS, Display/Dark Mode, Sound, Storage, Apps, Notifications, Security, Accessibility, Developer Options, VPN, NFC, Cast, Language, Date/Time.
- **App Automation (`XyroAccessibilityService`)**: Open installed apps by alias or name (`"WhatsApp kholo"`, `"open Instagram"`), close active app, go Home, go Back, Recents, Notifications, Quick Settings, Lock Screen, Screenshot, scroll up/down/left/right/top/bottom, tap buttons by visible text.
- **Voice Calling & SMS**: Fuzzy contact lookup with Hinglish family aliases (`mummy` → `Mom`, `papa` → `Dad`, `didi` → `Sister`), confirmation dialog before calling, direct SMS compose.
- **Productivity Planner (SQLite)**: Habits with daily streaks, tasks with due dates & priority, calendar events, and command history.
- **Maps, Browsing & Research**: Turn-by-turn Google Maps navigation (`"Taj Mahal ka rasta dikhao"`), direct URL opening, Google/Wikipedia/YouTube research launcher.
- **Bilingual Voice Loop**: Android `SpeechRecognizer` (`hi-IN` / `en-IN` toggle) + `TextToSpeech` replying in Hindi or Indian English.

## Project Structure
```
Xyro/
└── app/src/main/java/com/xyro/assistant/
    ├── model/XyroModels.kt              # Intent hierarchy & data models
    ├── nlu/XyroNluEngine.kt             # Pure Kotlin offline Hindi/English/Hinglish parser
    ├── core/DeviceController.kt         # Hardware, settings panels, apps, contacts, calls, maps
    ├── core/XyroCommandExecutor.kt      # Dispatches intents & formats bilingual replies
    ├── core/XyroVoiceManager.kt         # SpeechRecognizer & TextToSpeech wrapper
    ├── core/XyroReminderReceiver.kt     # Local notification receiver
    ├── accessibility/XyroAccessibilityService.kt # Scroll, tap, back/home/lock/screenshot
    ├── data/XyroDatabaseHelper.kt       # SQLite persistence (habits, tasks, events, history)
    └── ui/MainActivity.kt               # Dark-mode 4-tab UI with pulsing voice orb
```

## Build & Install
```bash
gradle testDebugUnitTest assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## First-Time Setup on Phone
Open **Setup** tab inside Xyro and grant:
1. **Microphone** (for voice commands)
2. **Contacts** + **Phone** (for voice calling)
3. **Modify System Settings** (for screen brightness & auto-rotate)
4. **Do Not Disturb Access** (for DND voice toggles)
5. **Accessibility Service → Xyro Phone Automation** (for scrolling, tapping, closing apps, lock screen & screenshots)

> **Android 10+ OS Note**: Android restricts third-party apps from silently flipping Wi-Fi, Mobile Data, or Airplane Mode in the background for security. Xyro automatically opens the exact system quick panel (`Settings.Panel.ACTION_WIFI`, etc.) so you can toggle with one tap.
