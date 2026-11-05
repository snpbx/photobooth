import AppKit
import CoreText
import CoreImage
import CoreImage.CIFilterBuiltins

/// Draws a label as the tablet's `Renderer` does, in the Mac booth's order:
/// background, artwork behind, photographs, artwork in front, text, border,
/// cutting line, and the code last. With `thermal` the photographs are dithered
/// and everything is snapped to black and white at 203 dpi — what the head burns.
struct RenderJob {
    var title = "SNAPBOX"
    var footer = "#SNAPBOX PHOTOBOOTH"
    var date = Date()
    var qr: String? = "https://snpbx.github.io/photos/t/abcdefghjk/"
    var thermal = true
    var brightness = 0
    var art: (String) -> NSImage? = { _ in nil }
}

enum LabelRenderer {

    static func label(_ t: PrintTemplate, index: Int, job: RenderJob) -> CGImage? {
        let w = t.paper.widthDots, h = t.paper.heightDots
        guard let ctx = context(w, h) else { return nil }
        // Top-left origin, y down, as on Android; AppKit is told so it draws text and images upright.
        ctx.translateBy(x: 0, y: CGFloat(h)); ctx.scaleBy(x: 1, y: -1)
        let ns = NSGraphicsContext(cgContext: ctx, flipped: true)
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = ns
        defer { NSGraphicsContext.restoreGraphicsState() }

        let bg = color(t.backgroundHex)
        let dark = luminance(bg) < 0.5
        (job.thermal ? (dark ? NSColor.black : NSColor.white) : bg).setFill()
        NSRect(x: 0, y: 0, width: w, height: h).fill()
        let ink: NSColor = dark ? .white : .black
        func r(_ n: NormRect) -> CGRect {
            CGRect(x: n.x * Double(w), y: n.y * Double(h), width: n.w * Double(w), height: n.h * Double(h))
        }

        for o in t.overlays where o.behindPhotos { overlay(ctx, o, r(o.rect), ink, job) }
        for s in t.slots { slot(ctx, s, r(s.rect), number: index * t.perLabel + s.photoIndex, ink: ink, job: job) }
        for o in t.overlays where !o.behindPhotos { overlay(ctx, o, r(o.rect), ink, job) }
        for x in t.texts { text(ctx, x, r(x.rect), resolve(x.text, job, index, t.labelsPerRun), ink) }

        if t.border.enabled {
            let b = t.border
            let line = max(1, b.width * Double(w))
            let inset = b.inset * Double(w) + line / 2
            let path = NSBezierPath(roundedRect: NSRect(x: inset, y: inset, width: Double(w) - inset * 2, height: Double(h) - inset * 2),
                                    xRadius: b.cornerRadius * Double(w), yRadius: b.cornerRadius * Double(w))
            path.lineWidth = line
            ink.setStroke()
            path.stroke()
        }
        if let cut = t.cutGuide { cutLine(cut, Double(w), Double(h), ink) }

        let last = index == t.labelsPerRun - 1
        if let payload = job.qr, !payload.isEmpty, !t.qrOnLastLabelOnly || last {
            for q in t.qrBoxes { qr(ctx, payload, r(q.rect)) }
        }

        guard let image = ctx.makeImage() else { return nil }
        return job.thermal ? threshold(image) : image
    }

