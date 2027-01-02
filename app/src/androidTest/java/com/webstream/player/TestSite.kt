package com.webstream.player

import android.graphics.Bitmap
import android.graphics.Color
import android.webkit.CookieManager
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A small video website, served from the test process so that no internet is needed. */
class TestSite : AutoCloseable {

    /** Header names are in lower case. */
    class Request(val path: String, val headers: Map<String, String>, val status: Int) {
        /** Browsers say what a request is for; the app's own requests do not. */
        val isFromApp get() = "sec-fetch-dest" !in headers
    }

    private class Response(
        val status: Int,
        val type: String = "text/plain",
        val body: ByteArray = ByteArray(0),
        val headers: Map<String, String> = emptyMap(),
    )

    /** Every request answered so far. */
    val requests = CopyOnWriteArrayList<Request>()

    private val clip = asset("clip.mp4")
    private val session = UUID.randomUUID().toString()
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    val url = "http://127.0.0.1:${socket.localPort}/"

    init {
        thread(isDaemon = true, name = "TestSite") {
            while (!socket.isClosed) {
                val connection = try { socket.accept() } catch (_: IOException) { break }
                thread(isDaemon = true) {
                    // Browsers and players drop connections that they no longer need.
                    try { connection.use(::answer) } catch (_: IOException) {}
                }
            }
        }
    }

    override fun close() {
        socket.close()
        // The app's cookie store outlives the test.
        CookieManager.getInstance().setCookie(url, "session=; Max-Age=0; Path=/")
        CookieManager.getInstance().flush()
    }

    private fun asset(name: String) =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

    fun mediaPath(video: String, episode: Int) = "/media/$video/$episode.mp4"

    private fun answer(connection: Socket) {
        connection.soTimeout = 10_000
        val reader = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        // Browsers also open connections in advance, without a request.
        val target = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
        val headers = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val response = respond(target, headers)
        requests += Request(target, headers, response.status)
        val head = buildString {
            append("HTTP/1.1 ${response.status} Test\r\n")
            append("Content-Type: ${response.type}\r\nContent-Length: ${response.body.size}\r\n")
            append("Connection: close\r\n")
            if ("Cache-Control" !in response.headers) append("Cache-Control: no-store\r\n")
            response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
            append("\r\n")
        }
        connection.getOutputStream().apply {
            write(head.toByteArray())
            write(response.body)
            flush()
        }
    }

