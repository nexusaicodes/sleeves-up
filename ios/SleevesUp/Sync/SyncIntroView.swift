import SwiftUI

/// What sync is, ahead of its sign-in: one page saying what it does, how the record is treated and that it
/// is paid for once, then its two ways on. **Pay** opens Apple's sheet, priced in the store's own words for
/// the reader's region; the email step follows, for the account that takes the purchase. **Already paid?
/// Sign in** goes straight to that step, so that someone who paid on another device or store is not charged
/// again. While a payment is pending there is nothing to pay, and the page says so.
///
/// Shown each time the Sync screen opens on the email step, so it stands until an email is set up or the
/// store holds a purchase.
struct SyncIntroView: View {
    let model: SyncModel
    let onSignIn: () -> Void

    @State private var footHeight: CGFloat = 0

    /// Android's `FullScreenMessage` with `anchorTop`: the hero icon's top at the full-screen anchor, 24 to
    /// the title, 24 to the tiles, 32 from the sides; the primary pinned below.
    /// The foot floats over the message rather than taking height from it, so the anchor measures the same
    /// height as on the email page; the message ends in room to scroll clear of it.
    var body: some View {
        // The page scrolls in its own area above the action, clipped there, as the email page does.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    VStack(spacing: 0) {
                        Image(systemName: "laptopcomputer.and.iphone")
                            .resizable().scaledToFit()
                            .symbolRenderingMode(.monochrome)
                            .foregroundStyle(Palette.ink)
                            .frame(width: Size.heroIcon, height: Size.heroIcon)
                            .accessibilityHidden(true)
                            .padding(.top, proxy.size.height * Size.fullScreenAnchor)
                        Text(String(app: "Sync your habits on any device"))
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)
                            .padding(.top, Spacing.xl)
                        VStack(spacing: Spacing.xxs) {
                            row(
                                "arrow.triangle.2.circlepath",
                                String(app: "Syncs in real time"),
                                detail: String(app: "Check in on one, check out on another.")
                            )
                            .background(Palette.paper200, in: Corner.tile(first: true, last: false))
                            row(
                                "checkmark.shield",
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
                        .padding(.top, Spacing.xl)
                        .padding(.bottom, footHeight)
                    }
                    .padding(.horizontal, Spacing.xxl)
                    .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
            .overlay(alignment: .bottom) { foot }
            if !model.pending {
                Button { Task { await model.buy() } } label: {
                    Text(payLabel).frame(maxWidth: .infinity)
                }
                .buttonStyle(.fullScreen)
                .fullScreenActionPadding()
                .disabled(model.busy)
            }
        }
        .readableWidth()
    }

    private var payLabel: String {
        if model.working == .buy { return String(app: "Buying…") }
        return model.price.map { String(app: "Pay \($0)") } ?? String(app: "Buy Sync")
    }

    /// Above the action, on the page's paper: the store's problem or the pending payment, then the sign-in.
    /// The action's own 24 above it is the gap between the two.
    private var foot: some View {
        VStack(spacing: Spacing.m) {
            // Said alone, without the Send feedback it carries elsewhere: Pay, just below, is the way on.
            if let problem = model.problem {
                Text(SyncView.text(problem))
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.vermilion)
                    .multilineTextAlignment(.center)
            }
            if model.pending {
                Text(String(app: "Your payment is pending. Sync unlocks once it goes through."))
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .multilineTextAlignment(.center)
            }
            Button(String(app: "Already paid? Sign in"), action: onSignIn)
                .buttonStyle(.link)
                .disabled(model.busy)
        }
        .padding(.horizontal, Spacing.xxl)
        .padding(.top, Spacing.m)
        .padding(.bottom, model.pending ? Spacing.xl : 0)
        .frame(maxWidth: .infinity)
        .background(Palette.paper)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { footHeight = $0 }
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
