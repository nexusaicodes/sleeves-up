import SwiftUI
import UIKit
import UserNotifications

/// The Settings tab: Habits, notifications and the app's language, Support, and About; it stores
/// nothing of its own. Every row is led by its icon, as iOS settings rows are; the version is
/// reference text in About's footer, not a row. The Notifications row opens the app's notification settings in iOS
/// Settings, or asks for notifications when they have never been asked for (iOS shows no switch
/// until then), and reads Off while they are refused. The language row opens the app's page in iOS
/// Settings, where iOS keeps the per-app language; iOS lists a language there only while the device
/// has more than one preferred language, so the row shows only then. No rating row (no App Store
/// listing). The Sync row shows only in a build that names a sync server.
struct SettingsView: View {

    let habits: HabitStore
    /// Paid sync, in a build that names a server; nil hides its row.
    var sync: AppSync?

    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var notice: String?
    @State private var languageChoosable = Self.deviceOffersLanguageChoice
    @State private var notificationsOff = false

    static let privacyPolicy = URL(string: "https://nexusai.world/sleeves-up/privacy")!

    var body: some View {
        NavigationStack {
            List {
                Section {
                    if habits.isLocked {
                        lockedHabitsRow
                    } else {
                        NavigationLink { HabitsView(habits: habits) } label: { SettingsLabel("Habits", icon: "checklist") }
                    }
                    ExternalRow("Notifications", icon: "bell", value: notificationsOff ? "Off" : nil) {
                        Task { await openNotificationSettings() }
                    }
                    if languageChoosable {
                        ExternalRow("App language", icon: "globe") {
                            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                        }
                    }
                }
                .rowOnPaper()
                if let sync {
                    Section {
                        NavigationLink { SyncView(model: sync.model) } label: {
                            SettingsLabel("Sync across devices", icon: "arrow.triangle.2.circlepath")
                        }
                    } header: {
                        SectionHeader("Sync")
                    }
                    .rowOnPaper()
                }
                Section {
                    ExternalRow("Send feedback", icon: "envelope", action: sendFeedback)
                } header: {
                    SectionHeader("Support")
                } footer: {
                    if let notice { footnote(notice) }
                }
                .rowOnPaper()
                Section {
                    ExternalRow("Privacy policy", icon: "doc") { openURL(Self.privacyPolicy) }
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
                    .padding(.top, Spacing.xl)
                }
                .rowOnPaper()
            }
            .font(AppFont.bodyMedium)
            .screenBackground()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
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

    /// A section's footer: small and muted under the card, whatever the list's row font.
    /// The Habits row while a session runs, as Android's: dimmed, a lock where the disclosure
    /// indicator sits, at its size, in ink-muted at `disabled`, and no reason on screen; VoiceOver
    /// reads the reason as the row's value, in the switcher's words.
    private var lockedHabitsRow: some View {
        Button {} label: {
            HStack {
                SettingsLabel("Habits", icon: "checklist")
                Spacer()
                Image(systemName: "lock")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Palette.inkMuted.opacity(Opacity.disabled))
                    .accessibilityHidden(true)
            }
        }
        .disabled(true)
        .accessibilityValue(HabitText.switchLocked(habits.active.first { $0.id == habits.runningHabitId }))
    }

    private func footnote(_ text: String) -> some View {
        Text(verbatim: text).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
    }

    /// Opens the draft in a mail app, or with none, copies the address, as Android does.
    private func sendFeedback() {
        let draft = Feedback.draft(
            version: AppBuild.version, build: AppBuild.build,
            model: AppBuild.model, system: UIDevice.current.systemVersion
        )
        guard let url = Feedback.link(draft) else { return }
        openURL(url) { opened in
            if !opened {
                UIPasteboard.general.string = Feedback.address
                notice = String(app: "No email app found. Address copied: \(Feedback.address)")
            }
        }
    }
}
