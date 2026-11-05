package com.snapbox.photobooth

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The digital copy, as the Mac booth does it: photographs on Cloudinary through
 * an unsigned preset, a page per session on GitHub Pages, and a code on the
 * print that opens it.
 *
 * The address is fixed the moment a session finishes — `/s/<token>/` — so the
 * code is printed before anything is uploaded. A venue with no signal still
 * hands out working codes; they start answering when the queue drains.
 */
object Tokens {
    /** Ten characters with no look-alikes, so a token can be typed off a print by hand. */
    fun make(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        return (1..10).map { alphabet.random() }.joinToString("")
    }
}

/** What a finished session left on the tablet, and how far its upload has got. */
data class SessionRecord(
    val token: String,
    val startedAt: Long,
    val eventTitle: String,
    val photos: List<String>,
    val print: String?,
    val gif: String? = null,
    val video: String? = null,
    val done: Set<String> = emptySet(),
    val attempts: Int = 0,
    val lastError: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("token", token).put("startedAt", startedAt).put("eventTitle", eventTitle)
        .put("photos", JSONArray(photos)).put("print", print ?: JSONObject.NULL).put("done", JSONArray(done.toList()))
        .put("gif", gif ?: JSONObject.NULL).put("video", video ?: JSONObject.NULL)
        .put("attempts", attempts).put("lastError", lastError ?: JSONObject.NULL)

    companion object {
        fun from(j: JSONObject) = SessionRecord(
            token = j.getString("token"),
            startedAt = j.optLong("startedAt"),
            eventTitle = j.optString("eventTitle"),
            photos = j.optJSONArray("photos")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            print = j.optString("print").takeIf { it.isNotEmpty() && it != "null" },
            gif = j.optString("gif").takeIf { it.isNotEmpty() && it != "null" },
            video = j.optString("video").takeIf { it.isNotEmpty() && it != "null" },
            done = j.optJSONArray("done")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(),
            attempts = j.optInt("attempts"),
            lastError = j.optString("lastError").takeIf { it.isNotEmpty() && it != "null" },
        )
    }
}

class SessionStore(ctx: Context) {
    val root = File(ctx.filesDir, "sessions").apply { mkdirs() }
    fun dir(token: String) = File(root, token).apply { mkdirs() }

    fun save(token: String, title: String, photos: List<Bitmap>, print: Bitmap?, longEdge: Int): SessionRecord {
        val d = dir(token)
        val names = photos.mapIndexed { i, b ->
            val name = "photo-${i + 1}.jpg"
            File(d, name).outputStream().use { scaled(b, longEdge).compress(Bitmap.CompressFormat.JPEG, 90, it) }
            name
        }
        val printName = print?.let {
            File(d, "print.jpg").outputStream().use { o -> it.compress(Bitmap.CompressFormat.JPEG, 92, o) }
            "print.jpg"
        }
        val rec = SessionRecord(token, System.currentTimeMillis(), title, names, printName)
        write(rec)
        return rec
    }

    fun write(rec: SessionRecord) = File(dir(rec.token), "session.json").writeText(rec.toJson().toString())

    fun read(token: String): SessionRecord? =
        runCatching { SessionRecord.from(JSONObject(File(dir(token), "session.json").readText())) }.getOrNull()

    private fun scaled(b: Bitmap, longEdge: Int): Bitmap {
        val long = maxOf(b.width, b.height)
        if (long <= longEdge) return b
        val k = longEdge.toFloat() / long
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
    }
}

// MARK: - Addresses

/**
 * The two APIs. Overridable only by a file in the app's external folder, which
 * the offline test harness writes to point at stand-in servers — a guest can
 * never reach it, and the booth itself never writes it.
 */
object Endpoints {
    var cloudinaryApi = "https://api.cloudinary.com"
    var githubApi = "https://api.github.com"

