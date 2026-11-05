import Foundation

/// The tablet's print layout, byte for byte the JSON the Android booth reads
/// (`Template.kt`). Every rectangle is a fraction of the label, origin top-left.
///
/// Decoding is lenient on purpose, as on the Mac booth: a field added later must
/// never make an older library unreadable.

enum Paper: String, Codable, CaseIterable, Identifiable {
    case WAYBILL, STICKER
    var id: String { rawValue }
    var label: String { self == .WAYBILL ? "4×6 WAYBILL" : "50×40 STICKER" }
    var widthMm: Double { self == .WAYBILL ? 100 : 50 }
    var heightMm: Double { self == .WAYBILL ? 150 : 40 }
    /// 203 dpi: eight dots to the millimetre.
    var widthDots: Int { Int(widthMm) * 8 }
    var heightDots: Int { Int(heightMm) * 8 }
}

struct NormRect: Codable, Hashable {
    var x: Double = 0.1
    var y: Double = 0.1
    var w: Double = 0.3
    var h: Double = 0.2

    var right: Double { x + w }
    var bottom: Double { y + h }

    func clamped(_ minSize: Double = 0.003) -> NormRect {
        let cw = min(max(w, minSize), 1)
        let ch = min(max(h, minSize), 1)
        return NormRect(x: min(max(x, 0), 1 - cw), y: min(max(y, 0), 1 - ch), w: cw, h: ch)
    }

    static func centred(_ w: Double, _ h: Double) -> NormRect { NormRect(x: (1 - w) / 2, y: (1 - h) / 2, w: w, h: h) }
}

enum CropMode: String, Codable, CaseIterable { case FILL, FIT }
enum TextAlign: String, Codable, CaseIterable { case LEFT, CENTRE, RIGHT }

struct TemplateSlot: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var rect = NormRect()
    var photoIndex = 0
    var cornerRadius = 0.0
    var cropMode = CropMode.FILL
    var rotation = 0.0
    var outline = true
}

struct TemplateOverlay: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var file = ""
    var rect = NormRect()
    var opacity = 1.0
    var behindPhotos = false
    var rotation = 0.0
    var inverted = false
    var dither = false
}

struct TemplateText: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var text = "{TITLE}"
    var rect = NormRect(x: 0.1, y: 0.8, w: 0.8, h: 0.08)
    var bold = true
    var mono = false
    var align = TextAlign.CENTRE
    var rotation = 0.0
    var inverted = false
    var tracking = 0.04
}

struct TemplateQR: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var rect = NormRect(x: 0.72, y: 0.84, w: 0.2, h: 0.13)
}

struct TemplateBorder: Codable, Hashable {
    var enabled = false
    var width = 0.012
    var inset = 0.02
    var cornerRadius = 0.02
}

struct CutGuide: Codable, Hashable {
    var vertical = true
    var position = 0.5
    var width = 0.004
    var dash = 0.012
    var gap = 0.010
    var inset = 0.02
}

struct PrintTemplate: Codable, Hashable, Identifiable {
    var id = UUID().uuidString
    var name = "UNTITLED"
    var paper = Paper.WAYBILL
    var backgroundHex = "#FFFFFF"
    var subtitle = ""
    var labelsPerRun = 1
    var qrOnLastLabelOnly = true
    var offered = true
    var slots: [TemplateSlot] = []
    var overlays: [TemplateOverlay] = []
    var texts: [TemplateText] = []
    var qrBoxes: [TemplateQR] = []
    var border = TemplateBorder()
    var cutGuide: CutGuide?

    var perLabel: Int { (slots.map(\.photoIndex).max() ?? -1) + 1 }
    var shots: Int { perLabel * max(1, labelsPerRun) }
    var sizeLabel: String { labelsPerRun > 1 ? "\(paper.label) × \(labelsPerRun)" : paper.label }
}

/// A rule drawn as artwork, so it can be moved and deleted like any image.
let ruleFile = "@rule"

// MARK: - Lenient decoding

