import AppKit
import SwiftUI

struct InspectorView: View {
    @EnvironmentObject var studio: Studio
    @State private var tab = 0

    var body: some View {
        VStack(spacing: 0) {
            Picker("", selection: $tab) {
                Text("Layout").tag(0)
                Text("Tablet settings").tag(1)
            }
            .pickerStyle(.segmented).padding(10)
            Divider()
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if tab == 0 {
                        if studio.selected != nil { LayoutInspector(t: binding) } else { Text("No layout selected").foregroundStyle(.secondary) }
                    } else {
                        TabletSettingsView()
                    }
                }
                .padding(14)
            }
        }
        .background(Color(white: 0.08))
    }

    private var binding: Binding<PrintTemplate> {
        Binding(get: { studio.selected ?? PrintTemplate() }, set: { studio.selected = $0 })
    }
}

// MARK: - Layout

private struct LayoutInspector: View {
    @EnvironmentObject var studio: Studio
    @Binding var t: PrintTemplate

    var body: some View {
        Card("LAYOUT") {
            Row("Name") { TextField("", text: $t.name).textFieldStyle(.roundedBorder) }
            Row("Paper") { Text(t.paper.label).font(.system(size: 12, design: .monospaced)) }
            Toggle("Offered to guests", isOn: $t.offered)
            Row("Labels in a run") { Stepper("\(t.labelsPerRun)", value: $t.labelsPerRun, in: 1...8) }
            if t.labelsPerRun > 1 {
                Toggle("Code on the last label only", isOn: $t.qrOnLastLabelOnly)
                Note("Each label takes the next photographs — \(t.shots) shots in all. Off the roll they read as a strip.")
            }
            Row("Background") {
                Picker("", selection: $t.backgroundHex) { Text("White").tag("#FFFFFF"); Text("Black").tag("#000000") }
                    .pickerStyle(.segmented).labelsHidden()
            }
            Toggle("Border", isOn: $t.border.enabled)
            if t.border.enabled {
                Percent("Thickness", $t.border.width, 0.002...0.08)
                Percent("Inset", $t.border.inset, 0...0.15)
                Percent("Corners", $t.border.cornerRadius, 0...0.12)
            }
            Note("\(t.slots.count) slot(s) · \(t.shots) photo(s) per session")
        }

        Card("ADD") {
            HStack {
                Button("Photo slot") {
                    let s = TemplateSlot(rect: .centred(0.4, 0.3), photoIndex: t.perLabel)
                    t.slots.append(s); studio.itemID = s.id
                }
                Button("Image…") {
                    guard let (file, ratio) = studio.importImage() else { return }
                    let w = 0.4, h = min(max(w * ratio * t.paper.widthMm / t.paper.heightMm, 0.03), 0.9)
                    let o = TemplateOverlay(file: file, rect: .centred(w, h))
                    t.overlays.append(o); studio.itemID = o.id
                }
                Button("Text") { let x = TemplateText(rect: .centred(0.7, 0.07)); t.texts.append(x); studio.itemID = x.id }
            }
            HStack {
                Button("Black bar") {
                    let o = TemplateOverlay(file: ruleFile, rect: .centred(0.8, 0.006)); t.overlays.append(o); studio.itemID = o.id
                }
                Button(t.qrBoxes.isEmpty ? "QR code" : "Another QR") {
                    let side = 0.2
                    let q = TemplateQR(rect: NormRect(x: 0.7, y: 0.78, w: side, h: side * t.paper.widthMm / t.paper.heightMm).clamped())
                    t.qrBoxes.append(q); studio.itemID = q.id
                }
                Button(t.cutGuide == nil ? "Cutting line" : "No cutting line") { t.cutGuide = t.cutGuide == nil ? CutGuide() : nil }
            }
        }

        if let id = studio.itemID, let kind = t.kind(of: id) { SelectedCard(t: $t, id: id, kind: kind) }

        if t.cutGuide != nil {
            Card("CUTTING LINE") {
                Row("Direction") {
                    Picker("", selection: Binding(get: { t.cutGuide?.vertical ?? true }, set: { t.cutGuide?.vertical = $0 })) {
                        Text("Down").tag(true); Text("Across").tag(false)
                    }.pickerStyle(.segmented).labelsHidden()
                }
                Percent("Position", Binding(get: { t.cutGuide?.position ?? 0.5 }, set: { t.cutGuide?.position = $0 }), 0.05...0.95)
            }
        }

        Card("ON THE LABEL") {
            ForEach(t.allIDs, id: \.self) { id in
                HStack {
                    Text(name(id)).font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(studio.itemID == id ? .orange : .primary)
                    Spacer()
                    if let r = t.rect(of: id) {
                        Text(String(format: "%.1f × %.1f mm", r.w * t.paper.widthMm, r.h * t.paper.heightMm))
                            .font(.system(size: 10, design: .monospaced)).foregroundStyle(.secondary)
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture { studio.itemID = id }
            }
        }
    }

    private func name(_ id: String) -> String {
        switch t.kind(of: id) {
        case .slot: return "PHOTO \((t.slots.first { $0.id == id }?.photoIndex ?? 0) + 1)"
        case .overlay: return t.overlays.first { $0.id == id }?.file == ruleFile ? "BLACK BAR" : "IMAGE"
        case .text: return "TEXT · " + String((t.texts.first { $0.id == id }?.text ?? "").prefix(16))
        case .qr: return "QR CODE"
        case nil: return "?"
        }
    }
}

// MARK: - Selected item

private struct SelectedCard: View {
    @EnvironmentObject var studio: Studio
    @Binding var t: PrintTemplate
    let id: String
    let kind: ItemKind

    var body: some View {
        Card(title) {
            Place("Across", id: id, key: \.x, mm: t.paper.widthMm, t: $t)
            Place("Down", id: id, key: \.y, mm: t.paper.heightMm, t: $t)
            Place("Width", id: id, key: \.w, mm: t.paper.widthMm, t: $t)
            Place("Height", id: id, key: \.h, mm: t.paper.heightMm, t: $t)
            if kind != .qr {
                Row("Turn") {
                    HStack {
                        TextField("", value: Binding(get: { t.rotation(of: id) }, set: { t.setRotation($0, of: id) }),
                                  format: .number.precision(.fractionLength(0...1)))
                            .textFieldStyle(.roundedBorder).frame(width: 60)
                        Text("°")
                        Button("↺ 90") { t.setRotation(t.rotation(of: id) - 90, of: id) }
                        Button("↻ 90") { t.setRotation(t.rotation(of: id) + 90, of: id) }
                        Button("0") { t.setRotation(0, of: id) }
                    }
                }
            }
            Row("Centre") {
                HStack {
                    Button("Across") { if var r = t.rect(of: id) { r.x = (1 - r.w) / 2; t.setRect(r, of: id) } }
                    Button("Down") { if var r = t.rect(of: id) { r.y = (1 - r.h) / 2; t.setRect(r, of: id) } }
                }
            }
            switch kind {
            case .slot: slotControls
            case .overlay: overlayControls
            case .text: textControls
            case .qr: qrControls
            }
            HStack {
                Button("Duplicate") { studio.itemID = t.duplicate(id) }
                Button("Remove", role: .destructive) { t.remove(id); studio.itemID = nil }
            }
        }
    }

    private var title: String {
        switch kind { case .slot: "PHOTO SLOT"; case .overlay: "IMAGE"; case .text: "TEXT"; case .qr: "QR CODE" }
    }

    @ViewBuilder private var slotControls: some View {
        if let i = t.slots.firstIndex(where: { $0.id == id }) {
            Row("Shows photo") { Stepper("\(t.slots[i].photoIndex + 1)", value: Binding(get: { t.slots[i].photoIndex + 1 }, set: { t.slots[i].photoIndex = max(0, $0 - 1) }), in: 1...12) }
            Row("Fitting") {
                Picker("", selection: $t.slots[i].cropMode) { Text("Fill").tag(CropMode.FILL); Text("Fit").tag(CropMode.FIT) }
                    .pickerStyle(.segmented).labelsHidden()
            }
            Percent("Corners", $t.slots[i].cornerRadius, 0...0.5)
            Toggle("Outline", isOn: $t.slots[i].outline)
            Note("Two slots may show the same photograph — that is how a strip prints twice on one sheet.")
        }
    }

    @ViewBuilder private var overlayControls: some View {
        if let i = t.overlays.firstIndex(where: { $0.id == id }) {
            if t.overlays[i].file != ruleFile {
                Percent("Opacity", $t.overlays[i].opacity, 0.1...1)
                Toggle("Photo dots (dither it like a photograph)", isOn: $t.overlays[i].dither)
                Button("Replace image…") { if let (file, _) = studio.importImage() { t.overlays[i].file = file } }
            }
            Toggle("Behind the photographs", isOn: $t.overlays[i].behindPhotos)
            Toggle("Invert the colours", isOn: $t.overlays[i].inverted)
            HStack {
                Button("Bring forward") { if i < t.overlays.count - 1 { t.overlays.swapAt(i, i + 1) } }
                Button("Send back") { if i > 0 { t.overlays.swapAt(i, i - 1) } }
            }
        }
    }

    @ViewBuilder private var textControls: some View {
        if let i = t.texts.firstIndex(where: { $0.id == id }) {
            Row("Says") { TextField("", text: $t.texts[i].text).textFieldStyle(.roundedBorder) }
            HStack {
                ForEach(["{TITLE}", "{FOOTER}", "{DATE}", "{TIME}", "{N}/{OF}"], id: \.self) { tok in
                    Button(tok.trimmingCharacters(in: CharacterSet(charactersIn: "{}"))) {
                        t.texts[i].text = (t.texts[i].text + " " + tok).trimmingCharacters(in: .whitespaces)
                    }.controlSize(.small)
                }
            }
            Row("Face") {
                Picker("", selection: $t.texts[i].mono) { Text("Sans").tag(false); Text("Mono").tag(true) }.pickerStyle(.segmented).labelsHidden()
            }
            Toggle("Bold", isOn: $t.texts[i].bold)
            Toggle("White on black", isOn: $t.texts[i].inverted)
            Row("Align") {
                Picker("", selection: $t.texts[i].align) {
                    Text("Left").tag(TextAlign.LEFT); Text("Centre").tag(TextAlign.CENTRE); Text("Right").tag(TextAlign.RIGHT)
                }.pickerStyle(.segmented).labelsHidden()
            }
            Row("Spacing") { Slider(value: $t.texts[i].tracking, in: -0.05...0.5) }
            Note("The text fills the box's height and shrinks to fit its width. {TITLE} and {FOOTER} come from the tablet's settings.")
        }
    }

    @ViewBuilder private var qrControls: some View {
        if let r = t.rect(of: id) {
            let side = min(r.w * Double(t.paper.widthDots), r.h * Double(t.paper.heightDots))
            let n = (LabelRenderer.qrModules("https://snpbx.github.io/photos/t/abcdefghjk/")?.count ?? 33) + 2
            let dots = Int(side) / n
            Text(dots >= 3 ? "\(dots) dots a square — phones will read it"
                           : "\(dots) dot a square — too small to scan. Make it at least \(n * 3 / 8 + 1) mm.")
                .font(.system(size: 11)).foregroundStyle(dots >= 3 ? .green : .red)
            if t.qrBoxes.count > 1 {
                Button("Match the other side") {
                    let split = t.cutGuide.flatMap { $0.vertical ? $0.position : nil } ?? 0.5
                    if let other = t.qrBoxes.first(where: { $0.id != id }) {
                        var m = other.rect; m.x = min(max(2 * split - other.rect.right, 0), 1 - m.w); t.setRect(m, of: id)
                    }
                }
            }
        }
    }
}

/// One measurement in millimetres, typed or nudged by half a millimetre.
private struct Place: View {
    let label: String
    let id: String
    let key: WritableKeyPath<NormRect, Double>
    let mm: Double
    @Binding var t: PrintTemplate

    init(_ label: String, id: String, key: WritableKeyPath<NormRect, Double>, mm: Double, t: Binding<PrintTemplate>) {
        self.label = label; self.id = id; self.key = key; self.mm = mm; _t = t
    }

    var body: some View {
        let value = Binding<Double>(
            get: { (t.rect(of: id)?[keyPath: key] ?? 0) * mm },
            set: { v in
                guard var r = t.rect(of: id) else { return }
                r[keyPath: key] = v / mm
                t.setRect(r.clamped(), of: id)
            })
        Row(label) {
            HStack(spacing: 6) {
                TextField("", value: value, format: .number.precision(.fractionLength(0...1)))
                    .textFieldStyle(.roundedBorder).frame(width: 70).multilineTextAlignment(.trailing)
                Text("mm").font(.system(size: 11)).foregroundStyle(.secondary)
                Stepper("", value: value, step: 0.5).labelsHidden()
            }
        }
    }
}

// MARK: - Tablet settings

private struct TabletSettingsView: View {
    @EnvironmentObject var studio: Studio

    var body: some View {
        let d = Binding(get: { studio.defaults }, set: { studio.defaults = $0; studio.dirty = true })
        Card("ON THE PRINT") {
            Row("Title") { TextField("", text: d.eventTitle).textFieldStyle(.roundedBorder) }
            Row("Footer") { TextField("", text: d.footer).textFieldStyle(.roundedBorder) }
            Row("Start screen") { TextField("", text: d.tagline).textFieldStyle(.roundedBorder) }
            Note("Starting values on the tablet. Anything changed on the tablet itself is kept.")
        }
        Card("CLOUDINARY — SAME AS THE MAC BOOTH") {
            Row("Cloud name") { TextField("", text: d.cloudinaryCloud).textFieldStyle(.roundedBorder) }
            Row("Unsigned preset") { TextField("", text: d.cloudinaryPreset).textFieldStyle(.roundedBorder) }
            Row("Folder") { TextField("", text: d.cloudinaryFolder).textFieldStyle(.roundedBorder) }
            Note("The Mac booth uploads under booth/. The tablet's print, GIF and video go under \(studio.defaults.cloudinaryFolder)/<session>/, so the two never mix.")
            Toggle("Upload sessions", isOn: d.uploadEnabled)
            Toggle("Upload the separate photographs too", isOn: d.uploadOriginals)
        }
        Card("GITHUB PAGES — SAME SITE") {
            Row("Owner") { TextField("", text: d.pagesOwner).textFieldStyle(.roundedBorder) }
            Row("Repository") { TextField("", text: d.pagesRepo).textFieldStyle(.roundedBorder) }
            Row("Branch") { TextField("", text: d.pagesBranch).textFieldStyle(.roundedBorder) }
            Row("Site address") { TextField("", text: d.siteBase).textFieldStyle(.roundedBorder) }
            Row("Pages folder") { TextField("", text: d.pagesPath).textFieldStyle(.roundedBorder) }
            Row("Token") { SecureField("enter on the tablet", text: d.pagesToken).textFieldStyle(.roundedBorder) }
            Note("Guest pages go to \(studio.defaults.siteBase)/\(studio.defaults.pagesPath)/<session>/, beside the Mac booth's s/. The token is safer typed on the tablet: anything entered here is inside the APK file.")
            Row("Instagram") { TextField("", text: d.instagramHandle).textFieldStyle(.roundedBorder) }
            Row("Photos stay up") { Stepper("\(studio.defaults.retentionDays) days", value: d.retentionDays, in: 0...90) }
        }
        Card("GIF AND VIDEO") {
            Row("GIF frame") { Stepper(String(format: "%.1f s", studio.defaults.gifSeconds), value: d.gifSeconds, in: 0.3...3, step: 0.1) }
            Row("Video hold") { Stepper(String(format: "%.1f s", studio.defaults.videoHold), value: d.videoHold, in: 0.3...3, step: 0.1) }
        }
        Button("Copy gallery settings from the Mac booth") { studio.importFromMacBooth() }
    }
}

// MARK: - Furniture

private struct Card<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content
    init(_ title: String, @ViewBuilder content: () -> Content) { self.title = title; self.content = content() }

    var body: some View {
        VStack(alignment: .leading, spacing: 9) {
            Text(title).font(.system(size: 11, weight: .bold, design: .monospaced)).foregroundStyle(.orange)
            content
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 8).fill(Color.white.opacity(0.04)))
    }
}

private struct Row<Content: View>: View {
    let label: String
    @ViewBuilder let content: Content
    init(_ label: String, @ViewBuilder content: () -> Content) { self.label = label; self.content = content() }

    var body: some View {
        HStack {
            Text(label).font(.system(size: 12)).foregroundStyle(.secondary).frame(width: 100, alignment: .leading)
            content
        }
    }
}

private struct Percent: View {
    let label: String
    @Binding var value: Double
    let range: ClosedRange<Double>
    init(_ label: String, _ value: Binding<Double>, _ range: ClosedRange<Double>) { self.label = label; _value = value; self.range = range }

    var body: some View {
        Row(label) {
            Slider(value: $value, in: range)
            Text("\(Int(value * 100))%").font(.system(size: 11, design: .monospaced)).frame(width: 40, alignment: .trailing)
        }
    }
}

private struct Note: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text).font(.system(size: 11)).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
    }
}
