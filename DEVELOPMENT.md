# Development

Notes for building and changing SMS Relay. The [README](README.md) says what the app does, and [INSTALL.md](INSTALL.md) how to install a release.

The app needs no server, no linked device and no SMS provider, and has no dependencies beyond the Android SDK.

## How it works

The app has three tabs: **Forwarding** (on/off, target number, daily limit, missed calls), **Whitelist** (what to forward) and **History** (what was seen and what happened to it).

- **Reading notifications.** `MessageListener` is a `NotificationListenerService`. Once you allow notification access, Android hands it every notification of every app. It skips notifications that are in progress, such as music, navigation and downloads.
- **Chats and apps.** A notification that carries a list of messages is a conversation, and each conversation gets its own entry: one per WhatsApp or Signal chat, and the same for any other messaging app. Every other notification is filed under its app, one entry per app.
- **Whitelist.** Every app or chat that produces a notification is added to the list on the main screen, switched off. Switch one on to forward it. Notifications that are already on screen when access is granted are added too, without being sent.
- **Chats that have not written yet.** A chat only shows up after its first notification, which is too late for someone who rarely writes. "Add a chat by name" below the list takes the name of a person or group, typed or picked from the phone's contacts. The entry waits at the top of the list. When a chat with that name sends a message, in any app, the chat is switched on and that message is forwarded; from then on it is a normal entry under its app. The name has to be the one the messaging app shows, but letter case, accents, spaces, punctuation and emoji are ignored. Picking a contact needs no contacts permission: Android hands over only the contact you pick.
- **Finding your way.** Entries that are switched on are listed first, each with its app's icon. Of the entries that are off, the eight most recent are shown, with a button for the rest. The whitelist and the history each have a search field, and History can be limited to whitelisted apps and chats or to what was sent. Showing the icons needs the permission to see which apps are installed.
- **Grouped by app.** The chats of one app sit together under the app's row. Closed, an app shows only the chats that are on; tap the row to see them all.
- **Hidden apps.** Hold an app or one of its entries, or tap one of its notifications under History, and choose "Hide app". A hidden app is ignored completely: not listed, not kept in History and not forwarded. "Hidden apps" below the whitelist brings it back.
- **Filters.** Each whitelist entry can have texts to filter out: a notification whose title or text contains one, in any letter case, is not forwarded. Tap a notification under History to make a filter from it; its words are offered as buttons. Hold a whitelist entry, or tap its "Filters out" line, to see and remove its filters.
- **Sending.** A whitelisted message goes out as one SMS to the target number. Long texts are cut to fit a single SMS, so the daily limit counts real SMSes. One SMS holds 160 characters of the SMS alphabet, or 70 once it contains anything else.
- **Plain text.** A message that fits in one SMS is sent as it came in. One that does not fit is rewritten first, so it gets the 160 characters. Emoji with a well-known typed form become that form (":)", "<3", "(y)") and other emoji are left out; a message of only such emoji is sent as "(emoji)". Curly quotes, long dashes and similar characters become their plain form. Accented letters lose the accent ("Zoë" becomes "Zoe") when the whole text then fits the SMS alphabet; text in another script keeps its letters. History still shows the notification as it came in.
- **Shortened names.** SMS is not encrypted, so the SMS carries a person's first name and only the initial of each name after it: "Anna Visser" becomes "Anna V." and "Jan van den Berg" becomes "Jan v.d.B." A sender who is not a contact shows as the last four digits of the number. Group titles are sent as they are. The app itself still shows full names.
- **Missed calls.** An optional switch, off by default. When it is on, each missed call is sent as an SMS with the time, the caller's shortened name and the full number, so you can call back from a phone that does not have the caller in its contacts. It reads the phone's call log, for which Android asks permission when you switch it on. Calls missed before you switched it on are not sent, and missed calls count toward the daily limit.
- **Switch on at a place.** Set an area with "Save this place" and a radius of 200 m, 500 m or 1 km. When the phone arrives there, forwarding switches on; when it leaves, it switches off again. This happens whatever you switched on or off yourself before; a choice made by hand lasts until the phone next arrives or leaves. After a restart, an update or a change to the area while the phone was there, forwarding is off until Android confirms that the phone is still there. It uses Android's own location alerts, not Google's, so it also works on phones without Google services. It needs location access "Allow all the time". Android checks such areas about every 30 minutes, or sooner when another app asks for the location, so the switch can lag by that much. Each switch is noted in the history.
- **Summary on arrival.** An optional switch under the area, off by default. When arriving switches forwarding on, one SMS lists who wrote or called while it was off, with a count per chat but without the messages. It counts toward the daily limit. It is made from the history, so it covers at most the last 200 notifications.
- **Daily limit.** The app sends at most the configured number of SMS per calendar day (default 5). The last SMS of the day ends with "[SMS budget 5/5]" if that fits. If it does not fit, a separate SMS says that the limit is reached as soon as a message is held back; it comes on top of the limit, and at most once a day unless the limit or the count is changed. A send that fails does not count, and a button resets the day's count. The panel at the top shows the day's budget as one segment per SMS; tapping that panel turns forwarding on or off.
- **On/off tile.** A Quick Settings tile pauses and resumes forwarding: swipe down from the top of the screen and tap "Forward to SMS". It also shows how many SMS went out today. The app has a button to add the tile (Android 13 and later); on older versions, edit the Quick Settings panel and drag it in.
- **History.** The last 200 notifications are shown with what happened to each: sent, failed, not on the whitelist, filtered out, limit reached and so on. Android does not let an app read the phone's own notification history, so this list starts when notification access is granted.

