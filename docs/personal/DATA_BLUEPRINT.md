# Breezy Solace — Verified Data Blueprint & Repo Map

> **Verification target**: Sto. Tomas, Batangas, Philippines (`lat=14.11, lon=121.14`) | **Verified**: `2026-12-11`

| Source | Key Required? | Live PH Status (`14.11, 121.14`) | Android Integration Path |
| :--- | :--- | :--- | :--- |
| **Open-Meteo Ensemble** | None | Live verified (`200 OK`, 51/40/31 members) | Direct Retrofit |
| **NASA GEOS-CF v2 (OPeNDAP)** | None | Live verified (`200 OK`, 120h global AQI) | Direct OkHttp ASCII parser |
| **Google Maps Weather API** | Free Demo / Cloud Key | Verified (`403 ACCESS_DENIED` keyless) | Direct Retrofit (`ConfigurableSource`) |
| **DeepMind Weather Lab** | Google Sign-In | Auth-gated (`302` → `accounts.google.com`) | **DO NOT SCRAPE**; use Maps Weather + Open-Meteo |
| **PAGASA PANaHON (Atmo AI)** | Session + HMAC/XOR | Routes verified; non-browser blocked | **Option B Cloudflare Worker proxy** |
| **WAQI / AQICN** | Free Token | Verified (`demo` locked to Shanghai); PH stations | Direct Retrofit (`ConfigurableSource`) |
| **OpenAQ v3** | Free API Key | Verified (`401` keyless); Metro Manila nodes | Direct Retrofit (`ConfigurableSource`) |
| **IQAir AirVisual** | Free Community Key | Verified (`400` keyless); Calamba/Batangas | Direct Retrofit (`ConfigurableSource`) |
| **Sensor.Community** | None | Verified (`200 OK`, **0 stations** in PH / 100 km) | Low-priority global fallback |

---

## 1. PAGASA PANaHON / Atmo AI (`https://panahon.gov.ph/`)

- **Upstream Note**: Breezy's existing `pagasa` (`PagasaApi.kt`) uses legacy `www.pagasa.dost.gov.ph/api/...`, NOT `panahon.gov.ph` / Atmo AI.
- **Discovered Live Routes** (extracted from `https://stratosphere.panahon.gov.ph/js/beta.650bea808b4a49f96fc8a8636908dc5f.js`):
  - Point Forecast: `GET https://panahon.gov.ph/api/v1/tiles/point/forecast?lat=14.11&lon=121.14&model={atmo|ecmwf}&init={ISO8601_UTC}&token={csrf}`
  - Auxiliary: `/api/v1/tiles/point`, `/api/v1/aws`, `/api/v1/aws-hourly/`, `/api/v1/cap-alerts`, `/api/v1/radar/timeline`, `/api/v1/cyclone-track`, `/api/v1/synop`
- **Handshake & Why Direct Android Calls Fail**:
  1. `GET /` (browser UA required; raw `curl` receives a decoy PNG) sets cookies `panahon_session`, `XSRF-TOKEN` and HTML `<meta name="csrf-token">`, `<meta name="api-sig-handle">`, plus `#forecastInitialization` (e.g., `2026-12-11T00:00:00Z`).
  2. Frontend requests `GET /api/v1/sig?token={csrf}` with headers `X-Sig-Handle` and `X-Sig-Recipe: 537da3951768129d`, then XOR-decodes a 32-byte secret using build-specific constants baked into `beta.<hash>.js`.
  3. Every `/api/v1/*` request requires `X-Ts` (Unix sec), `X-Nonce` (16-byte hex), and `X-Sig` (`HMAC(secret, "GET\napi/v1/tiles/point/forecast\n{ts}\n{nonce}")`).
  - **Verdict**: Rotating `X-Sig-Recipe`/XOR constants will break hardcoded Android clients on any Panahon deploy. Do not reverse/bundle ephemeral secrets in-app.
- **Response Schema & Cadence** (from `beta.*.js` parser `s(t)`):
  - Envelope `{ success: true, ... }` with date/hour entries: `hour`, `minute`, `temp` (°C), `dpt` (Kelvin → `dpt - 273.15` for °C), `rh` (%), `rain` (mm), `ugrd`/`vgrd` (m/s), `windSpeed`, `windDirection` (deg), `icon`.
  - **ATMO AI**: 2 km Philippines grid, 5 days ahead, ~6h/12h init cycles (`00Z`/`12Z`).
