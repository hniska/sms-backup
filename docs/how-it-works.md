# How it works

## Backup

- The app reads the SMS, MMS and call log databases on the phone.
- It adds each SMS and MMS to Gmail with the Gmail API (`users.messages.insert`). The message does not go through email delivery and does not get a spam check. Gmail uses the date of the SMS as the email date.
- All messages with one person, or with one group, are in one Gmail thread. The first message makes the thread. The app keeps the thread ID of each conversation.
- It writes each call as an event in the calendar that you select, through the Android calendar database. Android syncs the calendar to Google Calendar.
- The first backup copies all items on the phone. After that, the app copies only new items.

### Position and duplicates

For each type (SMS, MMS, calls) the app keeps the position of the last item that is done. Uploads run in parallel and can end in a different order, so the app also keeps the items after the position that are done. A stop at any time (no network, Gmail limit, phone restart) does not give gaps or duplicates.

The app waits for an SMS that is still in the outbox, so that it is not lost when it becomes "sent". After 24 hours, the app skips it.

### Speed

Gmail adds messages to one mailbox mostly one after the other. Measured with a real mailbox:

| Uploads at the same time | Messages each second |
|---|---|
| 1 | about 1.0 |
| 4 | about 1.5 |
| 8 (used) | about 1.8 |

When Gmail says "too many requests", the app waits 1, 3 and 10 seconds and tries again.

## Schedule

| Setting | Default | What it does |
|---|---|---|
| Back up new items at once | On | Starts a backup about 30 seconds (at most 2 minutes) after a new SMS, MMS or call. |
| Regular backup | Every hour | Every 15 minutes, every hour, every 6 hours, once a day, or off. Android does not allow less than 15 minutes. |
| Only on Wi-Fi | Off | Automatic backups wait for Wi-Fi. **Back up now** always runs. |

Only one backup runs at a time. A backup that starts while one runs waits until the first one ends.

## Email format

| Field | Value |
|---|---|
| Subject | `SMS with <name>`. The same for SMS and MMS, so that they are in one thread. |
| From / To | The contact as `Name <+46701234567@sms.invalid>`, and your own address. |
| Date | Date of the message. |
| Body | Text of the message. MMS pictures, videos and contact cards are attachments. |
| `X-SmsBackup-*` headers | Type, ID, number, direction and date. For a restore tool in the future. |

The app does not copy MMS attachments that are larger than 20 MB in total. The email then has a note about the missing attachment.

## Calendar format

- Title: `Incoming call: Anna`, `Outgoing call: Anna`, `Missed call: Anna`, `Rejected call: …`, `Voicemail: …`.
- Start: start of the call. End: start plus duration. Calls with no duration get 1 minute.
- Description: number, type and duration.
- The app does not add blocked calls.
- The event shows as "free", not "busy".

## Limits

- RCS chat messages (Google Messages "chat") are not in the SMS database. The app cannot copy them.
- The phone keeps only some old calls (often 500–1000). The first backup can copy only these.
- If you delete a Gmail thread, new messages for that person start a new thread.
- **Back up everything again** copies all items again. Items that are already in Gmail or in the calendar will be there two times.

## Troubleshooting

| Message or problem | Cause and fix |
|---|---|
| "Google does not know this app" (`UNREGISTERED_ON_API_CONSOLE`) | There is no Android OAuth client with this package name and SHA-1. Make it ([setup](setup.md#1-google-cloud)), or compare the SHA-1 that the app shows with the client. Wait some minutes after you make it. |
| "Connected, but the Gmail test failed" with HTTP 403 | The Gmail API is off in the Cloud project, or the scopes are missing. |
| "Connect your Google account again" | The access was removed or has expired. Push **Connect again**. |
| The backup does not start by itself | The phone stops background work. Allow background work ([setup](setup.md#4-first-start)). |
| "The … database on the phone was reset" | The phone has new message or call databases (new phone, restore). Push **Back up everything again**. |
| No calendar in the list | Add your Google account on the phone and make sure that the calendar syncs in Google Calendar. |