    private fun respond(target: String, headers: Map<String, String>): Response {
        val parts = target.substringBefore('?').trim('/').split('/')
        return when (parts[0]) {
            "" -> html(
                "Home",
                "<p>$WEB_ONLY_TEXT</p>" + cards("Film", 1..PAGE_SIZE) + "<a rel=\"next\" href=\"/page/2\">Next</a>",
            )
            "page" -> html("Page 2", cards("Film", PAGE_SIZE + 1..PAGE_SIZE + 6))
            "category" -> html(parts[1], cards(parts[1], 1..4))
            "phone" -> if ("Android" in headers["user-agent"].orEmpty()) phonePage() else computerPage()
            // Sends phones away, but not from the address that their own menu leads to.
            "best-films" -> bare("Not found")
            "ranking" -> if (parts.size > 1) html("Ranking", cards("Ranked", 1..3))
                else html("Ranking", "<script>location.replace('/phone')</script>")
            "series" -> html("Series", cards("Series", 1..3).replace("/watch/", "/show/"))
            "show" -> html(parts[1], "<h1>${parts[1]}</h1><div>" + (1..EPISODES).joinToString("") {
                "<div onclick=\"location.href = '/watch/${parts[1]}/$it'\"><!-- --> Episode $it</div>"
            } + "</div>")
            "search" -> {
                val query = URLDecoder.decode(target.substringAfter("q=", ""), "UTF-8")
                html("Search", cards("Found $query", 1..3))
            }
            "noisy" -> html("Noisy", """
                <div id="late"></div>
                <div id="advert" hidden>${cards("Advert answered", 1..1)}</div>
                <script src="https://doubleclick.net/not-there.js" onload="document.getElementById('advert').hidden = false"></script>
                <script>
                  // An advert leaving for another site, by window and by address. Localhost is another site here.
                  window.open('${url.replace("127.0.0.1", "localhost")}advert');
                  location.href = '${url.replace("127.0.0.1", "localhost")}advert';
                  alert('$DIALOG_TEXT 1'); confirm('$DIALOG_TEXT 2'); prompt('$DIALOG_TEXT 3');
                  document.getElementById('late').innerHTML = `${cards("Quiet", 1..3)}`;
                </script>""")
            "broken" -> html("Broken", cards("Backup", 1..1) + cards("Gone", 1..1) + cards("Slow", 1..1))
            // Changes its address at once, and its list only when that has come.
            "router", "query" -> {
                if (parts.size > 1) Thread.sleep(3000)
                bare("""
                <div class="top-nav">${listOf("Old", "New", "Other").joinToString("") { "<div onclick=\"go('$it')\">$it</div>" }}</div>
                <div id="list">${cards("Old", 1..6)}</div>
                <script>
                  function go(name) {
                    history.pushState(null, '', '${if (parts[0] == "query") "?list=" else "/router/"}' + name);
                    setTimeout(function () {
                      document.getElementById('list').innerHTML = `${cards("NAME", 1..6)}`.replace(/NAME/g, name);
                    }, 1000);
                  }
                </script>""")
            }
            // Fetches its list, which differs each time but which browsers are told to keep for an hour.
            "fetched" -> bare("""
                <div id="list"></div>
                <script>
                  fetch('/fetched-list').then(function (answer) { return answer.text(); })
                    .then(function (cards) { document.getElementById('list').innerHTML = cards; });
                </script>""")
            "fetched-list" -> Response(
                200, "text/plain; charset=utf-8", cards("Fetch-${requests.count { it.path == target } + 1}", 1..4).toByteArray(),
                mapOf("Cache-Control" to "public, max-age=3600"),
            )
            // Its first answer never comes.
            "stuck" -> {
                if (requests.none { it.path == "/stuck-asked" }) {
                    requests += Request("/stuck-asked", headers, 0)
                    Thread.sleep(60_000)
                }
                html("Stuck", cards("Unstuck", 1..3))
            }
            "vue" -> if (parts.getOrNull(1)?.endsWith(".js") == true) Response(200, "text/javascript", asset("vue/${parts[1]}")) else vuePage()
            // Its pages have no address, and the elements of one are used again for the next.
            "pages" -> bare("""
                <div id="list">${scriptedCards()}${scriptedCards()}</div>
                <ul class="x-pagination" style="display:flex;list-style:none">${listOf("prev", "1", "2", "3", "next").joinToString("") {
                    "<li id=\"p$it\" class=\"x-pagination__item${if (it.length > 1) " x-pagination__item--$it" else ""}\" style=\"padding:12px\" onclick=\"go('$it')\">${if (it.length > 1) "<i>&nbsp;&nbsp;</i>" else it}</li>"
                }}</ul>
                <script>
                  var now = 1;
                  function show() {
                    document.querySelectorAll('.card').forEach(function (card, i) {
                      var name = 'Part-' + now + '-' + (i + 1);
                      card.querySelector('h3').textContent = name;
                      card.querySelector('img').onclick = function () { location.href = '/watch/' + name; };
                    });
                    [1, 2, 3].forEach(function (n) { document.getElementById('p' + n).classList.toggle('x-pagination__item--active', n === now); });
                    document.getElementById('pprev').classList.toggle('x-pagination__item--disabled', now === 1);
                    document.getElementById('pnext').classList.toggle('x-pagination__item--disabled', now === 3);
                  }
                  function go(to) {
                    var target = to === 'prev' ? now - 1 : to === 'next' ? now + 1 : +to;
                    if (target < 1 || target > 3) return;
                    setTimeout(function () { now = target; show(); }, 500);
                  }
                  show();
                </script>""")
            "in-place" -> html("In place", """
                <div id="main"></div>
                <script>
                  function show(name) {
                    document.getElementById('main').innerHTML = '<p>' + name + '</p>' + [1, 2, 3].map(function (n) {
                      var title = name + '-' + n;
                      return '<div class="card"><img class="clickable" src="/picture/' + n + '.png" onclick="show(\'' + title + '\')"><h3>' + title + '</h3></div>';
                    }).join('');
                  }
                  show('Place');
                </script>""")
            // Plays its episodes in place, and has the video of the one before for a moment.
            "one-page" -> html("One page Episode 1", """
                <video></video>
                <div class="episodes">${(1..EPISODES).joinToString("") { "<span class=\"clickable\" onclick=\"show($it, 1500)\">Episode $it</span>" }}</div>
                <script>
                  function show(number, delay) {
                    setTimeout(function () { document.querySelector('video').src = '/media/one-page/' + number + '.mp4'; }, delay);
                  }
                </script>""")
            // Their player keeps asking for its stream, each time at a new address. The next episode takes longer:
            // the first site changes to it in place, the second loads another page.
            "retry-in-place" -> html("Retry", """
                <video></video>
                <div class="episodes">${(1..EPISODES).joinToString("") { "<span class=\"clickable\" onclick=\"show($it)\">Episode $it</span>" }}</div>
                <script>
                  var now = 0;
                  function show(number) { setTimeout(function () { now = number; }, now ? 7000 : 0); }
                  ${retrying("retry-in-place", "now")}
                </script>""")
            "retry" -> {
                val number = parts[1].toInt()
                if (number > 1) Thread.sleep(3000)
                html("Retry $number", """
                    <video></video>
                    <div>${(1..EPISODES).joinToString(" ") { """<a href="/retry/$it">Episode $it</a>""" }}</div>
                    <script>${retrying("retry", "$number")}</script>""")
            }
            // Films listed as the only episode, on a page without a player: by link, and by script. An advert
            // the size of a player is written into a frame there.
            "singles" -> html("Singles", cards("Single", 1..2).replace("/watch/", "/single/"))
            "single" -> html(parts[1], "<h1>${parts[1]}</h1><div class=\"playlist\">" +
                (if (parts[1].endsWith("1")) "<a href=\"/watch/${parts[1]}/1\">Episode 1</a>"
                else "<span class=\"clickable\" onclick=\"location.href = '/watch/${parts[1]}/1'\">Episode 1</span>") + "</div>" +
                "<iframe id=\"advert\" style=\"width: 320px; height: 214px\"></iframe>" +
                "<script>document.getElementById('advert').contentDocument.body.innerHTML = '<p>Advert</p>'</script>")
            // Shows its latest episodes only. The others are behind a button, in parts that use the same elements.
            "in-parts" -> html("In parts", """
                <video></video>
                <div class="episodes"><h3>Episodes <span class="clickable" onclick="document.getElementById('sheet').hidden = false">More</span></h3><div id="latest"></div></div>
                <div id="sheet" class="episodes" hidden>
                  <div><span class="clickable" onclick="fill('part', [3, 2, 1])">1-3</span> <span class="clickable" onclick="fill('part', [6, 5, 4])">4-6</span></div>
                  <div id="part"></div>
                </div>
                <script>
                  function fill(id, numbers) {
                    var box = document.getElementById(id);
                    numbers.forEach(function (number, i) {
                      var item = box.children[i] || box.appendChild(document.createElement('div'));
                      item.textContent = 'Episode ' + number;
                      item.onclick = function () { document.querySelector('video').src = '/media/in-parts/' + number + '.mp4'; };
                    });
                  }
                  fill('latest', [6, 5, 4]); fill('part', [3, 2, 1]);
                </script>""")
            // More entries than fit on any screen, some with long names.
            "wide" -> bare("<nav><ul>" + (1..50).joinToString("") { "<li><a href=\"/wide/$it\">Entry $it${if (it % 7 == 0) " with a name that is long" else ""}</a></li>" } +
                "</ul></nav>" + cards("Wide-${parts.getOrElse(1) { "0" }}", 1..6))
            "clips" -> html("Clips", scriptedCards())
            "watch" -> watchPage(parts[1], parts.getOrNull(2)?.toInt() ?: 1)
            "picture" -> Response(200, "image/png", picture(parts[1]))
            "formats" -> html("Formats", cards("HLS", 1..1) + cards("DASH", 1..1))
            "stream" -> streamPart(parts[1], parts[2], headers)
            "media" -> media(parts[1], parts[2].substringBefore('.'), headers)
            else -> Response(404)
        }
    }

