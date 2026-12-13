<p align="center"><img src="branding/embr-logo.png" alt="embr" width="320"></p>

embr is a launcher for the Fire TV Stick that gets out of your way.

Amazon's launcher is slow and mostly ads. embr replaces it with your apps, a search bar and not much else. Search for a film or show and embr tells you where it's streaming. If it's only available in another country, embr can switch your VPN there and open it for you.

It's free, there's no account to make, and it runs well even on the Fire TV Stick Lite.

## What you get

- A fast Home button. Press Home and embr is there, without Amazon's screen loading first.
- Your apps in two rows, Streaming and Apps, with the ones you used last at the front. Hide anything you don't use.
- Search everything at once. Type a title and see every service that has it, here and abroad.
- Watch from abroad. If a show is only on Netflix in Japan, pick it and embr connects your VPN to Japan and opens the show.
- Keep Watching for things you started through embr.
- More free memory. embr closes apps left running in the background when you go Home, so things stay quick.

## Will it work on my Fire TV?

embr needs Fire OS 7 or newer. To check yours, go to Settings > My Fire TV > About and look at the software version.

| Works | Doesn't work |
|---|---|
| **Fire OS 7:** Fire TV Stick Lite, Fire TV Stick (3rd gen, 2020), Fire TV Stick 4K Max (2021), Fire TV Cube (2nd gen) | **Fire OS 5 and 6:** older sticks such as the Fire TV Stick (2nd gen) and Fire TV Stick 4K (2018) |
| **Fire OS 8:** Fire TV Stick 4K and 4K Max (2nd gen, 2023), Fire TV Stick 4K Plus (2025), Fire TV Cube (3rd gen) | **Vega OS:** Fire TV Stick 4K Select (2025) and Fire TV Stick 4K (3rd gen, 2026). These don't run Android apps, so nothing can be sideloaded on them. |

embr is built and tested on a Fire TV Stick Lite. Other Fire OS 7 and 8 devices should behave the same, but if something doesn't, please open an issue.

## Set it up

Takes about ten minutes. You'll need your Fire TV remote and your phone.

### 1. Let your Fire TV install embr

