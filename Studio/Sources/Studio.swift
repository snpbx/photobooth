import AppKit
import SwiftUI

/// SnapBox Layout Studio: design the tablet's print layouts on the Mac, then
/// build them into the Android APK.
///
/// The layouts live in the Android project itself —
/// `Android/app/src/main/assets/layouts/` — as the same `templates.json` and
/// artwork the tablet reads. So what is designed here is versioned with the
/// code, built into the APK, and taken in by the tablet when it is installed.
@main
struct LayoutStudioApp: App {
    @StateObject private var studio = Studio()

    var body: some Scene {
        WindowGroup("SnapBox Layout Studio") {
            ContentView()
                .environmentObject(studio)
                .frame(minWidth: 1100, minHeight: 700)
                .preferredColorScheme(.dark)
        }
        .commands {
            CommandGroup(replacing: .saveItem) {
                Button("Save Layouts") { studio.save() }.keyboardShortcut("s")
            }
        }
    }
}

/// What the APK carries besides the layouts: the tablet's starting settings.
/// Read from the Mac booth's own settings, so the tablet uploads to the same
/// Cloudinary and the same site — in folders of its own.
struct TabletDefaults: Codable, Equatable {
    var eventTitle = "SNAPBOX"
    var footer = "#SNAPBOX PHOTOBOOTH"
    var tagline = "SAY CHEESE"
    var uploadEnabled = true
    var cloudinaryCloud = ""
    var cloudinaryPreset = ""
    var cloudinaryFolder = "booth-tablet"
    var pagesOwner = ""
    var pagesRepo = ""
    var pagesBranch = "main"
    var pagesToken = ""
    var siteBase = ""
    var pagesPath = "t"
    var siteTitle = "SnapBox"
    var instagramHandle = ""
    var retentionDays = 14
    var uploadOriginals = false
    var gifSeconds = 0.4
    var videoHold = 0.8
}

@MainActor
final class Studio: ObservableObject {
    @Published var templates: [PrintTemplate] = []
    @Published var selectedID: String?
    @Published var itemID: String?
    @Published var dirty = false
    @Published var defaults = TabletDefaults()
    @Published var log = ""
    @Published var building = false
    @Published var status = ""
    @Published var thermal = true

    let repo: URL
    var layoutsDir: URL { repo.appendingPathComponent("Android/app/src/main/assets/layouts") }
    var brandingDir: URL { layoutsDir.appendingPathComponent("branding") }
    private var artCache: [String: NSImage] = [:]

    init() {
        let baked = Bundle.main.object(forInfoDictionaryKey: "SnapBoxRepo") as? String
        repo = URL(fileURLWithPath: baked ?? FileManager.default.currentDirectoryPath)
        load()
        runCommandLine()
    }

    /**
     * `--save` writes the bundle as it stands; `--render <folder>` writes every
     * layout as the thermal print and the colour copy. For scripts and for
     * checking a library without opening the window.
     */
    private func runCommandLine() {
        let args = CommandLine.arguments
        if args.contains("--save") { save(); print(status); exit(0) }
        if let i = args.firstIndex(of: "--render"), i + 1 < args.count {
            let dir = URL(fileURLWithPath: args[i + 1])
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            for t in templates {
                for thermal in [true, false] {
                    guard let img = LabelRenderer.strip(t, job: job(for: t, thermal: thermal)) else { continue }
                    let rep = NSBitmapImageRep(cgImage: img)
                    let name = t.name.replacingOccurrences(of: " ", with: "-").lowercased() + (thermal ? "-thermal" : "-colour") + ".png"
                    try? rep.representation(using: .png, properties: [:])?.write(to: dir.appendingPathComponent(name))
                }
            }
            print("Rendered \(templates.count) layouts to \(dir.path)")
            exit(0)
        }
    }

    var selected: PrintTemplate? {
        get { templates.first { $0.id == selectedID } }
        set {
            guard let n = newValue, let i = templates.firstIndex(where: { $0.id == n.id }) else { return }
            if templates[i] != n { templates[i] = n; dirty = true }
        }
    }

    // MARK: - Files