    fun load(ctx: Context) {
        val f = ctx.getExternalFilesDir(null)?.let { File(it, "endpoints.json") } ?: return
        val j = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return
        cloudinaryApi = j.optString("cloudinaryApi", cloudinaryApi).trimEnd('/')
        githubApi = j.optString("githubApi", githubApi).trimEnd('/')
    }
}

object GalleryLinks {
    fun siteBase(s: BoothSettings): String? {
        var t = s.siteBase.trim()
        if (t.isEmpty() && s.pagesOwner.isNotBlank() && s.pagesRepo.isNotBlank()) {
            t = if (s.pagesRepo.equals("${s.pagesOwner}.github.io", ignoreCase = true)) "https://${s.pagesRepo}"
            else "https://${s.pagesOwner}.github.io/${s.pagesRepo}"
        }
        if (t.isEmpty()) return null
        if (!t.contains("://")) t = "https://$t"
        return t.trimEnd('/')
    }

    fun cloudinaryOn(s: BoothSettings) = s.cloudinaryCloud.isNotBlank() && s.cloudinaryPreset.isNotBlank()
    fun pagesOn(s: BoothSettings) = s.pagesOwner.isNotBlank() && s.pagesRepo.isNotBlank() && s.pagesToken.isNotBlank()

    /**
     * Where a session's code points, worked out before anything is uploaded.
     * A Pages site gets a real page; Cloudinary on its own can only open the
     * print, because it hands HTML over as a download rather than a page.
     */
    fun sessionUrl(s: BoothSettings, token: String): String? = when {
        !s.uploadEnabled -> null
        pagesOn(s) -> siteBase(s)?.let { "$it/${sitePath(s, token)}/" }
        cloudinaryOn(s) -> Cloudinary.photoUrl(s, token, "print.jpg")
        else -> null
    }

    /** `t/<token>` — beside the Mac booth's `s/<token>`, never among them. */
    fun sitePath(s: BoothSettings, token: String) = "${s.pagesPath.trim('/', ' ').ifEmpty { "t" }}/$token"

    /** What the printed code carries: the session, or the operator's own link. */
    fun qrPayload(s: BoothSettings, token: String): String? = when (s.qrTarget) {
        QRTarget.SESSION -> sessionUrl(s, token)
        QRTarget.CUSTOM -> s.customQRLink.trim().ifEmpty { null }
    }
}

// MARK: - Cloudinary

/**
 * Unsigned uploads: a cloud name and a preset, and nothing that could delete
 * or re-key the account is ever kept on the tablet.
 */
object Cloudinary {
    private fun stem(name: String) = name.substringBeforeLast('.')
    private fun ext(name: String) = name.substringAfterLast('.', "jpg").lowercase()

    /**
     * `booth-tablet/<token>/<file>` — the same account as the Mac booth, whose
     * sessions live under `booth/`, so the two never mix.
     */
    fun publicId(s: BoothSettings, token: String, file: String) =
        "${s.cloudinaryFolder.trim('/', ' ').ifEmpty { "booth-tablet" }}/$token/${stem(file)}"

    /** Cloudinary keeps video on its own endpoint and its own delivery path. */
    fun resourceType(file: String) = if (ext(file) == "mp4") "video" else "image"

    /**
     * The delivery extension has to match what was uploaded: a GIF asked for as
     * .jpg comes back as one flattened frame.
     */
    fun photoUrl(s: BoothSettings, token: String, file: String) =
        "https://res.cloudinary.com/${s.cloudinaryCloud.trim()}/${resourceType(file)}/upload/${publicId(s, token, file)}.${ext(file)}"

    /** `fl_attachment` makes a phone save the file rather than open it. */
    fun saveUrl(s: BoothSettings, token: String, file: String) =
        "https://res.cloudinary.com/${s.cloudinaryCloud.trim()}/${resourceType(file)}/upload/fl_attachment:${stem(file)}/${publicId(s, token, file)}.${ext(file)}"