- **Option B Fallback — Lightweight Cloudflare Worker Proxy Spec**:
  - Endpoint: `GET https://<worker>.workers.dev/panahon/forecast?lat=14.11&lon=121.14&model=atmo` (optional `X-Solace-Key` header in `SourceConfigStore`).
  - **Rate-Limit Safety**: Quantize coordinates to `0.02°` (~2 km) grid cells and cache in `caches.default` / KV with a **30-min TTL** (≤1 upstream call per cell per 30 min).
  - **Upstream Fetch**: Cloudflare Browser Rendering (headless session loading `panahon.gov.ph` legitimately) OR official DOST-PAGASA `/data/api/v1` key; return normalized JSON:
    `{ "model": "atmo", "init": "...", "lat": 14.11, "lon": 121.14, "hourly": [{ "timeIso", "tempC", "dewPointC", "rhPct", "rainMm", "windSpeedMs", "windDirDeg", "icon" }] }`

---

## 2. Google WeatherNext & MetNet Global

### Priority A — Official Google Maps Platform Weather API (`https://weather.googleapis.com/v1`)
- **Auth**: Query `?key={API_KEY}` (verified `403 ACCESS_DENIED` without key). Common params: `location.latitude=14.11&location.longitude=121.14&unitsSystem=METRIC`.
- **Endpoints & Fields**:
  - `GET /v1/currentConditions:lookup`: `currentTime`, `timeZone.id`, `isDaytime`, `weatherCondition.{iconBaseUri, description.text, type}`, `temperature.degrees`, `feelsLikeTemperature.degrees`, `dewPoint.degrees`, `heatIndex.degrees`, `relativeHumidity`, `uvIndex`, `precipitation.probability.percent`, `wind.{speed.value, direction.degrees}`, `visibility.distance`, `cloudCover`.
  - `GET /v1/forecast/hours:lookup` (up to 240h; `pageSize`, `nextPageToken`): `forecastHours[]` → `interval.{startTime, endTime}`, `weatherCondition`, `temperature`, `feelsLikeTemperature`, `dewPoint`, `heatIndex`, `relativeHumidity`, `uvIndex`, `precipitation.{probability.percent, qpf.quantity, type}`, `thunderstormProbability`, `pressureMeanSeaLevel`, `wind.{speed, gust, direction}`, `cloudCover`.
  - `GET /v1/forecast/days:lookup` (up to 10d): `forecastDays[]` → `interval`, `displayDate.{year,month,day}`, `daytimeForecast`, `nighttimeForecast`, `maxTemperature`, `minTemperature`, `maxFeelsLikeTemperature`, `minFeelsLikeTemperature`, `sunEvents.{sunriseTime, sunsetTime}`, `moonEvents`.
  - `GET /v1/forecast/minutes:lookup`: up to 6h minute nowcast (outside JP/KR; handle empty/404 gracefully in PH).
- **How to Generate a Free Maps Demo Key / Cloud Free Tier Key**:
  1. Sign in with a personal `@gmail.com` account (Google Workspace accounts are ineligible for Demo Keys).
  2. Visit `https://developers.google.com/maps/documentation/weather/get-api-key` to claim a no-billing **Maps Demo Key** (low-volume prototyping), OR open `https://console.cloud.google.com/`, create a project, enable **Weather API** under *APIs & Services → Library*, create an **API Key** under *Credentials*, and restrict it to **Weather API**.
  3. Enter the key in Breezy Solace's Google Weather source settings (`SourceConfigStore`).

### Priority B — Research Check (`https://deepmind.google.com/science/weatherlab`)
- **Status**: **Auth-gated — do NOT scrape Google cookies in-app.** Live check returned `HTTP 302` → `https://accounts.google.com/ServiceLogin?continue=https://deepmind.google.com/science/weatherlab`. No unauthenticated JSON/bucket endpoint exposes live WeatherNext ensemble percentiles.
- **Recommended Dual Ensemble + AI Strategy**:
  1. **Google Maps Weather API** (user free/demo key) for WeatherNext/MetNet deterministic + nowcast forecasts.
  2. **Open-Meteo Ensemble API** (`https://ensemble-api.open-meteo.com/v1/ensemble` — **FREE, ZERO KEY, LIVE VERIFIED**):
     - Sample: `GET https://ensemble-api.open-meteo.com/v1/ensemble?latitude=14.11&longitude=121.14&hourly=temperature_2m,precipitation&models=ecmwf_ifs025&forecast_days=7`
     - Live verified at `(14.11, 121.14)` (snapped `14.0, 121.25`, elev `136m`): `ecmwf_ifs025` = **51** members, `icon_seamless` = **40** members, `gfs_seamless` = **31** members.
     - **Parsing Rule**: Single-model request omits model suffix (`temperature_2m`, `temperature_2m_member01`..`NN`); multi-model appends `_{model}` (`temperature_2m_member01_ecmwf_ifs025_ensemble`). Compute `p10/p25/p50/mean/p75/p90` on-device for Weather Lab-style uncertainty bands.

