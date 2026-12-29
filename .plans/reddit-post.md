# Reddit Post: Favorite Folder Notification Badges Fix

## Title
Bug Fixed - Favorite folder notification badges not showing

## Platform
TV and Mobile

## Post

Good Day Community,

### What's new
I fixed a bug where monitored favorite folders detected new files in the background yet failed to display the notification badge on the favorite folder tile inside the app or on pinned home screen shortcuts.
I also added a manual Check now button, a Refresh Shortcut fallback, and an in-app Badge and Background Setup screen so you can verify your device settings in seconds.

### Why I fixed it
* A community member reported that after enabling Notify on new files and background monitoring on a Xiaomi device running MIUI 14, the Mark as seen option appeared in Manage Favorites, yet no badge showed up on the folder tile or on the home screen shortcut.
* When I dug into the problem, I found several separate issues working together.
* Custom Canvas favorite cards and pinned folder cards on the mobile home page were missing the badge overlay and did not refresh when background scans completed.
* On Xiaomi and MIUI launchers, asking the launcher for its list of pinned shortcuts can return an empty list, which caused the app to clear its pinned shortcut flag and stop sending badge updates altogether.
* Re-adding an existing favorite folder with home screen pinning enabled could also create a shortcut with an outdated identifier that could never receive badge updates.
* The numeric badge on pinned shortcut icons sat too close to the outer corner, where round or squircle launcher masks on MIUI could clip it out of view.
* This fix and the new setup tools are available on both the mobile and TV versions of the app across Google Play, Amazon, and FOSS builds.

### What changed
* Favorite folder tiles now display and refresh their numeric badge count reliably across every Main Menu layout, including Modern Categorized, Custom Canvas, Classic List, Classic Grid, Custom Tiles, and Manage Favorites.
* Standalone pinned folder cards and Custom Tile containers on Custom Canvas now display their matching unseen file counts and update automatically whenever a scan finishes or a folder is marked as seen.
* Reconciling pinned home screen shortcuts no longer wipes out tracked shortcuts when an OEM launcher returns an empty list.
* Re-adding a monitored favorite folder now keeps the exact same shortcut identifier so badge updates always reach the pinned icon.
* Turning off a home screen shortcut no longer resets your monitoring or background notification toggles.
* Pinned shortcut icons now place the numeric badge safely inside the launcher icon safe zone so circular and squircle themes do not clip the number.
* Background monitoring no longer gets stalled by low battery constraints, and the Favorite Folder notification category is now created ahead of time so you can inspect it immediately in Android settings.

### New tools to verify and troubleshoot badges
* Manage Favorites now includes a Check now button whenever at least one folder is being monitored so you can scan immediately without waiting for the 15 minute background interval.
* Editing a pinned favorite on mobile now includes a Refresh Shortcut button that immediately pushes the latest badge icon to your launcher.
* If your launcher ignores or rate-limits dynamic shortcut icon updates, the app offers a one-tap option to re-pin the shortcut and points you toward the UFM Favorites Home Screen Widget for guaranteed live badges.
* Both Manage Favorites and the Favorite Edit screen now include a Setup and Diagnostics screen that checks your monitored folder count, last check time, notification permission and category status, battery optimization setting, folder access, and home screen readiness in real time.
* On Xiaomi, Redmi, POCO, and MIUI devices, the diagnostics screen highlights the exact system settings to check, including unrestricted battery usage, autostart, notification badges, home screen shortcut permission, and quick links straight into Android settings.

### How to use it
* Open Manage Favorites from the Main Menu or tap a favorite folder to edit its options.
* Turn on Notify on new files, and turn on Background monitoring and notification if you want checks while the app is closed.
* Tap Check now inside the monitoring card in Manage Favorites at any time to scan your monitored folders immediately and see how many new files were found.
* Tap Setup and Diagnostics inside Manage Favorites or the Favorite Edit dialog to check whether notifications, battery settings, and folder access are ready, and use the action buttons to jump straight to any system setting that needs attention.
* On mobile, if you pinned a favorite folder to your home screen and the launcher cached the old icon, open that favorite in Manage Favorites and tap Refresh Shortcut, or add the UFM Favorites Home Screen Widget for live badges on any launcher.
* On Android TV, navigate to Manage Favorites with your D-pad to access Check now and Setup and Diagnostics, where your TV preview posters and Main Menu tiles update automatically.

Thank you and kind regards
