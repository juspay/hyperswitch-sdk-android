# Card Form Demo (Android)

A small native Android app that uses the released Hyperswitch Card Form SDK,
`io.hyperswitch:hyperswitch-sdk-android-payment-methods:1.0.0`, the way the
[merchant guide](https://docs.hyperswitch.io/integration-guide/payment-experience/payment-methods-sdk/mobile/android/android-with-rest-api-integration)
describes it. Plain Kotlin and Views, sandbox only.

It saves a card and collects the CVC for a saved card. It stops at the token: no payment is confirmed.
Each card screen ends with **What happened**, a list of every call, SDK event and result, with secrets masked.

This is a standalone Gradle project. It does not build the SDK from this repository.

## Run it

You need JDK 17, the Android SDK (API 36), Node.js 20.6 or later, and a Hyperswitch **sandbox** account with the
vault enabled.

1. Start the demo server. It holds the secret API key.

   ```sh
   cd server
   cp .env.example .env   # fill in the values
   npm install
   npm start              # http://localhost:5390
   ```

2. Give the app its two public values, as environment variables or in `local.properties` next to this file:

   ```properties
   HYPERSWITCH_PUBLISHABLE_KEY=pk_snd_...
   HYPERSWITCH_PROFILE_ID=pro_...
   ```

   Never put the secret API key here.

3. Build and install the release version (minified, signed with the debug key), and let the device reach the server:

   ```sh
   ./gradlew installRelease
   adb reverse tcp:5390 tcp:5390
   ```

Use the test card `4242 4242 4242 4242` with any future date and any CVC.

## Where is what

**Everything you need to copy is in
[`CardFormIntegration.kt`](app/src/main/kotlin/io/hyperswitch/cardformdemo/CardFormIntegration.kt)**, in the order of
the guide. If you declare the fields in a layout, copy
[`card_fields.xml`](app/src/main/res/layout/card_fields.xml) too. Add the dependency from `app/build.gradle.kts`.

| Guide section | Where |
| --- | --- |
| 1 Server-side setup | `server/server.js` |
| 2.1 Install the SDK | `app/build.gradle.kts` |
| 2.2 to 2.6, 3, Appearance, Customization | `CardFormIntegration.kt`, one part per section |

The rest is only this demo: `SaveCardActivity`, `SaveCardXmlActivity` and `SavedCardCvcActivity` are the three
screens, `CardScreenActivity` is what they share, `DemoServer` calls the server and `WhatHappened` fills the list.

## Good to know

- **The session.** The guide's server sample calls `POST /v1/payment-method-sessions`, which does not return
  `vault_details` today. This server calls `POST /payments` with `X-Integration-Type: server` instead and gives the
  app the reply the guide describes. The payment is never confirmed, so no money moves.
- **Saved cards.** The CVC screen needs a customer who already has a saved card. Set `DEMO_CUSTOMER_ID` in
  `server/.env`, see `.env.example`. A card is listed only after a confirmed payment that sent
  `customer_acceptance`. This demo never confirms, so with a new customer the screen shows its empty state.
- **One form, one card.** After a success or an ended session (15 minutes) the app closes the form and "Start again"
  creates a new session and a new form.
- **Rotation.** The SDK never saves the typed card, so a recreated Activity starts empty. The card screens handle
  `configChanges` themselves to keep the form.
- **What happened** is for this demo only. Do not show such a list in an app that takes real cards.
