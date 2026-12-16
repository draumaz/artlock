---
name: artlock-release
description: Build the signed R8 release APK for Artlock, publish a GitHub Release with notes comparing changes since the previous version, and install and verify the release on the developer's Pixel phone. Use when cutting/publishing a new version, building release APKs, or installing R8 builds on the Pixel.
---

# Artlock Release

Build the R8-minified phone release, publish a GitHub Release with notes comparing changes since the previous release, and install the release on the developer's Pixel phone.

### Preconditions

- Clean `master` synced with `origin` (`git status --short --branch`), on JDK 17. Artlock has a single `:app` module — there is no Wear OS companion to bump or build.
- `app/build.gradle.kts` has the next `versionCode` (+1) and matching `versionName`.
- Release signing: `app/build.gradle.kts` reads the gitignored `keystore.properties` at the repo root and signs the release with it; without that file the release is left unsigned. Ensure `keystore.properties` exists before publishing and never commit it or its passwords.
- `gh` is authenticated for the repo (`gh auth status`) and `adb` sees the phone (`adb devices -l`).

### 1. Build the release APK

```bash
./gradlew :app:assembleRelease
```

This runs `minifyReleaseWithR8`, resource shrinking and `lintVitalRelease`.

Output: `app/build/outputs/apk/release/app-release.apk`

### 2. Verify the APK signature

```bash
APKSIGNER=$(ls -d ~/Android/Sdk/build-tools/*/apksigner | sort -V | tail -1)
"$APKSIGNER" verify --print-certs app/build/outputs/apk/release/app-release.apk | grep -E "certificate SHA-256|DN"
```

### 3. Stage the release asset

Match the existing naming (`artlock-<version>-release.apk`):

```bash
VERSION=1.2.0    # versionName from app/build.gradle.kts
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "dist/artlock-${VERSION}-release.apk"
```

### 4. Tag and publish the GitHub Release

Inspect what changed since the previous release tag so the notes summarise the delta honestly:

```bash
PREV=1.1        # previous release tag (`git tag --sort=-creatordate | head -1` or `gh release list -L 3`)
git log --oneline "${PREV}..HEAD"
```

Write the release notes to a temp file (e.g. `/tmp/opencode/release-notes-${VERSION}.md`). Artlock notes start with `# Artlock <version>`, a short summary, and sections such as `## New` and fix lists, plus a `### Downloads` section listing `artlock-${VERSION}-release.apk`.

Recent releases use bare tags (`1.0`, `1.1`, `1.2.0`), so publish the same way:

```bash
git tag "$VERSION"
git push origin "$VERSION"
gh release create "$VERSION" \
  "dist/artlock-${VERSION}-release.apk" \
  --title "$VERSION" \
  --notes-file "/tmp/opencode/release-notes-${VERSION}.md" \
  --latest
```

Verify the release and its asset (`isLatest` is not a valid `--json` field):

```bash
gh release view "$VERSION" --json tagName,name,isPrerelease,isDraft,publishedAt,url,assets
gh release list -L 3
```

### 5. Install the R8 release on the Pixel phone

Discover the serial from `adb devices -l` by model (`Pixel_9`) — serials change between sessions. The release package id is `io.github.draumaz.artlock` and the launcher activity is `io.github.draumaz.artlock/.MainActivity`:

```bash
PIXEL=adb-52220DLAQ001KK-Yiyw5t._adb-tls-connect._tcp

adb -s "$PIXEL" install -r "dist/artlock-${VERSION}-release.apk"
adb -s "$PIXEL" shell am start -n io.github.draumaz.artlock/.MainActivity
adb -s "$PIXEL" shell dumpsys package io.github.draumaz.artlock | grep -m2 -E "versionCode|versionName"
```

Confirm on the device:

- Install prints `Success`.
- `dumpsys package` shows the new `versionCode` and `versionName` (no `-debug` suffix).
- The app launches (`pidof io.github.draumaz.artlock` non-empty) and R8 output renders correctly before announcing success; the notification listener and wallpaper service should still be registered.

### 6. Commit follow-up docs

If this skill or other docs were edited after tagging, commit and push them on `master` without moving the release tag. Keep `dist/` untracked/uncommitted (build artifact).

### Gotchas

- Release builds are minified + shrunk; verify R8 output on device (launch and check logcat) before announcing success.
- Artlock has no debug `applicationIdSuffix`: debug and release both use `io.github.draumaz.artlock`. Installing release with `-r` over a debug build signed with the debug keystore fails with a signature mismatch; uninstall the debug copy first if needed.
- Never commit `keystore.properties` or any signing keystore/passwords.
