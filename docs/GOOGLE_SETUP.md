# Connect Organizer to Google (one-time setup, about 10 minutes)

Organizer reads Gmail, Calendar, Tasks and Keep with read-only access. Google requires each app
to be registered in a Google Cloud project you own. Nothing here costs money.

## 1. Create a Google Cloud project
1. Open https://console.cloud.google.com/ and sign in with your Google account.
2. Top bar > project picker > **New project** > name it `Organizer` > **Create**.

## 2. Turn on the APIs
APIs & Services > **Library**, search for and **Enable** each of these:
- Gmail API
- Google Calendar API
- Google Tasks API
- Google Keep API (only needed for your Workspace business account)

## 3. Set up the consent screen
Google Auth Platform (or APIs & Services > OAuth consent screen):
1. **Branding**: app name `Organizer`, your support email, developer email.
2. **Audience**: User type **External**, publishing status **Testing**.
3. **Test users**: add every Google account you will connect (personal and Workspace).

## 4. Create the Android client
Google Auth Platform > **Clients** > **Create client**:
- Application type: **Android**
- Package name: `com.orgnaizer.app`
- SHA-1 certificate fingerprint: `DE:E0:14:09:4E:2B:6B:F2:45:1F:4D:CD:C3:CC:CC:B5:54:A5:66:BC`

No client ID needs to be copied into the app.

## 5. Connect in the app
Install `orgnaizer.apk`, open **Sources** > **Connect Google account**, pick your account, and
accept the read-only permissions. Google shows "Google hasn't verified this app": tap
**Continue**. This is expected while the app is in testing mode.

## Notes
- In testing mode Google may ask you to approve again about once a week.
- Google Keep: Workspace admins may need to allow the app (Admin console > Security >
  API controls > App access control).
- Before publishing, the app needs Google's verification and a security assessment for the
  Gmail and Keep scopes (see the requirements doc).
