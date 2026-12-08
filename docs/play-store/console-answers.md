# Play Console answers

## App details
- App name: 7UI Launcher
- Default language: English (United States)
- App or game: App
- Free or paid: Free
- Category: Personalization
- Contact email: (developer account email)
- Website: https://github.com/simfeo/7UI
- Privacy policy: https://github.com/simfeo/7UI/blob/main/PRIVACY.md

## App access
All functionality is available without special access (no login).

## Ads
Contains ads: No

## Content rating (IARC questionnaire)
- Category: Utility, Productivity, Communication or Other
- Violence, sexuality, language, controlled substances, gambling: No to all
- User interaction / sharing content / location sharing / digital purchases: No
- Expected result: Everyone / PEGI 3

## Target audience
- Age groups: 18 and over (avoids the Families policy; nothing in the app targets children)

## Data safety
- Does the app collect or share any required user data types? No
- Is all user data encrypted in transit? Not applicable (no data leaves the device; no INTERNET permission)
- Account deletion: Not applicable (no accounts)

## Government app / financial features / health
No / None / None

## News app
No

## Permissions declarations (if asked)
- SYSTEM_ALERT_WINDOW: optional Side panel drawn over other apps, user-enabled
- REQUEST_DELETE_PACKAGES: opens the system uninstall dialog from the launcher
- EXPAND_STATUS_BAR: swipe down on Home opens notifications

## Release
- Upload: app/build/outputs/bundle/playRelease/app-play-release.aab (./gradlew bundlePlayRelease)
- GitHub APK: app/build/outputs/apk/github/release/app-github-release.apk (./gradlew assembleGithubRelease), no Play libraries
- Play App Signing: use "Use existing app signing key" with key_idis_clock, so GitHub APKs and Play builds stay compatible
- Track: Closed testing first (new personal accounts need 12 testers for 14 days before Production)