    fun upload(s: BoothSettings, bytes: ByteArray, filename: String, publicId: String, type: String = "image") {
        val boundary = "pb-${System.nanoTime()}"
        val body = ByteArrayOutputStream()
        fun field(name: String, value: String) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        field("upload_preset", s.cloudinaryPreset.trim())
        field("public_id", publicId)
        val mime = when (filename.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"; "mp4" -> "video/mp4"
            "txt" -> "text/plain"; else -> "application/octet-stream"
        }
        body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\nContent-Type: $mime\r\n\r\n".toByteArray())
        body.write(bytes)
        body.write("\r\n--$boundary--\r\n".toByteArray())

        val url = URL("${Endpoints.cloudinaryApi}/v1_1/${s.cloudinaryCloud.trim()}/$type/upload")
        val (code, reply) = Http.send(url, "POST", body.toByteArray(), mapOf("Content-Type" to "multipart/form-data; boundary=$boundary"))
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(reply).getJSONObject("error").getString("message") }.getOrDefault(reply.take(200))
            throw IOException(if (code == 401 || code == 403) "CLOUDINARY REFUSED — IS THE PRESET UNSIGNED? ($msg)" else "CLOUDINARY HTTP $code — $msg")
        }
    }

    fun check(s: BoothSettings) =
        upload(s, "snapbox connection test ${Date()}\n".toByteArray(), "connection-test.txt", "${s.cloudinaryFolder.trim('/', ' ').ifEmpty { "booth-tablet" }}/connection-test.txt", "raw")
}

// MARK: - GitHub Pages

/**
 * The tablet has no git, so the site is written through GitHub's contents API:
 * one PUT per file, each its own commit. A fine-grained token limited to the one
 * repository, with Contents read and write, is all it needs.
 */
object GitHubPages {
    private fun api(s: BoothSettings, path: String) =
        URL("${Endpoints.githubApi}/repos/${s.pagesOwner.trim()}/${s.pagesRepo.trim()}/contents/" +
            path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8") })

    private fun headers(s: BoothSettings) = mapOf(
        "Authorization" to "Bearer ${s.pagesToken.trim()}",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
    )

    /** Creates or replaces one file. Unchanged files are left alone, so they cost no commit. */
    fun put(s: BoothSettings, path: String, bytes: ByteArray, message: String) {
        val branch = s.pagesBranch.trim().ifEmpty { "main" }
        val content = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val (getCode, getReply) = Http.send(URL(api(s, path).toString() + "?ref=$branch"), "GET", null, headers(s))
        var sha: String? = null
        if (getCode == 200) {
            val j = JSONObject(getReply)
            if (j.optString("content").replace("\n", "") == content) return
            sha = j.optString("sha")
        } else if (getCode == 401 || getCode == 403) {
            throw IOException("GITHUB REFUSED THE TOKEN ($getCode)")
        }
        val body = JSONObject().put("message", message).put("content", content).put("branch", branch)
        if (sha != null) body.put("sha", sha)
        val (code, reply) = Http.send(api(s, path), "PUT", body.toString().toByteArray(), headers(s) + ("Content-Type" to "application/json"))
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(reply).getString("message") }.getOrDefault(reply.take(200))
            throw IOException("GITHUB HTTP $code — $msg")
        }
    }

    /** The files a Pages site needs, written if missing; never touches published sessions. */
    fun setUp(s: BoothSettings) {
        put(s, ".nojekyll", ByteArray(0), "SnapBox: serve the site as it is")
        put(s, "robots.txt", "User-agent: *\nDisallow: /\n".toByteArray(), "SnapBox: keep albums out of search")
        put(s, "index.html", Pages.landing(s).toByteArray(), "SnapBox: landing page")
    }

    fun check(s: BoothSettings): String {
        val (code, reply) = Http.send(URL("${Endpoints.githubApi}/repos/${s.pagesOwner.trim()}/${s.pagesRepo.trim()}"), "GET", null, headers(s))
        if (code != 200) throw IOException(if (code == 404) "REPOSITORY NOT FOUND OR TOKEN CANNOT SEE IT" else "GITHUB HTTP $code")
        val perms = JSONObject(reply).optJSONObject("permissions")
        if (perms != null && !perms.optBoolean("push")) throw IOException("TOKEN CANNOT WRITE TO THIS REPOSITORY")
        return JSONObject(reply).optString("full_name")
    }
}

