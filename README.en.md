<div align="center">

# Radar Watch

**Know about the speed camera before you see it.**<br>
An Android app for Czech roads that runs in the background and warns about speed cameras, average-speed sections and live patrols.<br>
No account, no ads, no Google services. Camera warnings work offline.

[![Download APK](https://img.shields.io/github/v/release/kubaam/radar-watch?label=Download%20APK&style=for-the-badge&color=1B4F9C)](https://github.com/kubaam/radar-watch/releases/latest)

[Česky](README.md)

<img src="docs/demo.webp" width="300" alt="Simulated drive through Prague: the app counts down to a speed camera and then to a patrol just reported by another driver">

<sub>Recorded with version 1.4.0 on a POCO F1. Live patrols, hiding a place and backups come with that version.</sub>

</div>

## What it does

- **Set once, forget.** Wakes up when you drive off, sleeps when you park, survives a reboot.
- **0 of 45,006 simulated passes missed.** Every known camera in Czechia, driven along real roads with working, noisy GPS. This covers cameras in the database, which is not complete.
- **Average-speed sections.** Shows your average and the highest speed that still gets you under the limit.
- **Live patrols for your group.** One tap warns everyone with the same code within seconds, end-to-end encrypted over [ntfy.sh](https://ntfy.sh).
- **Dashcam.** Keeps the last minutes and saves them after an impact or hard braking.
- **Private.** Cameras, limits and the map of Czechia are stored in the phone, nothing is fetched on the way unless you turn on the detailed background.
- **Two phones.** An old phone in the car does the work, yours controls it over Bluetooth.

The interface and the voice are in Czech. The road map and speed limits cover Czechia; camera data is downloaded for other countries as well.

## Install

Download the [latest APK](https://github.com/kubaam/radar-watch/releases/latest), open it on Android 8 or newer, allow location all the time and tap „Zapnout hlídání“.

Warnings about speed cameras are legal in Czechia but restricted or banned in Germany, Switzerland and France. Check the law where you drive.

Built with Kotlin and Jetpack Compose. Data: © OpenStreetMap contributors (ODbL), MapAtlas (CC BY 4.0), city of Most (CC0). The [Czech README](README.md) has the technical details.
