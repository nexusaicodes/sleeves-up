import SwiftUI

/// What sync is, ahead of its sign-in: one page saying what it does, how the record is treated and that it
/// is paid for once, all before an email is asked for; the purchase step states the price. Shown each time
/// the Sync screen opens on the email step, so it stands until an email is set up.
///
/// Get started is the one way on, with or without an account: the email step signs in to one or starts
/// one, so a second door would lead to the same place.
struct SyncIntroView: View {
    let onFinish: () -> Void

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
                        Text(String(app: "Sync your habits on any device"))
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .padding(.top, Spacing.xl)
                        VStack(spacing: Spacing.l) {
                            line(
                                "arrow.triangle.2.circlepath",
                                String(app: "Check in on one, check out on another. Your devices always sync in real time.")
                            )
                            line(
                                "lock.shield",
                                String(app: "Your record stays private and encrypted, and is never shared, sold or used for ads.")
                            )
                            line("tag", String(app: "Pay once, for all your devices. No subscription."))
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
