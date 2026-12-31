# Reddit Post: Major Security and Stability Update Across Core Libraries

## Title
Bug Fixed - Major Security and Stability Update Across Core Libraries

## Platform
TV and Mobile

## Post

Good Day Community,

### What's new
I just completed a full audit and upgrade of every underlying library used across Ultimate File Manager Pro.
This update closes over sixty known security vulnerabilities and refreshes the core components that power file transfers, media playback, image viewing, archives, and authentication.

### Why I did it
Over time, the libraries an app relies on receive important security fixes, performance improvements, and Android compatibility updates.
Leaving older versions in place increases security risk and can cause subtle issues on newer Android versions.
I went through every single dependency in the app one by one to make sure everything is current and tested.
This update applies to both the mobile and TV versions of the app across Google Play, Amazon Appstore, and the open-source edition.

### Security improvements
* I updated the cryptography library to patch more than fifty security issues related to certificates, encryption, and secure key handling.
* I updated the SSH and SFTP engine to fix over ten server and protocol security issues.
* I updated the built-in web server that powers Remote Manager, Web Share, and DLNA to fix path and authentication bypass issues and bring in the latest networking layer.
* I updated the OneDrive sign-in library to include the latest security patches for cloud authentication.

### What changed for everyday use
* Media playback, subtitle handling, and background audio controls have been refreshed for smoother reliability on newer Android devices.
* Modern image decoding for AVIF, JPEG XL, animated images, and vector graphics has been updated to the latest engines.
* Archive compression and extraction for ZIP, Zstandard, and XZ formats now run on their newest releases.
* Biometric unlock, background sync tasks, local storage access, and elevated shell support have all been brought up to date.
* Open-source license disclosures and policy pages have been updated to match the newest versions.

### Safe in-place upgrades
* I kept all database layouts, saved settings, bookmarks, playback history, scheduled syncs, saved server keys, and cloud sign-ins fully backwards compatible.
* When you install this update over your current version, your data and preferences stay right where you left them without needing to log back in or reconfigure anything.

Thank you and kind regards