    /// Several labels one under another, as they come off the roll.
    static func strip(_ t: PrintTemplate, job: RenderJob) -> CGImage? {
        let labels = (0..<max(1, t.labelsPerRun)).compactMap { label(t, index: $0, job: job) }
        guard labels.count > 1 else { return labels.first }
        let gap = 14
        let w = labels[0].width
        let h = labels.reduce(0) { $0 + $1.height } + gap * (labels.count - 1)
        guard let ctx = context(w, h) else { return nil }
        ctx.setFillColor(NSColor(calibratedRed: 0.84, green: 0.82, blue: 0.78, alpha: 1).cgColor)
        ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))
        var y = h
        for l in labels {
            y -= l.height
            ctx.draw(l, in: CGRect(x: 0, y: y, width: l.width, height: l.height))
            y -= gap
        }
        return ctx.makeImage()
    }

    // MARK: - Pieces

    private static func slot(_ ctx: CGContext, _ s: TemplateSlot, _ rect: CGRect, number: Int, ink: NSColor, job: RenderJob) {
        let w = max(1, Int(rect.width)), h = max(1, Int(rect.height))
        guard var img = placeholder(w, h, number) else { return }
        if job.thermal { img = dither(img, brightness: job.brightness) ?? img }
        ctx.saveGState()
        turn(ctx, s.rotation, rect)
        let radius = s.cornerRadius * min(rect.width, rect.height)
        if radius > 0 { NSBezierPath(roundedRect: rect, xRadius: radius, yRadius: radius).addClip() }
        NSImage(cgImage: img, size: rect.size).draw(in: rect, from: .zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
        if s.outline {
            let p = NSBezierPath(roundedRect: rect.insetBy(dx: 1.5, dy: 1.5), xRadius: radius, yRadius: radius)
            p.lineWidth = 3
            ink.setStroke()
            p.stroke()
        }
        ctx.restoreGState()
    }

    private static func overlay(_ ctx: CGContext, _ o: TemplateOverlay, _ rect: CGRect, _ ink: NSColor, _ job: RenderJob) {
        ctx.saveGState()
        defer { ctx.restoreGState() }
        turn(ctx, o.rotation, rect)
        if o.file == ruleFile {
            (o.inverted ? (ink == .black ? NSColor.white : .black) : ink).setFill()
            rect.fill()
            return
        }
        guard let art = job.art(o.file), art.size.width > 0 else {
            let p = NSBezierPath(rect: rect)
            p.setLineDash([8, 6], count: 2, phase: 0)
            ink.setStroke(); p.stroke()
            return
        }
        // Aspect-fit: the operator sized the box.
        let scale = min(rect.width / art.size.width, rect.height / art.size.height)
        let dw = art.size.width * scale, dh = art.size.height * scale
        let dest = CGRect(x: rect.midX - dw / 2, y: rect.midY - dh / 2, width: dw, height: dh)
        var image = art
        if o.inverted, let inv = invert(art) { image = inv }
        if job.thermal && o.dither, let cg = flatten(image, Int(dw), Int(dh)), let d = dither(cg, brightness: job.brightness) {
            NSImage(cgImage: d, size: dest.size).draw(in: dest, from: .zero, operation: .sourceOver, fraction: 1, respectFlipped: true, hints: nil)
        } else {
            image.draw(in: dest, from: .zero, operation: .sourceOver, fraction: min(max(o.opacity, 0), 1), respectFlipped: true, hints: nil)
        }
    }

    private static func text(_ ctx: CGContext, _ t: TemplateText, _ rect: CGRect, _ s: String, _ ink: NSColor) {
        guard !s.trimmingCharacters(in: .whitespaces).isEmpty else { return }
        ctx.saveGState()
        defer { ctx.restoreGState() }
        turn(ctx, t.rotation, rect)
        let fg: NSColor = t.inverted ? (ink == .black ? .white : .black) : ink
        if t.inverted { ctx.setFillColor(ink.cgColor); ctx.fill(rect) }
        let face = t.mono ? (t.bold ? "Menlo-Bold" : "Menlo-Regular") : (t.bold ? "HelveticaNeue-Bold" : "HelveticaNeue")
        let pad = t.inverted ? rect.height * 0.2 : 0
        var size = rect.height * 0.86
        var line = ctLine(s, face, size, t.tracking, fg.cgColor)
        let measured = CTLineGetTypographicBounds(line, nil, nil, nil)
        if measured > rect.width - pad * 2 {
            size *= (rect.width - pad * 2) / measured
            line = ctLine(s, face, size, t.tracking, fg.cgColor)
        }
        let font = CTFontCreateWithName(face as CFString, size, nil)
        let width = CTLineGetTypographicBounds(line, nil, nil, nil)
        let baseline = rect.midY + (CTFontGetAscent(font) - CTFontGetDescent(font)) / 2
        let x: Double
        switch t.align {
        case .LEFT:   x = rect.minX + pad
        case .CENTRE: x = rect.midX - width / 2
        case .RIGHT:  x = rect.maxX - pad - width
        }
        draw(line, ctx, CGPoint(x: x, y: baseline))
    }

    /// Core Text, not AppKit string drawing: the library renders thumbnails off the main thread.
    private static func ctLine(_ s: String, _ face: String, _ size: Double, _ tracking: Double, _ color: CGColor) -> CTLine {
        let font = CTFontCreateWithName(face as CFString, size, nil)
        let attrs: [CFString: Any] = [kCTFontAttributeName: font, kCTForegroundColorAttributeName: color, kCTKernAttributeName: tracking * size]
        return CTLineCreateWithAttributedString(CFAttributedStringCreate(nil, s as CFString, attrs as CFDictionary))
    }

    /// The canvas is y-down, so glyphs are drawn with their own matrix flipped back.
    private static func draw(_ line: CTLine, _ ctx: CGContext, _ baseline: CGPoint) {
        ctx.saveGState()
        ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)
        ctx.textPosition = baseline
        CTLineDraw(line, ctx)
        ctx.restoreGState()
    }

    private static func cutLine(_ g: CutGuide, _ w: Double, _ h: Double, _ ink: NSColor) {
        let long = max(w, h)
        let p = NSBezierPath()
        if g.vertical {
            p.move(to: CGPoint(x: g.position * w, y: g.inset * h)); p.line(to: CGPoint(x: g.position * w, y: h - g.inset * h))
        } else {
            p.move(to: CGPoint(x: g.inset * w, y: g.position * h)); p.line(to: CGPoint(x: w - g.inset * w, y: g.position * h))
        }
        p.lineWidth = max(1, g.width * w)
        p.setLineDash([g.dash * long, g.gap * long], count: 2, phase: 0)
        ink.setStroke(); p.stroke()
    }

    /// Modules on whole dots, square in its box, on a white quiet zone — as on the tablet.
    private static func qr(_ ctx: CGContext, _ payload: String, _ box: CGRect) {
        guard let m = qrModules(payload) else { return }
        let n = m.count
        let side = min(box.width, box.height)
        let module = max(1, Int(side / Double(n + 2)))
        let drawn = module * (n + 2)
        let left = Int(box.midX) - drawn / 2, top = Int(box.midY) - drawn / 2
        ctx.setShouldAntialias(false)
        NSColor.white.setFill()
        NSRect(x: left, y: top, width: drawn, height: drawn).fill()
        NSColor.black.setFill()
        for y in 0..<n { for x in 0..<n where m[y][x] {
            NSRect(x: left + (x + 1) * module, y: top + (y + 1) * module, width: module, height: module).fill()
        } }
        ctx.setShouldAntialias(true)
    }

    /// The code's squares, without the generator's own quiet zone.
    static func qrModules(_ payload: String) -> [[Bool]]? {
        let f = CIFilter.qrCodeGenerator()
        f.message = Data(payload.utf8)
        f.correctionLevel = "M"
        guard let out = f.outputImage,
              let cg = CIContext().createCGImage(out, from: out.extent) else { return nil }
        let w = cg.width, h = cg.height
        guard let px = pixels(cg) else { return nil }
        var grid = (0..<h).map { y in (0..<w).map { x in px[(y * w + x) * 4] < 128 } }
        // Trim the white margin the generator adds.
        while let first = grid.first, !first.contains(true) { grid.removeFirst() }
        while let last = grid.last, !last.contains(true) { grid.removeLast() }
        guard let firstCol = (0..<w).first(where: { c in grid.contains { $0[c] } }),
              let lastCol = (0..<w).last(where: { c in grid.contains { $0[c] } }) else { return nil }
        return grid.map { Array($0[firstCol...lastCol]) }
    }

    // MARK: - Helpers

    static func resolve(_ text: String, _ job: RenderJob, _ index: Int, _ of: Int) -> String {
        func fmt(_ f: String) -> String {
            let d = DateFormatter(); d.locale = Locale(identifier: "en_US_POSIX"); d.dateFormat = f
            return d.string(from: job.date)
        }
        return text
            .replacingOccurrences(of: "{TITLE}", with: job.title)
            .replacingOccurrences(of: "{FOOTER}", with: job.footer)
            .replacingOccurrences(of: "{DATE}", with: fmt("dd.MM.yyyy"))
            .replacingOccurrences(of: "{TIME}", with: fmt("HH:mm"))
            .replacingOccurrences(of: "{DAY}", with: fmt("EEE"))
            .replacingOccurrences(of: "{N}", with: "\(index + 1)")
            .replacingOccurrences(of: "{OF}", with: "\(of)")
            .uppercased()
    }

    private static func turn(_ ctx: CGContext, _ deg: Double, _ r: CGRect) {
        guard deg != 0 else { return }
        ctx.translateBy(x: r.midX, y: r.midY)
        ctx.rotate(by: deg * .pi / 180)
        ctx.translateBy(x: -r.midX, y: -r.midY)
    }

    static func context(_ w: Int, _ h: Int) -> CGContext? {
        CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                  space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
    }

    static func color(_ hex: String) -> NSColor {
        var s = hex.trimmingCharacters(in: .whitespaces)
        if s.hasPrefix("#") { s.removeFirst() }
        guard s.count == 6, let v = UInt32(s, radix: 16) else { return .white }
        return NSColor(srgbRed: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255, alpha: 1)
    }

    private static func luminance(_ c: NSColor) -> Double {
        let r = c.usingColorSpace(.sRGB) ?? c
        return 0.299 * r.redComponent + 0.587 * r.greenComponent + 0.114 * r.blueComponent
    }

    /// A grey sitter with the shot's number, so a layout reads before anyone has stood in it.
    private static func placeholder(_ w: Int, _ h: Int, _ i: Int) -> CGImage? {
        guard let ctx = context(w, h) else { return nil }
        ctx.translateBy(x: 0, y: CGFloat(h)); ctx.scaleBy(x: 1, y: -1)
        let ns = NSGraphicsContext(cgContext: ctx, flipped: true)
        NSGraphicsContext.saveGraphicsState(); NSGraphicsContext.current = ns
        defer { NSGraphicsContext.restoreGraphicsState() }
        let tone = Double(205 - (i % 4) * 14) / 255
        NSColor(white: tone, alpha: 1).setFill()
        NSRect(x: 0, y: 0, width: w, height: h).fill()
        NSColor(white: 60 / 255, alpha: 1).setFill()
        let unit = Double(min(w, h)) / 10
        let cx = Double(w) / 2
        NSBezierPath(ovalIn: NSRect(x: cx - unit * 1.9, y: Double(h) * 0.42 - unit * 1.9, width: unit * 3.8, height: unit * 3.8)).fill()
        NSBezierPath(roundedRect: NSRect(x: cx - unit * 3.6, y: Double(h) * 0.42 + unit * 2.3, width: unit * 7.2, height: Double(h)),
                     xRadius: unit * 2.4, yRadius: unit * 2.4).fill()
        draw(ctLine("\(i + 1)", "Menlo-Bold", unit * 1.6, 0, NSColor.white.cgColor), ctx, CGPoint(x: unit * 0.6, y: unit * 2))
        return ctx.makeImage()
    }

    private static func flatten(_ img: NSImage, _ w: Int, _ h: Int) -> CGImage? {
        guard w > 0, h > 0, let ctx = context(w, h) else { return nil }
        ctx.setFillColor(NSColor.white.cgColor); ctx.fill(CGRect(x: 0, y: 0, width: w, height: h))
        let ns = NSGraphicsContext(cgContext: ctx, flipped: false)
        NSGraphicsContext.saveGraphicsState(); NSGraphicsContext.current = ns
        img.draw(in: NSRect(x: 0, y: 0, width: w, height: h))
        NSGraphicsContext.restoreGraphicsState()
        return ctx.makeImage()
    }

    private static func invert(_ img: NSImage) -> NSImage? {
        guard let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return nil }
        let f = CIFilter.colorInvert()
        f.inputImage = CIImage(cgImage: cg)
        guard let out = f.outputImage, let res = CIContext().createCGImage(out, from: out.extent) else { return nil }
        return NSImage(cgImage: res, size: img.size)
    }

    static func pixels(_ img: CGImage) -> [UInt8]? {
        let w = img.width, h = img.height
        var buf = [UInt8](repeating: 0, count: w * h * 4)
        guard let ctx = CGContext(data: &buf, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        ctx.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
        return buf
    }

    private static func image(from buf: [UInt8], _ w: Int, _ h: Int) -> CGImage? {
        var copy = buf
        guard let ctx = CGContext(data: &copy, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
        return ctx.makeImage()
    }

    /// Thermal.ditherPhoto, line for line: grey, stretched, lightened, sharpened, Atkinson.
    static func dither(_ img: CGImage, brightness: Int) -> CGImage? {
        let w = img.width, h = img.height
        guard var px = pixels(img) else { return nil }
        var lum = [Float](repeating: 0, count: w * h)
        var hist = [Int](repeating: 0, count: 256)
        for i in 0..<(w * h) {
            let l = 0.299 * Float(px[i * 4]) + 0.587 * Float(px[i * 4 + 1]) + 0.114 * Float(px[i * 4 + 2])
            lum[i] = l
            hist[min(255, max(0, Int(l)))] += 1
        }
        func pct(_ p: Float) -> Float {
            let target = Float(w * h) * p
            var acc = 0
            for v in 0..<256 { acc += hist[v]; if Float(acc) >= target { return Float(v) } }
            return 255
        }
        var lo = pct(0.01), hi = pct(0.99)
        if hi - lo < 24 { lo = 0; hi = 255 }
        let gamma = min(max(0.78 - Float(brightness) * 0.09, 0.35), 1.6)
        for i in 0..<lum.count { lum[i] = 255 * pow(min(max((lum[i] - lo) / (hi - lo), 0), 1), gamma) }
        var g = lum
        for y in 0..<h { for x in 0..<w {
            let i = y * w + x, v = lum[i]
            let n = (x > 0 ? lum[i - 1] : v) + (x < w - 1 ? lum[i + 1] : v) + (y > 0 ? lum[i - w] : v) + (y < h - 1 ? lum[i + w] : v)
            g[i] = min(max(v + 0.6 * (v - n / 4), 0), 255)
        } }
        func add(_ x: Int, _ y: Int, _ e: Float) { if x >= 0 && x < w && y < h { g[y * w + x] += e } }
        for y in 0..<h { for x in 0..<w {
            let i = y * w + x, old = g[i], new: Float = old < 128 ? 0 : 255
            g[i] = new
            let e = (old - new) / 8
            add(x + 1, y, e); add(x + 2, y, e); add(x - 1, y + 1, e); add(x, y + 1, e); add(x + 1, y + 1, e); add(x, y + 2, e)
        } }
        for i in 0..<(w * h) {
            let v: UInt8 = g[i] < 128 ? 0 : 255
            px[i * 4] = v; px[i * 4 + 1] = v; px[i * 4 + 2] = v; px[i * 4 + 3] = 255
        }
        return image(from: px, w, h)
    }

    /// Snaps antialiased text and lines to pure black and white.
    static func threshold(_ img: CGImage) -> CGImage? {
        let w = img.width, h = img.height
        guard var px = pixels(img) else { return nil }
        for i in 0..<(w * h) {
            let l = (Int(px[i * 4]) * 299 + Int(px[i * 4 + 1]) * 587 + Int(px[i * 4 + 2]) * 114) / 1000
            let v: UInt8 = l < 128 ? 0 : 255
            px[i * 4] = v; px[i * 4 + 1] = v; px[i * 4 + 2] = v; px[i * 4 + 3] = 255
        }
        return image(from: px, w, h)
    }
}
