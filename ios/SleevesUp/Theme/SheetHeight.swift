import SwiftUI

extension View {
    /// Applied to a sheet's scrolling content: the sheet opens as tall as its content, its top bar
    /// included, as Android's bottom sheets wrap theirs, and can still be dragged to full height.
    /// Before iOS 18, which cannot read a list's content height, it opens at half height.
    func fitsSheetToContent() -> some View {
        modifier(FitsSheetToContent())
    }
}

private struct FitsSheetToContent: ViewModifier {

    @State private var height: CGFloat?

    func body(content: Content) -> some View {
        if #available(iOS 18, *) {
            content
                .onScrollGeometryChange(for: CGFloat.self) { geometry in
                    // A detent's height leaves out the bottom safe area, which the sheet adds itself.
                    geometry.contentSize.height + geometry.contentInsets.top
                } action: { _, total in
                    height = total
                }
                .presentationDetents(height.map { [.height($0), .large] } ?? [.medium, .large])
        } else {
            content.presentationDetents([.medium, .large])
        }
    }
}