object Http {
    fun send(url: URL, method: String, body: ByteArray?, headers: Map<String, String>): Pair<Int, String> {
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 120_000
            c.setRequestProperty("User-Agent", "SnapBox-Android")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val stream = if (code in 200..399) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            c.disconnect()
        }
    }
}

// MARK: - Pages

/**
 * The guest's page, ported from the Mac booth's PagesTemplate: the same Glyphy
 * stylesheet, the same follow-us card, the same in-browser zip. Self-contained,
 * so a guest on two bars of venue wifi still gets their photographs.
 */
object Pages {
    private var css = ""
    private var zip = ""

    fun load(ctx: Context) {
        css = ctx.assets.open("site/style.css").bufferedReader().use { it.readText() }
        zip = ctx.assets.open("site/zip.html").bufferedReader().use { it.readText() }
    }

    data class PhotoRef(val src: String, val save: String = src)

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private val dateFmt get() = SimpleDateFormat("d MMMM yyyy", Locale.US)
    private val timeFmt get() = SimpleDateFormat("h:mm a", Locale.US)

    private fun siteTitle(s: BoothSettings) = s.siteTitle.ifBlank { "SnapBox" }

    private fun head(title: String, s: BoothSettings) = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
        <meta name="robots" content="noindex, nofollow">
        <meta name="theme-color" content="#060606">
        <meta name="format-detection" content="telephone=no">
        <title>${esc(title)}</title>
        <style>$css</style>
        </head>
        <body>
        <nav class="bar pad"><span class="mark">${esc(siteTitle(s))}</span></nav>
    """.trimIndent() + "\n"

    fun retentionNotice(days: Int): String {
        if (days <= 0) return ""
        val period = when (days) {
            1 -> "24 hours"; 7 -> "one week"; 14 -> "two weeks"; 21 -> "three weeks"; in 28..31 -> "a month"; else -> "$days days"
        }
        return "<div class=\"alert\"><b>Save your photographs now</b>These are deleted after $period, so download them to your phone while you are here. Thank you!</div>"
    }

    /** Asks for a follow and can be closed at once; drawn by the script, so no script means no card. */
    private fun instagramGate(s: BoothSettings): String {
        val clean = s.instagramHandle.trim(' ', '@', '/')
        if (clean.isEmpty()) return ""
        val profile = "https://instagram.com/$clean"
        return """
        <div id="ig" class="gate" hidden>
          <button class="gateclose" id="igclose" aria-label="Close">&times;</button>
          <div class="gatebox">
            <span class="mark">${esc(siteTitle(s))}</span>
            <h2>One thing first</h2>
            <p>Follow us for the rest of the night's photographs — then your own are right behind this.</p>
            <a class="pill big" id="igopen" href="${esc(profile)}" target="_blank" rel="noopener">Follow @${esc(clean)}</a>
            <button class="pill ghost" id="igskip">Continue to my photos</button>
          </div>
        </div>
        <script>
        (function(){
          var gate = document.getElementById('ig');
          if (!gate) return;
          gate.hidden = false;
          var root = document.documentElement;
          root.style.overflow = 'hidden';
          function close() { gate.hidden = true; root.style.overflow = ''; }
          ['igskip', 'igclose'].forEach(function (id) {
            var el = document.getElementById(id);
            if (el) el.addEventListener('click', close);
          });
          var open = document.getElementById('igopen');
          if (open) open.addEventListener('click', function () { setTimeout(close, 400); });
          document.addEventListener('keydown', function (e) { if (e.key === 'Escape') close(); });
        })();
        </script>
        """.trimIndent()
    }

    private fun foot(s: BoothSettings, notice: String = ""): String {
        var f = "<footer class=\"pad\">$notice"
        val link = s.brandLink.trim()
        if (link.isNotEmpty()) f += "<p><a href=\"${esc(link)}\">${esc(link)}</a></p>"
        f += "<p>Save the ones you want — this page will not be here for ever.</p></footer>"
        return "$f</body></html>"
    }

    private fun h1(text: String): String {
        val longest = text.split(' ').maxOfOrNull { it.length } ?: 0
        val cls = if (text.length > 14 || longest > 8) " class=\"long\"" else ""
        return "<h1$cls>${esc(text)}</h1>"
    }

    private fun band(href: String, name: String, pill: String, download: Boolean = false) =
        "<a class=\"band pad\" href=\"${esc(href)}\"${if (download) " download" else ""}><span class=\"name\">${esc(name)}</span><span class=\"pill\">$pill</span></a>"

    fun landing(s: BoothSettings) = head(siteTitle(s), s) + """
        <header class="hero pad">
          <div>${h1(siteTitle(s))}</div>
          <p class="tag">Scan the code on your print to open your photographs.</p>
        </header>
        <div class="pad"><p class="note">Each session has its own address, so this page has nothing to list.
        If you have lost the link, ask whoever ran the booth — they can find it again.</p></div>
    """.trimIndent() + foot(s, retentionNotice(s.retentionDays))

    /** Pushed first, because Pages takes a while to build and a code that 404s looks like lost photographs. */
    fun holding(s: BoothSettings, rec: SessionRecord): String {
        val d = Date(rec.startedAt)
        val html = head("Your photos — ${rec.eventTitle}", s).replace(
            "<meta name=\"theme-color\"", "<meta http-equiv=\"refresh\" content=\"10\">\n<meta name=\"theme-color\"")
        return html + """
        <header class="hero pad">
          <div><h1 class="long">Nearly<br>there</h1></div>
          <p class="tag"><b>${esc(rec.eventTitle)}</b>${dateFmt.format(d)} · ${timeFmt.format(d)}</p>
        </header>
        <nav class="bands">
          <span class="band pad"><span class="name">Your photographs are uploading</span>
          <span class="pill">Wait ↻</span></span>
        </nav>
        <div class="pad">${retentionNotice(s.retentionDays)}<p class="note">This page refreshes itself every few seconds. Keep it open — your
        photographs appear here as soon as the booth has sent them.</p></div>
        """.trimIndent() + foot(s)
    }

    fun session(
        s: BoothSettings, rec: SessionRecord, photos: List<PhotoRef>, print: PhotoRef?,
        gif: PhotoRef? = null, video: PhotoRef? = null,
    ): String {
        // The film is left out of "download all": it is the heaviest thing here
        // by an order of magnitude, and a zip built in a phone over venue wifi is
        // not where anybody wants it.
        val all = photos + listOfNotNull(print, gif)
        val jsList = "[" + all.joinToString(",") { "'${it.src}'" } + "]"
        val zipName = "photos-${rec.token}.zip"
        val d = Date(rec.startedAt)

        val html = StringBuilder(head("Your photos — ${rec.eventTitle}", s))
        html.append(instagramGate(s))
        html.append("""
        <header class="hero pad">
          <div><h1>Your<br>photos</h1></div>
          <p class="tag"><b>${esc(rec.eventTitle)}</b>${dateFmt.format(d)} · ${timeFmt.format(d)}</p>
        </header>
        """.trimIndent())
        // The film first: it is what a guest comes back to the page for, and
        // `playsinline` stops an iPhone taking it full-screen at the first touch.
        if (video != null) {
            html.append("<section class=\"media pad\"><figure class=\"card\"><div class=\"top\"><span class=\"label\">Your video</span>")
            html.append("<a class=\"pill sm\" href=\"${esc(video.save)}\" download>Save ↓</a></div>")
            html.append("<video controls playsinline preload=\"metadata\" src=\"${esc(video.src)}\"></video></figure></section>")
        }
        if (print != null || gif != null) {
            html.append("<section class=\"media pad${if (print != null && gif != null) " pair" else ""}\">")
            if (print != null) {
                html.append("<figure class=\"card\"><div class=\"top\"><span class=\"label\">Your print</span>")
                html.append("<a class=\"pill sm\" href=\"${esc(print.src)}\">View →</a></div><img src=\"${esc(print.src)}\" alt=\"Your print\"></figure>")
            }
            if (gif != null) {
                html.append("<figure class=\"card\"><div class=\"top\"><span class=\"label\">Your GIF</span>")
                html.append("<a class=\"pill sm\" href=\"${esc(gif.src)}\">View →</a></div><img class=\"loop\" src=\"${esc(gif.src)}\" alt=\"Your GIF\"></figure>")
            }
            html.append("</section>")
        }
        html.append("<nav class=\"bands\">")
        if (all.size > 1) {
            html.append("<button class=\"band pad\" onclick=\"downloadAll(this, $jsList, '$zipName')\"><span class=\"name\">Download all ${all.size}</span><span class=\"pill\">Zip ↓</span></button>")
        }
        if (print != null) html.append(band(print.save, "Save the print", "Save ↓", download = true))
        if (gif != null) html.append(band(gif.save, "Save the GIF", "Save ↓", download = true))
        if (video != null) html.append(band(video.save, "Save the video", "Save ↓", download = true))
        html.append("</nav>")
        val notice = retentionNotice(s.retentionDays)
        if (notice.isNotEmpty()) html.append("<div class=\"pad\">$notice</div>")
        if (photos.isNotEmpty()) {
            html.append("<section class=\"sec pad\"><h2>The photos</h2><div class=\"grid\">")
            photos.forEachIndexed { i, ref ->
                val n = "%02d".format(i + 1)
                html.append("<figure><a href=\"${esc(ref.src)}\"><img src=\"${esc(ref.src)}\" alt=\"Photo ${i + 1}\" loading=\"lazy\"></a>")
                html.append("<figcaption><span class=\"label\">No. $n</span><a class=\"pill sm\" href=\"${esc(ref.save)}\" download>Save ↓</a></figcaption></figure>")
            }
            html.append("</div></section>")
        } else if (print == null && gif == null && video == null) {
            html.append("<p class=\"empty pad\">The photographs for this session are still uploading.</p>")
        }
        val subject = if (photos.isEmpty()) "the print" else "a photograph"
        html.append("<div class=\"pad\"><p class=\"note\">On an iPhone, hold $subject and choose “Save to Photos”, or use Save.")
        if (gif != null) html.append(" Hold the GIF the same way to send it on.")
        html.append("</p></div>")
        html.append(zip)
        html.append(foot(s))
        return html.toString()
    }
}

// MARK: - Queue

enum class QRTarget(val label: String) { SESSION("THEIR PHOTOS"), CUSTOM("MY LINK") }

/**
 * Finished sessions waiting to go up. Written to disk as soon as a session ends
 * and drained whenever the network allows — this hour or three days from now.
 * Each step is remembered as it completes, so a dropped connection resumes
 * rather than starting the session again.
 */
class Uploader(private val ctx: Context, private val store: SessionStore, private val settings: () -> BoothSettings) {
    private val file = File(ctx.filesDir, "upload-queue.json")
    private val lock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    var pending by mutableIntStateOf(0); private set
    var status by mutableStateOf("IDLE"); private set
    var lastError by mutableStateOf<String?>(null); private set

    private fun queue(): MutableList<String> = runCatching {
        val a = JSONArray(file.readText()); (0 until a.length()).map { a.getString(it) }.toMutableList()
    }.getOrDefault(mutableListOf())

    private fun saveQueue(q: List<String>) {
        file.writeText(JSONArray(q).toString())
        pending = q.size
    }

    fun start(scope: CoroutineScope) {
        pending = queue().size
        scope.launch(Dispatchers.IO) {
            while (true) {
                drain()
                // Slow on purpose: at a venue this is usually failing, and the button is always there.
                withTimeoutOrNull(60_000) { wake.receive() }
            }
        }
    }

    fun enqueue(token: String) {
        val q = queue()
        if (token !in q) q.add(token)
        saveQueue(q)
        wake.trySend(Unit)
    }

    fun nudge() { wake.trySend(Unit) }

    private suspend fun drain() = lock.withLock {
        val s = settings()
        if (!s.uploadEnabled || (!GalleryLinks.cloudinaryOn(s) && !GalleryLinks.pagesOn(s))) {
            status = if (s.uploadEnabled) "NOT SET UP" else "OFF"
            return@withLock
        }
        for (token in queue()) {
            val rec = store.read(token)
            if (rec == null) { saveQueue(queue() - token); continue }
            status = "UPLOADING ${token.take(4)}…"
            try {
                publish(s, rec)
                saveQueue(queue() - token)
                lastError = null
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                store.write((store.read(token) ?: rec).copy(attempts = rec.attempts + 1, lastError = lastError))
                status = "WAITING FOR NETWORK"
                return@withLock
            }
        }
        status = if (queue().isEmpty()) "ALL UPLOADED" else status
    }

    private fun publish(s: BoothSettings, start: SessionRecord) {
        var rec = start
        val dir = store.dir(rec.token)
        fun step(name: String, work: () -> Unit) {
            if (name in rec.done) return
            work()
            rec = rec.copy(done = rec.done + name)
            store.write(rec)
        }
        val cloud = GalleryLinks.cloudinaryOn(s)
        val pages = GalleryLinks.pagesOn(s)
        val path = GalleryLinks.sitePath(s, rec.token)

        if (pages) step("holding") { GitHubPages.put(s, "$path/index.html", Pages.holding(s, rec).toByteArray(), "SnapBox: ${rec.token} uploading") }

        val files = (if (s.uploadOriginals) rec.photos else emptyList()) + listOfNotNull(
            rec.print?.takeIf { s.uploadPrint }, rec.gif?.takeIf { s.uploadGif }, rec.video?.takeIf { s.uploadVideo },
        )
        for (f in files) step("file:$f") {
            val bytes = File(dir, f).readBytes()
            if (cloud) Cloudinary.upload(s, bytes, f, Cloudinary.publicId(s, rec.token, f), Cloudinary.resourceType(f))
            else GitHubPages.put(s, "$path/$f", bytes, "SnapBox: ${rec.token} $f")
        }

        if (pages) step("page") {
            fun ref(f: String) = if (cloud) Pages.PhotoRef(Cloudinary.photoUrl(s, rec.token, f), Cloudinary.saveUrl(s, rec.token, f))
            else Pages.PhotoRef(f)
            val photos = if (s.uploadOriginals) rec.photos.map(::ref) else emptyList()
            val print = rec.print?.takeIf { s.uploadPrint }?.let(::ref)
            val gif = rec.gif?.takeIf { s.uploadGif }?.let(::ref)
            val video = rec.video?.takeIf { s.uploadVideo }?.let(::ref)
            GitHubPages.put(s, "$path/index.html", Pages.session(s, rec, photos, print, gif, video).toByteArray(), "SnapBox: ${rec.token}")
        }
    }

    suspend fun test(s: BoothSettings): String = withContext(Dispatchers.IO) {
        val out = mutableListOf<String>()
        try {
            if (GalleryLinks.cloudinaryOn(s)) { Cloudinary.check(s); out += "CLOUDINARY OK" }
            if (GalleryLinks.pagesOn(s)) { out += "GITHUB ${GitHubPages.check(s)} OK" }
            if (out.isEmpty()) "NOTHING SET UP YET" else out.joinToString(" · ")
        } catch (e: Exception) {
            "FAILED · ${e.message}"
        }
    }

    suspend fun setUpSite(s: BoothSettings): String = withContext(Dispatchers.IO) {
        try { GitHubPages.setUp(s); "SITE READY · ${GalleryLinks.siteBase(s)}" } catch (e: Exception) { "FAILED · ${e.message}" }
    }
}
