# Web Stream Player (Android)

Browse websites that stream video through a native interface: their videos as cards, their menus as
categories, their search and episodes. Videos play in the app's own fullscreen player. If a stream does not
play, the player tries the others found on the page (up to 10), and explains the problem if none works. When
the connection is lost it waits for *Retry* and goes on from the same position.

The website itself runs in a web view that is covered by the native screens and read by script. *Show web
page* in the options menu uncovers it, for signing in or for pages that cannot be read.

## Structure

| Part | Contents |
| --- | --- |
| `shared/` | Kotlin Multiplatform, no Android code: site definitions, stream detection, page, menu and search support, address and language handling. Reused by the iOS app. |
| `shared/assets/sites.json` | The built-in website list |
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

## Languages

English, Simplified Chinese and Traditional Chinese. To add another, translate
`app/src/main/res/values/strings.xml` into a new `values-<language>` folder, and add names to `sites.json`.

## Limits

- Videos are found by general rules (a picture that links to a page of the same site), so some sites will
  show extra cards or none; *Show web page* still works there.
- A player embedded from another domain cannot be started by script. If it does not start by itself, use
  *Show web page* and press play there; the app then offers the stream.
- Major services (Netflix, YouTube, Disney+, ...) are blocked; the list is `UnsupportedSites`.
- DRM-protected video is not supported; the player only says so.
- Streams that load through a service worker are not detected; the page's own player still works.
- Use it with sites that have the right to stream their content.

## Build

Open this folder in Android Studio, or with JDK 17+ and the Android SDK (platform 37) installed:

    ./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew :shared:jvmTest          # does not need the Android SDK
    node tools/test_page_tools.js      # needs Chrome
