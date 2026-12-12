SNOW QUIZ APP - ANDROID PROJECT

This is an Android Studio project wrapping the Snow Quiz App prototype in a native Android WebView container.
Application ID: com.snowquiz.app
Minimum Android version: Android 6.0 (API 23)
Version: 1.0

BUILD APK USING GITHUB ACTIONS
1. Sign in to GitHub and create a new repository named SnowQuizApp.
2. Upload the contents of this ZIP into the repository (not the ZIP file itself).
3. Open the repository's Actions tab.
4. Select "Build Snow Quiz APK".
5. Press "Run workflow" if it has not started automatically.
6. When the workflow finishes successfully, open the run and download the artifact named
   "Snow-Quiz-App-debug-APK".
7. Extract the downloaded artifact. It contains app-debug.apk.
8. Transfer app-debug.apk to your Android phone and install it. Android may ask you to allow
   installation from the file manager/browser you used.

NOTES
- This project is an initial APK wrapper around the first Snow Quiz prototype.
- Questions entered in Teacher Corner are stored locally on that device.
- The current built-in question bank is sample content, not a complete Basic 1-JHS 3 question bank.
- Teacher login, cloud synchronization, school accounts, and a production-signed release APK
  are not included yet.
- For a public Play Store release, create a properly signed release build and complete Google's
  current app publishing requirements.

Developer credit: Developed by Sir Snow (displayed in the app footer).
