package com.snapbox.photobooth

import android.content.Context

/** How the tablet reaches the printer. */
enum class Link(val label: String) { USB("USB"), BLUETOOTH("BLUETOOTH"), WIFI("WI-FI") }

/** What the printer understands. Most 4″ label printers, the Vozy U9 among them, speak TSPL. */
enum class Language(val label: String) { TSPL("TSPL"), ESCPOS("ESC/POS") }

/** Atkinson leaves the highlights open, which suits thermal paper's dot gain. */
enum class Dither(val label: String) { ATKINSON("ATKINSON"), FLOYD("FLOYD-STEINBERG") }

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
    val gapMm: Int = 2,
    val offsetXmm: Int = 0,
    val offsetYmm: Int = 0,
    val flip: Boolean = false,

    val frontCamera: Boolean = true,
    val countdown: Int = 3,
    val autoPrint: Boolean = false,
    val maxCopies: Int = 3,
    val enabledLayouts: Set<String> = PrintLayout.entries.map { it.id }.toSet(),
)

object SettingsStore {
    private const val FILE = "booth"

    fun load(ctx: Context): BoothSettings {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val d = BoothSettings()
        return BoothSettings(
            eventTitle = p.getString("eventTitle", d.eventTitle)!!,
            footer = p.getString("footer", d.footer)!!,
            tagline = p.getString("tagline", d.tagline)!!,
            link = enumOr(p.getString("link", null), d.link),
            usbDevice = p.getString("usbDevice", d.usbDevice)!!,
            btAddress = p.getString("btAddress", d.btAddress)!!,
            btName = p.getString("btName", d.btName)!!,
            wifiHost = p.getString("wifiHost", d.wifiHost)!!,
            wifiPort = p.getInt("wifiPort", d.wifiPort),
            language = enumOr(p.getString("language", null), d.language),
            density = p.getInt("density", d.density),
            brightness = p.getInt("brightness", d.brightness),
            dither = enumOr(p.getString("dither", null), d.dither),
            gapMm = p.getInt("gapMm", d.gapMm),
            offsetXmm = p.getInt("offsetXmm", d.offsetXmm),
            offsetYmm = p.getInt("offsetYmm", d.offsetYmm),
            flip = p.getBoolean("flip", d.flip),
            frontCamera = p.getBoolean("frontCamera", d.frontCamera),
            countdown = p.getInt("countdown", d.countdown),
            autoPrint = p.getBoolean("autoPrint", d.autoPrint),
            maxCopies = p.getInt("maxCopies", d.maxCopies),
            enabledLayouts = p.getStringSet("enabledLayouts", d.enabledLayouts)!!.toSet(),
        )
    }

    fun save(ctx: Context, s: BoothSettings) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("eventTitle", s.eventTitle)
            .putString("footer", s.footer)
            .putString("tagline", s.tagline)
            .putString("link", s.link.name)
            .putString("usbDevice", s.usbDevice)
            .putString("btAddress", s.btAddress)
            .putString("btName", s.btName)
            .putString("wifiHost", s.wifiHost)
            .putInt("wifiPort", s.wifiPort)
            .putString("language", s.language.name)
            .putInt("density", s.density)
            .putInt("brightness", s.brightness)
            .putString("dither", s.dither.name)
            .putInt("gapMm", s.gapMm)
            .putInt("offsetXmm", s.offsetXmm)
            .putInt("offsetYmm", s.offsetYmm)
            .putBoolean("flip", s.flip)
            .putBoolean("frontCamera", s.frontCamera)
            .putInt("countdown", s.countdown)
            .putBoolean("autoPrint", s.autoPrint)
            .putInt("maxCopies", s.maxCopies)
            .putStringSet("enabledLayouts", s.enabledLayouts)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback
}
