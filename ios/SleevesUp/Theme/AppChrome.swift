import SwiftUI
import UIKit

/// The system chrome in the app's colours and type. The bars stay UIKit's own (the tab bar, the
/// navigation bar and its back button, swipe-back), so the app behaves as iOS apps do; only their
/// paint changes: paper behind, ink for what is selected or titled, Outfit titles, Manrope labels.
/// UIKit's appearance proxies hold fonts rather than text styles, and reach only bars created after
/// they are set, so a text-size change while the app runs rebuilds the appearances and hands them to
/// every bar already on screen (`refreshLiveBars`).
enum AppChrome {

    /// The bars' paint at the current text size.
    private struct Appearances {
        let nav: UINavigationBarAppearance
        let tab: UITabBarAppearance
        let segmentSelected: [NSAttributedString.Key: Any]
        let segmentNormal: [NSAttributedString.Key: Any]
    }

    /// The text size the bars were last painted at.
    @MainActor private static var paintedCategory: UIContentSizeCategory?

    /// Set once, before the first bar is drawn.
    @MainActor
    static func install() {
        paintedCategory = UIApplication.shared.preferredContentSizeCategory
        let paint = appearances()
        UINavigationBar.appearance().standardAppearance = paint.nav
        UINavigationBar.appearance().scrollEdgeAppearance = paint.nav
        UINavigationBar.appearance().compactAppearance = paint.nav
        UITabBar.appearance().standardAppearance = paint.tab
        UITabBar.appearance().scrollEdgeAppearance = paint.tab

        // The welcome tour's page dots.
        UIPageControl.appearance().currentPageIndicatorTintColor = Palette.UI.ink
        UIPageControl.appearance().pageIndicatorTintColor = Palette.UI.outline

        UISegmentedControl.appearance().selectedSegmentTintColor = Palette.UI.ink
        UISegmentedControl.appearance().backgroundColor = Palette.UI.paper200
        UISegmentedControl.appearance().setTitleTextAttributes(paint.segmentSelected, for: .selected)
        UISegmentedControl.appearance().setTitleTextAttributes(paint.segmentNormal, for: .normal)
    }

    /// After a text-size change: new bars take the proxies, bars already on screen are handed the
    /// rebuilt appearances directly.
    @MainActor
    static func refreshLiveBars() {
        // UIKit also posts the notification when nothing changed (at launch, for one); re-painting
        // live bars then is wasted work at best.
        let category = UIApplication.shared.preferredContentSizeCategory
        guard category != paintedCategory else { return }
        install()
        let paint = appearances()
        let windows = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
        for window in windows { apply(paint, to: window) }
    }

    @MainActor
    private static func apply(_ paint: Appearances, to view: UIView) {
        if let bar = view as? UINavigationBar {
            bar.standardAppearance = paint.nav
            bar.scrollEdgeAppearance = paint.nav
            bar.compactAppearance = paint.nav
        } else if let bar = view as? UITabBar {
            bar.standardAppearance = paint.tab
            bar.scrollEdgeAppearance = paint.tab
        } else if let control = view as? UISegmentedControl {
            control.setTitleTextAttributes(paint.segmentSelected, for: .selected)
            control.setTitleTextAttributes(paint.segmentNormal, for: .normal)
        }
        for child in view.subviews { apply(paint, to: child) }
    }

    @MainActor
    private static func appearances() -> Appearances {
        let hairline = Palette.UI.outline.withAlphaComponent(Opacity.divider)

        let nav = UINavigationBarAppearance()
        nav.configureWithOpaqueBackground()
        nav.backgroundColor = Palette.UI.paper
        nav.shadowColor = hairline
        nav.titleTextAttributes = [
            .foregroundColor: Palette.UI.ink,
            // Top-bar title: Outfit 22 Regular, `titleLarge`, as Android's bar and the switcher.
            .font: AppFont.uiFont(display: true, size: 22, weight: .regular, textStyle: .title2),
        ]
        nav.largeTitleTextAttributes = [
            .foregroundColor: Palette.UI.ink,
            .font: AppFont.uiFont(display: true, size: 32, weight: .semibold, textStyle: .largeTitle),
        ]
        let button = UIBarButtonItemAppearance()
        button.normal.titleTextAttributes = [
            // Label, 14 Medium: every button's label but the Check-In action's.
            .font: AppFont.uiFont(display: false, size: 14, weight: .medium, textStyle: .callout),
        ]
        nav.buttonAppearance = button
        nav.backButtonAppearance = button

        let tab = UITabBarAppearance()
        tab.configureWithOpaqueBackground()
        tab.backgroundColor = Palette.UI.paper
        tab.shadowColor = hairline
        let label = AppFont.uiFont(display: false, size: 10, weight: .medium, textStyle: .caption2)
        for item in [tab.stackedLayoutAppearance, tab.inlineLayoutAppearance, tab.compactInlineLayoutAppearance] {
            item.normal.iconColor = Palette.UI.inkMuted
            item.normal.titleTextAttributes = [.foregroundColor: Palette.UI.inkMuted, .font: label]
            item.selected.iconColor = Palette.UI.ink
            item.selected.titleTextAttributes = [.foregroundColor: Palette.UI.ink, .font: label]
        }

        let segment = AppFont.uiFont(display: false, size: 13, weight: .medium, textStyle: .footnote)
        return Appearances(
            nav: nav,
            tab: tab,
            segmentSelected: [.foregroundColor: Palette.UI.paper, .font: segment],
            segmentNormal: [.foregroundColor: Palette.UI.ink, .font: segment]
        )
    }
}

