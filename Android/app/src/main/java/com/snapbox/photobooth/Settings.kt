package com.snapbox.photobooth

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** How the tablet reaches the printer. */
enum class Link(val label: String) { USB("USB"), BLUETOOTH("BLUETOOTH"), WIFI("WI-FI") }

/** What the printer understands. Most 4″ label printers, the Vozy U9 among them, speak TSPL. */
enum class Language(val label: String) { TSPL("TSPL"), ESCPOS("ESC/POS") }

/** Atkinson leaves the highlights open, which suits thermal paper's dot gain. */
enum class Dither(val label: String) { ATKINSON("ATKINSON"), FLOYD("FLOYD-STEINBERG") }

/**
 * Where one paper lands under the head. Each roll sits differently: a 100 mm
 * waybill fills a 4″ head almost edge to edge, while a 50 mm sticker roll is
 * held in the middle by the guides — and a printer that starts drawing at the
 * left edge of its head puts the picture half off it. So every paper keeps its
 * own shift, gap and turn, in millimetres, and negative shifts are allowed.
 */
data class PaperTune(
    val shiftX: Float = 0f,
    val shiftY: Float = 0f,
    val gapMm: Float = 2f,
    val flip: Boolean = false,
)

data class BoothSettings(
    val eventTitle: String = "SNAPBOX",
    val footer: String = "#SNAPBOX PHOTOBOOTH",
    val tagline: String = "SAY CHEESE",

    val link: Link = Link.BLUETOOTH,
    /** "VVVV:PPPP" — the device path changes on every replug, the ids do not. */
    val usbDevice: String = "",
    val btAddress: String = "",
    val btName: String = "",
    val wifiHost: String = "192.168.1.100",
    val wifiPort: Int = 9100,

    val language: Language = Language.TSPL,
    val density: Int = 10,
    val brightness: Int = 0,
    val dither: Dither = Dither.ATKINSON,
    /** The print head's width. 4″ label printers are 104 mm (832 dots) at 203 dpi. */
    val headMm: Int = 104,
    val waybill: PaperTune = PaperTune(),
    /** Centred on a 104 mm head: (104 − 50) / 2. The calibration label refines it. */
    val sticker: PaperTune = PaperTune(shiftX = 27f),

    val frontCamera: Boolean = true,
    val countdown: Int = 3,
    val autoPrint: Boolean = false,
    val maxCopies: Int = 3,

    // Digital copies, as on the Mac booth — the same Cloudinary and the same site,
    // with the tablet's sessions kept in folders of their own.
    val uploadEnabled: Boolean = false,
    val cloudinaryCloud: String = "",
    /** An UNSIGNED upload preset — never an API secret. */
    val cloudinaryPreset: String = "",
    /** The Mac booth uses `booth/`; the tablet stays out of its way. */
    val cloudinaryFolder: String = "booth-tablet",
    val pagesOwner: String = "",
    val pagesRepo: String = "",
    val pagesBranch: String = "main",
    /** A fine-grained token for the one repository, Contents read and write. */
    val pagesToken: String = "",
    /** Empty means https://<owner>.github.io/<repo>. */
    val siteBase: String = "",
    /** The Mac booth's pages are under `s/`; the tablet's under this. */
    val pagesPath: String = "t",
    val siteTitle: String = "SnapBox",
    val instagramHandle: String = "",
    val retentionDays: Int = 14,
    val brandLink: String = "",
    val uploadOriginals: Boolean = false,
    val uploadPrint: Boolean = true,
    val photoLongEdge: Int = 1600,

    // What a guest takes away besides the print
    val makeGif: Boolean = true,
    val uploadGif: Boolean = true,
    /** Seconds each photograph is held in the loop. */
    val gifSeconds: Float = 0.4f,
    val makeVideo: Boolean = true,
    val uploadVideo: Boolean = true,
    /** Seconds each photograph is held in the film. */
    val videoHold: Float = 0.8f,

    // Guest code
    val printQR: Boolean = true,
    val showQR: Boolean = true,
    val qrTarget: QRTarget = QRTarget.SESSION,
    val customQRLink: String = "",
) {
    fun tune(p: Paper) = if (p == Paper.STICKER) sticker else waybill
    fun withTune(p: Paper, t: PaperTune) = if (p == Paper.STICKER) copy(sticker = t) else copy(waybill = t)
}

