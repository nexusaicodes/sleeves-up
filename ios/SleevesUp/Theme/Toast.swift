import SwiftUI

/// A transient notice drawn over a screen, Android's `AppSnackbar`: the page's inverse,
/// solid (ink under paper text, which swap in dark), `Corner.surface`, no border, icon or shadow, only
/// as wide as what it says, up to the screen's width inside the gutter, and 12 above whatever sits
/// below it. The message is centred, 16 in from the sides and 12 from top and bottom, in a row at least
/// 48 tall. Shown through `.toast(_:)`.
struct Toast: View {
    let text: String

    /// How long a notice stays (`snackbarHold`). No iOS notice carries an action, so the longer hold
    /// Android gives one has no use here.
    static let hold: Duration = .seconds(4)

    var body: some View {
        Text(text)
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.paper)
            .multilineTextAlignment(.center)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
            .frame(minHeight: Size.minTouchTarget)
            .background(Palette.ink, in: RoundedRectangle(cornerRadius: Corner.surface))
            .padding(.horizontal, Spacing.gutter)
            .padding(.bottom, Spacing.m)
            .readableWidth()
    }
}

extension View {
    /// Shows `notice` as a `Toast` at this view's foot, above the tab bar, or above the action the
    /// screen pins there (`toastFloor()`), never moving the content: it slides up over `expand` (a fade
    /// under Reduce Motion), is announced to VoiceOver, and clears after `Toast.hold`, on a swipe down
    /// past half its height, or on the escape gesture.
    func toast(_ notice: Binding<String?>) -> some View {
        modifier(ToastPresenter(notice: notice))
    }

    /// Marks a screen's pinned action, so a toast stands above it, never over it.
    func toastFloor() -> some View {
        anchorPreference(key: ToastFloor.self, value: .bounds) { $0 }
    }
}

/// The pinned action a toast stands above; nil where the screen pins none.
private struct ToastFloor: PreferenceKey {
    static let defaultValue: Anchor<CGRect>? = nil
    static func reduce(value: inout Anchor<CGRect>?, nextValue: () -> Anchor<CGRect>?) {
        value = value ?? nextValue()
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
        content.overlayPreferenceValue(ToastFloor.self) { floor in
            GeometryReader { proxy in
                toast.frame(height: max(0, floor.map { proxy[$0].minY } ?? proxy.size.height), alignment: .bottom)
                    // Clipped at the floor, so the toast slides up from it rather than over what stands
                    // below; empty space takes no touches.
                    .clipped()
            }
        }
    }

    private var toast: some View {
        ZStack(alignment: .bottom) {
            if let notice {
                Toast(text: notice)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
                    .offset(y: max(0, drag))
                    .gesture(swipeDown)
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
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
        .frame(maxWidth: .infinity)
        .animation(.expand, value: notice)
    }

    /// What the toast's time runs on: a new notice, or a drag ending, starts it over.
    private struct Hold: Equatable {
        let notice: String
        let dragging: Bool
    }

    private var swipeDown: some Gesture {
        DragGesture()
            .updating($dragging) { _, isDragging, _ in isDragging = true }
            .onChanged { drag = $0.translation.height }
            .onEnded { value in
                if value.translation.height > height / 2 || value.predictedEndTranslation.height > height {
                    notice = nil
                } else {
                    withAnimation(reduceMotion ? nil : .expand) { drag = 0 }
                }
            }
    }
}
