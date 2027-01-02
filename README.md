# UiTM Sapu

UiTM Sapu is a native Android application for campus ride requests and personal shopper deliveries. Students can request a ride or ask a driver to purchase and deliver items. Eligible drivers choose when to go online and accept available jobs from their campus.

The application was developed for a UiTM CSC557 group project. The Android app in this repository is separate from the earlier Python and SQLite web mockup.

## Features

- Account registration and sign-in using a verified `@student.uitm.edu.my` email address.
- Campus and faculty selection, driver profile, vehicle details and photo.
- Driver licence number, expiry date and UiTM sticker photo are required for going online and accepting jobs. These details are private and self-declared, with no official verification service.
- Customer and driver views, driver availability, campus-based job discovery and job acceptance.
- Ride and personal shopper requests, including scheduled bookings and shopping lists.
- Driver progress updates, active-job location sharing and customer tracking.
- Google Maps location selection, route estimates and suggested driver fees.
- Job conversations with text and photos, driver ratings, reports and shopper delivery proof.
- Separate customer wallet and driver earnings views, simulated top-ups and withdrawals, an in-app notification list and Firebase push notifications.
- An update screen controlled by Firebase Remote Config.

## How it works

The Android client uses Firebase Authentication for accounts and Cloud Firestore for shared data. Firebase Storage is used for chat photos, and Firebase Cloud Messaging is used for push notifications. Cloud Functions handle wallet operations, send notifications and proxy map requests to Google Maps services. Firestore and Storage rules define client access.

Wallet top-ups and withdrawals are simulated. Withdrawals deduct app balance and create an activity record without transferring money. The application does not process real payments. Student eligibility is based on email-domain verification and is not connected to UiTM single sign-on. Firebase and Google Maps configuration, billing, API restrictions, security rules and service deployment require separate setup. Background push delivery depends on device settings and notification permissions.

## Project structure

| Path | Purpose |
| --- | --- |
| `app/src/main/java/com/uitmsapu/app/` | Android screens, Firebase access, tracking and fare logic |
| `app/src/main/res/` | Android resources and drawable icons |
| `app/src/main/AndroidManifest.xml` | Android components and permissions |
| `functions/` | Wallet, feedback and notification Cloud Functions |
| `map-cloud/` | Google Places and route proxy |
| `firestore.rules`, `storage.rules` | Firebase client security rules |
| `tests/` | Local Java and Firestore test helpers |
| `tools/` | Supporting data-generation utilities |

## Open in Android Studio

1. Clone this repository and open its root folder in Android Studio.
2. Install JDK 17 and Android SDK 36, then allow Gradle to sync.
3. Set up a Firebase Android app using package name `com.uitmsapu.app` and add its `google-services.json` to `app/`.
4. Enable the required Firebase services and configure appropriate Firestore and Storage rules for your own project.
5. Add a restricted Google Maps Android key to `local.properties` as `MAPS_ANDROID_API_KEY`. Android Studio also uses that file for `sdk.dir`.
6. Configure and deploy the map and wallet functions for your Firebase project. Existing service URLs and deployment helpers refer to the original project and must be reviewed before use with a different project.
7. Run the `app` configuration on a device or emulator with Google Play services.

`local.properties`, Firebase configuration, API keys, signing keys, generated builds and local credentials are excluded from Git. The release build uses an existing signing keystore through environment variables. Collaborators without that keystore should use a debug build.

## Testing

Run backend unit tests with `npm test` in `functions/`. The repository also contains Android emulator and Firebase integration helpers. Some integration helpers create test accounts and records against a configured cloud project, so inspect their target and cleanup behavior before running them.

## Notes

The campus and faculty catalogue is based on published UiTM programme information and needs maintenance when offerings change. The app is a student project, and deployment, background notifications and payment-related behaviour should be tested for the intended environment before real-world use.
