# Google Play: setup and Console answers

The listing lives in `fastlane/metadata/android/en-US/` (title, short and
full description, icon, feature graphic, changelog). The `Play listing`
workflow pushes it when those files change; the `Release` workflow's
`Google Play` job uploads each release's AAB to the closed testing track (`alpha`; Mike skipped internal testing).
Both run only once the `PLAY_SERVICE_ACCOUNT_JSON` secret is set.

Console: developer 5289514165945262444, app 4974267608264545983
(https://play.google.com/console/u/0/developers/5289514165945262444/app/4974267608264545983/releases/overview).
Reviewer instructions: Google renamed "App access" to **Sign-in details** (2026): search the Console
for "sign-in details" or Monitor and improve > Policy and programs > App content;
guessed app-content URLs redirect elsewhere.

## One-time steps in Play Console (Mike)

1. **Create app**: name Backchannel, English (US), App, Free; accept the
   declarations. **Turn off "automatic protection"** (the installer check):
   it would tell GitHub/Obtainium/F-Droid users to reinstall from Play,
   which loses their messages, and it changes the app's code.
2. **Users and permissions**: the Play API service account Chatshot uses
   (`claude-app-dev@cloudflare-oauth-505105...`): Manage > App permissions,
   add Backchannel with access to Backchannel: releases and store listing.
3. **Secret**, on Six:
   `gh secret set PLAY_SERVICE_ACCOUNT_JSON -R mikesimone/backchannel-android < ~/.chatshot-toolchain/play-credentials.json`
4. **Closed testing** (Mike 2026-10-15: no internal testing): releases go
   to track `alpha`. Add testers (email list or Google Group)
   under Test and release > Testing > Closed testing.

## Hands-off releases (Mike 2026-10-15: "managing all aspects of it")

- Every release tag uploads to `alpha` as **completed**, so the commit sends it
  for review with nothing to click in the Console. Until Google approves the
  app once, Play takes only drafts; the job then falls back to a draft (a
  warning in the run) and Mike sends that first one for review by hand.
  **First approval: bc11 published on closed testing (alpha) 2026-11-09**, so
  from bc12 on each tag goes straight to review with no draft fallback.
- **Production: bc18 (v8.19.2-4-bc18, 17190418) promoted alpha -> production at 100% on 2026-11-18**
  (Play promote run 44410984733), after Google approved production access. New tags still go to
  alpha first; run Play promote to move each one to production.
- **Listing frozen until the app is public (Mike 2026-11-23).** Besides the paused push trigger, the
  `Play listing` workflow is also disabled (`gh workflow disable play-listing.yml`) so not even a manual
  run reaches Google while the production release waits for review. `backchannel/play-live-watch.sh`
  (run every 30 min by `play-live-watch.timer` on Six) checks the public store page; when it answers
  200 it re-enables the workflow and runs it, which adds the promo video
  (`fastlane/metadata/android/en-US/video.txt`, https://youtu.be/3hVrkXUxZZU), DMs Mike, and
  disables its timer. Don't re-enable the workflow by hand before then. Afterwards, restore its push trigger.
- Production access: 12 testers opted in continuously since about 2026-11-02 (7 days on
  2026-11-09), so "Apply for production" unlocks about 2026-11-16 if none drop out. Applying
  asks questions about the closed test (how testers used it, feedback, changes made).
- **Store listing text reaches Google only with a production release (Mike 2026-11-23):** the
  `Play promote` workflow uploads `fastlane/metadata` right after promoting to production; the
  `Play listing` workflow is manual-only (no push trigger, ever) and refuses before the app is public.
  See `CLAUDE.md`.
- Release notes: `fastlane/metadata/android/en-US/changelogs/default.txt`.
- In-app What's New (`WhatsNew__body` in `strings_backchannel_main.xml`), from version 14
  (Mike 2026-11-11): "New in this release" (this release's features AND fixes, fixes as
  "Fixed: ...") and "What Backchannel adds" (features only, every earlier release; fixes,
  defaults and housekeeping never go there). Each release: move the previous release's
  features into the big list, drop its fixes, write the new ones.
- Every feature in What's New is also in the store listing's "WHAT BACKCHANNEL ADDS"
  (`fastlane/metadata/android/en-US/full_description.txt`, grouped, max 4000 chars; Mike
  2026-11-07). Add it to both in the same commit.
  Update it in the commit that ships a feature; if it didn't change since the
  previous tag (daily Molly merges), the job uses a generic "latest Signal and
  Molly fixes" note.
- Production is never automatic: run the `Play promote` workflow
  (alpha to production, optional staged rollout) only when Mike says go.
- Override per repo with Actions variables `PLAY_TRACK`, `PLAY_RELEASE_STATUS`.
5. **App signing**: done 2026-10-15 via PEPK; choose **use my own key**
   (export and upload with PEPK), never a Google-generated key. The key is the one
   in `~/.config/backchannel-android` on Six (SHA-256
   `19:6E:50:45:...:1F:44:62`), so GitHub, F-Droid and Play builds can
   update each other.

## App content answers

- **Privacy policy URL**: https://github.com/mikesimone/backchannel-android#privacy
- **Ads**: No ads.
- **App access**: All or some functionality is restricted. Reviewers can't
  create accounts or contact us, so they get a ready reviewer account:
  Name `Reviewer account`; Username = the reviewer number (+1...); Password =
  its Signal PIN; Other info = how to read the SMS code from the code page
  (URL + password). Box "sign in details give full access": checked (no paid
  content). **Two accounts** since 2026-12-25: Google rejected v28 because the
  Android Auto (car notification) review needs 2 logins that can message each
  other. Add both as separate credentials (`Reviewer account 1` / `2`), with
  instructions to message one from the other. Reviewer 2 = +1 440-252-2983
  (Google Voice on mike@mikesimone.net, formerly Ops Bot's Signal number; Mike
  freed it 2026-12-25, Ops Bot is Slack-only now). The code page shows both
  numbers (REVIEW_NUMBER and REVIEW_SIGNAL_PIN are comma-separated lists).
  **Never a number Signal already uses anywhere** (not the forwarder's, not
  Mike's): each review registers the number on the reviewer's phone, which
  de-registers it everywhere else.
- **Target audience**: 18 and over (Signal's own terms require 13+, but an
  adult-only target avoids the Families policy).
- **News app**: No. **Government app**: No. **Financial features**: None.
  **Health**: None.
- **Content rating** (IARC questionnaire): category *Communication / social*.
  Violence, sexuality, language, controlled substances, gambling: No.
  Users can interact or exchange content: **Yes**. Shares user location
  with other users: **Yes** (users can send their location in a chat).
  Digital purchases: No. Unrestricted internet: No.
- **Data safety** (corrected 2026-10-15): collects data **Yes** (the phone
  number goes to Signal's servers, a third party, to create the account).
  Encrypted in transit: Yes. Account creation: Username and other
  authentication (phone number + SMS code). Declare only Personal info >
  Phone number: collected, not shared, not ephemeral, required, for
  Account management. Deletion: in the app, Settings > Account > Delete
  account; web link README#deleting-your-account. Messages and contacts are end-to-end encrypted or hashed and not
  readable by us, so they aren't declared.
- **Permissions declarations**:
  - Foreground service type `phoneCall`: "Keeps voice and video calls
    running while the app is in the background."
  - Full-screen intent: "Shows incoming calls on the lock screen, like a
    phone call."
  - Contacts (`READ_CONTACTS`/`WRITE_CONTACTS`): "Optional. Finds which
    contacts use Signal; numbers are hashed before they leave the phone."
  - Other foreground service types in the manifest, each with its own
    declaration: `camera` and `microphone` (video and voice calls),
    `mediaProjection` (screen sharing in calls), `mediaPlayback` (voice
    notes and video), `dataSync` (backups and attachment transfers),
    `remoteMessaging` (receiving messages without Google push).
  - Battery optimization exemption: "Without Google Play services, a kept-open
    connection is the only way messages arrive."
  - `USE_EXACT_ALARM` is policy-restricted to alarm and calendar apps. If
    Play rejects it, drop it from the store build (keep
    `SCHEDULE_EXACT_ALARM`) rather than arguing the declaration.
  - The store build doesn't request SMS or call-log permissions; if Play
    flags one, check the merged manifest before declaring anything.

## Listing rule (Mike, 2026-11-23, standing)

Never change the store listing (description, video, images) before the build that has those features
is live in production. Listing edits wait in the repo; the `Play listing` workflow runs only by hand,
after that version is live. Its push trigger stays off.

## Still to do

- **After production is live (not before; Mike 2026-11-23):** the store listing gets the feature video
  https://youtu.be/TB6P0Z26lT4 (2026-12-29 tour; was https://youtu.be/3hVrkXUxZZU) (in `fastlane/metadata/android/en-US/video.txt`). Run the
  `Play listing` workflow by hand once, then restore its push trigger (paused 2026-11-23 so listing
  edits stop joining the production review).
- Phone screenshots: real captures only (Mike 2026-10-15 16:29 PT, no drawn mockups). Add group-feature shots (reply privately, forward, sticker replies) from a tester group; files in
  `fastlane/metadata/android/en-US/images/phoneScreenshots/`, made from a
  test account with no real names in view.

## Foreground service declaration (2026-10-15)

Play requires a video for every foreground-service type. One captioned demo
covers them all; paste the same link in every box: https://youtu.be/MDOb_eol9Ro
(unlisted). Recorded on an emulator on Six with the reviewer number; the
source file is `~/backchannel-fgs-demo.mp4` on Six. Types and the built-in
task picked for each: camera = background camera streaming; connected
device = continuous data transfer (phone-to-phone transfer); data sync =
backing up/restoring + importing/exporting; media playback; media
projection; microphone = background audio input; phone call = VoIP;
remote messaging = transferring text messages. Avoid "Other" (it demands a
written reason).

## Policy update of 2026-10-29 (Play email)

Nothing in it blocks a release. What applies to Backchannel:
- **Contacts** (`READ_CONTACTS`, `WRITE_CONTACTS`): the new "Manage Contacts"
  policy needs a Play Console declaration once the form opens (at least 30
  days from 2026-10-29). Answer: core function, finding which contacts use
  Signal; numbers are hashed before they leave the phone.
- **Location** (`ACCESS_FINE_LOCATION`): declaration mandatory from
  2027-01-27. Answer: sending your exact location in a chat, chosen by the
  user each time; coarse location isn't precise enough to meet someone.
- **Trader status**: Mike declares it in Play Console (account level) from
  November 2026.
- Not applicable: SMS and call log (store build requests neither), local
  network and the location button (API 37+ only; we target 36), All Files
  Access, Accessibility, payments, crypto.

## Play Console in a browser (2026-12-09)

Six's shared desktop Chrome (user `desktop`, `desk-run`) is signed in to Google as mike@mikesimone.net
for Play Console, via the 1Password Agents item "Google Workspace - Personal" (password + TOTP; Google
asks for a passkey first: Try another way > Enter your password, then the Authenticator code; decline
"Sign in to Chrome"). Deep links into an app often fail ("unexpected error"); open the home page and
click through. Mike, 2026-12-09: agents may sign in as him there for Play Console and the RCS forwarder.

## Google Play policy deadlines (from Google's emails, checked 2026-12-09)

- **Location permissions declaration (deadline 2027-01-28): filled in 2026-12-13 and sent with bc27** (closed-testing submission
  17860227 at 18:17 PT carried it: Publishing overview lists it under "What you've told us").
  This, not Contacts, is what Play Console's App content listed under "Need attention" (the Dec 3 email
  was titled "Location Permission policy reminder"). Answer: User-facing feature = "One-time location
  sharing" only (ACCESS_FINE_LOCATION is used solely to send your location in a chat). Precise-location
  reason: approximate (~3 km) can't say which building/entrance you're at; read only in the foreground
  while the location picker is open, never in the background, never stored, sent only inside the chosen
  end-to-end encrypted message. It sits in Publishing overview > "Changes not yet submitted for review"
  and goes out with the next release submission (Mike 2026-12-13: fold it into the release after v26).
- **Contacts Permission declaration (deadline 2027-01-27):** Play Console shows no Contacts Permission
  item for Backchannel yet (not under Need attention, not among the 13 actioned declarations); it only
  applies once the app targets SDK 37. File it when that item appears, with this text: "Backchannel is a
  Signal-network messenger. READ_CONTACTS lets it find which of the user's contacts are on Signal
  (Signal's private contact discovery) and show their names in chats, which is the app's core messaging
  function. Contacts are processed on the device and through Signal's encrypted contact discovery;
  nothing is uploaded elsewhere."
- **Play Console flags "DEX code optimization is below our threshold" (fix by Feb 2027).** Release builds
  shrink and optimize with R8 but keep `-dontobfuscate`; the fix is probably enabling obfuscation (with a
  mapping file uploaded for crash reports). See the "View affected bundle" link on Monitor and improve.
- **Product requirements, by 2027-02-15.** (1) Memory: P90 anonymous RSS + swap and bitmap memory
  under Android's thresholds; check Android vitals once there is enough install data. (2) DEX: apps
  with >10 MB of DEX need >=25% optimization/shrinking/obfuscation coverage; release builds already
  run R8 with shrinking and optimization (`isMinifyEnabled = true`, `isShrinkResources = true`;
  obfuscation is off, `-dontobfuscate`, as upstream). Confirm the coverage in Play Console's app bundle
  explorer; turn obfuscation on only if it falls short.

