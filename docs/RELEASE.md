# Building a signed release and updating

## 1. Create the signing key once, outside the repository

```sh
keytool -genkeypair -v -keystore D:/secure/secureshare-release.jks -alias secureshare \
        -keyalg EC -groupname secp256r1 -validity 10000
```

Keep the `.jks` file and its passwords offline and backed up. **Losing it means users can never
update in place** (Android refuses an update signed by a different key, and uninstalling deletes the
identity). Never commit it, never send it to the recipient.

## 2. Point Gradle at a properties file outside the repo

`D:/secure/secureshare-signing.properties`:
```
storeFile=D:/secure/secureshare-release.jks
storePassword=...
keyAlias=secureshare
keyPassword=...
```

```sh
# PowerShell:  $env:SECURESHARE_SIGNING = "D:\secure\secureshare-signing.properties"
# bash:        export SECURESHARE_SIGNING=D:/secure/secureshare-signing.properties
./gradlew assembleRelease          # Windows: gradlew.bat assembleRelease
```
Without the variable, `assembleRelease` produces `app-release-unsigned.apk`. A `keystore.properties`
in the project root also works and is git-ignored, but outside the repo is safer.

## 3. Verify and publish a checksum

```sh
$ANDROID_HOME/build-tools/37.0.0/apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk
```
Send the APK directly to the recipient, and send the SHA-256 and the signing certificate digest
through a different trusted channel (say them on a call). The recipient enables "Install unknown
apps" only for the installer they use and checks the hash before installing.

## 4. Updates
* Increase `versionCode` (and `versionName`) in `app/build.gradle.kts`.
* Use the same `applicationId` (`app.secureshare`) and the same signing key.
* Install over the top: `adb install -r app-release.apk` or tap the new APK. **Do not uninstall**:
  that deletes the identity and every old file becomes undecryptable.
* After updating, open the app and decrypt an old file to confirm data was retained.
