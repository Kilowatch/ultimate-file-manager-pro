# Reddit Post: Smaller Architecture-Specific APK Downloads

## Title
New Feature Added - Smaller Architecture-Specific APK Downloads

## Platform
TV and Mobile

## Post

Good Day Community,

### What's new
I have started publishing separate architecture-specific APK downloads alongside the combined Universal APK.
This cuts the download size by about 65 to 70 percent for most phones, tablets, and TV devices while keeping every single feature identical.

### Why I built it
* With the new offline media tools, document engines, and AI features bundled into the app, the all-in-one Universal APK grew to about 523 MB.
* That file was large because it carried four full copies of the native libraries for every Android CPU type inside one download.
* Even though Android only installs the copy that matches your device, you still had to download all four copies every time an update came out.
* By splitting the APK downloads per CPU architecture, most people can now download a file between 152 MB and 175 MB instead.
* This change applies to both the mobile and TV versions of the app.
* It applies to direct APK downloads on GitHub and standalone APK installs, while Google Play continues to deliver a single tailored download automatically.

### What APK options are available
* arm64-v8a at roughly 175 MB is built for 64-bit ARM devices, which covers almost every modern Android phone, tablet, and newer 64-bit TV box.
* armeabi-v7a at roughly 152 MB is built for 32-bit ARM devices, which covers most Fire TV Sticks, Xiaomi Mi Box 4 and Mi Box S models, 32-bit Google TV sticks, and older or budget phones and TV boxes.
* x86_64 at roughly 158 MB is built for 64-bit Intel and AMD Chromebooks, Windows Subsystem for Android, and 64-bit PC emulators.
* x86 at roughly 154 MB is built for older 32-bit Intel tablets and 32-bit emulators.
* Universal at roughly 523 MB combines all four architectures in one file and works on any supported Android phone, tablet, or TV device.
* Every APK contains the exact same features, offline tools, and privacy settings with nothing removed.

### How to choose and install the right APK
* Open the latest release page and decide whether you need the mobile or TV edition.
* On almost any phone or tablet made after 2017, pick the mobile arm64-v8a download.
* On a 64-bit TV device such as an Nvidia Shield TV Pro, Google TV Streamer, or Fire TV Cube Gen 3, pick the TV arm64-v8a download.
* On a Fire TV Stick, Mi Box, Chromecast with Google TV, or budget TV box running 32-bit Android TV, pick the TV armeabi-v7a download.
* On an older 32-bit phone, pick the mobile armeabi-v7a download.
* On a Chromebook or Windows PC running Android apps, pick the x86_64 download.
* If you are not sure which CPU your device uses, try arm64-v8a first on mobile or armeabi-v7a first on TV sticks and boxes.
* Android safely blocks an incompatible architecture with a simple App not installed message and will not harm your existing installation or data.
* If that happens, download the other ARM version or grab the Universal APK instead.
* Once downloaded, open the APK file on your phone or sideload it onto your TV as usual to install or update over your existing copy.

Thank you and kind regards
