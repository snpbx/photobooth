import AppKit
import SwiftUI

// MARK: - Window

struct ContentView: View {
    @EnvironmentObject var studio: Studio
    @State private var showLog = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text("SNAPBOX LAYOUT STUDIO").font(.system(size: 13, weight: .bold, design: .monospaced)).tracking(2)
                Text(studio.status).font(.system(size: 11)).foregroundStyle(.secondary).lineLimit(1)
                Spacer()
                if studio.building { ProgressView().controlSize(.small) }
                Button(studio.dirty ? "Save ●" : "Saved") { studio.save() }.disabled(!studio.dirty)
                Button("Build APK") { studio.buildAPK(); showLog = true }.disabled(studio.building)
                Button("Build & Install on Tablet") { studio.buildAPK(thenInstall: true); showLog = true }.disabled(studio.building)
                Button("Show APK") { studio.revealAPK() }
                Button(showLog ? "Hide Log" : "Log") { showLog.toggle() }
            }
            .padding(.horizontal, 14).padding(.vertical, 9)
            .background(Color(white: 0.09))
            Divider()
            HStack(spacing: 0) {
                LibraryView().frame(width: 230)
                Divider()
                CanvasView().frame(maxWidth: .infinity, maxHeight: .infinity)
                Divider()
                InspectorView().frame(width: 330)
            }
            if showLog {
                Divider()
                ScrollViewReader { proxy in
                    ScrollView {
                        Text(studio.log.isEmpty ? "Nothing built yet." : studio.log)
                            .font(.system(size: 10, design: .monospaced)).textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading).padding(8).id("end")
                    }
                    .onChange(of: studio.log) { proxy.scrollTo("end", anchor: .bottom) }
                }
                .frame(height: 170).background(Color.black)
            }
        }
        .background(Color(white: 0.06))
    }
}

// MARK: - Library

