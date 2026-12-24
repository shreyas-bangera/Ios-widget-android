# iOS-style calendar widgets for Android

Two home-screen widgets that show events from the Google account on your phone, in light and dark.

![Agenda and Up Next widgets in light and dark](docs/widgets.png)

| Widget | Size | Shows |
| --- | --- | --- |
| **Agenda** | 4×4, resizable | Date, week strip, and events with a countdown to the next one |
| **Up Next** | 2×2, resizable | Today's date, all-day events, and what's coming up |

**On the widgets:** tap a day in the week strip to see its events, **+** to add an event, an event to
open it, and the camera button to join its video call.

## Set up

1. Install the app, open it, and tap **Allow calendar access**.
2. Tap **Add to Home Screen** under a widget, or use your launcher's widget picker.
3. Choose **Automatic**, **Light** or **Dark** under Appearance. To give one widget its own look, touch
   and hold it and open its settings.

Turn individual calendars on or off in the app. Until you do, it follows what is ticked in Google Calendar.

## How it gets your events

The app reads Android's calendar database, which Google Calendar keeps in sync, and shows only calendars
belonging to Google accounts. There is no API key or separate sign-in, and it works offline. The app has no
internet permission.

If events are missing, check that Calendar sync is on under Settings → Accounts → Google.

## Build

Needs JDK 17+ and Android SDK 36. Runs on Android 8.0 and later.

```sh
./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest   # also saves renders to app/build/screenshots
```

To update the picker previews after a design change, replace the `preview_*.png` files in
`drawable-nodpi` and `drawable-night-nodpi` with fresh renders.

The type is [Inter](https://github.com/rsms/inter), subset, under the [SIL Open Font License](INTER-LICENSE.txt).
Apple's San Francisco font is not licensed for use on Android.
