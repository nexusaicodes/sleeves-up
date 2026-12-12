import Foundation

/// The app's one opacity scale, `docs/design-system.md`'s Opacity table. A strength not named here
/// is a question for the design system, not a literal at a call site. The calendar's recorded-day,
/// the gauge's track and the widget's rest alphas sit with their colours in `Palette`.
enum Opacity {
    /// Secondary text that must still read: the habit switcher while a session locks it.
    static let muted = 0.72
    /// A disabled control. Never text that must be read.
    static let disabled = 0.40
    /// A pressed button.
    static let pressed = 0.80
    /// `outline` at this strength is every rule and hairline, the bars' included.
    static let divider = 0.50
    /// The ongoing row's pulse at its faintest.
    static let pulseFloor = 0.25
    /// The line chart's area: one flat fill, never a gradient, which would be denser where hours are higher.
    static let chartFill = 0.16
    /// The viewfinder's cream brackets while the gate looks.
    static let lookingBrackets = 0.75
    /// The toast's ink card over the content: paper text keeps over 9:1 on any page beneath.
    static let snackbar = 0.92

    // Night paper over the camera preview, at one of three strengths.

    /// Behind text and controls over the preview: vermilion error text still clears 4.5:1 over a
    /// white wall.
    static let overlayPanel = 0.97
    /// The whole preview once a pass shows, so a face still moving in it recedes; and the status
    /// scrim, the band behind the status bar throughout the check.
    static let overlayDim = 0.60
    /// The thin halo under each bracket stroke, which keeps the brackets visible over a white wall.
    static let overlayHalo = 0.35
}
