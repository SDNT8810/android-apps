# Android Sensor Dashboard (Minimal)

A simple one-page Android app that shows:

- Roll / Pitch / Yaw vs time (single chart)
- Acceleration X/Y/Z vs time (single chart)
- Gyroscope X/Y/Z vs time (single chart)
- Magnetometer X/Y/Z vs time (single chart)
- Latitude / Longitude
- Pressure + altitude (derived from barometer)

## Build output

GitHub Actions publishes a rolling debug APK release at:

- `https://github.com/SDNT8810/Robot_Simulator/releases/tag/android-sensor-dashboard-latest`

and also uploads run artifacts named `sensor-dashboard-debug-apk`.

## Notes

- Location requires runtime permission.
- Barometer altitude uses `SensorManager.getAltitude(...)`.
- This is intentionally minimal and single-page.
