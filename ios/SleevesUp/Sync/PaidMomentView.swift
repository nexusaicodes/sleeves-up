import Shared
import SwiftUI

/// The moment after paying, as Android's `PaidMoment`: a brass-edged card with the crown, on the timeline
/// of the shared `PaidMomentMotion`, ahead of the email page. It starts once Apple's sheet is off the
/// screen, and a tap ends it. Under Reduce Motion it stands still for as long as it would have taken to read.
struct PaidMomentView: View {
    let onDone: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @State private var start: Date?

    private static let motion = PaidMomentMotion.shared
    private let words = String(app: "Congratulations!\nYou've unlocked Sync.")

    var body: some View {
        TimelineView(.animation(paused: reduceMotion || start == nil)) { context in
            card(at: reduceMotion ? Float(Self.motion.LEAVES_AT_MS) : elapsed(at: context.date))
        }
        .padding(Spacing.xxl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .readableWidth()
        .contentShape(.rect)
        .onTapGesture(perform: onDone)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(words)
        .accessibilityAction(.default, onDone)
        .task(id: scenePhase) {
            guard scenePhase == .active, start == nil else { return }
            start = Date()
            AccessibilityNotification.Announcement(words).post()
        }
        .task(id: start) {
            guard start != nil else { return }
            let length = reduceMotion ? Self.motion.LEAVES_AT_MS : Self.motion.TOTAL_MS
            guard (try? await Task.sleep(for: .milliseconds(Int(length)))) != nil else { return }
            onDone()
        }
    }

    private func elapsed(at date: Date) -> Float {
        start.map { Float(date.timeIntervalSince($0) * 1000) } ?? 0
    }

    private func card(at elapsed: Float) -> some View {
        let entering = MotionCurve.fastOutSlowIn(Double(Self.motion.card(elapsedMs: elapsed)))
        let leaving = MotionCurve.fastOutSlowIn(Double(Self.motion.leaving(elapsedMs: elapsed)))
        let crown = Double(Self.motion.crown(elapsedMs: elapsed))
        let read = MotionCurve.fastOutSlowIn(Double(Self.motion.words(elapsedMs: elapsed)))
        let least = Double(BrandGridMotion.shared.MIN_SCALE)
        return VStack(spacing: Spacing.xl) {
            Image(systemName: "crown.fill")
                .resizable().scaledToFit()
                .foregroundStyle(Palette.dayColor)
                .frame(width: Size.celebrationMark, height: Size.celebrationMark)
                .scaleEffect(least + (1 - least) * MotionCurve.easeOutBack(crown))
                .opacity(MotionCurve.easeOutCubic(crown))
            Text(words)
                .font(AppFont.headlineSmall)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .opacity(read)
                .offset(y: Spacing.xxl * (1 - read))
        }
        .padding(Spacing.xxl)
        .frame(maxWidth: .infinity)
        .background {
            RoundedRectangle(cornerRadius: Corner.surface, style: .continuous).fill(Palette.paper200)
                .overlay { PaidEdge(cornerRadius: Corner.surface) }
        }
        .opacity(entering * (1 - leaving))
        .offset(y: Spacing.xxl * (1 - entering - leaving))
    }
}

/// What was paid for, as the paid email page's mark, Android's `PaidSymbols`: the crown, the devices and the
/// sync arrows, each crossfading into the next as the naming page's examples do. The arrows never turn,
/// which would say wait.
struct PaidSymbols: View {
    private static let crown = "crown.fill"

    var body: some View {
        Cycling([Self.crown, "laptopcomputer.and.iphone", "arrow.triangle.2.circlepath"]) { symbol in
            ZStack {
                Image(systemName: symbol)
                    .resizable().scaledToFit()
                    .symbolRenderingMode(.monochrome)
                    .foregroundStyle(symbol == Self.crown ? Palette.dayColor : Palette.ink)
                    .id(symbol)
                    .transition(.opacity)
            }
            .frame(width: Size.heroIcon, height: Size.heroIcon)
        }
        .accessibilityHidden(true)
    }
}

extension View {
    /// One part of the paid email page rising into place, a beat after the part above it, as the page
    /// arrives; `arrived` from the start, or Reduce Motion, draws it at rest.
    func paidPart(_ index: Int, arrived: Bool) -> some View { modifier(PaidPart(index: index, arrived: arrived)) }
}

private struct PaidPart: ViewModifier {
    let index: Int
    let arrived: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var beat: TimeInterval { Double(PaidMomentMotion.shared.partDelayMs(index: Int32(index))) / 1000 }

    func body(content: Content) -> some View {
        content
            .opacity(arrived || reduceMotion ? 1 : 0)
            .offset(y: arrived || reduceMotion ? 0 : Spacing.xxl)
            .animation(reduceMotion ? nil : .crossfade.delay(beat), value: arrived)
    }
}
