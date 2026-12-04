# SMS Backup

A small Android app for personal use. It does two things:

1. It copies SMS and MMS to a label in Gmail (default label: `SMS`).
2. It writes each phone call as an event in a calendar.

The app does not restore messages. It does not send email. You install it yourself (it is not on Google Play).

## How it works

- The app reads the SMS, MMS and call log databases on the phone.
- For Gmail, it uses the Gmail API (`users.messages.insert`). Each message becomes one email. All messages with one person (or one group) are in one Gmail thread. The email date is the date of the SMS.
- The messages do not go to the inbox. They have only the label. They are not "unread".
- For calls, it writes events to a calendar on the phone. Android syncs that calendar to Google Calendar.
- The first backup copies all old messages and calls. After that, the app copies only new items.
- The backup starts:
  - about 30 seconds after a new SMS, MMS or call (setting **Back up new items at once**),
  - at a regular interval: every 15 minutes, every hour (default), every 6 hours, once a day, or off (setting **Regular backup**),
  - when you push **Back up now**.
- With **Only on Wi-Fi**, automatic backups wait for Wi-Fi. **Back up now** always runs.
- The app remembers the last item that it copied. If a backup stops (no network, Gmail limit), the next backup continues from that item. You do not get duplicates.

## Setup

### 1. Google Cloud (one time)

Do these steps with an administrator account of your Google Workspace, or with a user that can make projects.

1. Go to <https://console.cloud.google.com/> and make a new project, for example `sms-backup`.
2. Go to **APIs & Services → Library**. Find **Gmail API** and push **Enable**.
3. Go to **Google Auth Platform → Branding** (old name: **OAuth consent screen**).
   - Set **User type** to **Internal**. With "Internal", Google does not need to verify the app. Only users in your Workspace can use it.
   - Write an app name, for example `SMS Backup`, and your email.
4. Go to **Data Access** (scopes). Add these scopes:
   - `https://www.googleapis.com/auth/gmail.insert`
   - `https://www.googleapis.com/auth/gmail.labels`
   - `https://www.googleapis.com/auth/userinfo.email`
5. Go to **Clients → Create client**. Select **Android**.
   - Package name: `se.niska.smsbackup`
   - SHA-1 certificate fingerprint: the SHA-1 of the key that signs the APK (see step 2).
   - You do not need a client ID in the app. Google finds the client from the package name and the SHA-1.

If you sign with more than one key (debug and release), make one Android client for each SHA-1.

### 2. Get the SHA-1 of the signing key

Debug key (made by the Android tools):

```sh
mise exec -- keytool -list -v -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey | grep SHA1
```

Your own release key (make it one time, and keep it safe):

```sh
mise exec -- keytool -genkeypair -v -keystore ~/keys/smsbackup.jks -alias smsbackup -keyalg RSA -keysize 4096 -validity 10000
mise exec -- keytool -list -v -keystore ~/keys/smsbackup.jks -alias smsbackup | grep SHA1
```

### 3. Build and install

You need Java 21 (from `mise.toml`) and the Android SDK.

```sh
mise install
./gradlew assembleDebug                 # debug APK
./gradlew installDebug                  # install on the connected phone
```

Release APK (signed with your own key):

```sh
export SMSBACKUP_KEYSTORE=~/keys/smsbackup.jks
export SMSBACKUP_KEYSTORE_PASSWORD=...
export SMSBACKUP_KEY_ALIAS=smsbackup
export SMSBACKUP_KEY_PASSWORD=...
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Do not put the keystore or the passwords in the repository.

### 4. In the app

1. Push **Give permissions** and allow all.
2. Push **Allow background work**. Some phones (for example Samsung and Xiaomi) stop background work. Then the backup does not start by itself. On these phones, also look in the battery settings of the phone.
3. Push **Connect Google account**. Select your Workspace account and allow the access. The app then makes the Gmail label.
4. Select a calendar for the calls. Tip: make a new calendar `Calls` in Google Calendar first. Then the calls are not in your work calendar. If you do not see the calendar, open Google Calendar on the phone and make sure that the calendar syncs.
5. Push **Back up now**. The first backup takes a long time: Gmail accepts about 2 messages each second from one mailbox (measured), so 15 000 SMS take about 2 hours. You see a notification with the progress while it runs. You can close the app.

## Email format

| Field | Value |
|---|---|
| Subject | `SMS with <name>` (same for SMS and MMS, so that they are in one thread) |
| From / To | The contact as `Name <+46701234567@sms.invalid>` and your own address |
| Date | Date of the SMS |
| Body | Text of the message. MMS pictures and videos are attachments. |
| `X-SmsBackup-*` headers | Type, id, number, direction and date (for a restore tool in the future) |

MMS attachments larger than 20 MB in total are not copied. The email then has a note about the missing attachment.

## Calendar format

- Title: `Incoming call: Anna`, `Outgoing call: Anna`, `Missed call: Anna`, `Rejected call: …`, `Voicemail: …`
- Start: the start of the call. End: start plus duration. Calls with no duration get 1 minute.
- Description: number, type and duration.
- Blocked calls are not added.
- The event shows as "free", not "busy".

## Limits

- RCS chat messages (Google Messages "chat") are not in the SMS database. The app cannot copy them.
- The phone keeps only some of the old calls (often 500–1000). The first backup can copy only these.
- If you delete a Gmail thread, new messages for that person start a new thread.
- **Reset** copies everything again. Items that are already in Gmail or in the calendar will be there two times.
- On a new phone, install the app again and push **Reset** if the app shows "database was reset". The app does not copy its state with Android backup.

## Development

```sh
./gradlew testDebugUnitTest          # JVM tests (MIME, Gmail client, sync engine, rules)
scripts/e2e-emulator.sh              # with a running emulator: sends SMS and a call, then runs device tests
```

The device tests use the real SMS, call log and calendar databases of the emulator, and a fake Gmail.

Do not run `connectedDebugAndroidTest` on your phone. After the tests, Gradle removes the app, and this deletes the settings and the backup progress. The script runs only on an emulator. If a phone is also connected, it selects the emulator with `ANDROID_SERIAL`. A test with the real Gmail needs your OAuth client, so do it by hand on the phone.

Code map:

| Path | Content |
|---|---|
| `sync/SyncEngine.kt` | Main logic: cursors, order, errors. No Android code. |
| `mime/` | Makes the RFC 822 email from an SMS/MMS |
| `gmail/GmailClient.kt` | Gmail REST calls (labels, insert) |
| `source/` | Readers for SMS, MMS, call log and contacts |
| `calendar/` | Call → event, and write to the calendar |
| `auth/GoogleAuth.kt` | Google sign-in and access tokens |
| `sync/Scheduler.kt`, `sync/SyncWorker.kt` | When the backup runs (WorkManager) |
| `data/AppStore.kt` | Settings and state (DataStore) |
| `ui/` | The one screen of the app |

## License

MIT. See [LICENSE](LICENSE).
