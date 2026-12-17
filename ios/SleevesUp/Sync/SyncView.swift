import Shared
import SwiftUI

/// The Sync screen, pushed from Settings: each step of the shared setup flow in turn (email, code,
/// purchase, recovery key, merge preview), then sync's controls once it is on. Its state is
/// `SyncModel`'s, as Android's `SyncScreen` reads `SyncViewModel`'s. On the email step it opens on
/// `SyncIntroView` each time; the email and code steps are full-screen pages in the naming step's
/// rhythm, and the steps after them a list.
struct SyncView: View {
    let model: SyncModel

    @State private var email = ""
    @State private var code = ""
    @State private var typedKey = ""
    /// The introduction has been read through, for as long as this screen is open.
    @State private var introDone = false
    @FocusState private var fieldFocused: Bool

    var body: some View {
        Group {
            if !model.loaded {
                Color.clear
            } else if model.progress.step == .email && !introDone {
                SyncIntroView(price: model.price) { introDone = true }
            } else if onSignIn {
                signIn
            } else {
                steps
            }
        }
        .screenBackground()
        .navigationTitle(Text(String(app: "Sync")))
        .navigationBarTitleDisplayMode(.inline)
        .disabled(model.busy)
        .task { await model.onAppear() }
    }

    /// The email or code step is on screen, past the introduction.
    private var onSignIn: Bool {
        model.loaded && ((model.progress.step == .email && introDone) || model.progress.step == .code)
    }

    private var onCode: Bool { model.progress.step == .code }

