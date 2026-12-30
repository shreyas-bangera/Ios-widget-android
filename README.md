# iOS-style calendar for Android

A calendar app and two home-screen widgets with the look and motion of the iOS 26 calendar, in light and dark.
It shows the events from the Google account on your phone.

![Month, event page, pictures, and the light look](docs/calendar.png)

![Agenda and Up Next widgets in light and dark](docs/widgets.png)

## The calendar

- **Year, month and day** open out of one another. The month can be List (dates above the day's events),
  Compact, Stacked or Details; the day can be Single Day, Multi Day or List. Swipe or use the arrows to turn the month,
  and tap a day twice to open it.
- **Pictures and icons** for events, picked from the title or by you, including your own photos. These stay on the phone:
  Google Calendar has no place for them. Colours do sync.
- **Accent colour**: red unless you choose another in the calendar button's Settings.
- **Add and edit events**, with repeats, alerts, guests, colours, location and notes. Changes to a repeating event can apply to
  that event only or to all future ones.
- **Reminders** sit among the events and can be completed from their notification.
- **Inbox** for invitations: accept, maybe or decline.
- **Search**, and a choice of which calendars to show.

Some things Android makes possible that iOS does not do the same way:

- Type "Lunch tomorrow 1–2pm" as a title and tap the suggestion to fill in the date and time.
- Pinch the month to change how much it shows, and pinch the day to make hours taller.
- Hold an event and drag it to another time, or hold an empty hour to add one there.
- Hold the app icon for New Event and New Reminder.

## The widgets

| Widget | Size | Shows |
| --- | --- | --- |
| **Agenda** | 4×4, resizable | Date, week strip, and events with a countdown to the next one |
| **Up Next** | 2×2, resizable | Today's date, all-day events, and what's coming up |

Tapping a widget opens the month, and tapping an event on it opens that event. Both can be changed under **Widgets** in
the app. On Agenda, tap a day in the week strip to see its events,
**+** to add an event, and the camera button to join a video call.

## Set up

1. Install the app, open it, and allow calendar access.
2. For the widgets, tap the calendar button at the bottom right, then **Widgets**, then **Add to Home Screen**. Your
   launcher's widget picker works too.
3. Choose **Automatic**, **Light** or **Dark** under Appearance. To give one widget its own look, touch and hold it and
   open its settings.

**Event Alerts** are off to begin with, because Google Calendar already sends them. Turn them on if you remove or
silence Google Calendar.

## How it gets your events

The app reads and writes Android's calendar database, which Google Calendar keeps in sync. There is no API key or
separate sign-in, it works offline, and the app has no internet permission. If there is no Google account, it shows the
phone's other calendars. Reminders are kept only on the phone, since Android has no shared place for them.

If events are missing, check that Calendar sync is on under Settings → Accounts → Google. A repeating event you have
just added has to sync once before a single occurrence of it can be changed.

## Build

Needs JDK 17+ and Android SDK 36. Runs on Android 8.0 and later; the blurred glass needs Android 12, and older
versions get a plain fill.

```sh
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest   # also saves renders to app/build/screenshots
```

The release build is signed with your local debug key, so that it can be installed directly. Use your own key to publish it.

The code uses only the Android framework, with no other libraries in the app. Event icons are from
[Phosphor Icons](https://phosphoricons.com) (MIT, see `app/src/main/assets/licenses`). The screens are in
`app/src/main/java/com/ioswidgets/calendar/app`; the widgets, calendar access and reminders are one folder up.

To update the picker previews after a design change, replace the `preview_*.png` files in
`drawable-nodpi` and `drawable-night-nodpi` with fresh renders.

The type is [Inter](https://github.com/rsms/inter), subset, under the [SIL Open Font License](INTER-LICENSE.txt).
Apple's San Francisco font is not licensed for use on Android.
