# SMS Relay

SMS Relay forwards the notifications you choose from your Android phone as SMS to another phone. It is made for the days you leave your smartphone at home and carry a basic phone that only does calls and SMS. Messages from the people who matter still reach you, and so do missed calls.

<p align="center">
  <img src="screenshots/forwarding.png" width="300" alt="The Forwarding tab: forwarding is on and 2 of 5 SMS were sent today">
  &nbsp;
  <img src="screenshots/whitelist.png" width="300" alt="The Whitelist tab: WhatsApp and Signal chats, each with its own switch">
</p>

## What it does

- Forwards messages from WhatsApp, Signal and any other app that shows notifications, each as one SMS.
- Forwards nothing until you switch it on. You choose per app, and per chat in messaging apps.
- Lets you add someone by name who rarely writes, so their first message gets through too.
- Filters out notifications that contain words you pick.
- Forwards missed calls with the caller's number, so you can call back.
- Stops at a daily limit, so the number of SMS stays small. The default is 5, and the last SMS of the day ends with "[SMS budget 5/5]".
- Can switch on by itself when the phone is at a place you set, such as home, and off again when it leaves. It can then send one SMS with who wrote or called while it was off.
- Has a Quick Settings tile to pause and resume forwarding.
- Shows under History what came in and what happened to it.

The app is in English and Dutch, with a light and a dark theme.

## Install

SMS Relay needs Android 9 or later and a SIM that can send SMS. It is not in the Play Store, because Google Play only allows apps to send SMS when they are the phone's default SMS app. You install the APK file yourself:

1. Download the APK from the [latest release](https://github.com/eriky/sms-relay/releases/latest).
2. Follow the [install guide](INSTALL.md). It lists the permissions to grant and the usual problems.

Each forwarded notification is one SMS on your own plan.

## Privacy and safety

- The app has no internet permission. The only thing it can send is the SMS to the number you set.
- It does not log in to WhatsApp or Signal. It reads the notifications your phone already shows.
- There is no account, no server and no tracking. Settings and history stay on the phone and are left out of backups.
- SMS is not encrypted, so choose what you switch on. Names are shortened in the SMS: "Anna Visser" becomes "Anna V."
- Notification access lets the app see every notification on the phone. History keeps the last 200, also from apps that are switched off, and that can include one-time codes. Hide an app to have it ignored completely.
- The call log is only read if you switch on missed calls, and location is only used if you set a place. The place is stored on the phone.
- The code is open source and uses no third-party libraries. Releases are signed, and the install guide shows how to check a download.

## Good to know

- Only messages that produce a notification are forwarded. A muted chat, or a chat that is open on screen, produces none.
- Signal has to be set to show the name and message in its notifications.
- A message that fits in one SMS is sent as it is. An SMS with an emoji only has room for 70 characters instead of 160, so a longer message is rewritten: each emoji becomes its typed form, such as :) or <3, or is left out, and curly quotes and accents are made plain.
- A message that is still too long is cut to one SMS, and a photo arrives as the word "Photo".

## More

Made by [The Dutch Dev](https://thedutch.dev) and released under the [MIT License](LICENSE). The IBM Plex fonts have their own license, in [LICENSE-fonts.txt](LICENSE-fonts.txt). To build or change the app, see [DEVELOPMENT.md](DEVELOPMENT.md).
