# Codebase index

The detailed Android source catalogue is in `.codex/context/android-app.md`. It includes historical notes whose release and deployment details may have changed. Check source and cloud state before relying on them.

| Feature | Primary location | Entry points |
| --- | --- | --- |
| Screens, profile, jobs, chat and notification navigation | `app/src/main/java/com/uitmsapu/app/MainActivity.java` | `showHome()`, `showJobs()`, `showProfile()`, `showMessages()`, `showNotifications()` |
| Shared Firebase data | `app/src/main/java/com/uitmsapu/app/CloudStore.java` | `createJob()`, `accept()`, `registerToken()` |
| Maps and fare | `app/src/main/java/com/uitmsapu/app/RideMapActivity.java`, `FarePolicy.java`, `map-cloud/index.js` | `saveRide()`, `suggestedFare()` |
| Driver location | `DriverTrackingService.java`, `LiveTrackingActivity.java` in the Android package | Android service and activity lifecycle methods |
| Notifications | `SapuMessagingService.java`, `functions/index.js` | `onMessageReceived()`, `notify()`, `messageCreated()` |
| Wallet and feedback | `functions/index.js`, `functions/accounting.js`, `MainActivity.java`, `CloudStore.java` | `walletApi`, `withdraw()`, `showWithdrawDialog()`, `changeStatus()`, `saveProof()` |
| Campus and faculty choices | `app/src/main/java/com/uitmsapu/app/UiTMCatalog.java`, `tools/build_uitm_catalog.py` | `facultiesFor()` |
| Private driver licence and sticker | `MainActivity.java`, `firestore.rules`, `functions/index.js` | `showDriverDocuments()`, `readStickerPhoto()`, `validDriverDocuments()`, `acceptJob()` |
| Firebase authorization | `firestore.rules`, `storage.rules` | Firestore and Storage match blocks |
| Updates and release | `UpdateGate.java`, `publish-update.ps1`, `publish-test-apk.py` | `check()`, release scripts |
| Tests | `functions/*.test.js`, `tests/`, `test_*.py` | `npm test`, individual helpers |

All shortened Java filenames in this table live in `app/src/main/java/com/uitmsapu/app/`. Firebase configuration and local signing credentials are intentionally excluded.
