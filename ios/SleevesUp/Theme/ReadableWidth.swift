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
    /// A scrolling screen's content padding, Android's `screenContentPadding`: the gutter at the
    /// sides, 16 below the top bar and 8 above the bottom one.
    func screenPadding() -> some View {
        padding(.horizontal, Spacing.gutter)
            .padding(.top, Spacing.l)
            .padding(.bottom, Spacing.s)
    }
}
