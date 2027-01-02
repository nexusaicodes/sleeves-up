import SwiftUI

extension Animation {
    /// `docs/design-system.md`'s FastOutSlowIn, `cubic-bezier(0.4, 0, 0.2, 1)` as Compose's
    /// `FastOutSlowInEasing`: the easing for a change of state. Loops and settles stay linear.
    static func fastOutSlowIn(_ duration: TimeInterval) -> Animation {
        .timingCurve(0.4, 0, 0.2, 1, duration: duration)
    }

    /// The design system's `expand`: a list or section opening and closing, 200ms, FastOutSlowIn.
    static var expand: Animation { .fastOutSlowIn(0.2) }

    /// The design system's `quick`: 200ms, linear, as the navigation fade.
    static var quick: Animation { .linear(duration: MotionCurve.quickMs / 1000) }

    /// The design system's `crossfade`: 400ms, FastOutSlowIn.
    static var crossfade: Animation { .fastOutSlowIn(0.4) }
}

/// The design system's timings and easing as plain numbers, for motion driven frame by frame from a
/// clock, where a SwiftUI `Animation` cannot be read part way.
enum MotionCurve {
    /// `quick`: 200ms.
    static let quickMs: Double = 200
    /// `crossfade`: 400ms.
    static let crossfadeMs: Double = 400

    private static let fastOutSlowInCurve = UnitCurve.bezier(
        startControlPoint: UnitPoint(x: 0.4, y: 0), endControlPoint: UnitPoint(x: 0.2, y: 1)
    )

    /// FastOutSlowIn at `t`, 0 to 1: Compose's `FastOutSlowInEasing.transform`.
    static func fastOutSlowIn(_ t: Double) -> Double {
        fastOutSlowInCurve.value(at: min(max(t, 0), 1))
    }

    /// Compose's `EaseOutCubic`.
    static func easeOutCubic(_ t: Double) -> Double { bezier(t, 0.33, 1.0, 0.68, 1.0) }

    /// Compose's `EaseOutBack`, which overshoots 1 before it lands.
    static func easeOutBack(_ t: Double) -> Double { bezier(t, 0.34, 1.56, 0.64, 1.0) }

    /// A CSS-style cubic Bézier easing: solve x(s) = t by Newton's method, return y(s).
    private static func bezier(_ t: Double, _ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double) -> Double {
        func coord(_ s: Double, _ a: Double, _ b: Double) -> Double {
            3 * (1 - s) * (1 - s) * s * a + 3 * (1 - s) * s * s * b + s * s * s
        }
        func slope(_ s: Double, _ a: Double, _ b: Double) -> Double {
            3 * (1 - s) * (1 - s) * a + 6 * (1 - s) * s * (b - a) + 3 * s * s * (1 - b)
        }
        var s = t
        for _ in 0..<8 {
            let dx = slope(s, x1, x2)
            guard abs(dx) > 1e-6 else { break }
            s -= (coord(s, x1, x2) - t) / dx
            s = min(max(s, 0), 1)
        }
        return coord(s, y1, y2)
    }
}

extension Color {
    /// This colour moved `t` (0 to 1) of the way to `other`, resolved in `environment`: Compose's
    /// `lerp`, for a colour that crosses between two as a page slides.
    func lerp(to other: Color, _ t: Double, in environment: EnvironmentValues) -> Color {
        let a = resolve(in: environment), b = other.resolve(in: environment)
        let k = Float(min(max(t, 0), 1))
        return Color(Color.Resolved(
            colorSpace: .sRGBLinear,
            red: a.linearRed + (b.linearRed - a.linearRed) * k,
            green: a.linearGreen + (b.linearGreen - a.linearGreen) * k,
            blue: a.linearBlue + (b.linearBlue - a.linearBlue) * k,
            opacity: a.opacity + (b.opacity - a.opacity) * k
        ))
    }
}