    /// The email or code step, as Android's `NameHabitScreen` lays out a full-screen step: the title,
    /// 16 to the line under it, 24 to the field, the problem under the field with its line's space held,
    /// 32 from the sides; the primary pinned 16 above the bottom inset. The field takes focus on arrival.
    private var signIn: some View {
        ScrollView {
            VStack(spacing: 0) {
                Text(onCode ? String(app: "Check your email") : String(app: "Enter your email"))
                    .font(AppFont.headlineSmall)
                    .foregroundStyle(Palette.ink)
                    .multilineTextAlignment(.center)
                Text(
                    onCode
                        ? String(app: "Enter the 6-digit code sent to \(model.progress.email ?? "").")
                        : String(app: "We'll send you a 6-digit code to sign in. A new email starts a new account.")
                )
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .multilineTextAlignment(.center)
                .padding(.top, Spacing.l)
                Group {
                    if onCode {
                        lineField(String(app: "Code"), text: $code)
                            .textContentType(.oneTimeCode)
                            .keyboardType(.numberPad)
                    } else {
                        lineField(String(app: "Email"), text: $email)
                            .textContentType(.emailAddress)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                }
                .padding(.top, Spacing.xl)
                Text(model.problem.map(Self.text) ?? " ")
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.vermilion)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.xs)
                    .accessibilityHidden(model.problem == nil)
                if onCode {
                    action("Use another email", style: .tertiary) {
                        code = ""
                        await model.changeEmail()
                    }
                    .padding(.top, Spacing.s)
                }
            }
            .padding(.horizontal, Spacing.xxl)
            .padding(.top, Spacing.xxl)
            .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom) {
            Group {
                if onCode {
                    Button { Task { await model.submitCode(code) } } label: {
                        Text(String(app: "Sign in")).frame(maxWidth: .infinity)
                    }
                    .disabled(code.count != 6)
                } else {
                    Button { Task { await model.submitEmail(email) } } label: {
                        Text(String(app: "Send code")).frame(maxWidth: .infinity)
                    }
                    .disabled(!email.contains("@"))
                }
            }
            .buttonStyle(.primary)
            .fullScreenActionPadding()
        }
        .readableWidth()
        .onAppear { fieldFocused = true }
        .onChange(of: model.progress.step) { fieldFocused = true }
    }

    /// The naming step's field at body size: the text centred over a rule, a hairline in `outline` at
    /// rest, an emphasis-width ink line while focused, vermilion while a problem shows.
    private func lineField(_ label: String, text: Binding<String>) -> some View {
        TextField(label, text: text, prompt: Text(verbatim: label).foregroundStyle(Palette.inkMuted))
            .font(AppFont.bodyLarge)
            .foregroundStyle(Palette.ink)
            .multilineTextAlignment(.center)
            .padding(Spacing.l)
            .focused($fieldFocused)
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(model.problem != nil ? Palette.vermilion : fieldFocused ? Palette.ink : Palette.outline)
                    .frame(height: fieldFocused || model.problem != nil ? 2 : 1)
            }
    }

    /// The steps after sign-in, as a list.
    private var steps: some View {
        List {
            if model.loaded {
                Section {
                    content
                } footer: {
                    if let problem = model.problem {
                        Text(Self.text(problem)).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
                    }
                }
                .rowOnPaper()
            }
        }
        .font(AppFont.bodyMedium)
    }

    @ViewBuilder private var content: some View {
        switch model.progress.step {
        case .purchase:
            heading("Unlock Sync")
            body("One purchase, yours for good. It covers every device you sign in on with this email.")
            if model.pending { body("Your payment is pending. Sync unlocks once it goes through.") }
            if let price = model.price {
                translatedAction(String(app: "Buy for \(price)")) { await model.buy() }
            } else {
                action("Buy") { await model.buy() }
            }
            action("Restore purchase", style: .tertiary) { await model.restore() }
        case .createKey:
            heading("Your Recovery Key")
            body("Save this key somewhere safe. You need it to turn on sync on another device, and without it nobody can open your synced record, not even us.")
            if let key = model.recoveryKey {
                Text(verbatim: key)
                    .font(AppFont.bodyLarge)
                    .environment(\.layoutDirection, .leftToRight)
                    .textSelection(.enabled)
            }
            action("I've saved it") { await model.confirmKeySaved() }
        case .enterKey:
            heading("Enter Your Recovery Key")
            body("Type the recovery key you saved when you first turned on sync.")
            TextField(String(app: "Recovery key"), text: $typedKey)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled()
                .environment(\.layoutDirection, .leftToRight)
            action("Continue", enabled: !typedKey.isEmpty) { await model.submitKey(typedKey) }
        case .mergePreview:
            heading("Merge Records")
            if let preview = model.preview {
                let sessions = String(app: "\(preview.newSessions) sessions")
                let habits = String(app: "\(preview.newHabits) habits")
                translated(String(app: "Your account adds \(sessions) and \(habits) to this device. Nothing here is removed."))
            }
            action("Merge") { await model.confirmMerge() }
        default:
            heading("Sync Is On")
            translated(String(app: "Signed in as \(model.progress.email ?? "")."))
            action("Sync now") { await model.syncNow() }
        }
        action("Turn off sync", style: .tertiary) { await model.turnOff() }
    }

    private func heading(_ key: String.LocalizationValue) -> some View {
        Text(String(app: key)).font(AppFont.titleLarge)
    }

    private func body(_ key: String.LocalizationValue) -> some View {
        Text(String(app: key)).font(AppFont.bodyMedium).foregroundStyle(Palette.inkMuted)
    }

    /// Text already in the app's language.
    private func translated(_ text: String) -> some View {
        Text(verbatim: text).font(AppFont.bodyMedium).foregroundStyle(Palette.inkMuted)
    }

    private func action(
        _ key: String.LocalizationValue, style: AppButtonStyle = .primary, enabled: Bool = true,
        _ run: @escaping () async -> Void
    ) -> some View {
        Button(String(app: key)) { Task { await run() } }
            .buttonStyle(style)
            .disabled(!enabled)
    }

    /// A primary button whose label is already in the app's language.
    private func translatedAction(_ label: String, _ run: @escaping () async -> Void) -> some View {
        Button { Task { await run() } } label: { Text(verbatim: label) }
            .buttonStyle(.primary)
    }

    static func text(_ problem: SyncModel.Problem) -> String {
        switch problem {
        case .unreachable: String(app: "Can't reach sync. Check your connection and try again.")
        case .badCode: String(app: "That code isn't right.")
        case .codeExpired: String(app: "That code has expired. Send a new one.")
        case .badKey: String(app: "That isn't a recovery key. It has 52 letters and digits.")
        case .wrongKey: String(app: "That key doesn't open this account's record.")
        case .notPaid: String(app: "No purchase found for this account.")
        case .purchaseFailed: String(app: "The purchase didn't go through.")
        case .updateNeeded: String(app: "Another device uses a newer version. Update the app to keep syncing.")
        }
    }
}
