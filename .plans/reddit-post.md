# Reddit Post: Tool Shortcuts, Index Now, Icon Tooltips and UI Polish

## Title
New Feature Added - Tool Shortcuts, Index Now, Icon Tooltips and UI Polish

## Platform
TV and Mobile

## Post

Good Day Community,

### What's new
I have put together a set of six usability, navigation, and interface improvements based directly on community feedback.
This update adds manual storage index refreshing, pinnable tool shortcuts on the main menu, long-press tooltips for icon buttons, consistent toggle switches across the app, direct access to About and Support screens from Settings, and a clean placeholder for the F-Droid rating option.

### Why I built it
Several users pointed out small friction points that added up during everyday use.
People wanted a direct way to refresh their file index without waiting for automatic background updates.
Power users asked to pin individual tools directly onto the main menu instead of opening the Tools Hub every time.
Others noticed that some options used checkboxes while others used toggle switches, and that icon-only buttons did not explain what they did on a long-press.
I also heard that having About, Fuel the Developer, and Report Bugs tucked away outside Settings felt less intuitive than having everything in one place.
Most of these improvements are available on both the mobile and TV versions of the app.
Long-press icon tooltips are available on mobile only, so holding the OK button slightly too long on a TV remote never interrupts a normal click.

### What's included
* Manual Storage Indexer refresh with a new Index Now button on the Storage Indexer screen and a Refresh Index option inside each indexed storage detail screen.
* Choosing Index Now opens a picker where you can refresh all available local storages at once or pick one specific storage volume.
* Refreshing rescans files with live progress and removes entries for files that were deleted, without kicking you out to the file browser when it finishes.
* Pinnable Tool Shortcuts that let you pin any individual tool from the Tools Hub directly onto the main menu as its own tile.
* All 40 tools can be pinned on mobile, and 39 tools can be pinned on TV (Document Scanner stays mobile only).
* In Modern Categorized view on mobile, pinned tools automatically appear inside a dedicated Tools category on the main menu.
* That Tools category stays completely hidden until you pin at least one tool, and hides again if you unpin them all.
* Every original tool stays inside the Tools Hub, and all existing built-in main menu tiles remain untouched.
* Pinned tool tiles work across Modern Categorized, Classic List, Classic Grid, Custom Canvas, Custom Tiles, Edge Menu, and the TV main menu, and they are saved automatically in Settings Backup and Restore.
* A new About and Support section at the bottom of Settings on both mobile and TV with quick access to About, Fuel the Developer, Report Bugs, Help and Support, Rate Us, and Legal and Policies.
* Tapping Report Bugs in Settings opens directly onto the bug report form across all builds.
* All on and off option toggles across settings, tools, and dialogs now use one consistent modern toggle switch style with full room for labels so neither text nor switches get cut off.
* Multi-select checkboxes for picking files, filters, and legal agreements stay as checkboxes where they belong.
* Long-pressing any icon-only button on mobile now displays a localized tooltip describing its action, while keeping existing long-press menus and drag handles working normally.
* On FOSS builds, tapping Rate on F-Droid now shows a friendly coming-soon notice instead of opening a broken webpage while the F-Droid listing is still pending.

### How to use it
* To refresh your storage index, open Settings and tap Storage Indexer.
* Tap the Index Now button at the top to choose either All Storages or a single storage volume to index or refresh immediately.
* You can also tap any already indexed storage in the list and select Refresh Index under Maintenance to rescan just that drive.
* To pin a tool to your main menu on mobile, open the Tools Hub from the main menu and tap the pin icon in the top corner of any tool card, or long-press the card.
* To pin a tool on TV, highlight any tool card in the Tools Hub, hold the OK button or press the Menu key, and choose Pin to Main Menu from the dialog.
* Your pinned tool appears immediately on the main menu, grouped under the new Tools category in Modern Categorized mode.
* To unpin a tool, tap its pin icon again in the Tools Hub, or remove it from the main menu in edit mode on mobile or via the edit options menu on TV.
* To reach About, Fuel the Developer, Report Bugs, Help and Support, Rate Us, or Legal from Settings, scroll to the bottom of the Settings screen or search for any of them in the Settings search bar.
* To see an icon tooltip on mobile, press and hold any icon-only button in a toolbar, quick action bar, viewer, editor, or dialog.

Thank you and kind regards
