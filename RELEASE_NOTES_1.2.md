# Artlock 1.2

A full redesign in Material 3 Expressive, smarter artwork selection, and a large round of stability fixes.

## ✨ New

- **Material 3 Expressive redesign.** The app now uses segmented list groups, Google Sans Flex, dynamic color, and an in-content title that scrolls with the page instead of a top app bar.
- **Live wallpaper preview.** The Wallpaper row shows what your lock screen is currently displaying: the playing track's art with your blur and dimming applied, or your background as-is.
- **Background preview.** The Background row shows your chosen image.
- **Now Playing card.** Shows the current track with spinning, scalloped album art, plus details on the artwork in use: resolution, file size, and whether it came from the music app or iTunes.
- **Option to turn off online artwork lookup.** When it's off, Artlock only uses artwork from your music app and never contacts iTunes. You'll be asked to confirm, since many apps supply low-resolution art.
- **Redesigned Music Apps screen.** Selected apps are grouped at the top, there's a pill-shaped search field with a clear button, and the list animates as you toggle apps.
- **Predictive back.** Going back shrinks the screen into a rounded card and follows your back gesture.
- **Setup steps.** Setup is laid out as numbered steps, each with a check mark once it's done.
- **Credits footer** with links to the project and its authors.

## 🎨 Artwork

- **iTunes is now only a fallback.** Artlock uses the music app's own artwork when it's at least 600px. iTunes is queried only when that artwork is missing, too small, or a placeholder.
- **Placeholder art is detected.** Generic "no artwork" images, such as Spotify's grey disc, are recognized and replaced. When the real cover arrives in a later notification update, it's picked up automatically.
- **Better iTunes matching.** Results by the playing artist are preferred (another artist's song with the same title no longer wins), then the playing album. Album releases are preferred over singles and EPs.
- Artwork from the music app's media session is preferred over the smaller notification icon.

## 🐛 Fixes

- Fixed a crash when a track change interrupted the wallpaper crossfade.
- The Wallpaper setup step now checks what your lock screen is actually showing. Before, it stayed checked if Artlock was only your home screen wallpaper.
- The "Nothing showing up?" hint no longer appears when you back out of the wallpaper picker without changing anything.
- The lock screen no longer keeps showing the last album art when music stops while the screen is off.
- The default background is no longer saved over a new track if you pause and quickly resume or skip.
- Pausing or dismissing a different music app no longer resets the wallpaper of the app that's playing.
- Tracks with non-Latin titles (Cyrillic, Japanese, etc.) no longer share artwork files, and very long titles no longer fail to save. The artwork cache is capped at 40 files.
- Network errors are no longer remembered as "no artwork found", so the lookup is retried.
- Blur on Android 9–11 keeps the correct aspect ratio and is much cheaper to render.
- The Dimming and Blur sliders no longer jump while you drag them.
- Picking a new background only removes the old one after the new image has been copied, and shows an error if the copy fails.
- Toggling an app on the Music Apps screen before your saved selection finished loading could reset the list. This no longer happens.
- English is now the default language. Portuguese and Russian translations were updated and fixed.

## 🔧 Under the hood

- Target SDK 37. Upgraded to Gradle 9.8, AGP 9.5, Kotlin 2.4, Retrofit 3, and OkHttp 5, plus the latest AndroidX libraries.
- Removed unused dependencies (ExoPlayer, AppCompat, Material Components, ConstraintLayout) and dead code, for a smaller app.
- Release builds strip debug logging, so track titles never reach the system log.
- Added unit tests for iTunes title cleanup and result matching.

**Full changelog:** `0afff40...v1.2`
