import UIKit

/// A tap anywhere but a text field puts the keyboard away, as Android's `dismissKeyboardOnTap`. Held
/// once on each window rather than per screen, so it reaches a `Form`'s rows and a sheet as well as
/// a page's blank space. The tap still goes on to whatever it landed on: a button both acts and puts
/// the keyboard away.
enum KeyboardDismiss {

    /// Adds the tap to every window the app has: at launch, as the key window may come before anything
    /// listens for it, and again as each window becomes key.
    @MainActor
    static func installOnWindows() {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .forEach(install(on:))
    }

    /// Adds the tap to `window`, once.
    @MainActor
    static func install(on window: UIWindow) {
        guard !(window.gestureRecognizers ?? []).contains(where: { $0 is Tap }) else { return }
        window.addGestureRecognizer(Tap())
    }

    @MainActor
    private final class Tap: UITapGestureRecognizer, UIGestureRecognizerDelegate {
        init() {
            super.init(target: nil, action: nil)
            addTarget(self, action: #selector(tapped))
            cancelsTouchesInView = false
            delegate = self
        }

        @objc private func tapped() {
            view?.endEditing(true)
        }

        /// A tap on a text field, or inside one, is the field's: it places the caret.
        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            var view = touch.view
            while let current = view {
                if current is UITextField || current is UITextView { return false }
                view = current.superview
            }
            return true
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer
        ) -> Bool { true }
    }
}
