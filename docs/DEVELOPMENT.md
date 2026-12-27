# Development notes

## Cache behavior

The cache is a rolling copy of the selected feed, not a historical photo archive.

- After successfully reading a valid feed, images no longer in that feed are deleted **before** new image downloads. They are also removed from the slideshow.
- Removed images stay removed even if every replacement download fails.
- An explicit empty `images` array clears the image cache.
- A network error or malformed feed does **not** clear the last valid cached set. It can continue displaying offline.
- A partially downloaded set is saved. Missing images are retried, including after an app restart.
- On startup and reconciliation, obsolete image files and leftover `.tmp` / `.bak` files are removed. Valid recovery backups are restored before cleanup.
- Up to **8 JPEGs**, at most **1 MiB each**, are retained. Normal managed storage is under **8.1 MiB**, including the index.
- A hard write limit of **9,502,720 bytes** (about 9.06 MiB) includes space for an atomic image write and index replacement. The cache refuses writes beyond that limit.
- Cleanup failures are reported and block additional cache writes, rather than allowing disk use to grow silently.

The initial fetch and periodic refresh can run while the screensaver is inactive. Switching between downloaded images uses no network. Failed refreshes retry after 1, 2, 4, 8, 16 and then up to 30 minutes.

### Plugin storage

The plugin stores the JPEGs and `index.bin` in the directory returned by `PluginHost.dataDirectory()`. This SDK 1 method requires Kiosk Satellite 2026.12.1, the minimum version declared in the manifest. KS retains the directory across restarts and updates and deletes it on uninstall. **Storage > Clear** stops a running plugin, empties the directory and starts it again. The I/O worker must stop before KS can clear the files or a replacement session can reuse them.

