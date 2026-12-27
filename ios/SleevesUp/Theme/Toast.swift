import SwiftUI

/// A transient notice drawn over a screen, Android's `AppSnackbar`: the page's inverse (ink at
/// `Opacity.snackbar`, paper text, which swap in dark), `Corner.surface`, no border, icon or shadow,
/// the screen's width inside the gutter and 8 below whatever sits above it. The message is
/// start-aligned, 16 in from the sides and 12 from top and bottom, in a row at least 48 tall. Shown
/// through `.toast(_:)`.
struct Toast: View {
    let text: String

    /// How long a notice stays (`snackbarHold`). No iOS notice carries an action, so the longer hold
    /// Android gives one has no use here.
    static let hold: Duration = .seconds(4)

    var body: some View {
        Text(text)
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.paper)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
            .frame(maxWidth: .infinity, minHeight: Size.minTouchTarget, alignment: .leading)
            .background(Palette.ink.opacity(Opacity.snackbar), in: RoundedRectangle(cornerRadius: Corner.surface))
            .padding(.horizontal, Spacing.gutter)
            .padding(.top, Spacing.s)
            .readableWidth()
    }
}

extension View {
    /// Shows `notice` as a `Toast` over this view's top edge, under the navigation bar, never moving
    /// the content: it slides down over `expand` (a fade under Reduce Motion), is announced to
    /// VoiceOver, and clears after `Toast.hold`, on a swipe up past half its height, or on the
    /// escape gesture.
    func toast(_ notice: Binding<String?>) -> some View {
        modifier(ToastPresenter(notice: notice))
    }
}

private struct ToastPresenter: ViewModifier {
    @Binding var notice: String?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var drag: CGFloat = 0
    @State private var height: CGFloat = 0
    /// A finger dragging the toast, whose time waits until it lets go and then starts over. A gesture
    /// state, so a drag the system cancels lets go too.
    @GestureState private var dragging = false

    func body(content: Content) -> some View {
        content.overlay(alignment: .top) {
            ZStack(alignment: .top) {
                if let notice {
                    Toast(text: notice)
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
                        .offset(y: min(0, drag))
                        .gesture(swipeUp)
                        .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                        .accessibilityAction(.escape) { self.notice = nil }
                        .task(id: notice) {
                            drag = 0
                            AccessibilityNotification.Announcement(notice).post()
                        }
                        .task(id: Hold(notice: notice, dragging: dragging)) {
                            guard !dragging else { return }
                            try? await Task.sleep(for: Toast.hold)
                            guard !Task.isCancelled else { return }
                            self.notice = nil
                        }
                }
            }
            // The whole content area, clipped, so the toast slides out from under the bar's edge
            // rather than over it; empty space takes no touches.
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .clipped()
            .animation(.expand, value: notice)
        }
    }

    /// What the toast's time runs on: a new notice, or a drag ending, starts it over.
    private struct Hold: Equatable {
        let notice: String
        let dragging: Bool
    }

    private var swipeUp: some Gesture {
        DragGesture()
            .updating($dragging) { _, isDragging, _ in isDragging = true }
            .onChanged { drag = $0.translation.height }
            .onEnded { value in
                if -value.translation.height > height / 2 || -value.predictedEndTranslation.height > height {
                    notice = nil
                } else {
                    withAnimation(reduceMotion ? nil : .expand) { drag = 0 }
                }
            }
    }
}