/**
 * The tablet's settings. A value never set on the tablet falls back to the
 * layout bundle's `booth.json` — which the Mac's Layout Studio writes from the
 * Mac booth's own settings — and only then to the built-in default. So an APK
 * built on the Mac arrives already pointed at the same Cloudinary and site.
 */
object SettingsStore {
    private const val FILE = "booth"

    fun bundled(ctx: Context): JSONObject =
        runCatching { JSONObject(ctx.assets.open("layouts/booth.json").bufferedReader().use { it.readText() }) }
            .getOrDefault(JSONObject())

    fun load(ctx: Context): BoothSettings {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val r = Reader(p, bundled(ctx))
        val d = BoothSettings()
        return BoothSettings(
            eventTitle = r.str("eventTitle", d.eventTitle),
            footer = r.str("footer", d.footer),
            tagline = r.str("tagline", d.tagline),
            link = r.enum("link", d.link),
            usbDevice = r.str("usbDevice", d.usbDevice),
            btAddress = r.str("btAddress", d.btAddress),
            btName = r.str("btName", d.btName),
            wifiHost = r.str("wifiHost", d.wifiHost),
            wifiPort = r.int("wifiPort", d.wifiPort),
            language = r.enum("language", d.language),
            density = r.int("density", d.density),
            brightness = r.int("brightness", d.brightness),
            dither = r.enum("dither", d.dither),
            headMm = r.int("headMm", d.headMm),
            waybill = r.tune("waybill", d.waybill),
            sticker = r.tune("sticker", d.sticker),
            frontCamera = r.bool("frontCamera", d.frontCamera),
            countdown = r.int("countdown", d.countdown),
            autoPrint = r.bool("autoPrint", d.autoPrint),
            maxCopies = r.int("maxCopies", d.maxCopies),
            uploadEnabled = r.bool("uploadEnabled", d.uploadEnabled),
            cloudinaryCloud = r.str("cloudinaryCloud", d.cloudinaryCloud),
            cloudinaryPreset = r.str("cloudinaryPreset", d.cloudinaryPreset),
            cloudinaryFolder = r.str("cloudinaryFolder", d.cloudinaryFolder),
            pagesOwner = r.str("pagesOwner", d.pagesOwner),
            pagesRepo = r.str("pagesRepo", d.pagesRepo),
            pagesBranch = r.str("pagesBranch", d.pagesBranch),
            pagesToken = r.str("pagesToken", d.pagesToken),
            siteBase = r.str("siteBase", d.siteBase),
            pagesPath = r.str("pagesPath", d.pagesPath),
            siteTitle = r.str("siteTitle", d.siteTitle),
            instagramHandle = r.str("instagramHandle", d.instagramHandle),
            retentionDays = r.int("retentionDays", d.retentionDays),
            brandLink = r.str("brandLink", d.brandLink),
            uploadOriginals = r.bool("uploadOriginals", d.uploadOriginals),
            uploadPrint = r.bool("uploadPrint", d.uploadPrint),
            photoLongEdge = r.int("photoLongEdge", d.photoLongEdge),
            makeGif = r.bool("makeGif", d.makeGif),
            uploadGif = r.bool("uploadGif", d.uploadGif),
            gifSeconds = r.float("gifSeconds", d.gifSeconds),
            makeVideo = r.bool("makeVideo", d.makeVideo),
            uploadVideo = r.bool("uploadVideo", d.uploadVideo),
            videoHold = r.float("videoHold", d.videoHold),
            printQR = r.bool("printQR", d.printQR),
            showQR = r.bool("showQR", d.showQR),
            qrTarget = r.enum("qrTarget", d.qrTarget),
            customQRLink = r.str("customQRLink", d.customQRLink),
        )
    }

