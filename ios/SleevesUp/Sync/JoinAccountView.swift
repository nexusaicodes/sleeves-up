import SwiftUI

/// First run's sign-in, begun from the naming page, as Android's `JoinAccountScreen`: `SyncView`'s
/// email, code and purchase steps, then the download of the account's record. The app opens only
/// once that record is here.
///
/// Until the download begins, Back in the bar returns to naming, signed out, stopping any call under
/// way: it is never held by one. From then on there is no way back: leaving the app and coming back finds the
/// join still owed. **Try again** is always offered; once `feedbackAfter` attempts have failed, **Send
/// feedback** joins it.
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

    var body: some View {
        // The message scrolls in its own area above the action, as Android's does, so none of it is cut
        // off at a large text size or drawn under the pinned button.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    message
                        .padding(Spacing.xxl)
                        .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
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
        .onDisappear(perform: model.onDisappear)
    }

    private var message: some View {
        CyclingHabitExample { example in
            VStack(spacing: 0) {
                HabitExampleIcon(example: example)
                Text("Getting your habits")
                    .font(AppFont.headlineSmall)
                    .foregroundStyle(Palette.ink)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.top, Spacing.xl)
                Text("Bringing your record to this device.")
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.l)
                if let problem = model.problem {
                    SyncProblemView(problem: problem, message: model.message, centred: true)
                        .padding(.top, Spacing.xl)
                }
                // Some problems bring their own Send feedback.
                if model.downloadFailures >= Self.feedbackAfter, model.problem?.offersFeedback != true {
                    SendFeedbackButton(centred: true)
                        .padding(.top, Spacing.l)
                }
            }
        }
    }
}