    func load() {
        try? FileManager.default.createDirectory(at: brandingDir, withIntermediateDirectories: true)
        let file = layoutsDir.appendingPathComponent("templates.json")
        if let data = try? Data(contentsOf: file), let list = try? JSONDecoder().decode([PrintTemplate].self, from: data), !list.isEmpty {
            templates = list
        } else {
            templates = Defaults.all()
            dirty = true
        }
        let boothFile = layoutsDir.appendingPathComponent("booth.json")
        if let data = try? Data(contentsOf: boothFile), let d = try? JSONDecoder().decode(TabletDefaults.self, from: data) {
            defaults = d
        } else {
            importFromMacBooth()
        }
        selectedID = templates.first?.id
    }

    func save() {
        let enc = JSONEncoder()
        enc.outputFormatting = [.prettyPrinted, .sortedKeys]
        do {
            try FileManager.default.createDirectory(at: layoutsDir, withIntermediateDirectories: true)
            try enc.encode(templates).write(to: layoutsDir.appendingPathComponent("templates.json"), options: .atomic)
            try enc.encode(defaults).write(to: layoutsDir.appendingPathComponent("booth.json"), options: .atomic)
            dirty = false
            status = "Saved \(templates.count) layouts"
        } catch {
            status = "Could not save: \(error.localizedDescription)"
        }
    }

