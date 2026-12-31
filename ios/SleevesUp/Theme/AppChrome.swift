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
        let nav = UINavigationBarAppearance()
        nav.configureWithOpaqueBackground()
        nav.backgroundColor = Palette.UI.paper
        // No rule under the bar or over the tabs: both are the page's own paper, as Android's.
        nav.shadowColor = .clear
        nav.titleTextAttributes = [
            .foregroundColor: Palette.UI.ink,
            // Top-bar title: Outfit 22 Regular, `titleLarge`, as Android's bar and the switcher.
            .font: AppFont.uiFont(display: true, size: 22, weight: .regular, textStyle: .title2),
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
        tab.shadowColor = .clear
        let label = AppFont.uiFont(display: false, size: 10, weight: .medium, textStyle: .caption2)
        // Devanagari's vowel signs rise above the capitals the bar leaves room for, into the icon.
        let raised = AppLocale.current.language.languageCode == .hindi
        let drop = UIOffset(horizontal: 0, vertical: raised ? Spacing.xxs : 0)
        for item in [tab.stackedLayoutAppearance, tab.inlineLayoutAppearance, tab.compactInlineLayoutAppearance] {
            item.normal.iconColor = Palette.UI.inkMuted
            item.normal.titleTextAttributes = [.foregroundColor: Palette.UI.inkMuted, .font: label]
            item.selected.iconColor = Palette.UI.ink
            item.selected.titleTextAttributes = [.foregroundColor: Palette.UI.ink, .font: label]
            item.normal.titlePositionAdjustment = drop
            item.selected.titlePositionAdjustment = drop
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
    /// the raised paper (`rowOnPaper()`), and they stand 2 apart, each a distinct tile at least a touch
    /// target tall, as Android's `RowGroup`.
    func screenBackground() -> some View {
        scrollContentBackground(.hidden)
            .listRowSpacing(Spacing.xxs)
            // Raises the system's own minimum, never lowers it: iOS 26's is already taller.
            .transformEnvironment(\.defaultMinListRowHeight) { $0 = max($0, Size.minTouchTarget) }
            .background(Palette.paper.ignoresSafeArea())
    }

    /// A grouped row on raised paper, as Android's cards are.
    func rowOnPaper() -> some View {
        listRowBackground(Palette.paper200)
    }
}

/// A group's label above its tiles, as Android's `RowGroup` draws one: Body in ink-muted.
struct SectionHeader: View {
    private let title: LocalizedStringKey

    init(_ title: LocalizedStringKey) { self.title = title }

    var body: some View {
        Text(title).font(AppFont.bodyMedium).foregroundStyle(Palette.inkMuted).textCase(nil)
    }
}

/// An ink symbol in the inline icon's slot, at the large scale every row's leading icon has.
struct InlineIcon: View {

    private let name: String
    @ScaledMetric(relativeTo: .subheadline) private var size: CGFloat = Size.icon

    init(_ name: String) { self.name = name }

    var body: some View {
        Image(systemName: name)
            .imageScale(.large)
            .foregroundStyle(Palette.ink)
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

/// A settings row's title 12 after its SF Symbol, in ink, as iOS settings rows are; dimmed while the
/// row is disabled, since its explicit colour would otherwise override the system's dimming. Laid out
/// here rather than by `Label`, whose gap in a list is the system's own. The symbol's slot holds its
/// width alone, so a row with an icon is no taller than one without. A `paidFeature` row ends in
/// `PaidMark`; at the accessibility text sizes the mark goes under the title, which needs the row's width.
struct SettingsLabel: View {
    private let title: LocalizedStringKey
    private let icon: String
    private let paidFeature: Bool
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.dynamicTypeSize) private var textSize
    @ScaledMetric(relativeTo: .subheadline) private var slot: CGFloat = Size.icon

    init(_ title: LocalizedStringKey, icon: String, paidFeature: Bool = false) {
        self.title = title
        self.icon = icon
        self.paidFeature = paidFeature
    }

    var body: some View {
        HStack(spacing: Spacing.m) {
            Image(systemName: icon)
                .imageScale(.large)
                .frame(width: slot)
                .accessibilityHidden(true)
            if paidFeature, textSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    Text(title)
                    PaidMark()
                }
            } else {
                Text(title)
                if paidFeature {
                    Spacer(minLength: 0)
                    PaidMark()
                }
            }
        }
        .foregroundStyle(Palette.ink.opacity(isEnabled ? 1 : Opacity.disabled))
    }
}

/// The brass crown on a row that opens a paid feature, bought or not, so its cost is known before it is
/// tapped; VoiceOver reads it in words.
private struct PaidMark: View {
    var body: some View {
        Image(systemName: "crown.fill")
            .imageScale(.large)
            .foregroundStyle(Palette.dayColor)
            .accessibilityLabel("Paid feature")
    }
}

/// A settings row that leaves the app (Safari, Mail, iOS Settings): a plain action with no chevron,
/// since a chevron promises a screen inside the app. `marked`, for a row to another app or site rather
/// than to this app's page in iOS Settings, it ends in an outward arrow, Android's
/// `AppIcons.OpenElsewhere`. An optional `value` trails it, muted, as an iOS settings row states its
/// current setting.
struct ExternalRow: View {
    private let title: LocalizedStringKey
    private let icon: String
    private let value: LocalizedStringKey?
    private let marked: Bool
    private let action: () -> Void

    init(
        _ title: LocalizedStringKey,
        icon: String,
        value: LocalizedStringKey? = nil,
        marked: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.icon = icon
        self.value = value
        self.marked = marked
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack {
                SettingsLabel(title, icon: icon)
                Spacer()
                if let value { Text(value).foregroundStyle(Palette.inkMuted) }
                if marked {
                    // The `forward` symbol mirrors itself under right-to-left.
                    Image(systemName: "arrow.up.forward").foregroundStyle(Palette.inkMuted).accessibilityHidden(true)
                }
            }
            .contentShape(Rectangle())
        }
        .accessibilityHint("Opens outside the app")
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
