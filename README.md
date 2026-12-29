# Web Stream Player (Android)

Browse websites that stream video through a native interface: their videos as cards, their menus as
categories, their search and episodes. Videos play in the app's own fullscreen player.

The website itself runs in a web view that is covered by the native screens and read by script. *Show web
page* in the options menu uncovers it, for signing in or for pages that cannot be read.

## Structure

| Part | Contents |
| --- | --- |
| `shared/` | Kotlin Multiplatform, no Android code: site definitions, stream detection, page, menu and search support, address and language handling, and the rules that keep adverts out. Reused by the iOS app. |
| `shared/assets/sites.json` | The built-in website list |
| `shared/assets/blocked_hosts.txt` | Advertising and tracking hosts that pages may not load from |
| `shared/assets/page_tools.js` | Script run inside pages to find their videos, episodes, menus and search box |
| `app/` | The Android screens: site list, native browsing over the web view, Media3 player |
| `../ios/` | Place for the iOS app |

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

- **Leaving the site:** a page may only move within its own site. Another site opens when you ask for it: an
  address chosen in the app, any server redirect that follows from it (such as a site that has moved), or a
  tap in *Show web page*. The rule is `NavigationGuard`.
- **New windows** never replace the page unless you tapped something: a link of the same site, or in *Show web
  page* also a link to another one. Windows that scripts open to other sites are dropped.
- **Dialogs** from scripts only appear in *Show web page*. Location, camera and downloads are always refused.
- **Requests** to the hosts in `blocked_hosts.txt` get an empty answer. The site's own hosts and streams named
  by `streamRules` are never blocked. Leave out hosts that sites need in order to play video.

Sites that refuse to work without their adverts are left as they are.

## Languages

English, Simplified Chinese and Traditional Chinese. To add another, translate
`app/src/main/res/values/strings.xml` into a new `values-<language>` folder, and add names to `sites.json`.

## Limits

- Videos are found by general rules (a picture that links to a page of the same site), so some sites will
  show extra cards or none; *Show web page* still works there.
- A player embedded from another domain cannot be started by script. If it does not start by itself, use
  *Show web page* and press play there; the app then offers the stream.
- A site that sends visitors to a new domain by script, not by server redirect, stays on the old page. Tap the
  link in *Show web page*, or enter the new address.
- In *Show web page*, a script can still use your tap on the page to go to another site, as sign-in buttons do.
- Sign-in that needs a pop-up window does not work.
- Known fault: a video that the page opens with `window.open` when its card is tapped does not open. Use *Show web
  page* for it.
- Major services (Netflix, YouTube, Disney+, ...) are blocked; the list is `UnsupportedSites`.
- DRM-protected video is not supported.
- Streams that load through a service worker are not detected; the page's own player still works.
- Use it with sites that have the right to stream their content.

## Build

Open this folder in Android Studio, or with JDK 17+ and the Android SDK (platform 37) installed:

    ./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew :shared:jvmTest          # does not need the Android SDK
    node tools/test_page_tools.js      # needs Chrome
