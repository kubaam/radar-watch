<div align="center">

# Radar Watch

**Know about the speed camera before you see it.**<br>
An Android app for Czech roads that runs in the background and warns about speed cameras, average-speed sections and live patrols.<br>
No account, no ads, no Google services. Camera warnings work offline.

[![Download APK](https://img.shields.io/github/v/release/kubaam/radar-watch?label=Download%20APK&style=for-the-badge&color=1B4F9C)](https://github.com/kubaam/radar-watch/releases/latest)

[Česky](README.cs.md)

<img src="docs/demo.webp" width="300" alt="Simulated drive through Prague: the app counts down to a speed camera and then to a patrol just reported by another driver">

<sub>Recorded on a POCO F1 during a simulated drive.</sub>

</div>

## What it does

- **Set once, forget.** Wakes up when you drive off, sleeps when you park, survives a reboot.
- **0 of 45,006 simulated passes missed.** Every known camera in Czechia, driven along real roads with working, noisy GPS. This covers cameras in the database, which is not complete.
- **Average-speed sections.** Tells you where one starts and ends.
- **Only your road.** Follows the road network from the car, so after a turn the cameras of the old road fall silent. Shows the side of the road and the measured direction where the data know them.
- **Live patrols for your group.** One tap warns everyone with the same code within seconds, end-to-end encrypted over [ntfy.sh](https://ntfy.sh).
- **Traffic from your group.** Report an accident, hazard, jam, road works or a closed road in two taps. Only those who go the same way are warned.
- **Dashcam.** Keeps the last minutes and saves the last one after an impact or hard braking.
- **Private.** Cameras, limits and the map of Czechia are stored in the phone, on the way the app fetches only camera files of 5° squares and of the country you are in, unless you turn on the detailed background.
- **Two phones.** An old phone in the car does the work, yours controls it over its hotspot.

Texts and voice are in English or Czech, by the language of the phone or your choice. The road map and speed limits cover Czechia; camera data covers the whole world and is downloaded for the area around you. Where road signs use miles, so does the app.

<img src="docs/screens.webp" alt="A camera ahead, a live patrol and the settings">

## Install

Open the [latest release](https://github.com/kubaam/radar-watch/releases/latest) on a phone with Android 8 or newer and pick one file. Root is not needed for either.

| File | For whom |
|---|---|
| `radar-watch-…-standard.apk` | **Almost everyone.** All warnings, live patrols of your group, dashcam, map |
| `radar-watch-…-full.apk` | Also reads patrol warnings from Waze and other navigation. Google Play Protect may block it, because it blocks every downloaded app that can read notifications or the screen |

Then allow location all the time and tap “Start watching”. Both files share settings, so you can install one over the other, and each updates to its own kind.

**Samsung (Galaxy S25 and others) refuses the file?** Auto Blocker stops every app from outside the store. Turn it off in Settings → Security and privacy → Auto Blocker, install the app and turn it back on.

## How it finds cameras

| Source | What it finds | Reliability |
|---|---|---|
| GPS + database | Fixed cameras, red-light cameras, average-speed sections, stretches reserved for mobile radars | Main source, as good as the data |
| Own reports | Places saved with “Camera here” | Stored in the phone |
| Driver group (optional) | Patrols and cameras just reported by somebody with the same code, valid for an hour | As good as the members |
| Navigation apps (optional) | Patrol warnings from Waze, Google Maps, Mapy.com, Radarbot, Sygic, TomTom AmiGO, Yanosik, Flitsmeister, Blitzer.de, Coyote, Yandex and others, in fifteen languages, read from notifications or from the screen (full APK only) | Not verified with the real apps |
| Rear camera (optional) | Czech speed check signs, read on the device | Extra, needs a phone mount |
| Wi‑Fi and Bluetooth | Transmitters of Jenoptik, Camea, Vitronic, Gatsometer, Sensys, Axon and others by MAC address and signal strength. Axon body cameras by what they broadcast, even when their address changes (signatures from [RF Sentinel](https://github.com/CIS-C0/RFSentinel) and [all-cameras-are-beacons](https://github.com/soyboi1312/all-cameras-are-beacons)). Tens of metres | Catches few |

No phone can detect the radar beam (24 and 34 GHz) or a laser; it has no receiver for them. With root and Android 11 or newer, "Reports from Waze" runs Waze unseen on a hidden display while driving and reads its warnings there. The app does not download data from Waze or Blitzer.de: the first refuses it and the terms of the second forbid it.

## How many cameras it misses

`MissRateTest` drives to every known place in Czechia along real OpenStreetMap roads, from all directions and with GPS errors:

| Conditions | Passes | Missed |
|---|---|---|
| Working GPS (normal drive, other noise, 1.4× speed, double position error) | 45,006 | 0 |
| Random 8 s GPS outages | 11,237 | 7 (0.06 %) |

The numbers cover only places **in the database**, and that is not complete: of 21 places published by the city of Most, OpenStreetMap and MapAtlas knew three. When in doubt the app warns, so about every sixth alert belongs to a camera on a side road.

## Good to know

- **Speed limits** of Czech roads are in the phone. They are known for 99 % of motorways but only 19 % of town streets. Temporary signs and variable limits are not included.
- **Battery:** GPS is off while parked, the phone waits for its motion sensor.
- **Tunnels:** without GPS the position is estimated along the known road for up to 90 seconds, elsewhere straight ahead for up to 30 seconds.
- **Root (Magisk)** is optional. It revives the app when Android kills it, scans Wi‑Fi more often and lets the dashcam start in the background.
- **Two phones:** the one in the car warns and records, the other shows the map and controls it. All sounds come from the speaker of the one in the car. They are linked by a code over the hotspot of the controlling phone, encrypted, so its Bluetooth stays free for the car radio. While driving, the dash phone sends a short Bluetooth LE signal; the other phone shows a notification and a Samsung routine can turn the hotspot on. The search for Wi‑Fi transmitters keeps running on the hotspot; with root it goes through the channels in small groups, so that it does not hold the connection up.
- **Sounds:** every warning has its own. A camera beeps twice, a patrol sounds like a siren, a section goes up, speeding beeps fast and high. For traffic the voice adds only the distance. In the settings each kind can have a voice, a beep, only a card, or be off.
- **Dashcam** records 1080p at 30 fps and saves the last 1, 3 or 5 minutes on demand. Clips are saved to `Movies/RadarWatch`, since Android 11 with speed and position as subtitles.
- **Layout:** drag the edge of the panel, move and resize the dashcam window with your fingers, and set the size of icons and roads, the range of the map, the side of the panel and what is shown.
- **Debug log** stays in the phones. It is sent to a private repository only from a phone where you enter a key to it.
- **Updates** come from GitHub releases, are verified and installed only after parking.

## Data

| Source | Licence |
|---|---|
| [OpenStreetMap](https://www.openstreetmap.org/copyright), extract by [Geofabrik](https://download.geofabrik.de/) | ODbL |
| [MapAtlas Camera Index](https://mapatlas.eu/camera-index) | CC BY 4.0 |
| [Natural Earth](https://www.naturalearthdata.com/) | Public domain |
| [City of Most](https://opendata.mesto-most.cz/) | CC0 |

Know a camera that is missing? Add it to OpenStreetMap as `highway=speed_camera`. Bugs and ideas belong to [Issues](https://github.com/kubaam/radar-watch/issues).

## Law

Warnings based on a database are legal in Czechia, jammers are not. Germany, Switzerland and France restrict or ban such warnings. The app points that out there but does not switch itself off. Check the law where you drive.

## Licence

The code is under [GPL-3.0](LICENSE): use it, change it, share it, and keep your version open under the same licence. An [exception](LICENSE-EXCEPTION.md) lets you publish it together with the closed Google ML Kit, which reads road signs. The bundled camera and map data keep their own licences from the table above.

## Build

Needs JDK 17 and Android SDK 34. Kotlin and Jetpack Compose.

```bash
./gradlew testFullDebugUnitTest assembleRelease
```

On Windows with WSL: `bash tools/build-wsl.sh testFullDebugUnitTest assembleRelease`, the APK ends up in `out/`.
