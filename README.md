<div align="center">

# SMS Backup

**Your text messages in Gmail. Your phone calls in your calendar.**

A small Android app that copies SMS and MMS to a Gmail label and writes each phone call as a calendar event.
It only makes a copy. Nothing goes to other servers.

[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](docs/setup.md)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3-7F52FF?logo=kotlin&logoColor=white)](gradle/libs.versions.toml)

[Features](#features) · [Getting started](#getting-started) · [Privacy](#privacy) · [Documentation](#documentation) · [Development](#development)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/home-dark.png">
  <img src="docs/images/home-light.png" alt="Main screen: backup status with totals and the Back up now button" width="270">
</picture>
&nbsp;&nbsp;
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/settings-dark.png">
  <img src="docs/images/settings-light.png" alt="Settings: calendar for calls, schedule and Wi-Fi options" width="270">
</picture>

</div>

## Why

[SMS Backup+](https://github.com/jberkel/sms-backup-plus) showed that Gmail is a good archive for text messages: you can search them, and they stay when you change phones. This app keeps only two features of it, backup of messages to Gmail and of calls to a calendar, and makes them again with current Android and Google APIs.

## Features

- **SMS and MMS in Gmail.** Each message becomes an email with the date of the message. Pictures and videos are attachments. All messages with one person or group are in one Gmail thread.
- **Calls in your calendar.** Each call becomes an event: *Incoming call: Anna*, with the start time, the duration and the number.
- **Out of your inbox.** Messages get only a label (default `SMS`). They do not go to the inbox and are not unread.
- **Automatic.** A backup starts some seconds after a new SMS or call, and at an interval that you select. You can limit it to Wi-Fi.
- **Safe to stop.** If the backup stops (no network, Gmail limit, phone restart), the next backup continues at the same item. You get no gaps and no duplicates.
- **Small permissions.** The Gmail access lets the app add messages and labels only. The app cannot read your mail.

## Getting started

You need:

- An Android 10 (or newer) phone with Google Play services.
- A Google account. The setup is tested with a **Google Workspace** account and an "Internal" OAuth app.
- A computer with the Android SDK and [mise](https://mise.jdx.dev/) (it installs Java 21).

The app is not on Google Play. You build it and install it on your own phone.

1. **Set up Google Cloud** one time: enable the Gmail API and make an Android OAuth client. See [docs/setup.md](docs/setup.md#1-google-cloud).
2. **Build and install** with the phone connected (USB or wireless debugging):

   ```sh
   git clone https://github.com/hniska/sms-backup.git
   cd sms-backup
   mise install
   ./gradlew installDebug
   ```

3. **In the app**, do the steps in the setup list: give the permissions, connect your Google account and select a calendar. Then push **Back up now**.

The first backup copies all messages and calls that are on the phone. Gmail accepts about 2 messages each second, so 15 000 SMS take about 2 hours. You can close the app while it runs.

## What you get

In Gmail, under the label `SMS`:

```text
From:    Anna Berg <+46701234567@sms.invalid>
To:      you@example.com
Subject: SMS with Anna Berg
Date:    Tue, 14 Nov 2023 23:13:20 +0100

Hej! Ska vi ses på fredag?
```

In the calendar that you select:

```text
Incoming call: Anna Berg        14:05–14:07
Number: +46701234567
Type: Incoming call
Duration: 2:05
```

## Privacy

- The app reads SMS, MMS, the call log and contact names on the phone.
- It sends the messages, with the contact names, only to **your own Gmail**, through the Gmail API. Calls go to a calendar on the phone, and Android syncs that calendar to your Google account.
- It has no server, no analytics and no advertising.
- Google Play services keeps the sign-in. The app keeps only its settings and its backup position, and Android backup does not copy them.

## Documentation

| Guide | Content |
|---|---|
| [Setup](docs/setup.md) | Google Cloud, signing keys, build, install and first start |
| [How it works](docs/how-it-works.md) | Email and calendar format, schedule, limits and troubleshooting |
| [Development](docs/development.md) | Tests, emulator scripts and code map |

## Development

```sh
./gradlew testDebugUnitTest      # JVM tests
scripts/e2e-emulator.sh          # device tests on a running emulator
```

See [docs/development.md](docs/development.md) before you run device tests: they remove the app from the device.

## License

MIT. See [LICENSE](LICENSE).