    fun save(ctx: Context, s: BoothSettings) {
        val e = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        e.putString("eventTitle", s.eventTitle).putString("footer", s.footer).putString("tagline", s.tagline)
            .putString("link", s.link.name).putString("usbDevice", s.usbDevice).putString("btAddress", s.btAddress)
            .putString("btName", s.btName).putString("wifiHost", s.wifiHost).putInt("wifiPort", s.wifiPort)
            .putString("language", s.language.name).putInt("density", s.density).putInt("brightness", s.brightness)
            .putString("dither", s.dither.name).putInt("headMm", s.headMm)
            .putBoolean("frontCamera", s.frontCamera).putInt("countdown", s.countdown)
            .putBoolean("autoPrint", s.autoPrint).putInt("maxCopies", s.maxCopies)
            .putBoolean("uploadEnabled", s.uploadEnabled).putString("cloudinaryCloud", s.cloudinaryCloud)
            .putString("cloudinaryPreset", s.cloudinaryPreset).putString("cloudinaryFolder", s.cloudinaryFolder)
            .putString("pagesOwner", s.pagesOwner).putString("pagesRepo", s.pagesRepo)
            .putString("pagesBranch", s.pagesBranch).putString("pagesToken", s.pagesToken)
            .putString("siteBase", s.siteBase).putString("pagesPath", s.pagesPath).putString("siteTitle", s.siteTitle)
            .putString("instagramHandle", s.instagramHandle).putInt("retentionDays", s.retentionDays)
            .putString("brandLink", s.brandLink).putBoolean("uploadOriginals", s.uploadOriginals)
            .putBoolean("uploadPrint", s.uploadPrint).putInt("photoLongEdge", s.photoLongEdge)
            .putBoolean("makeGif", s.makeGif).putBoolean("uploadGif", s.uploadGif).putFloat("gifSeconds", s.gifSeconds)
            .putBoolean("makeVideo", s.makeVideo).putBoolean("uploadVideo", s.uploadVideo).putFloat("videoHold", s.videoHold)
            .putBoolean("printQR", s.printQR).putBoolean("showQR", s.showQR).putString("qrTarget", s.qrTarget.name)
            .putString("customQRLink", s.customQRLink)
        for ((key, t) in listOf("waybill" to s.waybill, "sticker" to s.sticker)) {
            e.putFloat("$key.shiftX", t.shiftX).putFloat("$key.shiftY", t.shiftY)
                .putFloat("$key.gapMm", t.gapMm).putBoolean("$key.flip", t.flip)
        }
        e.apply()
    }

    /** The tablet's own value, else the bundle's, else the default. */
    private class Reader(val p: SharedPreferences, val j: JSONObject) {
        fun str(k: String, d: String) = if (p.contains(k)) p.getString(k, d)!! else j.optString(k, d)
        fun int(k: String, d: Int) = if (p.contains(k)) p.getInt(k, d) else j.optInt(k, d)
        fun bool(k: String, d: Boolean) = if (p.contains(k)) p.getBoolean(k, d) else j.optBoolean(k, d)
        fun float(k: String, d: Float) = if (p.contains(k)) p.getFloat(k, d) else j.optDouble(k, d.toDouble()).toFloat()
        inline fun <reified E : Enum<E>> enum(k: String, d: E): E =
            str(k, d.name).let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: d
        fun tune(k: String, d: PaperTune) = PaperTune(
            float("$k.shiftX", d.shiftX), float("$k.shiftY", d.shiftY), float("$k.gapMm", d.gapMm), bool("$k.flip", d.flip),
        )
    }
}
