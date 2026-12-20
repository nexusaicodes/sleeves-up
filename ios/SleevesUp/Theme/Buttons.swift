import SwiftUI

/// The app's buttons, Spark's rebranded set: `primary` is ink (one per screen), `secondary` brass,
/// `tertiary` outlined and `ghost` text alone (`link` the same, its label underlined: the naming
/// step's other way in), every label in Label (`labelLarge`). Each keeps a
/// 48-point target whatever it looks like: `height` is 56 for the action pinned below a full-screen
/// page (`primary`) and 48 in content. None is ever red: an action is coloured by what it does,
/// never by an outcome.
struct AppButtonStyle: ButtonStyle {

    enum Kind { case primary, secondary, tertiary, ghost }

    var kind: Kind = .primary
    var height: CGFloat = Self.fullScreenHeight
    var font: Font = AppFont.labelLarge
    /// A label colour other than the kind's own: the welcome tour's Skip, crossing to the night
    /// scheme's ink over the clip.
    var tint: Color?
    /// Underlines the label, so a ghost reads as a link: a hairline `Spacing.s` below the last line's
    /// baseline, clear of descenders, where `.underline()` would touch them.
    var underlined = false

    /// The design system's full-screen button: the tour's, the naming step's.
    static let fullScreenHeight: CGFloat = 56

    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(font)
            .overlay(alignment: Alignment(horizontal: .center, vertical: .lastTextBaseline)) {
                if underlined {
                    Rectangle()
                        .frame(height: Size.hairline)
                        .alignmentGuide(.lastTextBaseline) { $0[.top] - Spacing.s }
                }
            }
            .padding(.bottom, underlined ? Spacing.s : 0)
            .lineLimit(2)
            .multilineTextAlignment(.center)
            .padding(.horizontal, Spacing.xl)
            .frame(minHeight: kind == .ghost ? Size.minTouchTarget : height)
            .foregroundStyle(tint ?? labelColor)
            .background(fill, in: Capsule())
            .overlay {
                if kind == .tertiary { Capsule().strokeBorder(Palette.outline, lineWidth: 1) }
            }
            .contentShape(Capsule())
            .opacity(isEnabled ? (configuration.isPressed ? Opacity.pressed : 1) : Opacity.disabled)
    }

    private var fill: Color {
        switch kind {
        case .primary: Palette.ink
        case .secondary: Palette.brassFill
        case .tertiary, .ghost: .clear
        }
    }

    private var labelColor: Color {
        switch kind {
        case .primary, .secondary: Palette.paper
        case .tertiary, .ghost: Palette.ink
        }
    }
}

extension ButtonStyle where Self == AppButtonStyle {
    static var primary: AppButtonStyle { AppButtonStyle(kind: .primary) }
    static var secondary: AppButtonStyle { AppButtonStyle(kind: .secondary) }
    static var tertiary: AppButtonStyle { AppButtonStyle(kind: .tertiary, height: Size.minTouchTarget) }
    static var ghost: AppButtonStyle { AppButtonStyle(kind: .ghost) }
    static var link: AppButtonStyle { AppButtonStyle(kind: .ghost, underlined: true) }
}

extension View {
    /// The action pinned below a full-screen surface (the tour, the naming step), Android's
    /// `FullScreenAction`: 32 from the sides, as the message above it, 24 below the message and 16
    /// above the bottom inset.
    func fullScreenActionPadding() -> some View {
        padding(.horizontal, Spacing.xxl)
            .padding(.top, Spacing.xl)
            .padding(.bottom, Spacing.l)
    }
}