    private fun html(title: String, main: String) = Response(
        200, "text/html; charset=utf-8",
        """
        <!DOCTYPE html><html><head><title>$title</title>
        <meta name="viewport" content="width=device-width">
        <style>
          .submenu { display: none } li:hover .submenu { display: block }
          .card { display: inline-block; width: 160px } .card img { width: 160px; height: 90px }
          .clickable { cursor: pointer }
          .player { position: relative; width: 320px; height: 180px } video { width: 100%; height: 100% }
          .play { position: absolute; left: 130px; top: 60px; width: 60px; height: 60px; cursor: pointer }
        </style></head><body>
        <header><nav><ul>
          <li><a href="/">Home</a></li>
          <li class="clickable" onclick="location.href = '/category/TV'">TV</li>
          <li class="clickable" onclick="join()">Join</li>
          <li><a href="/category/Films">Films</a>
            <ul class="submenu">
              <li><a href="/category/Drama">Drama</a></li>
              <li><a href="/category/Comedy">Comedy</a></li>
            </ul></li>
          <li><a href="/clips">Clips</a></li>
          <li><a href="/noisy">Noisy</a></li>
          <li><a href="/broken">Bad</a></li>
          <li><a href="/formats">Formats</a></li>
          <li><a href="/stuck">Stuck</a></li>
        </ul></nav></header>
        <script>
          // Changes the page without loading another, to one that has neither videos nor a menu.
          function join() { history.pushState(null, '', '/join'); document.body.innerHTML = '<p>Become a member</p>'; }
        </script>
        <form role="search" action="/search"><input type="search" name="q"><button>Go</button></form>
        <main>$main</main></body></html>
        """.trimIndent().toByteArray(),
        mapOf("Set-Cookie" to "session=$session; Path=/; HttpOnly"),
    )

