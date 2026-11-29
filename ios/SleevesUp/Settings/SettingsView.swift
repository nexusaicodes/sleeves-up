import SwiftUI
import UIKit

/// The Settings tab: the Habits link, the app's language and About, and no state of its own. The
/// language row opens the app's page in iOS Settings, where iOS keeps the per-app language, so the
/// app stores no choice of its own. iOS lists a language on that page only while the device has
/// more than one preferred language, so the row shows only then; with one, the app follows it and
/// there is nothing to choose. No rating row (no App Store listing).
struct SettingsView: View {

    let habits: HabitStore

    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var notice: String?
    @State private var languageChoosable = Self.deviceOffersLanguageChoice

    static let privacyPolicy = URL(string: "https://nexusai.world/sleeves-up/privacy")!

    var body: some View {
        NavigationStack {
            List {
                Section {
                    NavigationLink("Habits") { HabitsView(habits: habits) }
                        .disabled(habits.isLocked)
                } footer: {
                    if habits.isLocked { Text(HabitText.switchLocked(habits.active.first { $0.id == habits.runningHabitId })) }
                }
                .rowOnPaper()
                if languageChoosable {
                    Section {
                        ExternalRow("App language") {
                            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                        }
                    } header: {
                        SectionHeader("Language")
                    }
                    .rowOnPaper()
                }
                Section {
                    LabeledContent {
                        Text(String(app: "Version \(AppBuild.version) (build \(AppBuild.build))"))
                    } label: {
                        Text(verbatim: "Sleeves Up")
                    }
                    Text(verbatim: "Nexus AI Technology Labs").foregroundStyle(Palette.inkMuted)
                    NavigationLink("What this app collects") { PrivacyView() }
                    ExternalRow("Privacy policy") { openURL(Self.privacyPolicy) }
                    ExternalRow("Send feedback", action: sendFeedback)
                    NavigationLink("Licences") { LicensesView() }
                } header: {
                    SectionHeader("About")
                }
                .rowOnPaper()
                if let notice {
                    Section { Text(notice).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted) }
                        .rowOnPaper()
                }
            }
            .font(AppFont.bodyLarge)
            .screenBackground()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { languageChoosable = Self.deviceOffersLanguageChoice }
        }
    }

    /// Whether the app's page in iOS Settings carries a language choice: only while the device
    /// lists more than one preferred language.
    private static var deviceOffersLanguageChoice: Bool { Locale.preferredLanguages.count > 1 }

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
