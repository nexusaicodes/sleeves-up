import SwiftUI

/// First run's sign-in, begun from the naming page, as Android's `JoinAccountScreen`: `SyncView`'s
/// email, code and purchase steps, then the download of the account's record. The app opens only
/// once that record is here.
///
/// Until the download begins, Back in the bar returns to naming, signed out, stopping any call under
/// way: it is never held by one. From then on there is no way back: leaving the app and coming back finds the join still owed. **Try again** is always
/// offered; once `feedbackAfter` attempts have failed, **Send feedback** joins it.
struct JoinAccountView: View {
    let model: SyncModel

    var body: some View {
        if model.downloading {
            DownloadPage(model: model)
        } else {
            NavigationStack {
                SyncView(model: model)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) {
                            Button {
                                Task { await model.leaveJoin() }
                            } label: {
                                Label(String(app: "Back"), systemImage: "chevron.backward")
                            }
                        }
                    }
            }
        }
    }
}

/// The download, in the naming step's rhythm: the cycling habit example's icon (never a spinner,
/// since nothing in the app is a progress mark), the title, the line under it, the problem, and Try
/// again pinned above the bottom inset.
private struct DownloadPage: View {
    let model: SyncModel

    /// Failed attempts before Send feedback is offered: the first try and three retries.
    private static let feedbackAfter = 4

    @Environment(\.openURL) private var openURL
    @State private var noEmailApp = false

    var body: some View {
        CyclingHabitExample { example in
            VStack(spacing: 0) {
                Spacer()
                HabitExampleIcon(example: example)
                Text("Getting your habits")
                    .font(AppFont.headlineSmall)
                    .foregroundStyle(Palette.ink)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.xl)
                Text("Bringing your record to this device.")
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.l)
                if let problem = model.problem {
                    Text(SyncView.text(problem))
                        .font(AppFont.bodySmall)
                        .foregroundStyle(Palette.vermilion)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.xl)
                }
                if model.downloadFailures >= Self.feedbackAfter {
                    Button(String(app: "Send feedback"), action: sendFeedback)
                        .buttonStyle(.secondary)
                        .padding(.top, Spacing.l)
                    if noEmailApp {
                        Text(String(app: "No email app found. Address copied: \(Feedback.address)"))
                            .font(AppFont.bodySmall)
                            .foregroundStyle(Palette.inkMuted)
                            .multilineTextAlignment(.center)
                            .padding(.top, Spacing.s)
                    }
                }
                Spacer()
            }
            .padding(.horizontal, Spacing.xxl)
        }
        .safeAreaInset(edge: .bottom) {
            // Pressed while a try is under way, it does nothing: the model takes one step at a time.
            Button { Task { await model.retryDownload() } } label: {
                Text("Try again").frame(maxWidth: .infinity)
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
        }
        .readableWidth()
        .background(Palette.paper.ignoresSafeArea())
        .task { await model.onAppear() }
    }

    /// Opens the draft in a mail app, or with none, copies the address, as Settings does.
    private func sendFeedback() {
        guard let url = Feedback.thisDeviceLink() else { return }
        openURL(url) { opened in
            if !opened {
                UIPasteboard.general.string = Feedback.address
                noEmailApp = true
            }
        }
    }
}
