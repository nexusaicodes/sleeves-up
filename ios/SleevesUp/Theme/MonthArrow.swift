import SwiftUI

/// A month stepper's arrow, shared by History and Reports, Android's `AppIconButton`: the 24-point
/// icon centred in a 48-point target, ink, at `Opacity.disabled` when off. Its symbols are the
/// backward and forward chevrons, which iOS mirrors under right to left.
struct MonthArrow: View {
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

extension View {
    /// A month arrow with no month to step to (Reports' all time): drawn at nothing, inert and
    /// hidden from VoiceOver, but keeping its slot so the row does not reflow.
    func hiddenArrow(_ hidden: Bool) -> some View {
        opacity(hidden ? 0 : 1)
            .disabled(hidden)
            .accessibilityHidden(hidden)
    }
}
