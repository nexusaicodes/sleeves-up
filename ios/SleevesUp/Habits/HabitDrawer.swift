import SwiftUI

/// The sheet the switcher and the archived habits share: its content under the drag indicator, untitled,
/// heard by VoiceOver as `name`, and opening as tall as that content.
struct HabitDrawer<Content: View>: View {

    private let name: LocalizedStringKey
    private let content: Content

    init(_ name: LocalizedStringKey, @ViewBuilder content: () -> Content) {
        self.name = name
        self.content = content()
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) { content }
            .padding(.horizontal, Spacing.gutter)
            .padding(.top, Spacing.xl)
            .padding(.bottom, Spacing.s)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(name)
        .scrollBounceBehavior(.basedOnSize)
        .fitsSheetToContent()
        .font(AppFont.bodyMedium)
        .screenBackground()
        .presentationDragIndicator(.visible)
    }
}

/// A `HabitDrawer`'s rows as one card: an outline and no fill, a `HabitDrawerDivider` between its rows.
struct HabitDrawerCard<Content: View>: View {

    @ViewBuilder let content: Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Corner.surface)
        VStack(spacing: 0) { content }
            .clipShape(shape)
            .overlay { shape.strokeBorder(Palette.outline, lineWidth: Size.hairline) }
    }
}

struct HabitDrawerDivider: View {
    var body: some View {
        Rectangle().fill(Palette.outline.opacity(Opacity.divider)).frame(height: Size.hairline)
    }
}

/// An ink symbol in the inline icon's slot.
struct HabitDrawerIcon: View {

    private let name: String
    @ScaledMetric(relativeTo: .subheadline) private var size: CGFloat = Size.icon

    init(_ name: String) { self.name = name }

    var body: some View {
        Image(systemName: name)
            .imageScale(.large)
            .foregroundStyle(Palette.ink)
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

/// An icon button on a row that may have a tap of its own: an ink symbol in a filled circle, so the two
/// read as separate targets, in the middle of a 48 target. `label` is what VoiceOver says.
struct CircleIconButton: View {

    private let symbol: String
    private let label: String
    private let action: () -> Void
    @ScaledMetric(relativeTo: .subheadline) private var circle: CGFloat = Size.iconCircle

    init(_ symbol: String, label: String, action: @escaping () -> Void) {
        self.symbol = symbol
        self.label = label
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .foregroundStyle(Palette.ink)
                .frame(width: circle, height: circle)
                .background(Palette.paper300, in: Circle())
                .frame(minWidth: Size.minTouchTarget, minHeight: Size.minTouchTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressed)
        .accessibilityLabel(label)
    }
}
