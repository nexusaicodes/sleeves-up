import Shared
import SwiftUI

/// The Sync screen, pushed from Settings: each step of the shared setup flow in turn (email, code,
/// purchase, recovery key, merge preview), then sync's controls once it is on. Its state is
/// `SyncModel`'s, as Android's `SyncScreen` reads `SyncViewModel`'s.
struct SyncView: View {
    let model: SyncModel

    @State private var email = ""
    @State private var code = ""
    @State private var typedKey = ""

    var body: some View {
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
        .screenBackground()
        .navigationTitle(Text(String(app: "Sync")))
        .navigationBarTitleDisplayMode(.inline)
        .disabled(model.busy)
        .task { await model.onAppear() }
    }

    @ViewBuilder private var content: some View {
        switch model.progress.step {
        case .email:
            heading("Sync your record")
            body("Sign in with your email to keep your record and your check-ins in step on every device you use. Your record is encrypted on this device before it leaves, and only your devices can read it.")
            TextField(String(app: "Email"), text: $email)
                .textContentType(.emailAddress)
                .keyboardType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            action("Send code", enabled: email.contains("@")) { await model.submitEmail(email) }
        case .code:
            translated(String(app: "Enter the 6-digit code sent to \(model.progress.email ?? "")."))
            TextField(String(app: "Code"), text: $code)
                .textContentType(.oneTimeCode)
                .keyboardType(.numberPad)
            action("Sign in", enabled: !code.isEmpty) { await model.submitCode(code) }
            action("Use another email", style: .tertiary) { await model.changeEmail() }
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
        if model.progress.step != .email {
            action("Turn off sync", style: .tertiary) { await model.turnOff() }
        }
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