---

## 3. Best Missing Global AQI Forecast Model (NOT in Breezy Weather)

- **Existing Breezy `AIR_QUALITY` Sources (do not duplicate)**:
  - Global: `openmeteo` (ECMWF CAMS), `accu`, `openweather`
  - Regional (non-PH): `atmo`, `bmkg`, `china`, `cwa`, `ekuk`, `epdhk`, `fmi`, `geosphereat`, `lvgmc`, `metno`, `namem`, `smg`
- **#1 Winner — NASA GEOS-CF v2 OPeNDAP ASCII (FREE, ZERO KEY, LIVE VERIFIED)**:
  - URL (120 hourly steps = 5 days, 0.25° global grid, updated daily ~09Z):
    `https://opendap.nccs.nasa.gov/dods/gmao/geos-cf/v2/fcst/aqc_tavg_1hr_glo_L1440x721_slv.latest.ascii?time[0:119],pm25_rh35[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}],pm10_rh35[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}],o3[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}],no2[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}],so2[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}],co[0:119][0:0][{latIdx}:{latIdx}][{lonIdx}:{lonIdx}]`
  - **Grid Indexing** (`lat` `-90..90` step `0.25` [721], `lon` `-180..179.75` step `0.25` [1440]):
    - `latIdx = round((lat + 90.0) / 0.25).coerceIn(0, 720)` → `14.11` gives `416` (`14.0°`)
    - `lonIdx = round((lon + 180.0) / 0.25).coerceIn(0, 1439)` → `121.14` gives `1205` (`121.25°`)
  - **Live Sample (`14.11, 121.14`, `7.5s`, `1.5 KB` for 4h / `~15 KB` for 120h)**:
    `pm25_rh35=4.80–5.94 µg/m³`, `pm10_rh35=24.44–33.63 µg/m³`, `o3=1.775e-8 mol/mol`, `no2=2.023e-9 mol/mol`, `so2=1.462e-9 mol/mol`, `co=8.551e-8 mol/mol`.
  - **Units & Time Conversion**:
    - `pm25_rh35`, `pm10_rh35`: already `µg/m³` (RH 35%). Missing/fill = `1.0E15` (discard `>= 1e14`).
    - Gases (`mol mol-1` → `µg/m³` at 25 °C / 1 atm): `ug_m3 = val * 1e9 * (MW / 24.45)` (`O3=48.0`, `NO2=46.01`, `SO2=64.06`, `CO=28.01`; divide CO by `1000` for `mg/m³`).
    - Time (`days since 1-1-1 00:00:00`): `unixSeconds = ((gradsDay - 719164.0) * 86400.0).toLong()` (`739961.3958333334` → `2026-12-10T09:30:00Z`, verified against `.das`).
- **Rejected Runner-Up — FMI SILAM v6.1** (`silam.fmi.fi/thredds/.../daily_silam_glob_v6_1_best.ncd`): exposes daily aggregates (`daymean_*`/`daymax_*`) rather than hourly forecasts; NCSS variable query errored, and S3 Zarr requires heavy chunk decoding.

---

## 4. Real-Time Nearby & Crowdsourced AQI Sources (Actual vs. Forecast)

- **Distance Formula**: Haversine `d_km = 2 * 6371.0 * asin(sqrt(sin²(Δlat/2) + cos(lat1)*cos(lat2)*sin²(Δlon/2)))`; prefer `<= 50 km`, cap `100 km`, show station name + `d_km`.
- **WAQI / AQICN (Best PH coverage, free token)**:
  - Signup: `https://aqicn.org/data-platform/token/`
  - Endpoints: `GET https://api.waqi.info/feed/geo:14.11;121.14/?token={TOKEN}` (note: `demo` token is locked to Shanghai) and `GET https://api.waqi.info/v2/map/bounds?latlng=13.21,120.24,15.01,122.04&networks=all&token={TOKEN}`.
  - Fields: `data.{aqi, idx, dominentpol, city.{name, geo:[lat,lon]}, iaqi.{pm25,pm10,o3,no2,so2,co}.v, time.iso}` (US EPA AQI sub-indices, NOT raw µg/m³); bounds: `data[].{uid, aqi, lat, lon, station.{name, time}}`.
  - Nearby PH stations: Calamba/Maunong (~12 km), Sta. Rosa (~20 km), Carmona/Silang (~25–35 km), Makati/Manila (~50–60 km).
