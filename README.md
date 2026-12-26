# PixSync

## Pixel
Install PixSync.apk (allow installing from this source). Open it: it shows a pairing code.

## iPhone (SideStore)
One-time setup with a PC: install LocalDevVPN (App Store), then use iloader on the PC to install SideStore.
After that:
1. Upload this folder to a private GitHub repository, including `.github`.
2. Wait for the Build PixSync action, then open the repo's Releases page in Safari and download PixSync.ipa.
3. Connect LocalDevVPN, open SideStore > My Apps > + and choose PixSync.ipa.
4. Open PixSync, allow Photos (full access) and Local Network, type the pairing code.
Refresh in SideStore before the 7 days run out. A free Apple ID allows 3 sideloaded apps, SideStore included.

## Using it
Same Wi-Fi, both apps open. Only items not yet on the Pixel are sent.
Live Photos arrive as Pixel Motion Photos (name ends in _MP.jpg; the still is converted to a top quality JPEG).
Appearance tab: clear/solid glass slider.
iPhone: "What to send" filters by type, date and folder. Settings: send/receive automatically or by button.
Pixel to iPhone: "Send to iPhone" > choose by folder/type/date, or pick files.

## Freeing space
After a sync the iPhone asks which sent items to delete (switch off in Settings), or tap "Free up space".
After sending from the Pixel it asks what to delete there too.
Only files the Pixel still has are offered. Check Google Photos has backed them up first.

## Backup
Google Photos > profile picture > Photos settings > Backup > Back up device folders.

## Folders
screenshot -> Pictures/Screenshots
screen recording -> Movies/ScreenRecordings
in an app's album (WhatsApp, Instagram...) -> Pictures/<album>
shot on a camera -> DCIM/Camera
anything else -> Pictures/Downloads

## Rebuild the APK
`sh android/build.sh` on Ubuntu with aapt, dalvik-exchange, apksigner, zipalign, android-sdk-platform-23.
Keep pixsync.keystore private; updates must be signed with it.
