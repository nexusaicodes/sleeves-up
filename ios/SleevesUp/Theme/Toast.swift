import SwiftUI

/// A transient notice drawn over a screen, Android's `AppSnackbar`: the page's inverse (ink filled,
/// paper text, which swap in dark), `Corner.surface`, no border, icon or shadow, the screen's width
/// inside the gutter and 8 above whatever sits below it. The message is start-aligned, 16 in from the
/// sides and 12 from top and bottom, in a row at least 48 tall.
struct Toast: View {
    let text: String

    var body: some View {
        Text(text)
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.paper)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
            .frame(maxWidth: .infinity, minHeight: Size.minTouchTarget, alignment: .leading)
            .background(Palette.ink, in: RoundedRectangle(cornerRadius: Corner.surface))
            .padding(.horizontal, Spacing.gutter)
            .padding(.bottom, Spacing.s)
            .readableWidth()
    }
}