- **OpenAQ v3 (Raw µg/m³, free API key — 60 req/min, 2,000 req/hr)**:
  - Signup: `https://explore.openaq.org/register` → key at `https://explore.openaq.org/account`. Header: `X-API-Key: {KEY}` (verified `401` keyless).
  - Endpoints: `GET https://api.openaq.org/v3/locations?bbox=120.24,13.21,122.04,15.01&limit=50` (use `bbox=minLon,minLat,maxLon,maxLat` for 50–100 km since `radius` maxes at `25000` m) + `GET https://api.openaq.org/v3/locations/{id}/latest`.
  - Fields: location `{id, name, coordinates.{latitude, longitude}, sensors[].{id, parameter.{name, units}}}`; latest `results[].{sensorsId, value, datetime.utc}`. Nearby PH: Metro Manila Clarity/AirGradient nodes (~50–65 km).
- **IQAir AirVisual (Free Community key — 500 req/day)**:
  - Signup: `https://www.iqair.com/dashboard/api` (`https://dashboard.iqair.com/`).
  - Endpoint: `GET https://api.airvisual.com/v2/nearest_city?lat=14.11&lon=121.14&key={KEY}` (verified `400` keyless).
  - Fields: `data.{city, state, location.coordinates:[lon,lat], current.pollution.{ts, aqius, mainus, aqicn, maincn}}` (GeoJSON `[lon,lat]`; AQI + dominant pollutant only). Nearby PH: Calamba/Nuvali (~15–20 km), Lipa/Batangas (~20–35 km), Metro Manila (~55 km).
- **Sensor.Community (Free, Zero Key)**:
  - Endpoints: `GET https://data.sensor.community/airrohr/v1/filter/area=14.11,121.14,100` & `.../filter/country=PH`.
  - Live verified: `HTTP 200`, `[]` (**0 stations** within 100 km and 0 in PH). Fields when present: `location.{latitude, longitude}`, `sensordatavalues[{value_type:"P1"|"P2", value}]` (`P1`=PM10, `P2`=PM2.5 µg/m³).

---

## 5. Breezy Weather Architecture Map (Relative to `breezy-weather/`)

- **Source Registry & DI**:
  - `app/src/main/kotlin/org/breezyweather/sources/SourceManager.kt`
  - `app/src/main/kotlin/org/breezyweather/sources/RefreshHelper.kt`
  - `app/src/main/kotlin/org/breezyweather/common/di/HttpModule.kt`
- **Reference Sources**:
  - Keyless simple source: `app/src/src_nonfreenet/org/breezyweather/sources/metno/MetNoService.kt` (also `app/src/main/kotlin/org/breezyweather/sources/openmeteo/OpenMeteoService.kt`, `OpenMeteoAirQualityApi.kt`)
  - Configurable API-key source (`ConfigurableSource`): `app/src/main/kotlin/org/breezyweather/sources/pirateweather/PirateWeatherService.kt` (also `app/src/src_nonfreenet/org/breezyweather/sources/openweather/OpenWeatherService.kt`)
  - Legacy upstream PAGASA: `app/src/src_nonfreenet/org/breezyweather/sources/pagasa/PagasaApi.kt`, `PagasaService.kt`
- **Vico Chart Composables**:
  - `app/src/main/kotlin/org/breezyweather/ui/common/charts/compose/BreezyLineChart.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/common/charts/compose/BreezyBarChart.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/common/charts/compose/EphemerisChart.kt`
- **Air Quality UI & Model**:
  - `app/src/main/kotlin/org/breezyweather/ui/details/components/DetailsAirQuality.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/details/DetailsScreen.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/main/adapters/main/holder/AirQualityViewHolder.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/main/adapters/trend/daily/DailyAirQualityAdapter.kt`
  - `app/src/main/kotlin/org/breezyweather/ui/main/adapters/trend/hourly/HourlyAirQualityAdapter.kt`
  - `app/src/main/kotlin/org/breezyweather/domain/weather/model/AirQuality.kt`
- **WorkManager Background Refresh & Notifications**:
  - `app/src/main/kotlin/org/breezyweather/background/weather/WeatherUpdateJob.kt`
  - `app/src/main/kotlin/org/breezyweather/background/weather/WeatherUpdateNotifier.kt`
  - `app/src/main/kotlin/org/breezyweather/background/forecast/TodayForecastNotificationJob.kt`
  - `app/src/main/kotlin/org/breezyweather/background/forecast/TomorrowForecastNotificationJob.kt`
  - `app/src/main/kotlin/org/breezyweather/background/forecast/ForecastNotificationNotifier.kt`
  - `app/src/main/kotlin/org/breezyweather/remoteviews/Notifications.kt`
