# Campus Navigator (Android, offline)

WebView app with the map bundled inside (`app/src/main/assets/campus-layout.json`), so it works without internet.
GPS comes from Android (Fused Location). The arrow turns with the phone's compass. You still see the arrow when you're off-road, and a "You · 120 m" pointer on the screen edge when you're outside the visible map.

## Get the APK with GitHub (no Android Studio needed)
1. Create a new GitHub repo, then upload **everything in this folder**, including the hidden `.github` folder (or use `git push`).
   If the web uploader skips `.github`, click **Add file → Create new file**, type `.github/workflows/build.yml` and paste that file's content.
2. Open the **Actions** tab. The *Build APK* workflow runs on every push (or press **Run workflow**). It takes about 3–5 minutes.
3. Download the APK: **Releases → Latest APK → app-debug.apk** (open it on your phone), or the `CampusNavigator-APK` artifact on the run page.
4. On the phone, allow *Install unknown apps* for your browser, install, then allow **Location** when asked. Turn on the phone's GPS.

## Android Studio
Open this folder, let Gradle sync, press Run.

## Update the map
Replace `app/src/main/assets/campus-layout.json` with a new export (same file name) and push. A new APK is built.

## Notes
- The compass is corrected to true north and works flat or held upright. If it looks off, wave the phone in a figure 8 to recalibrate.
- Routes prefer roads; the dashed blue parts are the straight links from you (or the entrance) to the nearest road.
