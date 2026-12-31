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
    /// the title, 24 to the tiles, 32 from the sides; the primary pinned below.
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
                        VStack(spacing: Spacing.xxs) {
                            row(
                                "arrow.triangle.2.circlepath",
                                String(app: "Syncs in real time"),
                                detail: String(app: "Check in on one, check out on another.")
                            )
                            .background(Palette.paper200, in: Corner.tile(first: true, last: false))
                            row(
                                "lock.shield",
                                String(app: "Private and encrypted"),
                                detail: String(app: "Never shared, sold or used for ads.")
                            )
                            .background(Palette.paper200, in: Corner.tile(first: false, last: false))
                            row(
                                "tag",
                                String(app: "Pay once"),
                                detail: String(app: "For all your devices. No subscription.")
                            )
                            .background(Palette.paper200, in: Corner.tile(first: false, last: true))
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

    /// One tile's content, Android's `InfoRow`: the icon centred beside the title and its detail.
    private func row(_ symbol: String, _ title: String, detail: String) -> some View {
        HStack(spacing: Spacing.m) {
            InlineIcon(symbol)
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(AppFont.bodyMedium).foregroundStyle(Palette.ink)
                Text(detail).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, Spacing.l)
        .padding(.vertical, Spacing.m)
        .accessibilityElement(children: .combine)
    }
}
