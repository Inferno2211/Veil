# Building and publishing a signed release

## 1. Create the signing key once, outside the repository

```sh
keytool -genkeypair -v -keystore /secure/place/veil-release.jks -storetype PKCS12 \
        -alias veil -keyalg EC -groupname secp256r1 -validity 10000
```

Keep the keystore and its password offline and backed up (e.g. password manager + USB stick).
**If you lose it, users can never update in place.** Android refuses an update signed by a different
key, and uninstalling deletes the user's identity. Never commit it or share it.

## 2. Point Gradle at a properties file outside the repo

`/secure/place/veil-signing.properties`:
```
storeFile=/secure/place/veil-release.jks
storePassword=...
keyAlias=veil
keyPassword=...
```

```sh
# bash:        export SECURESHARE_SIGNING=/secure/place/veil-signing.properties
# PowerShell:  $env:SECURESHARE_SIGNING = "D:\secure\veil-signing.properties"
./gradlew testDebugUnitTest lintDebug assembleRelease
```
Without the variable, `assembleRelease` produces an unsigned APK. (A git-ignored `keystore.properties`
in the project root also works, but keeping it outside the repo is safer.)

## 3. Bump the version

In `app/build.gradle.kts` increase `versionCode` (always) and `versionName`. Keep
`applicationId = "app.secureshare"`: changing it creates a different app that cannot update existing installs.

## 4. Verify, checksum, publish

```sh
APK=app/build/outputs/apk/release/app-release.apk
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs "$APK"   # note the certificate SHA-256
cp "$APK" Veil-0.2.0.apk
sha256sum Veil-0.2.0.apk > Veil-0.2.0.apk.sha256
```

On GitHub: **Releases → Draft a new release**, tag `v0.2.0`, attach `Veil-0.2.0.apk` and the
`.sha256` file. In the notes, list the changes plus the APK SHA-256 and the **signing-certificate
SHA-256**. The certificate digest never changes between releases, so users and F-Droid-style tools
can confirm every update comes from you.

## 5. Updating an installed app
- Install the new APK over the top (tap it, or `adb install -r Veil-x.y.z.apk`). **Do not uninstall.**
- After updating, open the app and decrypt an older file to confirm data was kept.
