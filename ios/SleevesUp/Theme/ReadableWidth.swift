import SwiftUI

extension View {

    /// Caps the content at a readable width and centres it, as Android's `ConstrainedContent` does at
    /// 600dp, so an iPad's width never stretches a layout built for a phone.
    func readableWidth() -> some View {
        frame(maxWidth: 600).frame(maxWidth: .infinity)
    }
}
