# Allulator's signing key (P41)

Android only installs an update that is signed with the same key as the app on the phone. Allulator has a key of its own since 22 December
2026. GitHub signs every build of this repository with it, so each APK installs over the one before and keeps games, saves and settings.

**The first build with this key does not install over an older test build**: those had a new debug key each time. Uninstall the old one once.
That deletes its data, so copy the saves you want to keep.

## Where the key is

- The file `allulator.keystore` and its password are on the owner's computer, in a folder of their own outside this repository. Nobody has to
  type the password: it was made at random, and GitHub has it.
- GitHub has both as secrets (repository › Settings › Secrets and variables › Actions): `ALLULATOR_KEYSTORE_BASE64`,
  `ALLULATOR_KEYSTORE_PASSWORD`, `ALLULATOR_KEY_ALIAS`. They cannot be read back from there.

**Keep a second copy of that folder somewhere else** (a USB stick, a private cloud folder). If it is lost, no later build can update the app.
Never put it in this repository: it is public, and whoever has the key can make an "update" that phones accept.

## Is this APK Allulator's?

```
apksigner verify --print-certs Allulator-<version>.apk
```

The second APK of a release, `Allulator-ludashi-<version>.apk`, is signed with the same key.

SHA-256 of the certificate: `0a:f1:ae:10:6c:42:06:06:cb:78:ef:4a:9a:3b:01:25:9a:da:26:99:5f:86:db:5d:fb:ca:c3:aa:19:46:31:b8`

## Your own build

Without a key the APK is signed with a debug key. With one: `ALLULATOR_KEYSTORE` (the file's path), `ALLULATOR_KEYSTORE_PASSWORD` and
`ALLULATOR_KEY_ALIAS` in the environment. In a fork, the three secrets above. A key is made with

```
keytool -genkeypair -v -keystore my.keystore -alias mine -keyalg RSA -keysize 4096 -validity 10000
```

An APK with your key does not install over one with Allulator's.
