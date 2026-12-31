import SwiftUI

/// What sync is, ahead of its sign-in: one page saying what it does, how the record is treated and what
/// it costs, all before an email is asked for. Shown each time the Sync screen opens on the email step,
/// so it stands until an email is set up. The cost line states the App Store's price when the store
/// answers, and the one-time purchase alone when it does not.
///
/// Get started is the one way on, with or without an account: the email step signs in to one or starts
/// one, so a second door would lead to the same place.
struct SyncIntroView: View {
    let price: String?
    let onFinish: () -> Void

    private var cost: String {
        price.map { String(app: "\($0) once for all your devices. No subscription.") }
            ?? String(app: "One purchase for all your devices. No subscription.")
    }

    /// Android's `FullScreenMessage` with `anchorTop`: the hero icon's top at the full-screen anchor, 24 to
    /// the title, 24 to the lines, 32 from the sides; the primary pinned below.
    var body: some View {
        // The page scrolls in its own area above the action, clipped there, as the email page does.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    VStack(spacing: 0) {
                        Image(systemName: "laptopcomputer.and.iphone")
                            .resizable().scaledToFit()
                            .foregroundStyle(Palette.ink)
                            .frame(width: Size.heroIcon, height: Size.heroIcon)
                            .accessibilityHidden(true)
                            .padding(.top, proxy.size.height * Size.fullScreenAnchor)
                        Text(String(app: "One record on every device"))
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .padding(.top, Spacing.xl)
                        VStack(spacing: Spacing.l) {
                            line(
                                "arrow.triangle.2.circlepath",
                                String(app: "Your habits and sessions follow you to every device you sign in on.")
                            )
                            line(
                                "lock.shield",
                                String(app: "Encrypted on the way and stored securely. Never shared, sold or used for ads.")
                            )
                            line("tag", cost)
                        }
                        .padding(.vertical, Spacing.xl)
                    }
                    .padding(.horizontal, Spacing.xxl)
                    .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
            Button(action: onFinish) {
                Text(String(app: "Get started")).frame(maxWidth: .infinity)
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
        }
        .readableWidth()
    }

    /// One of the page's lines: its icon beside the first line of its text, which wraps clear of it.
    private func line(_ symbol: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: Spacing.m) {
            InlineIcon(symbol)
            Text(text)
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
