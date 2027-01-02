import SwiftUI

/// The widest a screen's content runs, Android's `CONTENT_MAX_WIDTH`.
private let contentMaxWidth: CGFloat = 600

extension View {

    /// Caps the content at a readable width and centres it, as Android's `ConstrainedContent` does,
    /// so an iPad's width never stretches a layout built for a phone.
    func readableWidth() -> some View {
        frame(maxWidth: contentMaxWidth).frame(maxWidth: .infinity)
    }
}

extension View {
    /// A list's tiles on the screen gutter, in line with every other screen's content, in place of the
    /// narrower side margins the system gives a grouped list on a phone. A wide iPad keeps the
    /// system's own.
    func listGutter() -> some View { modifier(ListGutter()) }
}

private struct ListGutter: ViewModifier {
    @Environment(\.horizontalSizeClass) private var widthClass

    func body(content: Content) -> some View {
        content.contentMargins(.horizontal, widthClass == .regular ? nil : Spacing.gutter, for: .scrollContent)
    }
}

extension View {
    /// A scrolling screen's content padding, Android's `screenContentPadding`: the gutter at the
    /// sides, 16 below the top bar and 8 above the bottom one.
    func screenPadding() -> some View {
        padding(.horizontal, Spacing.gutter)
            .padding(.top, Spacing.l)
            .padding(.bottom, Spacing.s)
    }
}
