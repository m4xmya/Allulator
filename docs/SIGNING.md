# Signing Allulator with your own key (P41)

Android only installs an update that is signed with the same key as the app on the phone. Until the steps below are done,
GitHub signs every build with a new debug key: **each new APK installs only after the old one is uninstalled, and that
deletes the app's data** (Windows containers, saves in the app's folder, settings).

You do this once. The key and its password are yours. Nobody else should make or see them, so no script here does it.

1. Make the key, on your computer (any JDK 17 has `keytool`; Android Studio's is in its `jbr/bin`). It asks for a password.

   ```
   keytool -genkeypair -v -keystore allulator.keystore -alias allulator -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Keep `allulator.keystore` and the password somewhere safe, with a copy. **If you lose them, no later build can update the
   app.** Do not put the file in the repository (it is public).

3. Give it to GitHub: repository › Settings › Secrets and variables › Actions › New repository secret.

   | Secret | Value |
   |---|---|
   | `ALLULATOR_KEYSTORE_BASE64` | the file as text: `base64 -w0 allulator.keystore`, or in PowerShell `[Convert]::ToBase64String([IO.File]::ReadAllBytes("allulator.keystore"))` |
   | `ALLULATOR_KEYSTORE_PASSWORD` | the password |
   | `ALLULATOR_KEY_ALIAS` | `allulator` (may be left out) |

4. The next build on GitHub is signed with it. Its log no longer shows the notice "No signing key in the secrets".
   Uninstall the old test build once; from then on every build installs over the one before.

On your own computer the same key works through the environment: `ALLULATOR_KEYSTORE` (the file's path),
`ALLULATOR_KEYSTORE_PASSWORD`, `ALLULATOR_KEY_ALIAS`.
