import Shared
import SwiftUI

/// One page of the welcome tour, Android's `WelcomePages` copy in the app's language.
struct WelcomePage: Identifiable {
    let id: Int
    /// The page's icon, or nil for the brand mark or, with `cyclesExamples`, the habit examples.
    let symbol: String?
    let title: String
    let body: String
    /// The habits page: its icon cycles through the habit examples the naming step opens on.
    var cyclesExamples = false
    /// Below the body, behind an Add widget button: how to place the widget, which iOS gives an app
    /// no way to do for the user.
    var widgetSteps: String?

    /// The widget's page, shown alone once after the first check-out (`FirstRun.widgetPageOwed`),
    /// never in the tour.
    static var widget: WelcomePage {
        WelcomePage(
            id: 3,
            symbol: "square.grid.2x2",
            title: String(app: "Checking in or out can be easier"),
            body: String(app: "Add the widget to do it right from your home screen."),
            widgetSteps: String(app: "Touch and hold an empty part of your Home Screen, tap Edit, then Add Widget.")
        )
    }

    /// The quote, the thesis, habits. The tour names nothing; the naming step follows.
    static var all: [WelcomePage] {
        [
            WelcomePage(
                id: 0,
                symbol: nil,
                title: String(app: "Make it a habit"),
                body: String(app: "“We are what we repeatedly do. Excellence, then, is not an act, but a habit.” — Will Durant, on Aristotle")
            ),
            WelcomePage(
                id: 1,
                symbol: "face.smiling",
                title: String(app: "Showing up is what counts"),
                body: String(app: "Check in with a glance at the camera, and check out the same way. Your time is logged, but showing up is what counts.")
            ),
            WelcomePage(
                id: 2,
                symbol: nil,
                title: String(app: "One habit at a time"),
                body: String(app: "Start with one habit you want to build, and add more later — each keeps its own record."),
                cyclesExamples: true
            ),
        ]
    }
}

/// The first-run welcome tour: three pages, Skip and Next, then Get started on the last. A finish
/// and a skip differ only in the notification ask that follows (`FirstRun.asksNotificationsAfter`).
struct WelcomeView: View {

    let onExit: (FirstRun.Exit) -> Void

    @State private var page = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var isLast: Bool { page == WelcomePage.all.count - 1 }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Spacer()
                if !isLast {
                    Button("Skip") { onExit(.skipped) }
                }
            }
            .buttonStyle(.ghost)
            .frame(height: Size.minTouchTarget)
            .padding(.horizontal, Spacing.l)
            TabView(selection: $page) {
                ForEach(WelcomePage.all) { item in
                    WelcomePageView(page: item).tag(item.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .always))
            .indexViewStyle(.page(backgroundDisplayMode: .never))
            Button {
                if isLast { onExit(.finished) } else { withAnimation(reduceMotion ? nil : .default) { page += 1 } }
            } label: {
                Text(isLast ? LocalizedStringKey("Get started") : LocalizedStringKey("Next")).frame(maxWidth: .infinity)
            }
            .buttonStyle(.primary)
            .fullScreenActionPadding()
            .accessibilityIdentifier("welcomeAction")
        }
        .readableWidth()
        .background(Palette.paper.ignoresSafeArea())
    }
}

struct WelcomePageView: View {
    let page: WelcomePage

    /// The widget page's Not now, under its Add widget; nil in the tour.
    var onNotNow: (() -> Void)?

    @State private var showingSteps = false
    @AccessibilityFocusState private var addWidgetFocused: Bool

    /// Where the icon's top sits, as a fraction of the page's height: Android's `anchorTop`, so pages
    /// with paragraphs of different lengths keep their icon and title still from page to page.
    private static let anchorTop: CGFloat = 0.22

    /// Android's `FullScreenMessage`: the hero icon drawn bare in ink, 24 from the icon to the title,
    /// 16 from the title to the body, 32 at the sides; it scrolls when the text outgrows the page.
    /// The widget page's Add widget sits 24 below the body, as Android's, and opens the steps in a
    /// sheet; closing it returns VoiceOver's focus to the button. Not now sits 8 below it.
    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    Group {
                        if page.cyclesExamples {
                            CyclingHabitExample { HabitExampleIcon(example: $0) }
                        } else if let symbol = page.symbol {
                            Image(systemName: symbol).resizable().scaledToFit().foregroundStyle(Palette.ink)
                        } else {
                            BrandMark(color: Palette.ink)
                        }
                    }
                    .frame(width: Size.heroIcon, height: Size.heroIcon)
                    .accessibilityHidden(true)
                    .padding(.top, proxy.size.height * Self.anchorTop)
                    Text(page.title)
                        .font(AppFont.headlineSmall)
                        .foregroundStyle(Palette.ink)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.xl)
                    Text(page.body)
                        .font(AppFont.bodyMedium)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(Palette.inkMuted)
                        .padding(.top, Spacing.l)
                    if let steps = page.widgetSteps {
                        // The page's one primary, at the in-content size.
                        Button("Add widget") { showingSteps = true }
                            .buttonStyle(AppButtonStyle(kind: .primary, height: Size.minTouchTarget))
                            .accessibilityFocused($addWidgetFocused)
                            .padding(.top, Spacing.xl)
                            .sheet(isPresented: $showingSteps, onDismiss: { addWidgetFocused = true }) {
                                WidgetStepsSheet(steps: steps)
                            }
                    }
                    if let onNotNow {
                        Button("Not now", action: onNotNow)
                            .buttonStyle(.ghost)
                            .padding(.top, Spacing.s)
                    }
                }
                .padding(.horizontal, Spacing.xxl)
                .padding(.bottom, Spacing.xxl)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }
}

/// How to place the widget, behind the widget page's Add widget: a content-height sheet titled
/// Add Widget, Done trailing, the steps in `bodyMedium`.
private struct WidgetStepsSheet: View {
    let steps: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(steps)
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .screenPadding()
            }
            .navigationTitle(Text("Add Widget"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .fitsSheetToContent()
            .screenBackground()
        }
        .presentationDragIndicator(.visible)
    }
}

/// The widget page, once, after the first check-out, when `FirstRun.widgetPageOwed` says so. Not
/// now, or swiping it away, marks it seen.
struct WidgetPageView: View {

    let onDone: () -> Void

    var body: some View {
        WelcomePageView(page: WelcomePage.widget, onNotNow: onDone)
        .readableWidth()
        .background(Palette.paper.ignoresSafeArea())
    }
}
