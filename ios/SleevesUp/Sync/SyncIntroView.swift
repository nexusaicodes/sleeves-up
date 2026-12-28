import SwiftUI

/// What sync is, ahead of its sign-in: three pages drawn by `WelcomePageView`, the icon held at the
/// full-screen anchor so nothing shifts between them or on to the email page, swiped or stepped with
/// Next, then Get started opens the email step. Shown each time the Sync screen opens on the email step,
/// so it stands until an email is set up. The price page states the App Store's price when the store
/// answers, and the one-time purchase alone when it does not.
struct SyncIntroView: View {
    let price: String?
    let onFinish: () -> Void

    @State private var page = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var pages: [WelcomePage] {
        let covers = String(app: "It covers every device you sign in on with this email.")
        let cost = price.map { String(app: "Sync costs \($0) once, with no subscription.") }
            ?? String(app: "Sync is a one-time purchase, with no subscription.")
        return [
            WelcomePage(
                id: 0,
                symbol: "laptopcomputer.and.iphone",
                title: String(app: "One record on every device"),
                body: String(app: "Create an account with your email, and your habits and sessions follow you to every device you sign in on.")
            ),
            WelcomePage(
                id: 1,
                symbol: "lock.shield",
                title: String(app: "Kept private"),
                body: String(app: "Your record travels over an encrypted connection and is stored securely. It's never shared, sold or used for ads.")
            ),
            WelcomePage(
                id: 2,
                symbol: "tag",
                title: String(app: "One purchase, yours for good"),
                body: cost + " " + covers
            ),
        ]
    }

    /// What the dots take from the pages' height, which the email page after them keeps.
    private static let dotsHeight = Size.dot + Spacing.xl

    private var onLastPage: Bool { page == pages.count - 1 }

    /// The pages fill the screen under the navigation bar; the dots and the one primary sit at the
    /// bottom, `Spacing.xl` apart, in the full-screen action's padding.
    var body: some View {
        TabView(selection: $page) {
            ForEach(pages) { page in
                WelcomePageView(page: page, anchorTop: true, anchorAllowance: Self.dotsHeight).tag(page.id)
            }
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: Spacing.xl) {
                PageDots(count: pages.count, current: page)
                Button {
                    if onLastPage {
                        onFinish()
                    } else {
                        withAnimation(reduceMotion ? nil : .default) { page += 1 }
                    }
                } label: {
                    Text(onLastPage ? String(app: "Get started") : String(app: "Next")).frame(maxWidth: .infinity)
                }
                .buttonStyle(.fullScreen)
            }
            .fullScreenActionPadding()
        }
        .readableWidth()
    }
}

/// Android's `PageDots`: a `Size.dot` circle a page, `Spacing.xs` apart, the current one in ink and
/// the rest in `outline`, the lightest line that still clears 3:1 on paper. VoiceOver reads the row
/// as one element stating the position, not one unlabelled dot a page.
struct PageDots: View {
    let count: Int
    let current: Int

    var body: some View {
        HStack(spacing: Spacing.xs) {
            ForEach(0..<count, id: \.self) { index in
                Circle()
                    .fill(index == current ? Palette.ink : Palette.outline)
                    .frame(width: Size.dot, height: Size.dot)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: String(app: "Page \(current + 1) of \(count)")))
    }
}
