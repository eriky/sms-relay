# Installing SMS Relay

SMS Relay is not in the Play Store, so you install the APK file yourself. It needs Android 9 or later and a SIM that can send SMS.

## Steps

1. Download `sms-relay-<version>.apk` from the repository's Releases page.
2. Open the file. Android asks whether your browser or file app may install apps; allow it.
3. If Play Protect warns about an unknown app, tap **More details**, then **Install anyway**. Phones without Google services, such as /e/OS, skip this step.
4. On Android 13 and later, sideloaded apps are blocked from notification access at first. Open **Settings > Apps > SMS Relay**, tap the three-dot menu at the top right and choose **Allow restricted settings**.
5. Open the app and tap **Allow notification access**, then switch on SMS Relay in the list.
6. Tap **Allow sending SMS**.
7. On the Forwarding tab, enter the number to send to and set the daily limit.
8. Wait for notifications to come in. Each app and chat appears on the Whitelist tab, switched off. Switch on what you want forwarded. For someone who rarely writes, tap **Add a chat by name** below the list and enter the name as your messaging app shows it: the chat is switched on when its first message arrives.

Optional: switch on **Missed calls** on the Forwarding tab, set a place where forwarding switches on by itself, and add the on/off tile to Quick Settings with the button at the bottom of that tab.

## Gotchas

- **"App not installed" when updating.** The installed copy was signed with a different key, for example a test build. Uninstall it first. This deletes its settings, whitelist and filters.
- **An older "Chat to SMS" is installed.** Early test builds went by that name and are a separate app. Uninstall it, or both apps forward and every SMS arrives twice.
- **Updates.** Install the new APK over the old one. Settings are kept.
- **Forwarding stops after a while.** The phone's battery saver has stopped the app. Set **Settings > Apps > SMS Relay > Battery** to **Unrestricted**.
- **Nothing arrives from Signal.** In Signal, open **Settings > Notifications** and set **Show** to **Name and message**.
- **Some messages are missing.** Only notifications are seen. A muted chat, or a chat that is open on screen, produces no notification.
- **SMS are not sent on a dual-SIM phone.** Choose a default SIM for SMS in the phone's SIM settings, instead of "Ask every time".
- **Switching on at a place is slow, or doesn't happen.** Android checks the area about every 30 minutes, so forwarding can switch on up to half an hour after you arrive. Location access must be set to **Allow all the time**, and location must be on.
- **Cost.** Each forwarded notification is one SMS on your own plan. The daily limit caps it; the default is 5.
- **Privacy.** SMS is not encrypted, so people's names are shortened to a first name and initials. The History tab keeps the last 200 notifications on the phone, including those of apps that are switched off. That can include one-time codes. Hide an app to have its notifications ignored entirely.

## Checking the file

Release builds are signed with this certificate:

```
SHA-256: 1d:92:96:75:f8:25:df:9a:89:c6:55:76:05:4d:56:62:df:d9:17:55:f1:8b:b9:fa:8e:e4:2c:30:23:64:b5:60
```

Check a downloaded file with `apksigner verify --print-certs sms-relay-<version>.apk` from the Android SDK build tools.
