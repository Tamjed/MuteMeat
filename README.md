# MuteMate 2.0.0

Android app for scheduled Silent/Vibrate modes and multiple daily alarms.

## Version 2.0 changes
- First-run permission gate for Do Not Disturb access, Exact Alarm access, and Notifications. The main app remains locked until all three are granted.
- Permission status indicators refresh when the user returns from Android Settings or the notification permission dialog.
- Schedule and alarm time pickers use a 12-hour clock with AM/PM.
- Alarm page supports multiple alarms, names, repeat days, enable/disable, edit, delete, and 5/10/15-minute snooze.
- Previous single daily alarm settings are migrated into the new alarm list on first launch.
- Alarm and schedule alarms are restored after reboot, app update, system time change, and time-zone change.
- Schedule receiver recalculates the current mode after every start/end event; when no schedule is active it explicitly restores Normal (Ring).

## Build
The GitHub Actions workflow builds `app-debug.apk` with JDK 17 and Gradle 8.9.

## Important Android behavior
Do Not Disturb access and Exact Alarm access are special app permissions. Android opens the relevant Settings screens; the app cannot silently grant them. Some Android manufacturers may additionally apply battery/background restrictions, which should be disabled for reliable alarms.

This project has been source-edited but must still be built and tested on GitHub Actions and on a real Android device before release.