struct LibraryView: View {
    @EnvironmentObject var studio: Studio
    @State private var thumbs: [String: CGImage] = [:]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("LAYOUTS").font(.system(size: 11, weight: .bold, design: .monospaced)).foregroundStyle(.orange)
                .padding(12)
            ScrollView {
                VStack(spacing: 6) {
                    ForEach(studio.templates) { t in row(t) }
                }.padding(.horizontal, 8)
            }
            Divider()
            VStack(alignment: .leading, spacing: 6) {
                Button("+ New 4×6 waybill") { studio.add(.WAYBILL) }
                Button("+ New 50×40 sticker") { studio.add(.STICKER) }
                Button("Restore missing defaults") { studio.restoreDefaults() }
            }
            .buttonStyle(.link).padding(12)
        }
        .task(id: studio.templates) {
            try? await Task.sleep(nanoseconds: 250_000_000)
            for t in studio.templates {
                let job = studio.job(for: t, thermal: true)
                let img = await Task.detached { LabelRenderer.strip(t, job: job) }.value
                thumbs[t.id] = img
            }
        }
    }

    private func row(_ t: PrintTemplate) -> some View {
        let selected = studio.selectedID == t.id
        return HStack(spacing: 10) {
            Group {
                if let img = thumbs[t.id] {
                    Image(decorative: img, scale: 1).resizable().interpolation(.medium).aspectRatio(contentMode: .fit)
                } else { Color.white }
            }
            .frame(width: 46, height: 58)
            VStack(alignment: .leading, spacing: 2) {
                Text(t.name).font(.system(size: 12, weight: .bold, design: .monospaced)).lineLimit(1)
                    .foregroundStyle(t.offered ? .primary : .secondary)
                Text("\(t.sizeLabel) · \(t.shots) shot\(t.shots == 1 ? "" : "s")").font(.system(size: 10)).foregroundStyle(.orange)
                Text(t.offered ? "Offered to guests" : "Hidden").font(.system(size: 10)).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        .padding(6)
        .background(RoundedRectangle(cornerRadius: 6).fill(selected ? Color.orange.opacity(0.18) : Color.white.opacity(0.03)))
        .contentShape(Rectangle())
        .onTapGesture { studio.selectedID = t.id; studio.itemID = nil }
        .contextMenu {
            Button(t.offered ? "Hide from guests" : "Offer to guests") {
                if let i = studio.templates.firstIndex(where: { $0.id == t.id }) { studio.templates[i].offered.toggle(); studio.dirty = true }
            }
            Button("Move up") { studio.move(t.id, by: -1) }
            Button("Move down") { studio.move(t.id, by: 1) }
            Button("Duplicate") { studio.duplicate(t.id) }
            Divider()
            Button("Delete", role: .destructive) { studio.delete(t.id) }
        }
    }
}

// MARK: - Canvas

private enum DragMode { case none, move, resize, rotate }

private struct DragInfo {
    var mode: DragMode
    var id: String?
    var start: NormRect
}

private struct RenderKey: Hashable {
    let t: PrintTemplate
    let thermal: Bool
    let index: Int
    let title: String
    let footer: String
}

struct CanvasView: View {
    @EnvironmentObject var studio: Studio
    @State private var image: CGImage?
    @State private var labelIndex = 0
    @State private var showGrid = true
    @State private var snapping = true
    @State private var divisions = 12
    @State private var drag: DragInfo?
    @FocusState private var focused: Bool

    private let handle: CGFloat = 12
    private let lift: CGFloat = 30

    var body: some View {
        if let t = studio.selected {
            VStack(spacing: 0) {
                HStack(spacing: 14) {
                    Picker("", selection: $studio.thermal) {
                        Text("Thermal print").tag(true)
                        Text("Colour copy").tag(false)
                    }.pickerStyle(.segmented).frame(width: 230)
                    Toggle("Grid", isOn: $showGrid)
                    Toggle("Snap", isOn: $snapping)
                    Picker("Squares", selection: $divisions) { ForEach([8, 12, 16, 24], id: \.self) { Text("\($0)").tag($0) } }
                        .frame(width: 120)
                    if t.labelsPerRun > 1 {
                        Stepper("Label \(labelIndex + 1) of \(t.labelsPerRun)", value: $labelIndex, in: 0...(t.labelsPerRun - 1))
                    }
                    Spacer()
                    Text("\(Int(t.paper.widthMm)) × \(Int(t.paper.heightMm)) mm · \(t.paper.widthDots) × \(t.paper.heightDots) dots")
                        .font(.system(size: 11, design: .monospaced)).foregroundStyle(.secondary)
                }
                .toggleStyle(.checkbox).padding(10)
                GeometryReader { geo in
                    let ratio = t.paper.widthMm / t.paper.heightMm
                    let maxW = geo.size.width - 60, maxH = geo.size.height - 60
                    let w = min(maxW, maxH * ratio), h = w / ratio
                    ZStack(alignment: .topLeading) {
                        if let image { Image(decorative: image, scale: 1).resizable().interpolation(.medium) } else { Color.white }
                        Canvas { ctx, size in drawGuides(ctx, size, t) }
                            .contentShape(Rectangle())
                            .gesture(dragGesture(CGSize(width: w, height: h)))
                    }
                    .frame(width: w, height: h)
                    .shadow(radius: 14)
                    .position(x: geo.size.width / 2, y: geo.size.height / 2)
                }
                .background(Color.black)
            }
            .focusable().focused($focused).focusEffectDisabled()
            .onKeyPress(phases: .down) { press in nudge(press) }
            .onAppear { focused = true }
            .task(id: RenderKey(t: t, thermal: studio.thermal, index: min(labelIndex, t.labelsPerRun - 1),
                                title: studio.defaults.eventTitle, footer: studio.defaults.footer)) {
                try? await Task.sleep(nanoseconds: 40_000_000)
                let idx = min(labelIndex, t.labelsPerRun - 1)
                let job = studio.job(for: t, thermal: studio.thermal)
                image = await Task.detached { LabelRenderer.label(t, index: idx, job: job) }.value
            }
        } else {
            Text("Choose or create a layout").foregroundStyle(.secondary).frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func drawGuides(_ ctx: GraphicsContext, _ size: CGSize, _ t: PrintTemplate) {
        if showGrid {
            let short = min(t.paper.widthMm, t.paper.heightMm)
            let cols = max(1, Int((Double(divisions) * t.paper.widthMm / short).rounded()))
            let rows = max(1, Int((Double(divisions) * t.paper.heightMm / short).rounded()))
            var p = Path()
            for i in 1..<cols { let x = size.width * CGFloat(i) / CGFloat(cols); p.move(to: .init(x: x, y: 0)); p.addLine(to: .init(x: x, y: size.height)) }
            for i in 1..<rows { let y = size.height * CGFloat(i) / CGFloat(rows); p.move(to: .init(x: 0, y: y)); p.addLine(to: .init(x: size.width, y: y)) }
            ctx.stroke(p, with: .color(.cyan.opacity(0.18)), lineWidth: 1)
            var mid = Path()
            mid.move(to: .init(x: size.width / 2, y: 0)); mid.addLine(to: .init(x: size.width / 2, y: size.height))
            mid.move(to: .init(x: 0, y: size.height / 2)); mid.addLine(to: .init(x: size.width, y: size.height / 2))
            ctx.stroke(mid, with: .color(.pink.opacity(0.3)), lineWidth: 1)
        }
        for id in t.allIDs {
            guard let r = t.rect(of: id) else { continue }
            let box = CGRect(x: r.x * size.width, y: r.y * size.height, width: r.w * size.width, height: r.h * size.height)
            let selected = id == studio.itemID
            var c = ctx
            c.translateBy(x: box.midX, y: box.midY)
            c.rotate(by: .degrees(t.rotation(of: id)))
            c.translateBy(x: -box.midX, y: -box.midY)
            c.stroke(Path(box), with: .color(selected ? .orange : .cyan.opacity(0.55)),
                     style: StrokeStyle(lineWidth: selected ? 2 : 1, dash: selected ? [] : [5, 4]))
            if selected {
                c.fill(Path(CGRect(x: box.maxX - handle / 2, y: box.maxY - handle / 2, width: handle, height: handle)), with: .color(.orange))
                if t.kind(of: id) != .qr {
                    var stem = Path(); stem.move(to: .init(x: box.midX, y: box.minY)); stem.addLine(to: .init(x: box.midX, y: box.minY - lift))
                    c.stroke(stem, with: .color(.orange), lineWidth: 1.5)
                    c.fill(Path(ellipseIn: CGRect(x: box.midX - handle / 2, y: box.minY - lift - handle / 2, width: handle, height: handle)), with: .color(.orange))
                }
            }
        }
    }

    private func dragGesture(_ size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { v in
                guard let t = studio.selected else { return }
                if drag == nil { drag = begin(at: v.startLocation, t, size) }
                guard let d = drag, let id = d.id, d.mode != .none else { return }
                let tr = v.translation
                var n = t
                switch d.mode {
                case .move:
                    var r = NormRect(x: d.start.x + tr.width / size.width, y: d.start.y + tr.height / size.height, w: d.start.w, h: d.start.h).clamped()
                    if snapping { r = Snap.moved(t, r, id, divisions) }
                    n.setRect(r, of: id)
                case .resize:
                    let u = unrotate(CGPoint(x: tr.width, y: tr.height), around: .zero, by: t.rotation(of: id))
                    var r = NormRect(x: d.start.x, y: d.start.y, w: d.start.w + u.x / size.width, h: d.start.h + u.y / size.height).clamped()
                    if snapping { r = Snap.resized(t, r, id, divisions) }
                    n.setRect(r, of: id)
                case .rotate:
                    let c = CGPoint(x: (d.start.x + d.start.w / 2) * size.width, y: (d.start.y + d.start.h / 2) * size.height)
                    var deg = normalisedAngle(atan2(v.location.y - c.y, v.location.x - c.x) * 180 / .pi + 90)
                    if snapping { let q = (deg / 15).rounded() * 15; if abs(q - deg) < 4 { deg = normalisedAngle(q) } }
                    n.setRotation(deg, of: id)
                case .none: break
                }
                studio.selected = n
            }
            .onEnded { _ in drag = nil }
    }

    private func begin(at p: CGPoint, _ t: PrintTemplate, _ size: CGSize) -> DragInfo {
        if let id = studio.itemID, let r = t.rect(of: id) {
            let box = CGRect(x: r.x * size.width, y: r.y * size.height, width: r.w * size.width, height: r.h * size.height)
            let local = unrotate(p, around: CGPoint(x: box.midX, y: box.midY), by: t.rotation(of: id))
            if hypot(local.x - box.maxX, local.y - box.maxY) < handle * 1.5 { return DragInfo(mode: .resize, id: id, start: r) }
            if t.kind(of: id) != .qr, hypot(local.x - box.midX, local.y - (box.minY - lift)) < handle * 1.5 {
                return DragInfo(mode: .rotate, id: id, start: r)
            }
        }
        let hit = t.hitTest(p, size)
        studio.itemID = hit
        return DragInfo(mode: hit == nil ? .none : .move, id: hit, start: hit.flatMap { t.rect(of: $0) } ?? NormRect())
    }

    /// Arrow keys nudge the selection by half a millimetre, ten with Shift; Delete removes it.
    private func nudge(_ press: KeyPress) -> KeyPress.Result {
        guard var t = studio.selected, let id = studio.itemID, let r = t.rect(of: id) else { return .ignored }
        let step = press.modifiers.contains(.shift) ? 5.0 : 0.5
        let dx = step / t.paper.widthMm, dy = step / t.paper.heightMm
        var n = r
        switch press.key {
        case .leftArrow: n.x -= dx
        case .rightArrow: n.x += dx
        case .upArrow: n.y -= dy
        case .downArrow: n.y += dy
        case .delete, .deleteForward:
            t.remove(id); studio.selected = t; studio.itemID = nil; return .handled
        default: return .ignored
        }
        t.setRect(n.clamped(), of: id)
        studio.selected = t
        return .handled
    }
}

func unrotate(_ p: CGPoint, around c: CGPoint, by deg: Double) -> CGPoint {
    guard deg != 0 else { return p }
    let a = -deg * .pi / 180
    let dx = p.x - c.x, dy = p.y - c.y
    return CGPoint(x: c.x + dx * cos(a) - dy * sin(a), y: c.y + dx * sin(a) + dy * cos(a))
}

// MARK: - Template arithmetic

enum ItemKind { case slot, overlay, text, qr }

extension PrintTemplate {
    /// Bottom to top: artwork behind, photographs, artwork in front, text, codes.
    var allIDs: [String] {
        overlays.filter(\.behindPhotos).map(\.id) + slots.map(\.id) + overlays.filter { !$0.behindPhotos }.map(\.id)
            + texts.map(\.id) + qrBoxes.map(\.id)
    }

    func kind(of id: String) -> ItemKind? {
        if slots.contains(where: { $0.id == id }) { return .slot }
        if overlays.contains(where: { $0.id == id }) { return .overlay }
        if texts.contains(where: { $0.id == id }) { return .text }
        if qrBoxes.contains(where: { $0.id == id }) { return .qr }
        return nil
    }

    func rect(of id: String) -> NormRect? {
        slots.first { $0.id == id }?.rect ?? overlays.first { $0.id == id }?.rect
            ?? texts.first { $0.id == id }?.rect ?? qrBoxes.first { $0.id == id }?.rect
    }

    func rotation(of id: String) -> Double {
        slots.first { $0.id == id }?.rotation ?? overlays.first { $0.id == id }?.rotation ?? texts.first { $0.id == id }?.rotation ?? 0
    }

    mutating func setRect(_ r: NormRect, of id: String) {
        if let i = slots.firstIndex(where: { $0.id == id }) { slots[i].rect = r }
        if let i = overlays.firstIndex(where: { $0.id == id }) { overlays[i].rect = r }
        if let i = texts.firstIndex(where: { $0.id == id }) { texts[i].rect = r }
        if let i = qrBoxes.firstIndex(where: { $0.id == id }) { qrBoxes[i].rect = r }
    }

    mutating func setRotation(_ deg: Double, of id: String) {
        let d = normalisedAngle(deg)
        if let i = slots.firstIndex(where: { $0.id == id }) { slots[i].rotation = d }
        if let i = overlays.firstIndex(where: { $0.id == id }) { overlays[i].rotation = d }
        if let i = texts.firstIndex(where: { $0.id == id }) { texts[i].rotation = d }
    }

    mutating func remove(_ id: String) {
        slots.removeAll { $0.id == id }; overlays.removeAll { $0.id == id }
        texts.removeAll { $0.id == id }; qrBoxes.removeAll { $0.id == id }
    }

    mutating func duplicate(_ id: String) -> String {
        let n = UUID().uuidString
        func moved(_ r: NormRect) -> NormRect { NormRect(x: r.x + 0.03, y: r.y + 0.03, w: r.w, h: r.h).clamped() }
        if var s = slots.first(where: { $0.id == id }) { s.id = n; s.rect = moved(s.rect); slots.append(s) }
        if var o = overlays.first(where: { $0.id == id }) { o.id = n; o.rect = moved(o.rect); overlays.append(o) }
        if var x = texts.first(where: { $0.id == id }) { x.id = n; x.rect = moved(x.rect); texts.append(x) }
        if var q = qrBoxes.first(where: { $0.id == id }) { q.id = n; q.rect = moved(q.rect); qrBoxes.append(q) }
        return n
    }

    func hitTest(_ p: CGPoint, _ size: CGSize) -> String? {
        for id in allIDs.reversed() {
            guard let r = rect(of: id) else { continue }
            let box = CGRect(x: r.x * size.width, y: r.y * size.height, width: r.w * size.width, height: r.h * size.height)
            let local = unrotate(p, around: CGPoint(x: box.midX, y: box.midY), by: rotation(of: id))
            let slack = max(0, (10 - box.height) / 2)
            if box.insetBy(dx: 0, dy: -slack).contains(local) { return id }
        }
        return nil
    }
}

/// Within a hair of a line, take the line: the grid, the label's edges and
/// middle, and the edges and centres of everything else on it.
enum Snap {
    static let tolerance = 0.008

    static func lines(_ t: PrintTemplate, across: Bool, excluding id: String, _ divisions: Int) -> [Double] {
        var out: [Double] = [0, 0.5, 1]
        let short = min(t.paper.widthMm, t.paper.heightMm)
        let count = max(1, Int((Double(divisions) * (across ? t.paper.widthMm : t.paper.heightMm) / short).rounded()))
        out += (0...count).map { Double($0) / Double(count) }
        for other in t.allIDs where other != id {
            guard let r = t.rect(of: other) else { continue }
            out += across ? [r.x, r.x + r.w / 2, r.right] : [r.y, r.y + r.h / 2, r.bottom]
        }
        if let c = t.cutGuide, c.vertical == across { out.append(c.position) }
        return out
    }

    static func nearest(_ v: Double, _ lines: [Double]) -> Double? {
        var best: Double?, gap = tolerance
        for l in lines where abs(l - v) <= gap { gap = abs(l - v); best = l }
        return best
    }

    static func moved(_ t: PrintTemplate, _ r: NormRect, _ id: String, _ divisions: Int) -> NormRect {
        func delta(_ edges: [Double], _ lines: [Double]) -> Double {
            var d = 0.0, gap = Double.greatestFiniteMagnitude
            for e in edges { if let l = nearest(e, lines), abs(l - e) < gap { gap = abs(l - e); d = l - e } }
            return d
        }
        var n = r
        n.x += delta([r.x, r.x + r.w / 2, r.right], lines(t, across: true, excluding: id, divisions))
        n.y += delta([r.y, r.y + r.h / 2, r.bottom], lines(t, across: false, excluding: id, divisions))
        return n.clamped()
    }

    static func resized(_ t: PrintTemplate, _ r: NormRect, _ id: String, _ divisions: Int) -> NormRect {
        var n = r
        if let l = nearest(r.right, lines(t, across: true, excluding: id, divisions)) { n.w = max(0.01, l - r.x) }
        if let l = nearest(r.bottom, lines(t, across: false, excluding: id, divisions)) { n.h = max(0.003, l - r.y) }
        return n.clamped()
    }
}
