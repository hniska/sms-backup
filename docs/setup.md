# Setup

This guide tells you how to set up Google Cloud, build the app, install it and start the first backup.

## 1. Google Cloud

Do these steps one time. Use an administrator account of your Google Workspace, or a user that can make projects.

1. Go to <https://console.cloud.google.com/>. Make a new project, for example `sms-backup`, or use one that you have.
2. Go to **APIs & Services → Library**. Find **Gmail API** and push **Enable**.
3. Go to **Google Auth Platform → Branding** (old name: **OAuth consent screen**). Write an app name, for example `SMS Backup`, and your email.
4. Go to **Audience**. Set the user type to **Internal**. With "Internal", Google does not need to verify the app, and only users in your Workspace can use it.
5. Go to **Data Access**. Add these scopes:
   - `https://www.googleapis.com/auth/gmail.insert`
   - `https://www.googleapis.com/auth/gmail.labels`
   - `https://www.googleapis.com/auth/userinfo.email`
6. Go to **Clients → Create client**. Select **Android** as the application type.
   - Package name: `se.niska.smsbackup`
   - SHA-1 certificate fingerprint: the SHA-1 of the key that signs your APK. See [step 2](#2-signing-key).

The app does not need the client ID or a downloaded JSON file. Google finds the client from the package name and the SHA-1.

If you sign with more than one key (for example debug and release), make one Android client for each SHA-1.

A new client can need some minutes (sometimes hours) before it works.

To check that the Gmail API is on (with the [gcloud CLI](https://cloud.google.com/sdk)):

```sh
gcloud services list --enabled --project YOUR_PROJECT | grep gmail
```

## 2. Signing key

**Debug key.** The Android tools make it the first time that you build. Get its SHA-1:

```sh
mise exec -- keytool -list -v -keystore ~/.android/debug.keystore -storepass android -alias androiddebugkey | grep SHA1
```

**Release key.** Make it one time and keep it safe. If you lose it, you cannot update the installed app; you must remove it and install again.

```sh
mise exec -- keytool -genkeypair -v -keystore ~/keys/smsbackup.jks -alias smsbackup -keyalg RSA -keysize 4096 -validity 10000
mise exec -- keytool -list -v -keystore ~/keys/smsbackup.jks -alias smsbackup | grep SHA1
```

Do not put a keystore or its passwords in the repository. The `.gitignore` file blocks `*.jks` and `*.keystore`.

## 3. Build and install

You need the Android SDK and [mise](https://mise.jdx.dev/). The file `mise.toml` selects Java 21.

```sh
mise install
./gradlew installDebug          # build and install the debug APK on the connected phone
```

For a release APK signed with your own key:

```sh
export SMSBACKUP_KEYSTORE=~/keys/smsbackup.jks
export SMSBACKUP_KEYSTORE_PASSWORD=...
export SMSBACKUP_KEY_ALIAS=smsbackup
export SMSBACKUP_KEY_PASSWORD=...
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

### Install over Wi-Fi

On the phone, open **Developer options → Wireless debugging → Pair device with pairing code**. Then:

```sh
adb pair PHONE_IP:PAIRING_PORT PAIRING_CODE
adb devices                     # the phone connects by itself on the same network
```

## 4. First start

The app shows a setup list until all steps are done.

1. **Allow access.** Push **Allow** and allow SMS, call log, contacts, calendar and notifications.
2. **Connect your Google account.** Select your Workspace account and allow the access. The app then makes the Gmail label.
3. **Select a calendar for calls.** Tip: first make a new calendar, for example `Calls`, in Google Calendar. Then the calls are not in your main calendar. If the calendar is not in the list, open Google Calendar on the phone and make sure that the calendar syncs.
4. **Let the backup run in the background.** Recommended. Some phones (for example Samsung and Xiaomi) stop background work. On Samsung, also go to **Settings → Battery → Background usage limits** and make sure that the app is not a "sleeping app".

Then push **Back up now**. The first backup copies all messages and calls on the phone. A notification shows the progress. You can close the app.

If a step fails, see [Troubleshooting](how-it-works.md#troubleshooting).
