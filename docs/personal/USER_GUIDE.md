# Breezy Solace — Personal User Guide

Welcome to **Breezy Solace**, your personal edition of Breezy Weather with extra forecast models, live air quality station comparisons, forecast uncertainty bands, multi-model comparisons, and 12-hour threshold alerts.

---

## 1. Installing on Your Android Phone (Alongside Official Breezy Weather)

Breezy Solace uses a separate app ID (`org.breezyweather.solace.debug`) and app name (**Breezy Solace**), so you can install it side-by-side with official Breezy Weather (`org.breezyweather`) without replacing it or touching its saved locations and settings.

### Which APK file to pick
Official Breezy Weather names its standard full build flavor `basic`, so the built debug APKs live inside `app/build/outputs/apk/basic/debug/`:

- **Recommended (most modern Android phones, 64-bit ARM):**
  `app/build/outputs/apk/basic/debug/app-basic-arm64-v8a-debug.apk`
- **Universal fallback (works on any Android phone):**
  `app/build/outputs/apk/basic/debug/app-basic-universal-debug.apk`

### How to install on your phone
1. Copy the `.apk` file from your computer to your phone (using a USB cable, Google Drive, or Quick Share).
2. Open the **Files** app on your phone and tap the `.apk` file.
3. If Android asks for permission to **Install unknown apps**, tap **Settings**, turn on **Allow from this source**, and go back.
4. Tap **Install**, then open **Breezy Solace** from your app drawer.

---

## 2. Features That Work Right Away (No API Keys Needed)

- **Open-Meteo Ensemble + Forecast Spread Ribbons:**
  Provides ensemble weather forecasts (ECMWF IFS ENS, NOAA GFS ENS, or DWD ICON ENS) and powers the **Forecast spread (Mean & Percentiles)** toggle on the Temperature, Precipitation, and Wind charts inside the day details screen (showing Mean, Median P50, P25–P75, and P10–P90 bands).
- **NASA GEOS-CF v2 Air Quality Forecast:**
  Free, keyless 5-day hourly global air quality forecast.
- **Actual vs. Forecast Live AQI Card:**
  Shown on Today's Air Quality details screen. Works right out of the box using keyless **Sensor.Community** stations whenever nearby stations exist.
- **Multi-Model Compare:**
  Open the top-right `⋮` menu on the main weather screen and tap **Compare models** to compare 2 to 4 weather or air-quality models side-by-side over 24h or 48h.
- **12-Hour Threshold Alerts:**
  Go to **Settings → Notifications → 12-Hour Threshold Alerts** to get notified when Rain, UV Index, or US AQI is expected to cross your chosen thresholds within the next 12 hours.
  *(Tip: Make sure **Settings → Background updates** has an active update interval enabled so alerts run automatically in the background.)*

---

## 3. Where to Enter Optional Free API Keys Inside the App

All optional API keys are entered directly inside the app under **Settings → Weather sources** (sources are listed alphabetically). Your keys are masked on screen (`••••••••`) and saved locally on your phone:

1. **Google Maps Weather API Key (WeatherNext / MetNet — Demo / Free Tier):**
   - **Settings → Weather sources → Google Weather (WeatherNext / MetNet) → Google Maps Weather API Key**
2. **WAQI / AQICN Token (Live Air Quality Stations):**
   - **Settings → Weather sources → Live AQI Stations (Actual vs. Forecast) → WAQI / AQICN Token (Optional)**
3. **OpenAQ v3 API Key (Live Air Quality Stations):**
   - **Settings → Weather sources → Live AQI Stations (Actual vs. Forecast) → OpenAQ v3 API Key (Optional)**
4. **IQAir AirVisual API Key (Live Air Quality Stations):**
   - **Settings → Weather sources → Live AQI Stations (Actual vs. Forecast) → IQAir AirVisual API Key (Optional)**
5. **PAGASA PANaHON (Atmo AI) *(Optional — Philippines 2 km AI & ECMWF)*:**
   - **Settings → Weather sources → PAGASA PANaHON (Atmo AI) → Proxy Base URL** (and optional **Proxy Access Key (Optional)** if your Cloudflare Worker proxy uses one).

### Extra tips for Weather Sources
- Under **Live AQI Stations (Actual vs. Forecast)**, you can also adjust **Nearby Station Search Radius** (`25 km`, `50 km`, or `100 km`).
- To switch a location's forecast or air-quality provider, tap the edit/location settings icon for that city, or set a default for new locations under **Settings → Weather sources → Default source for new locations**.

---

## 4. How to Update When Official Breezy Weather Releases a New Version

Whenever official Breezy Weather publishes an update, you don't need to remember any Git commands:

1. Open this project folder in **Antigravity**.
2. Type `/sync-upstream` in chat.

Antigravity will automatically:
- Verify your repository is clean,
- Pull the latest official Breezy Weather updates onto `main`,
- Create a dated backup tag on your `personal` branch for safety,
- Replay your Breezy Solace customizations cleanly on top of the new official release, and
- Rebuild a fresh debug `.apk` file.

When it finishes, copy the new `.apk` to your phone and tap **Install** — Android will update **Breezy Solace** in place while keeping all of your saved locations, alert rules, and API keys intact.
