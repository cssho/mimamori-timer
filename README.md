# Mimamori Timer

English | [日本語](README.ja.md)

A parental control app that limits daily screen time on a child's Android device.
It is meant to be used alongside Google Family Link. Family Link's limits can be lifted for a while after the device restarts, and this app keeps the limit in place during that time.

The app's interface and notifications are available in English and Japanese, following the language of the child's device. In Japanese the app is named 見守りタイマー.

This is an unofficial app. It is not affiliated with or endorsed by Google. Google, Android and Family Link are trademarks of Google LLC.

## Features

- Covers non-exempt apps with a blocking screen once total daily use exceeds the limit (120 minutes by default). The limit can be set for every day or per day of the week
- Optionally follows Family Link (off by default): if Family Link's limit is lifted by a restart, it keeps blocking the apps Family Link had blocked until midnight. While following, the weekday limits are not used; only a longer safety cap (180 min by default) applies, and the main screen shows whether Family Link's limit is on instead of the time left
- Keeps the day's usage count across restarts
- Always allows the home screen, phone, clock, settings and similar apps, and lets you add more exempt apps
- Sends a notification with extend buttons (30, 60 and 120 minutes) to the parent's phone when the limit is near (10 minutes left) and when it is reached. Tapping a button extends today's limit without touching the child's device
- Protects setting changes and on-device time extensions with a parent PIN (6 digits or more)
- Covers each Settings screen as soon as it opens and only lets it be used after checking that this app's name is not on it. Screens that show the name, such as App info, are closed, so Force stop cannot be tapped even by trying again and again
- Notifies the parent through [ntfy](https://ntfy.sh/) of events such as a restart after the limit, revoked permissions, or an attempt to open this app's settings pages
- Sends a signal to [Healthchecks.io](https://healthchecks.io/) about every 15 to 26 minutes, so the parent is alerted if it stops
- Turns its accessibility service back on if it gets switched off, for example after safe mode (needs a one-time setup from a PC)

## Build

You need JDK 17 or later and the Android SDK (compileSdk 37). The app supports Android 11 (API 30) and later.

```
./gradlew assembleDebug lintDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
An update installs over an existing copy only if it is signed with the same key. Keep the key somewhere safe, outside this repository.

## Setup

1. Install and open the APK, then set a parent PIN
2. Allow usage access and enable the accessibility service
3. Exclude the app from battery optimization
4. On the parent's phone, subscribe in ntfy to the topic shown under "Parent notifications"
5. Create a check in Healthchecks.io (Period 30 minutes, Grace 1 hour) and enter its ping URL in the app
6. To enable automatic recovery, run this once from a PC:
   ```
   adb shell pm grant jp.local.timeguard android.permission.WRITE_SECURE_SETTINGS
   ```
7. Turn off USB debugging and developer options

Anyone who knows the ntfy topic can read the notifications and tap the extend buttons. Keep the topic and the ping URL private.

## Data sent off the device

- ntfy: the type of event, the time, and the amount of usage
- Healthchecks.io: only a signal that the app is running

From ntfy, the app receives the instructions sent by the extend buttons (a date and a number of minutes).

The app does not send the list of apps, screen contents, or messages.

## Limitations

- Tested on one physical device only: AQUOS sense10 (Android 16), in Japanese. English was checked on an Android 16 emulator
- It can take about an hour and a half to notice that the signal has stopped
- After a restart, the app only sends the signal until the device is unlocked for the first time
- A call already in progress when the limit is reached may not be cut off
- The app does not use device administrator rights, so it cannot prevent every way of stopping it
- Before using it, explain the limit and the notifications to the person whose device it is
- Provided without warranty
- The app does not run in safe mode, so preinstalled apps such as Chrome may be usable there. It recovers after a normal restart
- With automatic recovery on, the accessibility service comes back even if a parent turns it off. To stop the app, unlock settings with the parent PIN and uninstall it
- Following Family Link works by watching which apps Family Link suspends. It treats the limit as active when at least half of the apps are suspended, and it has been checked only on an emulator with simulated suspensions
- When the limit is lifted right after a restart, or within 2 minutes before shutting down, it is treated as a bypass. If a parent grants more time in Family Link at such a moment, add time in Mimamori Timer as well
- The app cannot read the limit set in Family Link. On a day when you raise Family Link's limit above the safety cap while following, also extend Mimamori Timer with the buttons in the notification
- The extend buttons need the child's device to be online. They take effect in about 30 seconds while a limited app is in use, and otherwise at the next signal (about every 15 to 26 minutes)

## License

[MIT](LICENSE)