    /// The Mac booth's own gallery settings: same Cloudinary, same site.
    func importFromMacBooth() {
        let url = FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/Application Support/Photobooth/settings.json")
        guard let data = try? Data(contentsOf: url),
              let j = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            status = "No Mac booth settings found"
            return
        }
        if let v = j["cloudinaryCloudName"] as? String { defaults.cloudinaryCloud = v }
        if let v = j["cloudinaryPreset"] as? String { defaults.cloudinaryPreset = v }
        if let v = j["uploadBaseURL"] as? String { defaults.siteBase = v }
        if let v = j["pagesBranch"] as? String, !v.isEmpty { defaults.pagesBranch = v }
        if let v = j["instagramHandle"] as? String { defaults.instagramHandle = v }
        if let v = j["photoRetentionDays"] as? Int { defaults.retentionDays = v }
        if let v = j["uploadOriginals"] as? Bool { defaults.uploadOriginals = v }
        if let v = j["gifSeconds"] as? Double { defaults.gifSeconds = v }
        if let v = j["videoHoldSeconds"] as? Double { defaults.videoHold = v }
        // git@github.com:owner/repo.git or https://github.com/owner/repo.git
        if let remote = j["pagesRemote"] as? String {
            let tail = remote.replacingOccurrences(of: "git@github.com:", with: "")
                .replacingOccurrences(of: "https://github.com/", with: "")
                .replacingOccurrences(of: ".git", with: "")
            let parts = tail.split(separator: "/")
            if parts.count >= 2 { defaults.pagesOwner = String(parts[0]); defaults.pagesRepo = String(parts[1]) }
        }
        dirty = true
        status = "Gallery settings copied from the Mac booth"
    }

    func art(_ name: String) -> NSImage? {
        if let a = artCache[name] { return a }
        let img = NSImage(contentsOf: brandingDir.appendingPathComponent(name))
        artCache[name] = img
        return img
    }

    /// Copies a picture into the bundle as a PNG, so transparency survives.
    func importImage() -> (String, Double)? {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.png, .jpeg, .heic, .tiff, .gif]
        guard panel.runModal() == .OK, let url = panel.url, let img = NSImage(contentsOf: url),
              let tiff = img.tiffRepresentation, let rep = NSBitmapImageRep(data: tiff),
              let png = rep.representation(using: .png, properties: [:]) else { return nil }
        let name = "art-\(Int(Date().timeIntervalSince1970 * 1000)).png"
        try? FileManager.default.createDirectory(at: brandingDir, withIntermediateDirectories: true)
        try? png.write(to: brandingDir.appendingPathComponent(name))
        artCache[name] = img
        return (name, Double(rep.pixelsHigh) / Double(max(1, rep.pixelsWide)))
    }

    /// The artwork is looked up now, on the main thread, so the render itself can run anywhere.
    func job(for t: PrintTemplate, thermal: Bool) -> RenderJob {
        var arts: [String: NSImage] = [:]
        for o in t.overlays where o.file != ruleFile { arts[o.file] = art(o.file) }
        return RenderJob(title: defaults.eventTitle, footer: defaults.footer, thermal: thermal, art: { arts[$0] })
    }

    // MARK: - Library

    func add(_ p: Paper) {
        let t = Defaults.blank(p)
        templates.append(t); selectedID = t.id; itemID = nil; dirty = true
    }

    func duplicate(_ id: String) {
        guard let i = templates.firstIndex(where: { $0.id == id }) else { return }
        var c = templates[i]
        c.id = UUID().uuidString; c.name += " COPY"; c.offered = false
        templates.insert(c, at: i + 1); selectedID = c.id; dirty = true
    }

    func delete(_ id: String) {
        templates.removeAll { $0.id == id }
        if selectedID == id { selectedID = templates.first?.id }
        dirty = true
    }

    func move(_ id: String, by d: Int) {
        guard let i = templates.firstIndex(where: { $0.id == id }), templates.indices.contains(i + d) else { return }
        templates.swapAt(i, i + d); dirty = true
    }

    func restoreDefaults() {
        let names = Set(templates.map(\.name))
        templates += Defaults.all().filter { !names.contains($0.name) }
        dirty = true
    }

    // MARK: - Building

    private var androidDir: URL { repo.appendingPathComponent("Android") }
    var apkURL: URL { repo.appendingPathComponent("dist/SnapBox-Android.apk") }

    private var sdkDir: String {
        let props = (try? String(contentsOf: androidDir.appendingPathComponent("local.properties"), encoding: .utf8)) ?? ""
        for line in props.split(separator: "\n") where line.hasPrefix("sdk.dir=") {
            return String(line.dropFirst("sdk.dir=".count))
        }
        return "/opt/homebrew/share/android-commandlinetools"
    }

    private var javaHome: String {
        let brew = "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
        return FileManager.default.fileExists(atPath: brew) ? brew : "/Library/Java/JavaVirtualMachines/openjdk-17.jdk/Contents/Home"
    }

    /// Saves, builds the release APK with these layouts inside, and copies it to dist/.
    func buildAPK(thenInstall: Bool = false) {
        save()
        building = true
        log = ""
        status = "Building the APK…"
        let script = """
        cd "\(androidDir.path)" && export JAVA_HOME="\(javaHome)" && ./gradlew assembleRelease --console=plain && \
        mkdir -p "\(apkURL.deletingLastPathComponent().path)" && \
        cp app/build/outputs/apk/release/app-release.apk "\(apkURL.path)" && echo "APK READY: \(apkURL.path)"
        """
        run(script) { [weak self] ok in
            guard let self else { return }
            self.status = ok ? "APK built — dist/SnapBox-Android.apk" : "Build failed — see the log"
            if ok && thenInstall { self.install() } else { self.building = false }
        }
    }

    /// Installs over USB debugging, keeping the tablet's settings and sessions.
    func install() {
        building = true
        status = "Installing on the tablet…"
        let adb = "\(sdkDir)/platform-tools/adb"
        run("\"\(adb)\" devices && \"\(adb)\" install -r \"\(apkURL.path)\"") { [weak self] ok in
            self?.building = false
            self?.status = ok ? "Installed on the tablet" : "Install failed — is the tablet plugged in with USB debugging on?"
        }
    }

    func revealAPK() { NSWorkspace.shared.activateFileViewerSelecting([apkURL]) }

    private func run(_ script: String, done: @escaping @MainActor (Bool) -> Void) {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/zsh")
        p.arguments = ["-lc", script]
        let pipe = Pipe()
        p.standardOutput = pipe
        p.standardError = pipe
        pipe.fileHandleForReading.readabilityHandler = { h in
            let data = h.availableData
            guard !data.isEmpty, let s = String(data: data, encoding: .utf8) else { return }
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.log += s
                if self.log.count > 60_000 { self.log = String(self.log.suffix(40_000)) }
            }
        }
        p.terminationHandler = { proc in
            pipe.fileHandleForReading.readabilityHandler = nil
            let ok = proc.terminationStatus == 0
            Task { @MainActor in done(ok) }
        }
        do { try p.run() } catch {
            log += "Could not start: \(error.localizedDescription)\n"
            building = false
        }
    }
}