extension PrintTemplate {
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init()
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? id
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? name
        paper = (try? c.decodeIfPresent(Paper.self, forKey: .paper)) ?? .WAYBILL
        backgroundHex = try c.decodeIfPresent(String.self, forKey: .backgroundHex) ?? backgroundHex
        subtitle = try c.decodeIfPresent(String.self, forKey: .subtitle) ?? ""
        labelsPerRun = min(max(try c.decodeIfPresent(Int.self, forKey: .labelsPerRun) ?? 1, 1), 12)
        qrOnLastLabelOnly = try c.decodeIfPresent(Bool.self, forKey: .qrOnLastLabelOnly) ?? true
        offered = try c.decodeIfPresent(Bool.self, forKey: .offered) ?? true
        slots = try c.decodeIfPresent([TemplateSlot].self, forKey: .slots) ?? []
        overlays = try c.decodeIfPresent([TemplateOverlay].self, forKey: .overlays) ?? []
        texts = try c.decodeIfPresent([TemplateText].self, forKey: .texts) ?? []
        qrBoxes = try c.decodeIfPresent([TemplateQR].self, forKey: .qrBoxes) ?? []
        border = try c.decodeIfPresent(TemplateBorder.self, forKey: .border) ?? border
        cutGuide = try c.decodeIfPresent(CutGuide.self, forKey: .cutGuide)
    }
}

extension TemplateSlot {
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init()
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? id
        rect = try c.decodeIfPresent(NormRect.self, forKey: .rect) ?? rect
        photoIndex = try c.decodeIfPresent(Int.self, forKey: .photoIndex) ?? 0
        cornerRadius = try c.decodeIfPresent(Double.self, forKey: .cornerRadius) ?? 0
        cropMode = (try? c.decodeIfPresent(CropMode.self, forKey: .cropMode)) ?? .FILL
        rotation = try c.decodeIfPresent(Double.self, forKey: .rotation) ?? 0
        outline = try c.decodeIfPresent(Bool.self, forKey: .outline) ?? true
    }
}

extension TemplateOverlay {
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init()
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? id
        file = try c.decodeIfPresent(String.self, forKey: .file) ?? ""
        rect = try c.decodeIfPresent(NormRect.self, forKey: .rect) ?? rect
        opacity = try c.decodeIfPresent(Double.self, forKey: .opacity) ?? 1
        behindPhotos = try c.decodeIfPresent(Bool.self, forKey: .behindPhotos) ?? false
        rotation = try c.decodeIfPresent(Double.self, forKey: .rotation) ?? 0
        inverted = try c.decodeIfPresent(Bool.self, forKey: .inverted) ?? false
        dither = try c.decodeIfPresent(Bool.self, forKey: .dither) ?? false
    }
}

extension TemplateText {
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        self.init()
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? id
        text = try c.decodeIfPresent(String.self, forKey: .text) ?? text
        rect = try c.decodeIfPresent(NormRect.self, forKey: .rect) ?? rect
        bold = try c.decodeIfPresent(Bool.self, forKey: .bold) ?? true
        mono = try c.decodeIfPresent(Bool.self, forKey: .mono) ?? false
        align = (try? c.decodeIfPresent(TextAlign.self, forKey: .align)) ?? .CENTRE
        rotation = try c.decodeIfPresent(Double.self, forKey: .rotation) ?? 0
        inverted = try c.decodeIfPresent(Bool.self, forKey: .inverted) ?? false
        tracking = try c.decodeIfPresent(Double.self, forKey: .tracking) ?? 0.04
    }
}

/// Degrees wrapped into (-180, 180], so a quarter turn left reads -90.
func normalisedAngle(_ degrees: Double) -> Double {
    var d = degrees.truncatingRemainder(dividingBy: 360)
    if d > 180 { d -= 360 }
    if d <= -180 { d += 360 }
    return d == 0 ? 0 : d
}

// MARK: - Starting points

/// The layouts the tablet ships with (`Defaults` in Template.kt), for a new library.
enum Defaults {
    private static func w(_ x: Double, _ y: Double, _ ww: Double, _ hh: Double) -> NormRect {
        NormRect(x: x / 800, y: y / 1200, w: ww / 800, h: hh / 1200)
    }
    private static func s(_ x: Double, _ y: Double, _ ww: Double, _ hh: Double) -> NormRect {
        NormRect(x: x / 400, y: y / 320, w: ww / 400, h: hh / 320)
    }

