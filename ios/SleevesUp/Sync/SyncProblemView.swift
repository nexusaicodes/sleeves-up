import Shared
import SwiftUI

/// A problem in vermilion, and its way on when retrying the step's own button is not it: Update the app
/// for a newer record format, Send feedback for a purchase that failed. Android's `Problem`, on the Sync
/// screen and first run's download page.
struct SyncProblemView: View {
    let problem: SyncModel.Problem
    /// The server's words for one this build does not know, shown when they are in the app's language.
    let message: ServerMessage?
    var centred = false

    @Environment(\.openURL) private var openURL

    /// The App Store's page for the app, where an update is found.
    private static let listing = URL(string: "https://apps.apple.com/app/id\(SettingsView.appStoreId)")!

    var body: some View {
        VStack(alignment: centred ? .center : .leading, spacing: Spacing.s) {
            Text(message?.textIn(shown: AppLocale.languageCode) ?? SyncView.text(problem))
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.vermilion)
                .multilineTextAlignment(centred ? .center : .leading)
            switch problem {
            case .updateNeeded:
                Button(String(app: "Update the app")) { openURL(Self.listing) }
                    .buttonStyle(.secondary)
            case .purchaseFailed:
                SendFeedbackButton(centred: centred)
            default:
                EmptyView()
            }
        }
        .frame(maxWidth: .infinity, alignment: centred ? .center : .leading)
    }
}

/// Send feedback, opening the draft in a mail app; with none, it copies the address and says so under
/// the button, since first run has no toast.
struct SendFeedbackButton: View {
    var centred = false

    @Environment(\.openURL) private var openURL
    @State private var noEmailApp = false

    var body: some View {
        VStack(alignment: centred ? .center : .leading, spacing: Spacing.s) {
            Button(String(app: "Send feedback"), action: send)
                .buttonStyle(.secondary)
            if noEmailApp {
                Text(String(app: "No email app found. Address copied: \(Feedback.address)"))
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.ink)
                    .multilineTextAlignment(centred ? .center : .leading)
            }
        }
    }

    private func send() {
        guard let url = Feedback.thisDeviceLink() else { return }
        openURL(url) { opened in
            if !opened {
                UIPasteboard.general.string = Feedback.address
                noEmailApp = true
            }
        }
    }
}
