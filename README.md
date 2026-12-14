# Night60 for Android — Extended 60s Night Mode Camera

The Android companion to Night60, built with Kotlin, Jetpack Compose, and Android Camera2. Captures 1–60 second long-exposure **Night** and **Light Trails** photos using 32-bit floating-point linear-light frame stacking, with live buildup preview and automatic Gallery saving.

## Features
- **1s – 60s Exposure Slider + Quick Presets (`10s`, `30s`, `45s`, `60s`)**
- **Night Mode & Light Trails Mode**
- **Camera2 Manual Sensor Control** (locks focus, white balance, ISO, and up to 1s per-frame shutter; falls back gracefully on phones without manual sensor support)
- **Dual-Lens Support (`0.5x` Ultra Wide & `1x` Wide)** on supported phones
- **Tripod / Stability Indicator**, **3s / 5s Self-Timer**, **Tap-to-Focus**, and **Pro Drawer** (Night Boost EV + Auto/Manual ISO)
- **Direct APK Sharing**: Install permanently on any Android 8.0+ phone—no 7-day expiry and no PC required to install.

## Build `Night60.apk` on GitHub Actions (No Android Studio Needed)
1. Create a new GitHub repository (e.g., `Night60-Android`).
2. Push this folder:
   ```bash
   cd ~/Documents/projects/Night60-Android
   git init -b main
   git add .
   git commit -m "Initial Night60 Android app"
   git remote add origin https://github.com/YOUR_USERNAME/Night60-Android.git
   git push -u origin main
   ```
3. Open the **Actions** tab on GitHub → download **`Night60-apk`** → unzip to get **`Night60.apk`**.
4. Send **`Night60.apk`** to any Android phone and tap it to install (allow *"Install unknown apps"* if prompted).
