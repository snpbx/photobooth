import SwiftUI

/// The guests' screen, as it is right now, with the operator's controls laid
/// down either side of it like the readouts on a camera.
///
/// The console and the booth have always been two windows on two displays, and
/// an operator standing at the console has had to look up at the booth to know
/// what the people in front of it are seeing — a countdown, a review, the
/// finish card. This is that screen, live, in the console: the same view the
/// guests get, drawn from the same state, not a description of it.
///
/// **The picture is the point, so the controls keep off it.** They sit in two
/// narrow rails at the edges, small, translucent, dark — the way a camera puts
/// its readouts around the frame rather than across it. Nothing covers the
/// middle, which is where the guests are.
///
/// **A mirror, not a remote.** Taps reach the rails and never the mirrored
/// screen: a stray tap on a picture of a booth should not start anything in
/// front of real people.
struct BoothMirrorTab: View {
    @ObservedObject var c: BoothController
    @State private var showControls = true

    /// Sized for a thumb on the booth's own iPad, not for a mouse.
    ///
    /// Forty-four points is the smallest target a fingertip hits reliably —
    /// about eight and a half millimetres on an iPad at 2× — and these are
    /// pressed by somebody standing beside a booth, often while talking to
    /// whoever is in front of it. The glass they sit on is kept faint so that
    /// making them large does not cost the picture: a wide translucent box is
    /// easier to hit than a small opaque one *and* easier to see through.
    private let chip: CGFloat = 44
    private let small: CGFloat = 40
    private let rail: CGFloat = 152

    var body: some View {
        ZStack {
            Color.black
            mirror
            if showControls {
                HStack(alignment: .top, spacing: 0) {
                    leftRail
                    Spacer(minLength: 0)
                    rightRail
                }
                .padding(12)
                .transition(.opacity)
            }
            corner
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: What the guests see

    private var mirror: some View {
        PhotoboothScreen(c: c, live: c.livePreview)
            .aspectRatio(4.0 / 3.0, contentMode: .fit)
            .allowsHitTesting(false)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// The one thing that is not a readout: a way to clear the rails off the
    /// picture entirely.
    private var corner: some View {
        VStack {
            HStack {
                Spacer()
                Button {
                    withAnimation(.easeOut(duration: 0.16)) { showControls.toggle() }
                } label: {
                    Image(systemName: showControls ? "eye.slash" : "slider.horizontal.3")
                        .font(.system(size: 14, weight: .semibold))
                        .frame(width: chip, height: chip)
                        .modifier(GlassBox())
                        .foregroundStyle(.white.opacity(0.9))
                }
                .buttonStyle(.plain)
                .help(showControls ? "Clear the controls off the picture" : "Show the controls")
            }
            Spacer()
        }
        .padding(12)
    }

    // MARK: Left — what the sheet will be

    private var leftRail: some View {
        VStack(alignment: .leading, spacing: 12) {
            group("Layout") {
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(c.dryRunLayouts) { choice in
                        Button {
                            switch choice {
                            case .builtIn(let l):      c.useBuiltInLayout(l)
                            case .template(let id, _): c.useTemplate(id)
                            }
                        } label: {
                            Text(choice.name)
                                .font(VHS.mono(12, isOn(choice) ? .bold : .regular))
                                .lineLimit(1)
                                .truncationMode(.tail)
                                .padding(.horizontal, 10)
                                .frame(width: rail, height: chip, alignment: .leading)
                                .background(isOn(choice) ? Color.white.opacity(0.92) : glass,
                                            in: RoundedRectangle(cornerRadius: 9))
                                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous)
                                    .stroke(Color.white.opacity(0.22), lineWidth: 1)
                                    .allowsHitTesting(false))
                                .foregroundStyle(isOn(choice) ? Color.black : .white.opacity(0.85))
                                .contentShape(RoundedRectangle(cornerRadius: 9))
                        }
                        .buttonStyle(.plain)
                        .disabled(c.state.isSessionActive)
                        .opacity(c.state.isSessionActive ? 0.5 : 1)
                    }
                }
            }

            group("Finish") {
                HStack(spacing: 4) {
                    tile("COL", on: !c.settings.monochrome) {
                        c.settingsService.settings.monochrome = false
                    }
                    tile("B&W", on: c.settings.monochrome) {
                        c.settingsService.settings.monochrome = true
                    }
                }
            }
        }
        .frame(width: rail, alignment: .leading)
    }

    // MARK: Right — how many, print it, do one again

