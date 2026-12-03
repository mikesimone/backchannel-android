#!/usr/bin/env python3
"""Print what's on each Google Play track (read-only; opens and discards an edit).

Usage on Six: ~/.local/share/backchannel-review/venv/bin/python -I backchannel/play_tracks.py
Uses the Play service-account key at ~/.chatshot-toolchain/play-credentials.json (or $PLAY_JSON).
"""
import os
import google.auth.transport.requests as tr
import google.oauth2.service_account as sa
import requests

key = os.environ.get("PLAY_JSON") or os.path.expanduser("~/.chatshot-toolchain/play-credentials.json")
c = sa.Credentials.from_service_account_file(key, scopes=["https://www.googleapis.com/auth/androidpublisher"])
c.refresh(tr.Request())
B = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/net.mikesimone.backchannel/edits"
h = {"Authorization": "Bearer " + c.token}
e = requests.post(B, headers=h).json()["id"]
try:
    for t in requests.get(f"{B}/{e}/tracks", headers=h).json().get("tracks", []):
        for r in t.get("releases", []):
            print(t["track"], r.get("name"), r.get("status"), r.get("versionCodes"), r.get("userFraction", ""))
finally:
    requests.delete(f"{B}/{e}", headers=h)
