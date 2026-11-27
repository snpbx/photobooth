import SwiftUI

/// The guests' screen, as it is right now, with the four things an operator
/// reaches for laid over it.
///
/// The console and the booth have always been two windows on two displays, and
/// an operator standing at the console has had to look up at the booth to know
/// what the people in front of it are seeing — a countdown, a review, the
/// finish card. This is that screen, live, in the console: the same view the
/// guests get, drawn from the same state, not a description of it.
///
/// **It is a mirror, not a remote.** Taps go to the controls, never to the
/// mirrored screen: a stray tap on a picture of a booth should not start
/// anything in front of real people. The controls sit over it because that is
/// where the operator is already looking — choose the layout, say whether it is
/// colour or black and white, set the copies, print the last one again, send
/// somebody back for a retake, all without leaving the view of what the guests
/// can see.
struct BoothMirrorTab: View {
    @ObservedObject var c: BoothController
    @State private var showControls = true

    private let tap: CGFloat = 44

    var body: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .bottom) {
                mirror
                if showControls { controls.transition(.move(edge: .bottom).combined(with: .opacity)) }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Palette.canvas)
    }

    // MARK: What the guests see

    private var mirror: some View {
        ZStack {
            Color.black
            // The booth's own screen, at the shape the booth's display has.
            PhotoboothScreen(c: c, live: c.livePreview)
                .aspectRatio(4.0 / 3.0, contentMode: .fit)
                // A mirror reflects; it is not a second set of controls.
                .allowsHitTesting(false)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .overlay(alignment: .topTrailing) {
            Button {
                withAnimation(.easeOut(duration: 0.18)) { showControls.toggle() }
            } label: {
                Image(systemName: showControls ? "rectangle.bottomhalf.inset.filled" : "slider.horizontal.3")
                    .font(.system(size: 13, weight: .semibold))
                    .frame(width: 34, height: 34)
                    .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 8))
                    .foregroundStyle(.white)
            }
            .buttonStyle(.plain)
            .help(showControls ? "Hide the controls" : "Show the controls")
            .padding(10)
        }
    }

    // MARK: The four things an operator reaches for

    private var controls: some View {
        VStack(alignment: .leading, spacing: 10) {
            header
            layouts
            HStack(alignment: .top, spacing: 18) {
                finish
                copies
                Spacer(minLength: 0)
                printing
            }
            retakes
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.paper,
                    in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous)
            .stroke(Palette.hairline)
            .allowsHitTesting(false))
        .shadow(color: .black.opacity(0.35), radius: 18, y: 6)
        .padding(12)
    }

    private var header: some View {
        HStack(spacing: 8) {
            StatusDot(tint: c.cameraState.isReady ? Palette.statusOK : Palette.statusBad,
                      pulsing: !c.cameraState.isReady)
            Text(c.state.name.uppercased())
                .font(VHS.mono(11, .bold)).tracking(0.8)
            if let p = c.progress {
                Text("\(p.shot)/\(p.total)")
                    .font(VHS.mono(11, .bold)).monospacedDigit()
                    .foregroundStyle(Palette.textDim)
            }
            Spacer(minLength: 8)
            Text(c.activeEvent?.name ?? "No event")
                .font(.system(size: 11))
                .foregroundStyle(Palette.textDim)
                .lineLimit(1)
        }
    }

    private var layouts: some View {
        VStack(alignment: .leading, spacing: 5) {
            caption("Layout", detail: c.activeTemplate?.name ?? c.settings.layout.title)
            FlowRow(spacing: 6, perRow: 4) {
                c.dryRunLayouts.map { choice in
                    AnyView(
                        Button {
                            switch choice {
                            case .builtIn(let l):      c.useBuiltInLayout(l)
                            case .template(let id, _): c.useTemplate(id)
                            }
                        } label: {
                            Text(choice.name)
                                .font(.system(size: 12, weight: isOn(choice) ? .semibold : .regular))
                                .lineLimit(1)
                                .padding(.horizontal, 12)
                                .frame(height: tap)
                                .background(isOn(choice) ? Palette.ink : Color.black.opacity(0.06),
                                            in: RoundedRectangle(cornerRadius: 9))
                                .foregroundStyle(isOn(choice) ? Palette.paper : Palette.text)
                                .contentShape(RoundedRectangle(cornerRadius: 9))
                        }
                        .buttonStyle(.plain)
                        .disabled(c.state.isSessionActive)
                    )
                }
            }
        }
    }

    private func isOn(_ choice: DryRunLayout) -> Bool {
        switch choice {
        case .builtIn(let l):      return c.activeTemplate == nil && c.settings.layout == l
        case .template(let id, _): return c.activeTemplate?.id == id
        }
    }

    private var finish: some View {
        VStack(alignment: .leading, spacing: 5) {
            caption("Finish", detail: c.settings.monochrome ? "Black & white" : "Colour")
            HStack(spacing: 6) {
                pill("Colour", on: !c.settings.monochrome) {
                    c.settingsService.settings.monochrome = false
                }
                pill("B & W", on: c.settings.monochrome) {
                    c.settingsService.settings.monochrome = true
                }
            }
        }
    }

    private var copies: some View {
        VStack(alignment: .leading, spacing: 5) {
            caption("Copies", detail: "\(c.settings.copies)")
            FlowRow(spacing: 6, perRow: 5) {
                (1...10).map { n in
                    AnyView(
                        Button { c.settingsService.settings.copies = n } label: {
                            Text("\(n)")
                                .font(.system(size: 13, weight: .semibold)).monospacedDigit()
                                .frame(width: tap, height: tap)
                                .background(c.settings.copies == n ? Palette.ink : Color.black.opacity(0.06),
                                            in: RoundedRectangle(cornerRadius: 9))
                                .foregroundStyle(c.settings.copies == n ? Palette.paper : Palette.text)
                                .contentShape(RoundedRectangle(cornerRadius: 9))
                        }
                        .buttonStyle(.plain)
                    )
                }
            }
        }
    }

    private var printing: some View {
        VStack(alignment: .trailing, spacing: 5) {
            caption("Print", detail: c.currentSession.map { $0.id } ?? "Nothing yet")
            Button { c.printCurrentSession() } label: {
                Label("Print the last session", systemImage: "printer")
                    .font(.system(size: 13, weight: .semibold))
                    .padding(.horizontal, 16)
                    .frame(height: tap)
                    .background(Palette.ink, in: RoundedRectangle(cornerRadius: 9))
                    .foregroundStyle(Palette.paper)
                    .contentShape(RoundedRectangle(cornerRadius: 9))
            }
            .buttonStyle(.plain)
            .disabled(c.currentSession?.printFileName == nil || c.isPrintBusy)
            .opacity(c.currentSession?.printFileName == nil || c.isPrintBusy ? 0.45 : 1)
        }
    }

    private var retakes: some View {
        let total = max(1, c.shotCount)
        let taken = Set((c.currentSession?.photos ?? []).map(\.index))
        return VStack(alignment: .leading, spacing: 5) {
            caption("Retake", detail: c.retakeQueue.isEmpty
                    ? "Tap a number to shoot it again"
                    : "\(c.retakeQueue.count) queued")
            HStack(spacing: 6) {
                ForEach(1...total, id: \.self) { n in
                    let queued = c.retakeQueue.contains(n)
                    let can = c.state.isSessionActive
                        ? (taken.contains(n) || c.progress?.shot == n)
                        : (c.canRetake && taken.contains(n))
                    Button { c.toggleRetake(shot: n) } label: {
                        Text("\(n)")
                            .font(.system(size: 13, weight: .semibold)).monospacedDigit()
                            .frame(width: tap, height: tap)
                            .background(queued ? Palette.ember : Color.black.opacity(0.06),
                                        in: RoundedRectangle(cornerRadius: 9))
                            .foregroundStyle(queued ? Palette.paper
                                                    : (can ? Palette.text : Palette.textDim.opacity(0.5)))
                            .contentShape(RoundedRectangle(cornerRadius: 9))
                    }
                    .buttonStyle(.plain)
                    .disabled(!can)
                }
                if !c.retakeQueue.isEmpty, !c.state.isSessionActive {
                    Button { c.resumeForRetakes() } label: {
                        Label("Shoot the retakes", systemImage: "camera")
                            .font(.system(size: 13, weight: .semibold))
                            .padding(.horizontal, 14)
                            .frame(height: tap)
                            .background(Palette.ember, in: RoundedRectangle(cornerRadius: 9))
                            .foregroundStyle(Palette.paper)
                            .contentShape(RoundedRectangle(cornerRadius: 9))
                    }
                    .buttonStyle(.plain)
                }
                Spacer(minLength: 0)
            }
        }
    }

    private func pill(_ title: String, on: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: on ? .semibold : .regular))
                .padding(.horizontal, 16)
                .frame(height: tap)
                .background(on ? Palette.ink : Color.black.opacity(0.06),
                            in: RoundedRectangle(cornerRadius: 9))
                .foregroundStyle(on ? Palette.paper : Palette.text)
                .contentShape(RoundedRectangle(cornerRadius: 9))
        }
        .buttonStyle(.plain)
    }

    private func caption(_ title: String, detail: String) -> some View {
        HStack(spacing: 6) {
            Text(title.uppercased())
                .font(VHS.mono(10, .bold)).tracking(0.7)
                .foregroundStyle(Palette.textDim)
            Text(detail)
                .font(.system(size: 11))
                .foregroundStyle(Palette.textDim)
                .lineLimit(1)
        }
    }
}
