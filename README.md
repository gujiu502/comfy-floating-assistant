# Comfy Floating Assistant

Android project containing the `:imagegen` app, a floating ComfyUI assistant for quickly running saved workflows from a phone.

## Imagegen App

- Package: `com.gujiu.imagegen`
- Default ComfyUI URL: `http://127.0.0.1:8188/`
- Supports floating bubble control, prompt translation, image slots, queue mode, generation history, and GitHub Releases updates.

Build locally:

```powershell
cd android
.\gradlew.bat :imagegen:testDebugUnitTest :imagegen:assembleRelease
```

The release build is signed from these environment variables when present:

- `IMAGEGEN_KEYSTORE_FILE`
- `IMAGEGEN_KEYSTORE_PASSWORD`
- `IMAGEGEN_KEY_ALIAS`
- `IMAGEGEN_KEY_PASSWORD`

Without those variables, local release builds use the current user's Android debug keystore so test devices can update from the locally installed build.

## GitHub Updates

The app checks `gujiu502/comfy-floating-assistant` GitHub Releases. To publish an update:

1. Bump the app version or set `IMAGEGEN_VERSION_NAME` / `IMAGEGEN_VERSION_CODE` in CI.
2. Build a signed release APK.
3. Create a GitHub Release tag like `v1.0.2`.
4. Upload the signed APK as a release asset.

Example:

```powershell
cd android
.\gradlew.bat :imagegen:assembleRelease
gh release create v1.0.2 imagegen\build\outputs\apk\release\imagegen-release.apk --title v1.0.2 --notes "Comfy Floating Assistant v1.0.2"
```

GitHub Actions can automate this later, but the GitHub token used to push workflow files must include the `workflow` scope.
