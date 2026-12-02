# Gujiu PDF interface upgrade

This update covers the legacy Android PDF reader and web console. The Android image-generation studio is covered by the existing design handoff.

| ImageGen reference | Interfaces and states |
| --- | --- |
| [Web console](web.png) | Login, files and breadcrumbs, overview, compact navigation |
| [Web console states](webstates.png) | Empty folder, no search results, upload and cancellation, create and rename, delete confirmation, file-list failure and retry |
| [Android PDF](android.png) | Local and remote libraries, signed-out navigation, connection settings, account entry, reader and annotation controls |
| [Android states](androidstates.png) | Load and transfer feedback, picker handoff, file actions, rename and delete, color and width, unreadable PDF |

The drawings use synthetic documents and demonstrate color, hierarchy, spacing and feedback. Account management, pagination, the recycle bin and multi-file upload shown in early sketches are outside the application’s existing workflows. The site retains the current API and the Android app uses the current file formats, annotation sidecars and permission requirements.

## Reproduce verification

- Run `python -m pytest -q` in `server`.
- Run `python docs/pdf-upgrade/test_console.py ../web-qa` with Python Playwright and Edge. The fixture intercepts browser requests, returns synthetic API responses, verifies keyboard controls and records screenshots.
- Run `gradlew :app:assembleDebug :app:testDebugUnitTest` from `android` with Android SDK 36 and Java 17. Install the debug build on a dedicated Android 35 emulator listening on port 5586. Run `python docs/pdf-upgrade/test_android.py emulator-5586 ../android-qa` from the project root. The script turns networking off in that emulator, uses synthetic local PDFs and writes screenshots.
- The offline Android run does not exercise live account login, server transfer tokens, real Android hardware or signing.
