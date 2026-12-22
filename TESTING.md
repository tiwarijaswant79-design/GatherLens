# GatherLens Testing

## Automated

```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat testDebugUnitTest --console=plain
.\gradlew.bat assembleDebug --console=plain
```

## Manual acceptance

1. Create one event on a host device.
2. Confirm the generated custom-deep-link invite.
3. Scan it on a second device without entering backend settings.
4. Capture a photo on each device.
5. Confirm the media appears for both authorized devices.
6. Capture in airplane mode, restart the app, reconnect and verify no duplicate record.
7. Expire, revoke and exhaust invitations.
8. Remove a member and confirm new media access fails.
9. Hide/restore media and verify ordinary participants cannot see hidden records.
10. Verify no service-role credential exists in the APK or repository.

## Recorded results

- Debug APK build: pass (`assembleDebug`).
- Unit tests: 25/25 pass (`testDebugUnitTest`).
- Live Supabase tests: not run without project credentials.
- Two-device tests: not run without physical/emulated devices.
