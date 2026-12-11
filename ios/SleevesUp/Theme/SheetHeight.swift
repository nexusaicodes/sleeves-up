import SwiftUI

extension View {
    /// Applied to a sheet's `List` or `Form`: the sheet opens as tall as its content, bars and pinned
    /// rows included, as Android's bottom sheets wrap theirs, and can still be dragged to full height.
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
                    geometry.contentSize.height + geometry.contentInsets.top + geometry.contentInsets.bottom
                } action: { _, total in
                    height = total
                }
                .presentationDetents(height.map { [.height($0), .large] } ?? [.medium, .large])
        } else {
            content.presentationDetents([.medium, .large])
        }
    }
}
