# SiteReel (Android)

Browse websites that stream video through a native interface: their videos as cards, their menus as
categories, their search and episodes. Videos play in the app's own fullscreen player,
and its close button leads back to the page of the video. If a stream does not play, the player tries the others found on the page (up to 10), and explains the problem if none works. When
the connection is lost it waits for *Retry* and goes on from the same position.

## Install

Needs Android 8 or later. Download the `.apk` from this project's *Releases* page and open it on the phone.
Android asks once to allow installing from the app that you opened it with (*Install unknown apps*). Later
versions install over the old one and keep your websites and watch history.

The app comes without any websites. Add your own, and use it with sites that have the right to stream their
content.

## No browser in the app

- **Screens and menus are native.** No web page, web view or website dialog is ever shown.
- **Playback is native.** Videos play only in the app's own player, never in a web page.
- **Parsing is the only use of a browser engine.** A page may be read with a plain download or with an
  off-screen browser engine, which many sites need because their pages are built by script. It only finds
  videos, menus, search results, episodes and stream addresses. It is refused the video streams themselves.

On Android, `PageParser` is the one class that uses the engine. It draws to a private display that nobody sees.

## Menus and addresses

- **The menu is the website's own,** in dropdowns: one for the headings, and one for the entries of the chosen one.
  Where a site's page for phones leaves entries out, the menu is read from its page for computers. It is kept
  for a day, so it is there at once next time.
- **A film may have its player on another page.** Its own page then shows a play button, which presses that of the
  website and goes on to the player. The button is known by its name, such as "Play", "Watch now" or "立即播放", or is
  the only entry in a list of episodes. A film opened from a list goes on to its player by itself.
- **Long lists** go on by themselves where the next page has an address. Where a website has page buttons that work by
  script, the same buttons are below the videos.
- **Refresh,** the round arrow at the top, fetches the page and its list from the website again rather than from
  what was kept of it, or asks once more for a page that does not come. A long list starts again from its first page.
- **Lists come from the page for phones,** which is lighter. A menu entry that works by script has no address,
  so the first time it is chosen the app looks up where it leads, and remembers that.
- **All episodes are listed.** Where a page shows only the latest few, with the rest behind a button such as "更多"
  or in parts such as "1-100", the app goes through those out of sight and lists every episode.
- **Series go on by themselves:** at the end of an episode the player goes on to the next one, and its *next* button
  does so at once. The app finds the stream on the next episode's page meanwhile. After the last episode, for a
  single film, or where a page does not tell which episode it plays, there is no such button.
- **Played videos are marked:** a dimmed picture with a *Watched* badge and a grey title, and a grey, ticked
  episode. Marks are kept on the device; *Clear watch history* in the menu removes them.
- **Addresses can be copied** to open the same page in a browser: tap the one under the site's name, or choose
  *Page addresses* in the menu for the latest 200. They stay on the device. While developing:
  `adb logcat -s WebStreamPage`.

## Structure

| Part | Contents |
| --- | --- |
| `shared/` | Kotlin Multiplatform, no Android code: site definitions, stream detection, page, menu and search support, address and language handling, and the rules that keep adverts out. Reused by the iOS app. |
| `shared/assets/sites.json` | The built-in website list |
| `shared/assets/blocked_hosts.txt` | Advertising and tracking hosts that pages may not load from |
| `shared/assets/page_tools.js` | Script run inside pages to find their videos, episodes, menus and search box |
| `app/` | The Android screens: site list, native browsing, the off-screen page parser, Media3 player |

## Adding a website

**In the app:** tap *Add website* and enter its address. Nothing else is normally needed.

**Built in:** add an entry to `shared/assets/sites.json`. Required fields are `id`, `name` (by
language tag), `url` and `hosts`. The optional fields are for sites where automatic detection falls short:

| Field | Purpose |
| --- | --- |
| `streamRules` | `[{"pattern": "<regex>", "type": "hls"}]`, for stream URLs with no usual extension (`hls`, `dash` or `file`) |
| `ignore` | Regexes for stream URLs to leave out, such as adverts |
| `headers` | Headers to send when playing |
| `menuSelector`, `searchSelector` | CSS selectors for the menus and the search box |
| `searchUrl` | Search results address containing `{query}`, used instead of the search box |

To see what is detected on a live site: `node tools/test_page_tools.js https://example.com "search text"`

## Adverts and pop-ups

Pages are never shown, so neither are their adverts, windows and dialogs. While a page is being read:

- **Leaving the site:** it may only move within its own site. Another site is only opened for an address
  chosen in the app, or a server redirect that follows from one, such as a site that has moved. The rule is
  `NavigationGuard`.
- **Requests** to the hosts in `blocked_hosts.txt` get an empty answer. The site's own hosts and streams named
  by `streamRules` are never blocked. Leave out hosts that sites need in order to play video.

## Languages

English, Simplified Chinese and Traditional Chinese. To add another, translate
`app/src/main/res/values/strings.xml` into a new `values-<language>` folder, and add names to `sites.json`.

## Limits

- Videos are found by general rules (a picture that links to a page of the same site), so some sites will
  show extra cards or none.
- Menu entries for accounts, membership, adverts and downloads are left out, as they lead to no videos.
- The whole menu needs a recent Android System WebView. Without it, the menu of the page for phones is shown.
- A category's address may work only within the website, or not on phones. The app then uses the closest entry
  of the page for phones, so the address it shows can differ from the one in a browser on a computer.
- A page is taken to have no videos once it has loaded and not changed for 3 seconds. Videos that appear
  later are still added, for about 30 seconds.
- A player embedded from another domain cannot be started by script, so its stream is found only if it
  starts by itself.
- A site that sends visitors to a new domain by script, not by server redirect, stays on the old page. Add
  the new address instead.
- Major services (Netflix, YouTube, Disney+, ...) are blocked; the list is `UnsupportedSites`.
- DRM-protected video is not supported; the player only says so.
- Streams that load through a service worker are not detected.
- Signing in to a website is not possible, as its pages are never shown.
- Use it with sites that have the right to stream their content.

## Build

Open this folder in Android Studio, or with JDK 17+ and the Android SDK (platform 37) installed:

    ./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew :app:assembleRelease     # signed if ../signing/keystore.properties exists
    ./gradlew :shared:jvmTest          # does not need the Android SDK
    node tools/test_page_tools.js      # needs Chrome

## Tests

`app/src/androidTest` drives the app on a device or emulator (Android 8 or later, screen unlocked), against a
small website that the tests serve themselves, so no internet is needed. It has MP4, HLS and DASH video:

    ./gradlew :app:connectedDebugAndroidTest

The tests set the device's own website list aside and put it back afterwards. **Gradle may uninstall the app
when it finishes, though, which erases that list.** To keep it, install and run the tests by hand:

    ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
    adb install -r app/build/outputs/apk/debug/app-debug.apk
    adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    adb shell am instrument -w --no-window-animation io.github.bolto.sitereel.test/androidx.test.runner.AndroidJUnitRunner

Add `-e class com.webstream.player.PlaybackTest` after `-w` to run only one class. Without `--no-window-animation`,
taps may come while a screen is still opening, and miss.

## Licence

[MIT](LICENSE). The app includes libraries under the Apache License 2.0: AndroidX and Media3, Material
Components, Kotlin and its libraries, Coil, and OkHttp and Okio. The tests, but not the app, include Vue and
Vue Router under the MIT License.