The app is in English and Dutch and follows the phone's language. On Android 13 and later you can pick a language for this app alone under Settings > Apps > SMS Relay > Language. The SMS for a missed call is written in the same language.

It uses the IBM Plex typefaces, with a light and a dark scheme, and follows the phone's setting unless you pick one under Appearance on the Forwarding tab.

Settings, the chat list and the log live in the app's private storage and are excluded from backups.

## How it keeps running

Nothing has to start the app. Android itself binds `MessageListener` for as long as notification access is granted: at boot, after a crash and after an update. The app does not need to be open and has no notification of its own. If Android drops the connection, the listener asks to be bound again.

What can still stop it is a phone maker's battery saver. If forwarding stops after a day or so, set the app's battery use to "Unrestricted" in system settings.

## Build

Open this folder in Android Studio and run it, or from a terminal:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

A release build needs the signing key, which is kept outside the repository. Add a line `signing.file=/path/to/signing.properties` to `local.properties`; that file holds `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Then:

```bash
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

An app signed with one key cannot be updated with an APK signed with another. Keep the key and its password safe: without them, users have to uninstall to get a new version.

## Testing without WhatsApp or Signal

Notifications posted from `adb` show up under the app "Shell":

```bash
adb shell cmd notification allow_listener dev.thedutch.smsrelay/dev.thedutch.smsrelay.MessageListener
adb shell pm grant dev.thedutch.smsrelay android.permission.SEND_SMS
adb shell "cmd notification post -S messaging --conversation 'Family' --message 'Anna:Dinner at six?' fam x"
adb shell "cmd notification post -S bigtext -t 'School' n1 'Nieuwsbrief week 12'"
```

This is how the app was tested, on an Android 15 emulator: chats appear in the whitelist, a ticked chat is forwarded, a long message with an emoji is cut to one SMS, and the third message is refused at a limit of two. Filters were tested the same way: a notification with a filtered word is held back and the next one without it passes. So was adding a chat by name, on an Android 16 emulator: a name typed in lower case was matched to the chat's first message, which was sent, while another chat stayed off.

The app is also in daily use with the real WhatsApp and Signal apps. Adding a chat by name has so far only been tested with notifications posted from `adb`.

## Limits of the approach

- Only messages that produce a notification are seen. Muted chats and chats that are open on the phone are missed.
- Signal must be set to show name and message in notifications.
- A chat added by name is found by its name alone. If chats in two apps share that name, only the first one to send a message is switched on.
- Every notification the app sees is kept in its History list on the phone, including ones from apps that are not switched on. That can include one-time codes.
- An app that updates one notification repeatedly with new text produces one entry per update.
- Media arrives as whatever the notification says, for example "Photo".
- Google Play restricts the SMS permission to default SMS apps, so this app is for sideloading.

## Screenshots

The screenshots in the README come from an emulator with made-up chats, not from a real phone.
