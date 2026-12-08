# Backchannel for Android: rules for agents

Read `README.md` and `backchannel/PLAY.md` first.

## The store listing changes ONLY with a production release (Mike, 2026-11-23)

"QUIT EDITING THE STORE DESCRIPTION BEFORE THE VERSION GETS PUSHED TO PROD."

Any change to the Play store listing (`fastlane/metadata/android/*/` text, images, `video.txt`)
that reaches Google while a release is in review joins that review and can restart the wait.
So:

- Editing the files in a commit is fine; **uploading them is not**, except together with a
  production release. The `Play promote` workflow uploads the listing right after it promotes
  a release to production. That is the only normal path.
- The `Play listing` workflow has no push trigger and must never get one back. It is for a
  manual upload after the app is live and nothing is in review.
- `backchannel/play_listing.py` refuses to upload while the app's public store page doesn't
  exist (before the first public release).
- Never run `play_listing.py`, `fastlane supply` with metadata, or any Play API edit that touches
  listings outside the promote step. If in doubt, ask Mike first.

## Nothing goes to Google while a production review is pending

The same applies to builds: while a production release waits for review, the repo variable
`PLAY_RELEASE_STATUS=draft` makes new tags upload to Play as drafts only (they don't join the
review). On 2026-11-18 a bc19 tag two minutes after the production submission went to review
with it. `backchannel/play-live-watch.sh` deletes the variable once the app is live.

## Every release goes to closed testing AND production at once (Mike, 2026-12-08)

"Make sure all the stuff we've built goes to both tracks at once." The first production review
took weeks, so there is no gap for a separate testing round. Standard procedure: the tag build
uploads to `alpha` as a draft (`PLAY_RELEASE_STATUS=draft`), then run the `Play submit` workflow
with `track=alpha` and `also_track=production`, so the same build goes to both tracks in one
submission. Each release carries everything on main and the latest Molly release.

Other standing rules (author identity, no AI attribution, commit and push) come from
`~/Environment/AI/GLOBAL-RULES.md`.