1. On the Fire TV, go to Settings > My Fire TV > About, select your device name 7 times until it says you're a developer, then press Back.
2. Go to Settings > My Fire TV > Developer options > Install unknown apps and turn on Downloader. (Get the free Downloader app from the Appstore first if you don't have it.)

### 2. Install embr

1. Open Downloader and type this address:
   `https://github.com/trashh66/Embr/releases/latest/download/embr.apk`
2. Select Install, then Done. Downloader will offer to delete the file. You can.

### 3. Make the Home button open embr

1. Open embr from Your Apps.
2. Press the embr logo in the top left to open Settings.
3. Go to System > Home button. This opens Fire TV's accessibility settings. Select embr home button and turn it on.

Press Home. You should land in embr. If the setting ever gets switched off, embr shows a Turn it on button at the top of its home screen.

### 4. Turn on search

Search needs a free key from TMDB, the film and TV database embr uses.

1. Make a free account at [themoviedb.org](https://www.themoviedb.org/signup), then go to Settings > API and request a key. Pick "Personal" and fill in anything sensible. You get the key straight away.
2. In embr, open Settings > VPN > VPN configuration. A QR code appears on the TV.
3. Scan it with your phone (your phone needs to be on the same Wi-Fi as the TV).
4. Paste the key into TMDB API key, check your home country, and select Save.

### 5. Connect your VPN (optional)

You only need this to watch things from other countries. Find your VPN below and follow its line. Everything happens on the phone page from step 4, unless it says otherwise.

| Your VPN | What to do |
|---|---|
| **NordVPN** | On nordaccount.com, go to NordVPN > Set up NordVPN manually and make an access token. Paste it into **NordVPN access token** and select **Set up**. embr adds servers in every country. |
| **Private Internet Access** | Type your PIA username and password and select **Set up**. Done. |
| **Proton VPN** | On account.protonvpn.com, go to Downloads > WireGuard configuration. Download a file for each country you want, then send them with **Send to TV**. |
| **Mullvad** | On mullvad.net, go to Account > WireGuard configuration, pick your countries and download. Unzip it on your phone, then send the files. |
| **Surfshark** | On my.surfshark.com, go to VPN > Manual setup > Router > WireGuard. Download a file for each country and send them. |
| **PureVPN** | In the Member Area, go to Manual Configuration, pick a country, choose WireGuard and download. Send the files. |
| **TorGuard** | In the config generator, choose WireGuard, pick a server and generate. Send the files. TorGuard's files expire, so make new ones if a country stops working. |
| **IVPN, Windscribe, AirVPN, PrivadoVPN** | Use the WireGuard config generator in your account, then send the files. |
| **ExpressVPN, CyberGhost, hide.me, IPVanish or anything else** | Keep using your VPN's own app. In embr, open **Settings > VPN**, set **How the VPN works** to **My VPN app**, and pick your VPN app. |
| **Your own WireGuard server abroad** | Send its config file. Streaming services rarely block home or rented servers. |

Tips:

- Get two files per country if you can. If a streaming service blocks one server, embr tries the other.
- embr works out which country each file is for. You don't need to rename anything.
- With My VPN app, embr tells you where to switch to, e.g. "Switch ExpressVPN to Japan", and opens your VPN app. Switch, come back, and pick the title again.

## If something isn't working

Home goes to Amazon's screen again. Fire OS sometimes turns the Home button setting off after an update. Open embr from Your Apps and select Turn it on at the top. To stop this happening at all, see "Keep the Home button on for good" below.

The phone page won't load. Check your phone is on the same Wi-Fi as the TV, not mobile data, then scan the code again.

A title opens, but the app says it isn't available. Some services remember your country for a while. Close the app fully (Settings > Applications on the Fire TV) and try again. If it keeps happening, that server is probably blocked. Add a second file for that country.

"Couldn't reach a server" for a country. The server may be down or full. Add another file for that country, or for NordVPN run the token setup again.

I want Amazon's home screen back. Turn off embr home button in Fire TV's accessibility settings, or uninstall embr. Nothing else on your Fire TV is changed.

### Keep the Home button on for good

Fire OS only lets an app switch the Home button back on by itself if you allow it from a computer. It's a one-off. If you have a computer with [adb](https://developer.android.com/tools/releases/platform-tools), run this once and embr will quietly fix the setting whenever Fire OS turns it off. You'll find the TV's address in embr's Settings > System > This Fire TV.

```
adb connect <TV address>
adb shell pm grant app.embr android.permission.WRITE_SECURE_SETTINGS
```

## Your privacy

- embr has no account, no ads and no tracking.
- VPN files and sign-ins are encrypted and stay on your TV.
- The NordVPN token is used once to set up servers and isn't kept.
- The phone page only works on your home Wi-Fi, and only with the code shown on your TV.
- The Home button service only checks which app is on screen, so it can tell when Amazon's home has come up. It doesn't read or keep anything else.

## For developers

### Building

You need JDK 17 or newer and the Android SDK.

```
./gradlew :app:assembleRelease
```

To build your own TMDB key into the app, add it to `local.properties`:

```
tmdb.key=your_key_here
```

or set the `TMDB_KEY` environment variable. Don't do this for builds you share, because the key can be pulled out of the app.

`scripts/deploy.sh` builds, installs and re-enables the Home button on whichever Fire TV adb is connected to.

### Project layout

- `app`: the launcher itself (plain Android Views, no Compose)
- `core`: TMDB, JustWatch and Wikidata clients, and the list of streaming services
- `launcher`: opening apps and deep links
- `vpn`: WireGuard configs and the tunnel

## Credits

- Film and TV data from [TMDB](https://www.themoviedb.org). This product uses the TMDB API but is not endorsed or certified by TMDB.
- Where-to-watch data via TMDB, powered by [JustWatch](https://www.justwatch.com). Title links come from JustWatch's unofficial API, so they may stop working without notice.
- Streaming IDs from [Wikidata](https://www.wikidata.org).
- [WireGuard](https://www.wireguard.com) tunnel library (Apache 2.0).
- PIA's certificate authority file from [pia-foss/manual-connections](https://github.com/pia-foss/manual-connections) (MIT).
- [Lexend](https://github.com/googlefonts/lexend) font (SIL Open Font License).

embr isn't affiliated with Amazon, any VPN provider or any of the streaming services it links to.

## Licence

embr is free software, released under the [GNU General Public License v3.0](LICENSE). You can use, change and share it. If you share a changed version, you have to release your source code under the same licence.