    private fun phonePage() = bare(
        "<div class=\"top-nav\">" + listOf("Shows" to "/category/Shows", "Films" to "/category/Films", "Series" to "/series", "Ranking" to "/ranking/0")
            .joinToString("") { (title, path) -> "<div onclick=\"location.href = '$path'\">$title</div>" } + "</div>" + cards("Film", 1..6)
    )

    private fun computerPage() = bare(
        "<div class=\"top-nav\" style=\"cursor:pointer\"><span>Home</span><span>Browse</span><div class=\"nav_box\">" + listOf(
            "Hot" to listOf("Ranking", "Best Films"), "Shows" to listOf("Drama", "War", "Love"),
            "Films" to listOf("Drama", "Comedy", "Action"), "Series" to listOf("Long", "Short"),
        ).joinToString("") { (heading, entries) ->
            // The heading "Hot" leads nowhere.
            val own = when (heading) { "Hot" -> ""; "Series" -> "go('/series')"; else -> "go('/category/$heading')" }
            "<div class=\"block\"><div class=\"label\" onclick=\"$own\">$heading</div>" + entries.joinToString("") {
                "<div class=\"item\" onclick=\"go('${if (heading == "Hot") "/" + it.lowercase().replace(' ', '-') else "/category/$heading-$it"}')\">$it</div>"
            } + "</div>"
        } + "</div></div><script>" +
            // Like many routers, notes the page being left first, here with a slash that its address did not have.
            "function go(path) { history.replaceState(null, '', location.pathname + '/'); history.pushState(null, '', path) }</script>"
    )

    private fun bare(body: String) = Response(
        200, "text/html; charset=utf-8",
        ("<!DOCTYPE html><html><head><title>Phone</title><meta name=\"viewport\" content=\"width=device-width\">" +
            "<style>.card { display: inline-block; width: 160px } .card img { width: 160px; height: 90px }</style></head>" +
            "<body>$body</body></html>").toByteArray(),
        mapOf("Set-Cookie" to "session=$session; Path=/; HttpOnly"),
    )

    private fun cards(name: String, numbers: IntRange) = numbers.joinToString("") {
        """<a class="card" href="/watch/${name.replace(' ', '-')}-$it"><img src="/picture/$it.png"><h3>$name $it</h3></a>"""
    }

    /** Built by Vue and its router, with neither links nor data in the page: a list, a page per film, and one for its player. */
    private fun vuePage() = bare("""
        <div id="app"><router-view></router-view></div>
        <script src="/vue/vue.global.prod.js"></script><script src="/vue/vue-router.global.prod.js"></script>
        <script>
          // As if fetched, a moment after the page is there.
          var later = function (work) { setTimeout(work, 300); };
          var Cards = {
            props: ['names'],
            template: '<div class="card" v-for="(name, i) in names" :key="name" style="cursor:pointer" @click="${'$'}router.push(`/film/${'$'}{name}`)"><img :src="`/picture/${'$'}{i + 1}.png`"><h3>{{ name }}</h3></div>',
          };
          var List = {
            components: { Cards }, data: function () { return { names: [] }; },
            mounted: function () { later(() => { this.names = ['Vue-1', 'Vue-2', 'Vue-3']; }); },
            template: '<cards :names="names" />',
          };
          var Film = {
            components: { Cards }, data: function () { return { ready: false }; },
            mounted: function () { later(() => { this.ready = true; }); },
            template: '<div v-if="ready"><h1>{{ ${'$'}route.params.id }}</h1><button @click="${'$'}router.push(`/play/${'$'}{${'$'}route.params.id}`)">Play</button><cards :names="[1, 2, 3].map(n => `Other-${'$'}{n}`)" /></div>',
          };
          var Player = {
            data: function () { return { source: null }; },
            mounted: function () { later(() => { this.source = `/media/${'$'}{this.${'$'}route.params.id}/1.mp4`; }); },
            template: '<h1>{{ ${'$'}route.params.id }}</h1><video :src="source" autoplay muted style="width:320px;height:180px"></video>',
          };
          Vue.createApp({}).use(VueRouter.createRouter({
            history: VueRouter.createWebHistory('/vue'),
            routes: [{ path: '/', component: List }, { path: '/film/:id', component: Film }, { path: '/play/:id', component: Player }],
          })).mount('#app');
        </script>""")

