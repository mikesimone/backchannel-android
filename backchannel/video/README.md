# Feature tour video (animated mockups)

`python3 build.py ../../fastlane/metadata/android/en-US/images/icon.png` writes video.html and chapters.txt;
`node render.js tour.mp4` renders it (set `CHROME=` to a Chromium binary if Playwright has none of its own) at 1080p30 (needs Playwright + ffmpeg). Scenes, captions and timings live in build.py.
youtube-description.txt is the YouTube description with chapters; regenerate its chapter list from chapters.txt after changing scenes.
