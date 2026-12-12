# Phase 8A Data & Model Audit Report (`lat=14.11, lon=121.14`, Sto. Tomas, Batangas)

## 1. PAGASA PANaHON (`panahon_atmo` — Atmo AI 2 km & ECMWF)
- **Main Weather Source Picker Fix**:
  - `PanahonAtmoService` previously lacked `getFeaturePriorityForLocation` (defaulting to `PRIORITY_NONE = -1`) and rejected `Location()` (`(0,0)` with null `countryCode`) in `isFeatureSupportedForLocation`, keeping it out of **Recommended** and the global default Forecast picker.
  - Fixed: `getFeaturePriorityForLocation` now returns `PRIORITY_HIGHEST` for PH locations (`countryCode == "PH"` or PH bounding box), and `isFeatureSupportedForLocation` allows uninitialized `Location()` for global default selection.
- **Live `/api/v1/tiles/point/forecast?model=atmo` Audit (`14.11, 121.14`)**:
  - Returns 265 points (15-min steps for 24h, 60-min steps for days 2–8) in `Asia/Manila` local timestamps (`yyyy-MM-dd HH:mm:ss`).
  - **Mapped Fields**: `heat_index` (°C -> `temperature` + `feelsLike`), `accumulated_rain_1h` (`mm/h` -> hourly `precipitation`, day/night split `daily.precipitation`, and 15-min `MINUTELY` nowcast), `wind_speed` (`m/s` -> `Wind.speed`), `wind_direction` (deg -> `Wind.degree`), `icon` (`WeatherCode` + label).
  - **Optional/Proxy Fields Supported**: `temperature`, `dew_point`/`dpt` (auto K→°C), `relative_humidity`, `wind_gust`, `pressure`, `uv_index`, `cloud_cover`, `visibility`, `rainProbPct`.
  - **Unavailable in Direct PANaHON Tile API**: Air temperature separate from `heat_index`, rain probability %, wind gusts, pressure, UV, cloud cover, visibility.
  - **Declared Features**: `FORECAST`, `CURRENT`, `MINUTELY` (15-min Atmo AI nowcast). `ALERT` is intentionally omitted (`/api/v1/cap-alerts` is an unindexed nationwide dump with mixed CRS polygons and a `<script>` placeholder NOTE).

## 2. Google Weather (`google_weather_personal` — WeatherNext 3 / MetNet)
- **Endpoints Audited (`https://weather.googleapis.com/v1/`)**:
  - `currentConditions:lookup`, `forecast/hours:lookup` (120h paginated), `forecast/days:lookup` (10d), `forecast/minutes:lookup` (6h nowcast where supported; 404/400 gracefully ignored in PH), and **`publicAlerts:lookup`** (newly wired; PH supported via `PHILIPPINES_PAGASA`).
- **Mapped Fields & Fixes**:
  - `temperature`, `feelsLikeTemperature` (with `heatIndex` / `windChill` fallback), `dewPoint`, `relativeHumidity`, `uvIndex`, `precipitation` (`qpf`, `snowQpf`, `probability.percent`, `probability.type` incl. `LIGHT_RAIN`/`HEAVY_RAIN`/`PRECIPITATION_TYPE_HAIL`), `iceThickness`, `thunderstormProbability`, `wind` (`speed`, `gust`, `direction.degrees`), `cloudCover`, `visibility`, `airPressure.meanSeaLevelMillibars`, `fullDayForecast`, `maxHeatIndex`, and `weatherAlerts` (`alertTitle`, `severity`, `startTime`, `expirationTime`, `description`, `instruction`, `dataSource`).
  - Fixed `convertCurrent(empty)` returning non-null wrapper so ECMWF AIFS AI fallback triggers properly on empty responses, and expanded `WeatherCode` mapping (`FOG`, `HAZE`, `DRIZZLE`, `TROPICAL_STORM`, `ISOLATED_THUNDERSTORMS`, etc.).
- **Unmapped / Deferred**: `sunEvents` / `moonEvents` (Breezy computes astro locally via `Astro`), `wetBulbTemperature` (no Breezy domain field), `cardinal` wind text (computed from degrees), `iconBaseUri` (mapped via `WeatherCode`).

## 3. IQAir & Live Nearby AQI (`personal/aqi/`)
- **Parallel Execution**: AirGradient, Sensor.Community, WAQI, OpenAQ v3, and IQAir AirVisual all run in parallel on `Dispatchers.IO` with isolated error handling.
- **IQAir Integration**: Uses `/v2/nearest_city?lat=...&lon=...&key=...` (works with IQAir's free Community key, no credit card) with `fetchIqAirWithFallback` support for `/v2/nearest_station` 403 fallback, GeoJSON `[lon, lat]` coordinate parsing, and prominent setup links in both Settings and the Air Quality card.
- **UI Display**: Nearby stations list defaults open showing provider badge, station/city name, distance (km), timestamp, US AQI, and PM2.5.

## 4. Temperature Normals Check (Sto. Tomas `14.11, 121.14`)
- **Live NCEI Check (`global-summary-of-the-month`, 1991–2020, 60 km radius)**:
  - **Result**: **WORKS**. Found 4 stations (`RP000098429` NAIA, `RPW00041224` Sangley Point, `RPW00041229` Manila, `RP000098430` Science Garden) with **806 monthly records** across all 12 months (`TMAX` 30.4–34.4 °C, `TMIN` 22.0–25.4 °C).
  - **Recommendation**: **Use Breezy's built-in NCEI source** for Sto. Tomas normals. Never fake normals from Atmo AI or WeatherNext. An Open-Meteo ERA5 0.25° climatology fallback is unnecessary unless elevation-adjusted rural Batangas normals are desired later.
