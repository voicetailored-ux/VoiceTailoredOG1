# VoiceTailored — subscription voice assistant for blind, low-vision, and elderly Android users

The app is called VoiceTailored; the AI persona inside it is still
named Tailor (the "Hey Tailor" wake word, the butler voice/character —
see "Personality and voice" below) — same relationship as, say, an app
called "Echo" whose assistant is named "Alexa." Only the outward
branding (launcher name, the wordmark on the main and sign-in screens)
changed here; nothing about the persona, wake word, or spoken identity
did.

Say "Hey Tailor" from anywhere on the phone, or tap the button, and
speak a request. Tailor reads the current screen (falling back to AI
vision when needed), opens any installed app by name, and keeps
working through multi-step tasks until done — all while also being a
general-purpose assistant you can ask anything.

## Business model: subscription required, no free tier

This is a significant change from earlier versions of this project,
worth being explicit about: **Tailor requires an active subscription
to use at all.** There is no free tier, and no per-feature paywall —
`SubscriptionManager.isSubscribed()` is a single gate in front of the
entire app. An unsubscribed user sees only the pricing/subscribe
buttons; everything else (the wake word service, the accessibility
service's actions, the AI, the camera feature) is hidden or refuses to
run until subscribed.

Pricing:
- **$5/month**
- **$50/year**

**Also removed in this pass: the SOS/emergency-calling feature and
saved emergency contacts.** There's no more "call for help," "I've
fallen," or "call 911" handling, and no emergency contact storage.
`EmergencyHelper.kt`, `TrustedContactPrefs.kt`, `WellnessCheckManager.kt`,
and `WellnessCheckReceiver.kt` are gone.

Two honest things worth sitting with before shipping this combination:
a paywall in front of an accessibility tool means someone who can't
afford $5/month simply doesn't get a working assistant, and removing
SOS means Tailor no longer does anything special in a genuine
emergency — same as any other app on the phone. Neither is unusual on
its own (plenty of accessibility apps are paid; not every app needs
built-in SOS), but the earlier version of this project treated "safety
and core access are always free" as a hard line specifically because
of who this app is for. This version removes both halves of that line.
Your call to make — just flagging it plainly rather than quietly
going along with it.

## What's included

- Phone number + password account, verified by a texted 6-digit SMS
  code — gates the app before the subscription paywall even shows up
- "Hey Tailor" wake word (openWakeWord, on-device, no vendor account) + on-demand "Speak" button
- General-purpose assistant: ask anything, not just phone commands,
  with a short rolling conversation memory for natural follow-ups
- Live web search for time-sensitive questions (news, weather, scores,
  current events) via the backend's `/plan` endpoint
- Reads any screen aloud; vision fallback for sparse/unlabeled screens
- Opens any installed app by name; multi-step task loop (open app →
  wait → search → tap → done) instead of one command per tap
- Opens and navigates system settings
- Automatic notification announcements
- "Speak faster/slower" voice-controlled speech rate
- "What can you do?" help summary, "say that again" repeat
- Audio + haptic feedback on wake word and during AI "thinking" pauses
- Confirms before anything risky and waits for a spoken "yes"
- "Stop" instantly halts speech and cancels pending actions/tasks
- Scam/phishing screen detection
- Camera-based surroundings description ("what am I looking at?")
- Screen translation into another language
- Choice of alternate wake-word name
- Password/PIN fields never read, spoken, or typed into

## Look and feel

Black background with a warm gold accent (`colors.xml`, `styles.xml`,
`Theme.Tailor`) — a small, deliberately restrained palette (near-black
background, one gold accent, off-white text) rather than a busy set of
colors, since restraint reads as "premium" more reliably than
decoration does. The "Speak" button is the one gold-filled circle on
the screen; everything else is a quiet gold-outlined button on the
dark surface, so the primary action stays visually dominant. Layout is
a single scrolling column — no tabs, no nested screens, so a low-vision
or elderly user never has to hunt for where a setting lives.

## Personality and voice

Tailor is written to sound like a distinguished, unflappable personal
butler — Alfred Pennyworth or Jarvis, not a chatbot. This shows up in
two places:
- **AI persona** (`AiActionPlanner.kt`) — the prompt sets the
  character explicitly: formal but warm, composed, precise, never
  obsequious, and deliberately avoids gendered honorifics like "sir"
  or "ma'am" since the user's identity isn't known. Warmth comes
  through phrasing ("Right away.", "Very well.", "As you wish.") used
  sparingly, not as a repeated catchphrase.
- **Voice character** (`SpeechSettings.kt`) — a slightly lowered pitch
  (0.92) for a calmer, more measured register, plus a best-effort
  attempt to pick a higher-quality local voice over the engine's bare
  default when one's available on-device. Voice quality varies a lot
  by device/TTS engine and there's no reliable cross-device way to
  request a specific "distinguished" voice, so pitch/rate do most of
  the actual character work — this is a deliberately modest, not
  showy, attempt.

## How the pieces fit together

1. **SignInActivity** — the account gate, checked in MainActivity's
   `onCreate()` before anything else (including the paywall). Handles
   sign-up (phone + password → texted code → verified), sign-in, and
   the toggle between the two in one screen.
2. **AccountManager** — `isLoggedIn()` / `setSession()` / `clearSession()`,
   backed by EncryptedSharedPreferences (falls back to plain
   SharedPreferences if key-store encryption genuinely isn't available
   on a device, logged loudly rather than silently). Independent of
   SubscriptionManager — see its class comment for why account and
   subscription are two separate gates right now, not one.
3. **AuthApiClient** — talks to the backend's `/auth/*` endpoints;
   `PhoneValidation` in the same file is the client-side mirror of the
   backend's E.164 phone check.
4. **MainActivity** — the account gate and paywall gate both live here
   (`onCreate()`'s early-return and `updateUiForSubscriptionState()`),
   plus the "Speak" button, wake-word picker, billing hookup, and sign-out.
5. **SubscriptionManager** — `isSubscribed()` / `setSubscribed()`; the
   single source of truth for whether the app should do anything at all.
6. **BillingManager** — real Play Billing for both the monthly and
   yearly products. See its class comment for the Play Console setup
   still needed (nothing works until those products exist there).
7. **TailorWakeService** (renamed from an earlier JohnnyWakeService) —
   the always-on wake-word listener, now built on openWakeWord instead
   of Porcupine (see "Setting up the wake word" below). Double-checks
   both account login and subscription status itself in
   `onStartCommand` and stops immediately if either isn't true, as
   defense in depth beyond MainActivity's checks.
8. **BootReceiver** — only restarts the wake service after reboot if
   still signed in and subscribed.
9. **VoiceAccessibilityService** — screen reading/control, vision
   fallback, notification announcements.
10. **AiActionPlanner** — the AI prompt (persona renamed to Tailor),
    general Q&A + phone control + web search + multi-step task awareness.
11. **AgentRunner** — the multi-step task loop.
12. **AppLauncher**, **DescribeSurroundingsActivity**, **TranslationHelper**,
    **WakeWordPrefs**, **SpeechSettings**, **HelpText**, **LastResponseStore**,
    **ConversationHistory**, **EarconPlayer**, **PendingActionStore**,
    **BackendConfig**, **VisionScreenDescriber** — supporting pieces, mostly
    unchanged in behavior from earlier builds, renamed where they
    referenced "Johnny" in comments/strings.
13. **backend-example/server.js** — holds your Anthropic API key and
    Twilio credentials; exposes `/plan` (with web search enabled),
    `/describe`, and the `/auth/*` account endpoints.

## Setting up accounts (required — nothing works without this)

Account sign-up sends a real SMS via Twilio, so this needs its own
setup separate from billing:

1. Create a Twilio account and buy/verify a phone number capable of
   sending SMS in the countries your users are in.
2. Set three environment variables on wherever `backend-example/server.js`
   runs: `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER`
   (the Twilio number, in E.164 format).
3. Without these set, `/auth/signup` and `/auth/resend` still work
   end-to-end for local testing — they just log the code to the
   server's console instead of texting it (see `sendSms()`'s dev
   fallback in server.js).
4. Read the honest list of what's NOT here yet at the top of
   server.js's account-storage section before using this for real
   users: in-memory storage that resets on restart, no rate limiting
   on signup/resend, session tokens that never expire, and no link
   between an account here and a Play Store subscription.

**Dev bypass, for testing only:** the sign-in screen shows a small
round "DEV" button that skips sign-up/verification/billing entirely —
sets a local session and marks the device subscribed directly, no
backend call. It's gated on `BuildConfig.DEBUG`
(`app/build.gradle.kts` → `buildFeatures { buildConfig = true }`
generates that constant), which is `true` for every debug build
(anything run from Android Studio, or `./gradlew assembleDebug`) and
`false` for release builds — so the button, and the code path behind
it, simply doesn't exist in whatever you build for Play. See
`SignInActivity.setUpDevBypass()`.

## Setting up billing (required — nothing works without this)

1. In Play Console: Monetize → Subscriptions → create two products:
   - `tailor_subscription_monthly` at $5/month
   - `tailor_subscription_yearly` at $50/year
   (IDs must match `SubscriptionManager.PRODUCT_ID_MONTHLY` / `_YEARLY`.)
2. Publish both to at least an internal test track.
3. Add yourself as a license tester so test purchases don't charge you.
4. Build and install from that track to test the real purchase flow.
5. **Before charging real users**: add server-side purchase
   verification — see the TODO in `BillingManager.handlePurchase()`.
   This matters more now than it would for an optional add-on, since a
   spoofed "subscribed" flag grants full app access, not just extras.

## Setting up the wake word

Wake-word detection now runs on **openWakeWord** via the
[`openwakeword-android-kt`](https://github.com/Re-MENTIA/openwakeword-android-kt)
library (Apache-2.0, `xyz.rementia:openwakeword` on Maven Central) instead
of Porcupine. This is a smaller, community-maintained project rather than
a vendor SDK — the tradeoff for dropping the Picovoice account/access-key
requirement is that you train and host the model files yourself, and the
library itself is early-stage (single-digit contributors, sparse issue
history) rather than something with Porcupine's production track record.

1. Train "Hey Tailor" using the openWakeWord training pipeline:
   https://github.com/dscripka/openWakeWord (its README links a Google
   Colab notebook that handles sample generation/training without
   needing your own GPU)
2. Export the trained model as ONNX and place it at
   `app/src/main/assets/hey_tailor.onnx`
3. Also add the two shared feature-extraction models openWakeWord needs
   regardless of wake word — `melspectrogram.onnx` and
   `embedding_model.onnx` — to `app/src/main/assets/` (see
   `README_WAKE_WORD_FILES.txt` for where to get these)
4. No access key or vendor account needed — that's the one Porcupine
   step that goes away entirely
5. Optional: train "Hey Buddy" / "Hey Assistant" for the alternate-name
   picker; tune each one's detection threshold in
   `WakeWordPrefs.AVAILABLE_KEYWORDS` (openWakeWord thresholds run much
   lower than Porcupine's sensitivity value — start around 0.05-0.15 and
   adjust against real recordings; the shipped default of 0.1 is a
   starting guess, not a tuned value)

## Setting up the backend

1. Inside `backend-example/`: `npm install express node-fetch bcryptjs`,
   set `ANTHROPIC_API_KEY` (and, for accounts, the three Twilio
   variables — see "Setting up accounts" above), `node server.js`,
   deployed somewhere reachable.
2. Set the URL once in `BackendConfig.kt` (used by every file that
   talks to the backend — previously three separate hardcoded URLs
   that could drift out of sync; now a single source of truth).
3. Build and run, grant permissions, enable the accessibility service.

## What's still genuinely open

Fixed since the last pass: the project previously referenced
`@mipmap/ic_launcher` with no actual icon resource behind it, which
would have failed the build outright — there's now a real (simple,
vector-based) adaptive launcher icon. `CAMERA` and `POST_NOTIFICATIONS`
were also declared in the manifest but never actually requested at
runtime, meaning the surroundings-description feature and the
wake-word service's visible notification would have silently failed —
both are now requested alongside microphone access on launch.

