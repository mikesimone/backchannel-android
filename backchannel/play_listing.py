#!/usr/bin/env python3
"""Push the store listing in fastlane/metadata/android to Google Play.

Text (title, short and full description) and graphics (icon, feature
graphic, phone screenshots) for each language folder. Uses the service
account JSON at $PLAY_JSON. Changelogs are left to the Release workflow.

VIDEO_ONLY=1 changes only the promo video (video.txt): the live title and
descriptions are read back from Play and sent unchanged, and no images are touched.
TEXT_ONLY=1 sends the repo's title, descriptions and video but touches no images.
"""
import os
import sys

from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

PACKAGE = "net.mikesimone.backchannel"
ROOT = sys.argv[1] if len(sys.argv) > 1 else "fastlane/metadata/android"
IMAGES = {"icon.png": "icon", "featureGraphic.png": "featureGraphic"}


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read().strip()


# Mike 2026-11-23: never change the store listing before the version is in production.
# Before the app's first public release the public store page is 404; refuse then.
import urllib.request, urllib.error
try:
    _live = urllib.request.urlopen(
        "https://play.google.com/store/apps/details?id=" + PACKAGE + "&hl=en", timeout=30).status == 200
except urllib.error.HTTPError:
    _live = False
if not _live:
    print("Backchannel isn't public on Google Play yet: not touching the store listing.")
    raise SystemExit(0)

creds = service_account.Credentials.from_service_account_file(
    os.environ["PLAY_JSON"], scopes=["https://www.googleapis.com/auth/androidpublisher"]
)
edits = build("androidpublisher", "v3", credentials=creds, cache_discovery=False).edits()
edit_id = edits.insert(packageName=PACKAGE, body={}).execute()["id"]

VIDEO_ONLY = os.environ.get("VIDEO_ONLY", "") in ("1", "true")
TEXT_ONLY = os.environ.get("TEXT_ONLY", "") in ("1", "true")

for lang in sorted(os.listdir(ROOT)):
    d = os.path.join(ROOT, lang)
    if not os.path.isdir(d):
        continue
    if VIDEO_ONLY:
        video = os.path.join(d, "video.txt")
        if not os.path.exists(video):
            continue
        live = edits.listings().get(packageName=PACKAGE, editId=edit_id, language=lang).execute()
        body = {k: live[k] for k in ("language", "title", "shortDescription", "fullDescription") if k in live}
        body["video"] = read(video)
        edits.listings().update(packageName=PACKAGE, editId=edit_id, language=lang, body=body).execute()
        print(f"{lang}: video set to {body['video']} (text unchanged)")
        continue
    body = {
        "language": lang,
        "title": read(os.path.join(d, "title.txt")),
        "shortDescription": read(os.path.join(d, "short_description.txt")),
        "fullDescription": read(os.path.join(d, "full_description.txt")),
    }
    # Promo video (YouTube URL). A listing update replaces the whole listing, so always send it when present.
    video = os.path.join(d, "video.txt")
    if os.path.exists(video):
        body["video"] = read(video)
    edits.listings().update(packageName=PACKAGE, editId=edit_id, language=lang, body=body).execute()
    print(f"{lang}: text updated")
    if TEXT_ONLY:
        continue

    images = os.path.join(d, "images")
    for name, kind in IMAGES.items():
        path = os.path.join(images, name)
        if os.path.exists(path):
            edits.images().deleteall(packageName=PACKAGE, editId=edit_id, language=lang, imageType=kind).execute()
            edits.images().upload(packageName=PACKAGE, editId=edit_id, language=lang, imageType=kind,
                                  media_body=MediaFileUpload(path, mimetype="image/png")).execute()
            print(f"{lang}: {kind} uploaded")
    shots = os.path.join(images, "phoneScreenshots")
    files = sorted(f for f in os.listdir(shots) if f.endswith(".png")) if os.path.isdir(shots) else []
    if files:
        edits.images().deleteall(packageName=PACKAGE, editId=edit_id, language=lang, imageType="phoneScreenshots").execute()
        for f in files:
            edits.images().upload(packageName=PACKAGE, editId=edit_id, language=lang, imageType="phoneScreenshots",
                                  media_body=MediaFileUpload(os.path.join(shots, f), mimetype="image/png")).execute()
        print(f"{lang}: {len(files)} phone screenshots uploaded")

# A draft app can't send changes for review yet; Play holds them until it can.
try:
    edits.commit(packageName=PACKAGE, editId=edit_id).execute()
except Exception as e:  # noqa: BLE001
    if "changesNotSentForReview" not in str(e):
        raise
    edits.commit(packageName=PACKAGE, editId=edit_id, changesNotSentForReview=True).execute()
print("committed")