    private static func caption(_ bottom: Double) -> ([TemplateText], [TemplateQR], [TemplateOverlay]) {
        let texts = [
            TemplateText(text: "{TITLE}", rect: w(32, bottom + 34, 560, 80), bold: true, align: .LEFT, tracking: 0.02),
            TemplateText(text: "{FOOTER}", rect: w(32, bottom + 124, 560, 34), bold: true, mono: true, align: .LEFT, tracking: 0.1),
            TemplateText(text: "● REC  {DATE} {DAY}  {TIME}", rect: w(32, bottom + 172, 560, 26), bold: false, mono: true, align: .LEFT, tracking: 0.12),
        ]
        return (texts, [TemplateQR(rect: w(616, bottom + 28, 152, 152))], [TemplateOverlay(file: ruleFile, rect: w(32, bottom + 16, 736, 4))])
    }

    static func all() -> [PrintTemplate] {
        let (t, q, o) = caption(892)
        let classic = PrintTemplate(name: "CLASSIC", paper: .WAYBILL, subtitle: "4×6 WAYBILL",
                                    slots: [TemplateSlot(rect: w(32, 32, 736, 860))], overlays: o, texts: t, qrBoxes: q)
        let grid = PrintTemplate(name: "GRID", paper: .WAYBILL, subtitle: "4×6 WAYBILL", slots: [
            TemplateSlot(rect: w(32, 32, 360, 422), photoIndex: 0), TemplateSlot(rect: w(408, 32, 360, 422), photoIndex: 1),
            TemplateSlot(rect: w(32, 470, 360, 422), photoIndex: 2), TemplateSlot(rect: w(408, 470, 360, 422), photoIndex: 3),
        ], overlays: o, texts: t, qrBoxes: q)
        let strip = PrintTemplate(name: "STRIP", paper: .WAYBILL, subtitle: "4×6 WAYBILL", slots: [
            TemplateSlot(rect: w(32, 32, 736, 276), photoIndex: 0), TemplateSlot(rect: w(32, 324, 736, 276), photoIndex: 1),
            TemplateSlot(rect: w(32, 616, 736, 276), photoIndex: 2),
        ], overlays: o, texts: t, qrBoxes: q)
        let sticker = PrintTemplate(name: "STICKER STRIP", paper: .STICKER, subtitle: "4 × 50×40 STICKERS", labelsPerRun: 4,
            slots: [TemplateSlot(rect: s(12, 12, 376, 196))],
            texts: [
                TemplateText(text: "{TITLE}", rect: s(12, 222, 252, 40), bold: true, align: .LEFT, tracking: 0.02),
                TemplateText(text: "{DATE}  #{N}/{OF}", rect: s(12, 272, 252, 20), bold: true, mono: true, align: .LEFT, tracking: 0.1),
            ],
            qrBoxes: [TemplateQR(rect: s(276, 208, 112, 112))])
        let mini = PrintTemplate(name: "MINI STRIP", paper: .STICKER, subtitle: "50×40 STICKER", offered: false,
            slots: (0..<4).map { i in TemplateSlot(rect: s(10 + Double(i) * 96, 10, 90, 192), photoIndex: i) },
            texts: [
                TemplateText(text: "{TITLE}", rect: s(10, 222, 260, 40), bold: true, align: .LEFT),
                TemplateText(text: "{DATE}", rect: s(10, 272, 260, 20), bold: true, mono: true, align: .LEFT, tracking: 0.12),
            ],
            qrBoxes: [TemplateQR(rect: s(278, 208, 112, 112))])
        return [classic, grid, strip, sticker, mini]
    }

    static func blank(_ p: Paper) -> PrintTemplate {
        PrintTemplate(name: "NEW \(p.label)", paper: p, subtitle: p.label, offered: false,
                      slots: [TemplateSlot(rect: NormRect(x: 0.1, y: 0.05, w: 0.8, h: 0.6))],
                      texts: [TemplateText(rect: NormRect(x: 0.1, y: 0.75, w: 0.8, h: 0.08))])
    }
}
