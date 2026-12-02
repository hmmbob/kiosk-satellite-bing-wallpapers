# Bing Wallpapers for Kiosk Satellite

![Bing icon](assets/icon.png)

Show recent Bing photos as a screensaver slideshow on your kiosk. Choose how many photos to show and how long each stays on screen. Saved photos remain available when your internet connection drops. Old photos are removed automatically.

## Installation

Requires Android 7 or newer and [Kiosk Satellite](https://kiosksatellite.com/) 2026.12.1 or newer.

### Community Plugins (Recommended)

Bing Wallpapers is listed in [Community Plugins](https://kiosksatellite.com/plugins/). Use the button below to open it in your Kiosk Satellite and install it.

[![Install in Kiosk Satellite](https://kiosksatellite.com/img/badges/plugin-add.svg)](https://kiosksatellite.com/redirect/plugin/?repository=hmmbob/kiosk-satellite-bing-wallpapers)

Or search for `Bing Wallpapers` in **Settings > Plugin Manager > Browse plugins** in Kiosk Satellite.

### Manual

1. Open **Settings > Plugin Manager** in Kiosk Satellite and turn on **Enable Plugins**.
2. Choose **Add plugin**, paste `https://github.com/hmmbob/kiosk-satellite-bing-wallpapers` and choose **Preview**.
3. Review the plugin and choose **Trust and install**.

### Start the screensaver

1. Enable **Bing Wallpapers** in Plugin Manager.
2. Wait until the plugin reports that photos are available.
3. Under **Screensaver**, choose **Slideshow (Bing Wallpapers)**.

An internet connection is needed for the first download, including the first update from Bing Wallpapers 1.0.5 or earlier. The plugin's settings and messages are in English. The Bing region controls the photo selection and can affect caption language.

## Make it yours

| Setting | Default | Options |
| --- | --- | --- |
| **Number of photos** | 7 | 1 to 8 recent photos. Bing may provide fewer. |
| **Bing region** | United States | Choose a region for the photos and captions. Different regions may show the same photos. Captions may be in English. |
| **Check for new photos every** | 24 hours | 1 to 48 hours. Saved photos remain available without internet. |
| **Time per photo** | 60 seconds | 5 to 3600 seconds, in steps of 5, such as 300 or 900. |
| **Photo order** | Newest first | Newest first or Random order. |
| **Fit to screen** | Fill screen | Fill screen may crop the edges. Show whole photo may leave black bars. Show whole photo with blurred background fills those areas with a blurred, darkened copy of the photo. |
| **Show caption and photo credit** | Off | Show Bing's description and credit at the bottom of the screen. |
| **Downloaded photo width** | 1280 px | 1280 or 1920 px. Choose 1920 for larger screens; 1280 uses less data. |

Saved settings are retained on update.

KS continues to control when the screensaver starts and stops. To stop using this plugin, choose another screensaver and disable **Bing Wallpapers**.

## Network access

The plugin downloads the photo list and images directly from `https://www.bing.com`. Requests include the selected Bing region and photo count. The plugin does not send Home Assistant data or collect analytics.

## Saved photos

Photos are saved in Kiosk Satellite's plugin storage. They survive app restarts and subsequent plugin updates. On the Bing Wallpapers page in **Settings > Plugin Manager** or Remote Admin, **Storage** shows the space used. **Clear** deletes the saved photos. If the plugin is running, it restarts and can fetch them again when Bing is reachable. Uninstalling the plugin deletes its storage.

When upgrading from Bing Wallpapers 1.0.5 or earlier, the new cache starts empty. Kiosk Satellite deletes the old cache with the old package, by the next app restart if that package was loaded. If plugin storage cannot be opened, photos are kept in memory and need to be downloaded again after a restart.

Photos no longer in the latest successfully retrieved feed are removed automatically. If Bing cannot be reached, the last saved photos remain available.

## Updates

To update, open the installed plugin's repository entry in Plugin Manager, review the latest release and install the update.

## Install from ZIP

For local testing, download the plugin ZIP from [Releases](https://github.com/hmmbob/kiosk-satellite-bing-wallpapers/releases). In KS, open **Plugin Manager → Developer Tools → Install from ZIP**, select the ZIP without extracting it, and then enable the plugin.

A production ZIP has the same identity as the GitHub installation, so switching between those requires uninstalling the existing plugin and deletes its settings.

A locally built **Bing Wallpapers (Test)** ZIP has its own identity and can be installed alongside the production plugin without uninstalling it. Enable the test plugin and select the test plugin’s **Slideshow (Test)** in Screensaver. Its settings and saved photos are separate. See [developer notes](docs/DEVELOPMENT.md) for building it.

## Development and credits

See [developer notes](docs/DEVELOPMENT.md) for building, testing and cache behavior.

Bug reports and focused pull requests are welcome. Please read [Contributing](CONTRIBUTING.md) before proposing a change.

The source code uses [Apache 2.0](LICENSE). The Bing icon comes from [Home Assistant Brands](https://github.com/home-assistant/brands/tree/70f4b4c618d2966e40e8083e693a42794c11d3a8/custom_integrations/bing_wallpaper); it is a Microsoft brand asset and is not covered by this project's Apache license. Bing photos retain their own copyright. This is an independent community plugin, not a Microsoft product. See [credits](assets/NOTICE.txt).