extension View {
    /// A screen on the app's paper: a `List` or `Form` drops its grouped grey for it, its rows sit on
    /// the raised paper (`rowOnPaper()`), and they stand 2 apart, each a distinct tile, as Android's
    /// `RowGroup`.
    func screenBackground() -> some View {
        scrollContentBackground(.hidden)
            .listRowSpacing(Spacing.xxs)
            .background(Palette.paper.ignoresSafeArea())
    }

    /// A grouped row on raised paper, as Android's cards are.
    func rowOnPaper() -> some View {
        listRowBackground(Palette.paper200)
    }
}

/// A grouped list's section heading as iOS draws one: a muted heading above the card, set apart
/// from the rows a list-wide font would otherwise give it.
struct SectionHeader: View {
    private let title: LocalizedStringKey

    init(_ title: LocalizedStringKey) { self.title = title }

    var body: some View {
        Text(title).font(AppFont.titleMedium).foregroundStyle(Palette.inkMuted).textCase(nil)
    }
}

/// A settings row's title led by its SF Symbol, in ink, as iOS settings rows are; dimmed while the
/// row is disabled, since its explicit colour would otherwise override the system's dimming.
struct SettingsLabel: View {
    private let title: LocalizedStringKey
    private let icon: String
    @Environment(\.isEnabled) private var isEnabled

    init(_ title: LocalizedStringKey, icon: String) {
        self.title = title
        self.icon = icon
    }

    var body: some View {
        Label {
            Text(title)
        } icon: {
            Image(systemName: icon)
        }
        .foregroundStyle(Palette.ink.opacity(isEnabled ? 1 : Opacity.disabled))
    }
}

/// A settings row that leaves the app (Safari, Mail, iOS Settings): a plain action with no chevron,
/// since a chevron promises a screen inside the app. An optional `value` trails it, muted, as an
/// iOS settings row states its current setting.
struct ExternalRow: View {
    private let title: LocalizedStringKey
    private let icon: String
    private let value: LocalizedStringKey?
    private let action: () -> Void

    init(_ title: LocalizedStringKey, icon: String, value: LocalizedStringKey? = nil, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.value = value
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack {
                SettingsLabel(title, icon: icon)
                if let value {
                    Spacer()
                    Text(value).foregroundStyle(Palette.inkMuted)
                }
            }
            .contentShape(Rectangle())
        }
        .accessibilityHint("Opens outside the app")
    }
}

/// A row's trailing chevron where the row is a button rather than a `NavigationLink` (it opens a
/// sheet, or pushes once a sheet has closed), drawn as the system draws a `NavigationLink`'s
/// disclosure indicator, so these rows match Settings'. `chevron.forward` mirrors under right to left.
struct DisclosureChevron: View {
    var body: some View {
        Image(systemName: "chevron.forward")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(Color(uiColor: .tertiaryLabel))
            .accessibilityHidden(true)
    }
}

/// Corner radii, Spark's shape scale: a raised surface holding content (cards, toasts, the gate's
/// panel, a group of tiles' outer corners), a calendar day cell, and a chart bar's top corners and a
/// group's inner ones.
enum Corner {
    static let surface: CGFloat = 16
    static let cell: CGFloat = 8
    static let chartBar: CGFloat = 4
    static let tileInner: CGFloat = 4

    /// One tile of a group drawn outside a `List`, Android's `RowGroup`: the group's outer corners
    /// `surface`, its inner ones `tileInner`, so the tiles 2 apart read as one group.
    static func tile(first: Bool, last: Bool) -> UnevenRoundedRectangle {
        UnevenRoundedRectangle(cornerRadii: RectangleCornerRadii(
            topLeading: first ? surface : tileInner,
            bottomLeading: last ? surface : tileInner,
            bottomTrailing: last ? surface : tileInner,
            topTrailing: first ? surface : tileInner
        ))
    }
}