The first upgrade from 1.0.5 or earlier downloads a fresh cache. KS removes the old package directory along with its `bing-runtime-cache`: at update time if the old package was never loaded in this process, or at the next app start otherwise. See the [package replacement](https://github.com/jxlarrea/kiosk-satellite/blob/2026.12.1/app/android/app/src/main/kotlin/me/jxl/kiosk_satellite/plugins/PluginBridge.kt#L1398-L1403) and [startup cleanup](https://github.com/jxlarrea/kiosk-satellite/blob/2026.12.1/app/android/app/src/main/kotlin/me/jxl/kiosk_satellite/plugins/PluginBridge.kt#L1217-L1225) in KS 2026.12.1.

If the persistent directory cannot be created, the plugin reports that photos could not be saved and internet will be needed after a restart. Offline display then lasts only until the plugin or app restarts. If an existing cache cannot be cleaned, its error is surfaced and new disk writes are blocked. Technical causes go to diagnostic logs rather than the user status.

## Rendering and network limits

The Java plugin fetches the archive and images from `https://www.bing.com`. Only that HTTPS host is allowed, including redirects. No HA credentials, tracking or analytics are used.

One package registers two screensavers. They share the slideshow position, general settings, downloads and a single offline cache.

- **Slideshow** (`bing`) keeps the original WebView implementation. Each offline HTML page embeds one JPEG up to 370,000 bytes. To keep the page within the 512 KiB limit, the plugin locally recompresses or resizes larger JPEGs for WebView only. The cached original remains available to the native view.
- **Slideshow Native** (`bing_native`) registers an Android view factory with `publishScreensaverView`. Only this view uses **Fade between photos**, **Tap for next photo** and **Swipe between photos** in the **Native slideshow** settings group.

The factory requests touch when either gesture is enabled. Only switching touch on or off re-registers it. KS handles dismissal, brightness and widgets. Single taps wait for confirmation. A horizontal drag of at least 48 dp and at least 1.5 times the vertical distance steps once on release. Cancelled and multi-touch swipes are ignored. KS before 2026.12.34 can treat two quick swipes as a double tap.

The timer, gestures, `next` and `previous` commands and [KS slide events](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/main/docs/screensavers.md#step-slides) all step the same order on the state thread and restart the timer. The optional `screensaver.slide` subscription uses the existing `host.read` capability. Earlier hosts reject it with `IllegalArgumentException`. Keep that subscription isolated from startup state queries.

Random playback remembers up to 64 steps by photo key in memory. Refreshes remove unavailable keys and preserve the current photo where possible. Changing the order or restarting the plugin clears the history. No extra JPEGs or cache files are stored.

Up to eight compressed JPEGs stay in memory. A worker decodes the current photo with a pixel budget of about 2 megapixels. The optional blur uses a filtered thumbnail at most 96 px on its longest side. The previous layer stays behind the new one during the optional 600 ms fade. KS may recreate the view. On destruction its worker stops and pending work for stale photos is discarded.

Device checks before release should cover portrait and landscape, all three fit modes, caption readability, fades on and off, taps and double taps, switching screensavers, screen off/on, and a restart without internet. Check low-memory devices for skipped frames and increasing memory use over repeated transitions.

Bing's archive endpoint is not a guaranteed public API. Availability, regional behavior and resolution variants can change. The live endpoint returned at most eight images even when more were requested. Some regions, including nl-NL, may use international images or English descriptions.

The ZIP contains no Bing photographs. Downloaded photographs remain subject to their owners' rights and are not covered by the source-code license. This plugin is not affiliated with Microsoft or Bing.

## Build and test

Use Python 3, JDK 17 or newer, and Android SDK platform/build-tools 35. Set `JAVA_HOME` and `ANDROID_HOME`.

```text
python tools/test.py
python tools/test.py --test
python tools/build.py --android-platform 35
python tools/build.py --test --android-platform 35
```

Tests cover parsing, image limits, literal captions, cache recovery, repeated and partial feed changes, empty/malformed feeds, disk-write limits, cleanup failure, offline restart, timers, settings races, native view registration and retry pacing, English messages and choices with stable stored values. Navigation tests cover both directions, random history, swipe thresholds, touch settings and hosts with and without slide events.

On a device, try all four combinations of tap and swipe. Verify that a swipe changes only one photo, double tapping closes the interactive view, and rapid swipes stay open on KS 2026.12.34 or newer. Try both Home Assistant slide buttons in both renderers and verify that the next automatic change waits a full interval.

Edit settings descriptions in `kiosk-satellite-plugin.json`. Runtime messages and choice labels live in `assets/texts.json`; after editing them, run `python tools/texts.py --write`. The test and build tools check that the generated Java matches. There is one English package: KS currently has no plugin localization API.

An optional live smoke test downloads and decodes the current feed:

```text
python tools/test.py /path/to/temporary-smoke-output
# Or exercise the test identity:
python tools/test.py --test /path/to/temporary-smoke-output
```

Its downloaded photographs and feed are test output and must not be included in a release.

The production build produces the plugin ZIP, a matching manifest and SHA-256 checksum under `dist/`. Test builds use the separate ID `kiosk-satellite-bing-wallpapers-test` and name `Bing Wallpapers (Test)`, with output under `dist/test/`. They can be installed alongside production. Prerelease versions require `--test`, preventing an accidental production-identity preview. SDK classes are compile-time dependencies and are not bundled in the plugin's DEX.

With `--test`, the titles are **Slideshow (Test)** and **Slideshow Native (Test)**. The first native-only test used `bing` for the native view. In `1.2.0-preview.2`, that key selects WebView again. After updating, select **Slideshow Native (Test)** to exercise `bing_native`.

## Publishing

The repository uses the [official KS release workflow](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/2260f801f047dab06a1ca0c1c4f7bec926cb73b1/.github/workflows/build.yml), with the checkout and Java setup Actions updated to supported versions.

1. Update the source manifest version and changelog, run the tests, and commit the source.
2. Tag that commit, for example `v0.4.0`, and publish a stable GitHub release for that tag.
3. Let the **Release** workflow test and build the tagged source. It uploads `kiosk-satellite-plugin.json`, `<id>-<version>.zip` and `<id>-<version>.zip.sha256`.
4. Verify the workflow succeeded and all three assets were uploaded by `github-actions[bot]`. Do not upload them manually or with a personal access token: KS rejects those uploads.

The release tag supplies the package version. The standalone and packaged manifests must be identical. Publish a new version for code or package changes.

CI and Release independently validate the finished files with `python tools/validate_package.py dist` before they can be published. This checks the SDK 1 manifest fields and setting types used by this plugin, byte-identical manifests, the checksum, archive contents and limits, the icon, DEX headers/checksums/class tables, the entry class, and the absence of bundled SDK or platform classes. New manifest fields or setting types are rejected until their validation is added. This does not replace installation or device testing.

Release runs for the same tag are serialized. The uploader checks all three existing asset names before uploading anything. Identical completed `github-actions[bot]` uploads are kept; only missing files are uploaded. A conflicting, incomplete or manually uploaded asset stops the run without replacing any files. Older assets without GitHub digest metadata are downloaded for comparison. Every upload is made without `--clobber`, and the complete asset set is checked again afterward.

For an interrupted release, retry the workflow on the existing release tag. This can complete missing uploads only if existing files match the new build exactly. Toolchain changes can alter a rebuild; if any bytes differ, publish a new version instead of replacing the original assets.

See the [KS publication requirements](https://github.com/jxlarrea/kiosk-satellite-plugins/blob/2260f801f047dab06a1ca0c1c4f7bec926cb73b1/docs/creating-plugins.md#repository-and-release). A public repository release does not submit the plugin to the KS community database.

## License and attribution

Apache-2.0. See `LICENSE` and `assets/NOTICE.txt` for upstream notices and pinned revisions.

The official KS SDK and build helpers are included in the source distribution. The small JSON reader and WebView Base64 encoder are adapted from Coffmad's Google Photos screensaver. The existing ndesgranges/bing-wallpaper integration was consulted for market/resolution behavior; its Python code is not included.
