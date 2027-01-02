import SwiftUI

/// The app's type, Android's `Type.kt` split: **Outfit** for display, headline and title sizes and
/// **Manrope** for body and label sizes, since their x-heights (0.460 and 0.540 em) make each wrong at
/// the other's size. Under Arabic and Hindi, **IBM Plex Sans Arabic** and **Devanagari** replace both,
/// as SwiftUI does no per-glyph fallback between custom faces. Sizes are Material 3's, and each scales
/// with Dynamic Type from the system style it is read beside.
///
/// The faces are Android's own files, bundled by `project.yml` and registered in `UIAppFonts`.
/// Ticking figures take `.monospacedDigit()`: Outfit's `1` is half the width of its `0`.
enum AppFont {

    static let displaySmall = display(36, .regular, relativeTo: .largeTitle)
    static let headlineSmall = display(24, .regular, relativeTo: .title)
    static let titleLarge = display(22, .regular, relativeTo: .title2)
    /// Any 16-point title: a card's or a section's, an empty state's, the gate card's.
    static let titleMedium = display(16, .semibold, relativeTo: .headline)
    /// The month steppers' heading (History, Reports).
    static let monthTitle = display(22, .bold, relativeTo: .title2)

    /// The gauge's readout: display and headline sizes in bold, as Android's `SessionTimer` sets them.
    static let readout = display(45, .bold, relativeTo: .largeTitle)
    static let readoutCompact = display(28, .bold, relativeTo: .title)
    /// The check-out celebration's figure.
    static let celebrationFigure = display(36, .bold, relativeTo: .largeTitle)
    /// The Check-In action's label.
    static let actionLabel = display(16, .bold, relativeTo: .headline)

    static let bodyLarge = text(16, .regular, relativeTo: .body)
    static let bodyMedium = text(14, .regular, relativeTo: .subheadline)
    static let bodySmall = text(12, .regular, relativeTo: .caption)
    static let labelLarge = text(14, .medium, relativeTo: .callout)
    static let labelSmall = text(11, .medium, relativeTo: .caption2)

    /// Body text at Spark's highlight weight, the app's emphasis in running text.
    static let bodyLargeEmphasis = text(16, .medium, relativeTo: .body)
    static let bodyMediumEmphasis = text(14, .medium, relativeTo: .subheadline)
    static let bodySmallEmphasis = text(12, .medium, relativeTo: .caption)
    /// The calendar's today number: in this palette today and other days share ink, so weight is
    /// half of what marks it.
    static let bodyMediumBold = text(14, .bold, relativeTo: .subheadline)

    enum Weight { case regular, medium, semibold, bold }

    /// The UIKit face for a bar title, which takes a `UIFont` rather than a `Font`.
    static func uiFont(display: Bool, size: CGFloat, weight: Weight, textStyle: UIFont.TextStyle) -> UIFont {
        let name = postScriptName(display ? displayFamily : textFamily, weight)
        let base = UIFont(name: name, size: size) ?? .systemFont(ofSize: size)
        return UIFontMetrics(forTextStyle: textStyle).scaledFont(for: base)
    }

    private static func display(_ size: CGFloat, _ weight: Weight, relativeTo style: Font.TextStyle) -> Font {
        .custom(postScriptName(displayFamily, weight), size: size, relativeTo: style)
    }

    private static func text(_ size: CGFloat, _ weight: Weight, relativeTo style: Font.TextStyle) -> Font {
        .custom(postScriptName(textFamily, weight), size: size, relativeTo: style)
    }

    /// The families the app's language is set in, by PostScript name.
    private static var families: (display: String, text: String) {
        switch AppLocale.current.language.languageCode {
        case .arabic: ("IBMPlexSansArabic", "IBMPlexSansArabic")
        case .hindi: ("IBMPlexSansDevanagari", "IBMPlexSansDevanagari")
        default: ("Outfit", "Manrope")
        }
    }

    private static var displayFamily: String { families.display }
    private static var textFamily: String { families.text }

    private static func postScriptName(_ family: String, _ weight: Weight) -> String {
        switch weight {
        case .regular: "\(family)-Regular"
        case .medium: "\(family)-Medium"
        case .semibold: "\(family)-SemiBold"
        case .bold: "\(family)-Bold"
        }
    }
}
