import SwiftUI

/// A month heading between a back and a forward arrow, Android's `MonthStepper`: History's and Reports'
/// one month control. The label is centred in the width the arrows leave and may wrap to two lines, since
/// a truncated month is no date. A disabled arrow keeps its slot. `arrowsHidden` keeps the slots too but
/// draws nothing in them, inert and silent to VoiceOver, for a label that names no month to step from
/// (Reports' all time); the row stays 48 tall, so switching to it moves nothing below.
struct MonthStepper: View {

    let label: String
    let nextEnabled: Bool
    var arrowsHidden = false
    let onPrevious: () -> Void
    let onNext: () -> Void

    var body: some View {
        HStack(spacing: Spacing.xs) {
            arrow("chevron.backward", onPrevious).accessibilityLabel("Previous month")
            Text(label)
                .font(AppFont.monthTitle)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .frame(maxWidth: .infinity)
                .accessibilityAddTraits(.isHeader)
            arrow("chevron.forward", onNext).accessibilityLabel("Next month").disabled(!nextEnabled)
        }
    }

    private func arrow(_ systemName: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { MonthArrow(systemName: systemName) }
            .opacity(arrowsHidden ? 0 : 1)
            .disabled(arrowsHidden)
            .accessibilityHidden(arrowsHidden)
    }
}

/// One arrow: a 24 chevron, growing with the text size, in its 48 target, dimmed while disabled.
private struct MonthArrow: View {
    let systemName: String
    @Environment(\.isEnabled) private var isEnabled
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = Size.icon

    var body: some View {
        Image(systemName: systemName)
            .font(.system(size: size, weight: .medium))
            .foregroundStyle(Palette.ink.opacity(isEnabled ? 1 : Opacity.disabled))
            .frame(width: Size.minTouchTarget, height: Size.minTouchTarget)
            .contentShape(Rectangle())
    }
}
