# AIR CONTROL X — Android build

This repository now includes a native Android WebView shell around the existing web interface.

## Open and build
1. Open this repository in Android Studio (Giraffe or newer).
2. Allow Gradle sync to install the Android Gradle Plugin and SDK 35 if prompted.
3. Build > Build Bundle(s) / APK(s) > Build APK(s).
4. Install the debug APK on an Android device.

## Permissions and touchless scrolling
- Camera permission is requested when the web app starts the front camera.
- Android system navigation is not exposed to page JavaScript.
- Optional Accessibility access is used only for the explicit up/down scrolling gestures.
- Enable the AIR CONTROL X service in Android Settings > Accessibility to use touchless scrolling.
- The service can be disabled at any time from Android Settings.

## Project structure
- Existing root HTML/CSS/JS remain the web source.
- `app/src/main/assets/public/` contains the Android WebView runtime copy.
- Native Android code is under `app/src/main/java/com/aircontrolx/app/`.

The APK must be built and tested on a real device before calling the Android release verified. MediaPipe is loaded from its existing CDN, so first launch requires internet access.