    /** Without links: a script opens the video. */
    private fun scriptedCards() = (1..3).joinToString("") {
        """
        <div class="card">
          <img class="clickable" src="/picture/$it.png" onclick="${if (it == 3) "window.open('/watch/Clip-3')" else "location.href = '/watch/Clip-$it'"}"><h3>Clip $it</h3>
        </div>
        """
    }

    /**
     * Asks for its stream only once its player is started. Every other episode does that by itself
     * at once, the rest wait for a click on their play button.
     */
    private fun watchPage(video: String, episode: Int) = html(
        "$video part $episode",
        """
        <h1>$video part $episode</h1>
        <div class="player"><video></video><div class="play" onclick="start()"></div></div>
        <script>
          function start() {
            var video = document.querySelector('video');
            ${MANIFESTS[video]?.let { "return fetch('/stream/$video/$it');" }.orEmpty()}
            ${if (video.startsWith("Backup")) "fetch('/missing/1.mp4');" else ""}
            video.src = '${if (video.startsWith("Gone")) "/missing/2.mp4" else mediaPath(video, episode)}';
            video.play().catch(function () {});
          }
          ${if (episode % 2 == 0) (if (video.startsWith("Slow")) "setTimeout(start, 5000); start = function () {};" else "start();") else ""}
        </script>
        <div>${(1..EPISODES).joinToString(" ") { """<a href="/watch/$video/$it"${if (it == episode) " class=\"active\"" else ""}>Episode $it</a>""" }}</div>
        """,
    )

    private fun retrying(video: String, number: String) =
        "setInterval(function () { if ($number) fetch('/media/$video/' + $number + '.mp4?token=' + Date.now()); }, 200);"

    private fun isAllowed(pages: List<String>, headers: Map<String, String>): Boolean {
        val cookies = headers["cookie"].orEmpty().split(';').map(String::trim)
        return headers["referer"] in pages && "session=$session" in cookies
    }

    /** A playlist or a segment. Each is refused by the same rules as a whole video. */
    private fun streamPart(video: String, file: String, headers: Map<String, String>): Response {
        if (!isAllowed(listOf("${url}watch/$video"), headers)) return Response(403)
        val body = try { asset("${video.substringBefore('-').lowercase()}/$file") } catch (_: IOException) { return Response(404) }
        return Response(200, "application/octet-stream", body)
    }

    /** Refused unless asked for by the page of the same episode, with the site's cookie. */
    private fun media(video: String, episode: String, headers: Map<String, String>): Response {
        val pages = listOfNotNull("${url}watch/$video/$episode", "${url}watch/$video".takeIf { episode == "1" }, "${url}vue/play/$video", "${url}$video", "${url}retry/$episode")
        if (!isAllowed(pages, headers)) return Response(403)
        val range = Regex("bytes=(\\d+)-(\\d*)").find(headers["range"].orEmpty())
            ?: return Response(200, "video/mp4", clip, mapOf("Accept-Ranges" to "bytes"))
        val start = range.groupValues[1].toInt()
        val end = (range.groupValues[2].toIntOrNull() ?: clip.lastIndex).coerceAtMost(clip.lastIndex)
        if (start > end) return Response(416)
        return Response(
            206, "video/mp4", clip.copyOfRange(start, end + 1),
            mapOf("Accept-Ranges" to "bytes", "Content-Range" to "bytes $start-$end/${clip.size}"),
        )
    }

    private fun picture(name: String): ByteArray {
        val bitmap = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.HSVToColor(floatArrayOf(name.hashCode().mod(360).toFloat(), 0.6f, 0.8f)))
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    companion object {
        /** The streams in parts, each with the file that a page asks for first. */
        val MANIFESTS = mapOf("HLS-1" to "master.m3u8", "DASH-1" to "manifest.mpd")

        /** Enough that the list has to be scrolled, on a tablet too. */
        const val PAGE_SIZE = 40
        const val EPISODES = 3
        const val WEB_ONLY_TEXT = "Only the web page says this"
        const val DIALOG_TEXT = "Dialog of the page"
    }
}
