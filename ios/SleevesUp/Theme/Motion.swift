import SwiftUI

extension Animation {
    /// `docs/design-system.md`'s FastOutSlowIn, `cubic-bezier(0.4, 0, 0.2, 1)` as Compose's
    /// `FastOutSlowInEasing`: the easing for a change of state. Loops and settles stay linear.
    static func fastOutSlowIn(_ duration: TimeInterval) -> Animation {
        .timingCurve(0.4, 0, 0.2, 1, duration: duration)
    }

    /// The design system's `expand`: a list or section opening and closing, 200ms, FastOutSlowIn.
    static var expand: Animation { .fastOutSlowIn(0.2) }

    /// The design system's `crossfade`: 400ms, FastOutSlowIn.
    static var crossfade: Animation { .fastOutSlowIn(0.4) }
}