Before this runs end-to-end, external setup is still required — none
of this is a code gap, it's accounts/keys/deployment only you can do:

1. **openWakeWord model files** — trained `.onnx` wake-word file(s) plus
   the two shared `melspectrogram.onnx`/`embedding_model.onnx` support
   models, see "Setting up the wake word" above. Without these the
   wake-word listener announces it failed to start (the in-app "Speak"
   button still works).
2. **Twilio account + credentials** — see "Setting up accounts" above.
   Without these, sign-up still works locally (the server logs the
   verification code to its console instead of texting it), but no
   real user will ever receive a code on their phone.
3. **Backend deployment** — `backend-example/server.js` needs to
   actually be running somewhere reachable, with a real
   `ANTHROPIC_API_KEY`, and `BackendConfig.kt`'s URL updated to point
   at it. Without this, every AI request (general Q&A, screen
   control, surroundings description) fails — and so does every
   account request (sign-up, verify, sign-in), since MainActivity's
   account gate runs before anything else in the app.
4. **Play Console billing setup** — both subscription products created
   and published to at least an internal test track, plus a license
   tester account. Without this, the app is fully unusable (by
   design — see "Business model" above), since `launchPurchaseFlow`
   has nothing to purchase.
5. **A real, compiled first build** — this has been written and
   structurally checked (brace/paren balance, every view ID
   cross-referenced) but never actually compiled or run. The first
   build in Android Studio is the real test.