    private var rightRail: some View {
        VStack(alignment: .trailing, spacing: 12) {
            group("Copies", trailing: true) {
                HStack(spacing: 4) {
                    step("minus") {
                        c.settingsService.settings.copies = max(1, c.settings.copies - 1)
                    }
                    Text("\(c.settings.copies)")
                        .font(VHS.mono(15, .bold)).monospacedDigit()
                        .frame(width: rail - chip * 2 - 8, height: chip)
                        .modifier(GlassBox())
                        .foregroundStyle(.white)
                    step("plus") {
                        c.settingsService.settings.copies = min(10, c.settings.copies + 1)
                    }
                }
            }

            group("Print", trailing: true) {
                Button { c.printCurrentSession() } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "printer")
                        Text("LAST").font(VHS.mono(12, .bold))
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .frame(width: rail, height: chip)
                    .modifier(GlassBox())
                    .foregroundStyle(.white.opacity(0.9))
                    .contentShape(RoundedRectangle(cornerRadius: 9))
                }
                .buttonStyle(.plain)
                .disabled(c.currentSession?.printFileName == nil || c.isPrintBusy)
                .opacity(c.currentSession?.printFileName == nil || c.isPrintBusy ? 0.4 : 1)
            }

            group("Retake", trailing: true) { retakeChips }
        }
        .frame(width: rail, alignment: .trailing)
    }

    private var retakeChips: some View {
        let total = max(1, c.shotCount)
        let taken = Set((c.currentSession?.photos ?? []).map(\.index))
        return VStack(alignment: .trailing, spacing: 4) {
            FlowRow(spacing: 6, perRow: 3) {
                (1...total).map { n in
                    let queued = c.retakeQueue.contains(n)
                    let can = c.state.isSessionActive
                        ? (taken.contains(n) || c.progress?.shot == n)
                        : (c.canRetake && taken.contains(n))
                    return AnyView(
                        Button { c.toggleRetake(shot: n) } label: {
                            Text("\(n)")
                                .font(VHS.mono(14, .bold)).monospacedDigit()
                                .frame(width: small, height: small)
                                .background(queued ? Palette.ember.opacity(0.92) : glass,
                                            in: RoundedRectangle(cornerRadius: 9))
                                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous)
                                    .stroke(Color.white.opacity(0.22), lineWidth: 1)
                                    .allowsHitTesting(false))
                                .foregroundStyle(queued ? .white : .white.opacity(can ? 0.9 : 0.35))
                                .contentShape(RoundedRectangle(cornerRadius: 9))
                        }
                        .buttonStyle(.plain)
                        .disabled(!can)
                    )
                }
            }
            if !c.retakeQueue.isEmpty, !c.state.isSessionActive {
                Button { c.resumeForRetakes() } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "camera")
                        Text("SHOOT").font(VHS.mono(12, .bold))
                    }
                    .font(.system(size: 13, weight: .semibold))
                    .frame(width: rail, height: chip)
                    .background(Palette.ember.opacity(0.92), in: RoundedRectangle(cornerRadius: 9))
                    .foregroundStyle(.white)
                    .contentShape(RoundedRectangle(cornerRadius: 6))
                }
                .buttonStyle(.plain)
            }
        }
    }

    // MARK: Pieces

    /// The dark glass every readout sits on: enough to be legible over a lit
    /// face, little enough to see the face through.
    private var glass: Color { Color.black.opacity(0.34) }

    private func group<V: View>(_ title: String, trailing: Bool = false,
                                @ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: trailing ? .trailing : .leading, spacing: 4) {
            Text(title.uppercased())
                .font(VHS.mono(10, .bold)).tracking(1.1)
                .foregroundStyle(.white.opacity(0.55))
                .shadow(color: .black.opacity(0.8), radius: 2)
            content()
        }
    }

    private func tile(_ label: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(VHS.mono(12, .bold))
                .frame(width: (rail - 6) / 2, height: chip)
                .background(on ? Color.white.opacity(0.92) : glass,
                            in: RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .stroke(Color.white.opacity(0.22), lineWidth: 1)
                    .allowsHitTesting(false))
                .foregroundStyle(on ? Color.black : .white.opacity(0.9))
                .contentShape(RoundedRectangle(cornerRadius: 9))
        }
        .buttonStyle(.plain)
    }

    private func step(_ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 13, weight: .bold))
                .frame(width: chip, height: chip)
                .modifier(GlassBox())
                .foregroundStyle(.white.opacity(0.9))
                .contentShape(RoundedRectangle(cornerRadius: 9))
        }
        .buttonStyle(.plain)
    }

    private func isOn(_ choice: DryRunLayout) -> Bool {
        switch choice {
        case .builtIn(let l):      return c.activeTemplate == nil && c.settings.layout == l
        case .template(let id, _): return c.activeTemplate?.id == id
        }
    }
}

/// The dark glass a readout sits on.
///
/// Faint, because the picture behind it is the point — but with an edge, so
/// that a large translucent box still reads as a thing to press when the
/// preview behind it is a white wall or a flash-lit face rather than a dark
/// room. Without the edge a pale frame swallows it.
private struct GlassBox: ViewModifier {
    var radius: CGFloat = 9
    func body(content: Content) -> some View {
        content
            .background(Color.black.opacity(0.34),
                        in: RoundedRectangle(cornerRadius: radius, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: radius, style: .continuous)
                .stroke(Color.white.opacity(0.22), lineWidth: 1)
                .allowsHitTesting(false))
    }
}
