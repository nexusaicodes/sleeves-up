import SwiftUI

/// An inline empty state, Android's `EmptyState`: the 56 hero icon bare in ink-muted, 12 to its title
/// (`titleMedium`), 4 to an optional message (Body, ink-muted), all centred, 24 around it.
struct EmptyState: View {
    let symbol: String
    let title: String
    var message: String?

    var body: some View {
        VStack(spacing: 0) {
            Image(systemName: symbol)
                .resizable()
                .scaledToFit()
                .frame(width: Size.heroIcon, height: Size.heroIcon)
                .foregroundStyle(Palette.inkMuted)
                .accessibilityHidden(true)
            Text(verbatim: title)
                .font(AppFont.titleMedium)
                .foregroundStyle(Palette.ink)
                .padding(.top, Spacing.m)
            if let message {
                Text(verbatim: message)
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .padding(.top, Spacing.xs)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(Spacing.xl)
        .accessibilityElement(children: .combine)
    }
}
