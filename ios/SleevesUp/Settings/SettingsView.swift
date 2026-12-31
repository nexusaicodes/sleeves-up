import SwiftUI
import UIKit
import UserNotifications

/// The Settings tab, in Android's three groups: what applies to the whole app (Sync and the app
/// language, untitled, since their labels say what they are), what applies to each habit (Habits),
/// and the links about the app (About); it stores nothing of its own. A header names a group's
/// kind, not its size. Every row is led by its icon, as iOS settings rows are; the version is
/// reference text in About's footer, not a row. The Notifications row opens the app's notification
/// settings in iOS Settings, or asks for notifications when they have never been asked for (iOS
/// shows no switch until then), and reads Off while they are refused. The language row opens the
/// app's page in iOS Settings, where iOS keeps the per-app language; iOS lists a language there only
/// while the device has more than one preferred language, so the row shows only then. The rating
/// row opens the App Store's write-a-review page, Android's Rate on Google Play. The Sync row shows
/// whenever sync could be opened (`AppSync.open`).
struct SettingsView: View {

    let habits: HabitStore
    /// Paid sync; nil, when it could not be opened, hides its row.
    var sync: AppSync?

    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var notice: String?
    /// The habit sheet to open over Settings.
    @State private var door: HabitDoor?
    @State private var languageChoosable = Self.deviceOffersLanguageChoice
    @State private var notificationsOff = false

    static let privacyPolicy = URL(string: "https://nexusai.world/sleeves-up/privacy")!
    /// The app's Apple ID in App Store Connect. A placeholder until #153 sets the real one.
    static let appStoreId = "0000000000"
    static let writeReview = URL(string: "https://apps.apple.com/app/id\(appStoreId)?action=write-review")!

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if let sync {
                        NavigationLink { SyncView(model: sync.model) } label: {
                            SettingsLabel(
                                "Sync across devices", icon: "laptopcomputer.and.iphone",
                                paidFeature: !sync.model.isOn
                            )
                        }
                        // Until sync is set up, the crown takes the disclosure indicator's place.
                        .navigationLinkIndicatorVisibility(sync.model.isOn ? .automatic : .hidden)
                        .listRowBackground(Palette.paper200.overlay { if !sync.model.isOn { PaidEdge() } })
                    }
                    if languageChoosable {
                        ExternalRow("App language", icon: "globe") {
                            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                        }
                    }
                }
                .rowOnPaper()
                Section {
                    if habits.isLocked {
                        lockedHabitsRow
                    } else {
                        // Opens a sheet in place, so no chevron promises a screen.
                        Button { door = .switcher } label: {
                            SettingsLabel("Manage habits", icon: "checklist")
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .contentShape(Rectangle())
                        }
                        .accessibilityIdentifier("manageHabits")
                    }
                    ExternalRow("Manage notifications", icon: "bell", value: notificationsOff ? "Off" : nil) {
                        Task { await openNotificationSettings() }
                    }
                } header: {
                    SectionHeader("Habits")
                }
                .rowOnPaper()
                Section {
                    ExternalRow("Privacy policy", icon: "doc", marked: true) { openURL(Self.privacyPolicy) }
                    ExternalRow("Send feedback", icon: "envelope", marked: true, action: sendFeedback)
                    ExternalRow("Rate on the App Store", icon: "star", marked: true, action: rate)
                    NavigationLink { LicensesView() } label: { SettingsLabel("Licences", icon: "book") }
                } header: {
                    SectionHeader("About")
                } footer: {
                    VStack(spacing: Spacing.xxs) {
                        Text(verbatim: "Sleeves Up").font(AppFont.bodyMediumEmphasis)
                        Text(verbatim: "Nexus AI Technology Labs").font(AppFont.bodySmall)
                        Text(String(app: "Version \(AppBuild.version) (build \(AppBuild.build))"))
                            .font(AppFont.bodySmall)
                    }
                    .foregroundStyle(Palette.inkMuted)
                    .frame(maxWidth: .infinity)
                    // With the footer's own inset above it, about Android's 16 under the tiles.
                    .padding(.top, Spacing.s)
                }
                .rowOnPaper()
            }
            .font(AppFont.bodyMedium)
            .listGutter()
            .screenBackground()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .habitSheets(habits, open: $door)
            .toast($notice)
        }
        .task { await refreshNotificationStatus() }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active else { return }
            languageChoosable = Self.deviceOffersLanguageChoice
            Task { await refreshNotificationStatus() }
        }
    }

    /// Whether the app's page in iOS Settings carries a language choice: only while the device
    /// lists more than one preferred language.
    private static var deviceOffersLanguageChoice: Bool { Locale.preferredLanguages.count > 1 }

    private func refreshNotificationStatus() async {
        notificationsOff = await UNUserNotificationCenter.current().notificationSettings()
            .authorizationStatus == .denied
    }

    /// Asks for notifications when they have never been asked for; otherwise opens the app's
    /// notification settings in iOS Settings, where they are turned on or off.
    private func openNotificationSettings() async {
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        if status == .notDetermined {
            await NotificationAsk.ifUndetermined()
            await refreshNotificationStatus()
        } else if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
            openURL(url)
        }
    }

    /// The Habits row while a session runs, as Android's: dimmed, a lock where the disclosure
    /// indicator sits, at its size, in ink-muted at `disabled`, and no reason on screen; VoiceOver
    /// reads the reason as the row's value, in the switcher's words.
    private var lockedHabitsRow: some View {
        Button {} label: {
            HStack {
                SettingsLabel("Manage habits", icon: "checklist")
                Spacer()
                Image(systemName: "lock")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Palette.inkMuted.opacity(Opacity.disabled))
                    .accessibilityHidden(true)
            }
        }
        .disabled(true)
        .accessibilityValue(HabitText.switchLocked(habits.running))
    }

    /// Opens the App Store's write-a-review page, or when nothing opens it, copies the link, as
    /// Android does with its Play listing.
    private func rate() {
        openURL(Self.writeReview) { opened in
            if !opened {
                UIPasteboard.general.string = Self.writeReview.absoluteString
                notice = String(app: "No browser found. Link copied to the clipboard.")
            }
        }
    }

    /// Opens the draft in a mail app, or with none, copies the address, as Android does.
    private func sendFeedback() {
        guard let url = Feedback.thisDeviceLink() else { return }
        openURL(url) { opened in
            if !opened {
                UIPasteboard.general.string = Feedback.address
                notice = String(app: "No email app found. Address copied: \(Feedback.address)")
            }
        }
    }
}
