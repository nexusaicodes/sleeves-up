import SwiftUI

/// Shown in the app's place when the record could not be opened: what happened, Send feedback, whose
/// draft carries the recorded failure, and Try again pinned at the foot. It never offers to erase or
/// replace the record, which is still on the device.
struct RecordFailedView: View {
    let onRetry: () -> Void

    var body: some View {
        // The message scrolls in its own area above the action, as the download page's does.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    VStack(spacing: Spacing.xl) {
                        Text("Sleeves Up couldn't open its record.")
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)
                        SendFeedbackButton(centred: true)
                    }
                    .padding(Spacing.xxl)
                    .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
            Button(action: onRetry) {
                Text("Try again").frame(maxWidth: .infinity)
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
        }
        .readableWidth()
    }
}
