<p align="center">
  <img src="docs/icons.png" width="380" alt="Overclock icons: red, blue, yellow and green plates" />
</p>
<h1 align="center">Overclock</h1>
<p align="center">A personal gym workout tracker for Android</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-3DDC84?style=flat-square&logo=android&logoColor=white" />
  <img src="https://img.shields.io/badge/Language-Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" />
  <img src="https://img.shields.io/badge/API-Spotify-1DB954?style=flat-square&logo=spotify&logoColor=white" />
  <img src="https://img.shields.io/badge/Firebase-Remote%20Config-FFCA28?style=flat-square&logo=firebase&logoColor=black" />
</p>

---

Overclock is an Android app for lifters who want full control over their training data. Everything is stored on your device, unless you link your own server.

## Features

- **Workout logging** — quick entry with exercise name suggestions, a "Last time" shortcut that reuses your previous numbers, your latest body weight filled in for pull-ups, optional RPE, personal bests and search
- **Timer and heart rate** — workout timer with a rest countdown that beeps in your headphones and then counts any extra rest; it keeps running with the app closed, shows as a live pill in the status bar (Android 16+), and in the notification with Start rest and Pause buttons on the lock screen. Connect a Bluetooth heart rate strap for live BPM, a live graph in the timer, a heart rate graph for every session and the strap's battery level in Settings
- **Outdoor workouts** — runs, rides, walks, hikes and more with GPS: the route, time, distance, pace and heart rate
- **Sessions** — every timed workout with its heart rate, exportable as a .tcx file (shared or saved to your phone) for Strava and other training sites
- **Progress** — streaks, This Week and a Last 30 Days comparison on Home, per-exercise stats with full history and estimated 1RM trends, a calendar back to your first activity, and a weight chart with pinch zoom and a weight prediction
- **Steps** — daily step counter with a goal that keeps counting in the background, even when you don't open the app
- **Tools** — workout checklist, one-rep max and plate calculators (down to 0.5 kg plates), bulk exercise rename, and a running pace calculator
- **Navigation** — four main tabs (Timer, Workouts, Home, Weight) plus More for Stats, Calendar and Sessions, with one button beside them that adds on each page or opens Settings
- **Own server (optional)** — link your own training log server to send it your sessions, sets, weight and steps, sync the checklist and accent colour, see its activities in Sessions and the Calendar, and open its page from the top bar
- **Also** — notes, Spotify or Metrolist controls, local and Google Drive backups (Drive with Premium), a demo mode, an accent colour from presets or a colour picker, or matched to the album art of what's playing, adjustable brightness and font size, and four plate-coloured app icons

## Install

Download the APK from [Releases](https://github.com/SeveriT/Overclock/releases). After that, the app checks for new versions and updates itself.

## Built with

- Kotlin and Jetpack Compose (Material 3)
- Room, Navigation Compose, WorkManager
- Google Drive API, Firebase Remote Config
- Bluetooth Low Energy for heart rate straps
- Developed with help from [Claude Code](https://claude.com/claude-code), Anthropic's AI coding assistant
- Design inspired by [Next Player](https://github.com/anilbeesetti/nextplayer) and [Metrolist](https://github.com/MetrolistGroup/Metrolist)

## License

GNU General Public License v3.0. See [LICENSE](LICENSE).
