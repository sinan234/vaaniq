# Gmail setup (for reading email)

Apple does not let any app read Apple Mail. Reading/searching email
therefore uses the Gmail API. Sending already works without this.
Note: Gmail is out of Android v1; this is iOS-only for now.

1. Go to [Google Cloud Console](https://console.cloud.google.com),
   create a project, enable the **Gmail API**.
2. APIs & Services → Credentials → Create **OAuth client ID** (iOS),
   bundle ID `dev.sinan.vaaniq`.
3. Add the `https://www.googleapis.com/auth/gmail.modify` scope on the
   OAuth consent screen; add yourself as a test user.
4. Wire the sign-in flow (GoogleSignIn SDK or
   `ASWebAuthenticationSession`) to store the access token via
   `GmailService.accessToken` — it is persisted in the Keychain
   (`WhenUnlockedThisDeviceOnly`). The API client itself
   (`listMessages`, `fetchMessage`, `send`) is complete in
   `Packages/VaaniqKit/Sources/VaaniqActions/GmailService.swift`;
   only the OAuth UI flow is left, because it needs *your* client ID.
5. Never commit the client secret or tokens. There is no client secret
   for iOS OAuth clients — if you create a "Web" client by mistake,
   delete it and make an iOS one.
