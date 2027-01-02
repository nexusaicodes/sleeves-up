import Shared
import SwiftUI

/// The sign-in code as six boxes drawn under one text field, Android's `CodeBoxes`, so that pasting, the
/// keyboard's suggestion and VoiceOver meet a plain field. The field's own text and cursor are never seen.
/// Left to right in every language, as the code is read.
struct CodeField: View {
    @Binding var code: String
    let focused: FocusState<SyncView.Field?>.Binding
    let signingIn: Bool
    /// The code was wrong or has expired.
    let refused: Bool
    /// The words of the problem, for VoiceOver.
    let problem: String?
    /// How many codes have been wrong: each one shakes the boxes.
    let wrongCodes: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let length = Int(SignInCode.shared.LENGTH)
    private static let maxWidth = Size.codeBoxMaxWidth * CGFloat(length) + Spacing.s * CGFloat(length - 1)

    var body: some View {
        boxes
            .contentShape(.rect)
            .onTapGesture { focused.wrappedValue = .code }
            .accessibilityHidden(true)
            .overlay {
                TextField(String(app: "Code"), text: $code, prompt: Text(verbatim: ""))
                    // Never drawn: this size makes the field as tall as a box, so a long press anywhere on
                    // one offers Paste.
                    .font(.system(size: Size.minTouchTarget))
                    .foregroundStyle(.clear)
                    .tint(.clear)
                    .textContentType(.oneTimeCode)
                    .keyboardType(.numberPad)
                    .focused(focused, equals: .code)
                    .accessibilityLabel(String(app: "Code"))
                    .accessibilityHint(problem ?? "")
            }
            .frame(maxWidth: Self.maxWidth)
            .environment(\.layoutDirection, .leftToRight)
            .modifier(Shake(count: reduceMotion ? 0 : wrongCodes))
    }

    private var boxes: some View {
        let digits = code.map(String.init)
        return HStack(spacing: Spacing.s) {
            ForEach(0..<Self.length, id: \.self) { index in
                box(
                    index < digits.count ? digits[index] : "",
                    next: focused.wrappedValue == .code && index == digits.count
                )
            }
        }
    }

    private func box(_ digit: String, next: Bool) -> some View {
        Text(verbatim: digit)
            .font(AppFont.headlineSmall)
            .monospacedDigit()
            .foregroundStyle(signingIn ? Palette.inkMuted : Palette.ink)
            .lineLimit(1)
            .minimumScaleFactor(Size.shrinkFloor)
            .frame(maxWidth: .infinity, minHeight: Size.codeBoxHeight)
            .overlay {
                RoundedRectangle(cornerRadius: Corner.cell, style: .continuous)
                    .strokeBorder(
                        refused ? Palette.vermilion : next ? Palette.ink : Palette.outline,
                        lineWidth: refused || next ? Size.emphasis : Size.hairline
                    )
            }
    }
}

/// One shake each time `count` rises, on the timeline of the shared `CodeShakeMotion`.
private struct Shake: ViewModifier {
    let count: Int

    func body(content: Content) -> some View {
        let end = Double(CodeShakeMotion.shared.DURATION_MS)
        content.keyframeAnimator(initialValue: end, trigger: count) { view, elapsed in
            view.offset(x: Spacing.s * CGFloat(CodeShakeMotion.shared.offset(elapsedMs: Float(elapsed))))
        } keyframes: { _ in
            MoveKeyframe(0)
            LinearKeyframe(end, duration: end / 1000)
        }
    }
}