Beyond that, genuinely open design gaps:
- **Battery testing** for openWakeWord's always-on ONNX inference on
  real devices — Porcupine was purpose-built and benchmarked for this;
  openWakeWord's Android port hasn't been through the same scrutiny, so
  this matters more than it used to.
- **TalkBack coexistence** — untested running alongside it.
- **Offline fallback** for basic actions when there's no network.
- **Camera framing guidance** for the surroundings feature.
- **App-opening synonyms** — `AppLauncher` matches on the app's exact
  or partial label; a synonym map (texts → Messages, mail → Gmail)
  would make this more forgiving.
- **Agent loop step limit (6)** is an untested guess.
- **Server-side purchase verification** before trusting real payments.
- **Account/subscription linkage** — an account (phone + password) and
  a subscription (Play purchase) are two independent gates right now;
  nothing server-side associates them, so a subscription doesn't
  currently follow an account across devices or reinstalls the way a
  real product would want.
- **Password reset** — there's no "forgot password" flow yet; losing
  your password currently means losing access to that account.
- **Account storage/rate-limiting hardening** — see the honest list at
  the top of server.js's account-storage section (in-memory store,
  no rate limiting, session tokens that never expire).
- **Time picker / settings screen** — the wake-word picker just cycles
  through a fixed list; no dedicated settings screen exists yet.
- **In-app privacy transparency** — be explicit about what leaves the
  device and when (screen text, voice transcripts, camera frames, web
  search queries, phone number).

Happy to keep going on any of these.
