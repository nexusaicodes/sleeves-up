import Shared
import SwiftUI

/// The Sync screen, pushed from Settings: each step of the shared setup flow in turn (email, code,
/// purchase, merge preview), then where sync stands once it is on. Its state is `SyncModel`'s, as
/// Android's `SyncScreen` reads `SyncViewModel`'s. On the email step it opens on `SyncIntroView` each
/// time; the email and code steps are full-screen pages in Android's `FullScreenMessage` rhythm, and the
/// steps after them a list. First run's sign-in (`JoinAccountView`) shows it too, with no introduction
/// (the naming page's button already said what this is) and no Cancel, since its Back is the way out.
///
/// While a call runs, its own button says what it is doing and only the step's actions wait on it:
/// the screen and the navigation bar's Back stay live. Before setup finishes, Cancel on the purchase
/// and merge steps leaves it, signed out; once it has finished there is no way out.
struct SyncView: View {
    let model: SyncModel

    @State private var email = ""
    @State private var code = ""
    /// The introduction has been read through, for as long as this screen is open.
    @State private var introDone = false
    @State private var noEmailApp = false
    /// The page's one field, by which it is: each page's field takes focus on arrival.
    private enum Field { case email, code }
    @FocusState private var focused: Field?
    @Environment(\.openURL) private var openURL

    /// The App Store's page for the app, where an update is found.
    private static let listing = URL(string: "https://apps.apple.com/app/id\(SettingsView.appStoreId)")!

    var body: some View {
        Group {
            if !model.loaded {
                Color.clear
            } else if model.step == .email && !introDone && !model.joining
                && model.problem != .signedOut && model.note == nil {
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
        .task { await model.onAppear() }
        // Each round that ends, whoever started it, refreshes the finished page.
        .onChange(of: model.roundsEnded) { Task { await model.roundEnded() } }
    }

    /// The email or code step is on screen, past the introduction.
    private var onSignIn: Bool {
        model.loaded && (model.step == .email || model.step == .code)
    }

    private var onCode: Bool { model.step == .code }

    /// The email or code step, as Android's `FullScreenMessage` with `anchorTop`: the hero icon's top at
    /// the full-screen anchor, 24 to the title, 16 to the line under it, 24 to the field, the problem
    /// under the field, 32 from the sides; the primary pinned 16 above the bottom inset. The field takes
    /// focus on arrival, and the code signs in by itself once its sixth digit is in.
    private var signIn: some View {
        // The page scrolls in its own area above the action, clipped there as Android's column is,
        // so with the keyboard up the links never draw over the pinned button.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    VStack(spacing: 0) {
                        Image(systemName: onCode ? "envelope.open" : "envelope")
                            .resizable().scaledToFit()
                            .foregroundStyle(Palette.ink)
                            .frame(width: Size.heroIcon, height: Size.heroIcon)
                            .accessibilityHidden(true)
                            .padding(.top, proxy.size.height * Size.fullScreenAnchor)
                        Text(onCode ? String(app: "Check your email") : String(app: "Enter your email"))
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .padding(.top, Spacing.xl)
                        Text(
                            onCode
                                ? String(app: "Enter the 6-digit code sent to \(model.email ?? "").")
                                : String(app: "We'll send you a 6-digit code to sign in. A new email starts a new account.")
                        )
                        .font(AppFont.bodyMedium)
                        .foregroundStyle(Palette.inkMuted)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.l)
                        Group {
                            if onCode {
                                lineField(String(app: "Code"), text: $code, field: .code)
                                    .textContentType(.oneTimeCode)
                                    .keyboardType(.numberPad)
                            } else {
                                lineField(String(app: "Email"), text: $email, field: .email)
                                    .textContentType(.emailAddress)
                                    .keyboardType(.emailAddress)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                            }
                        }
                        .padding(.top, Spacing.xl)
                        problemLine(centred: true)
                            .padding(.top, Spacing.xs)
                        if onCode {
                            Button(resendLabel) { Task { await model.resendCode() } }
                                .buttonStyle(.ghost)
                                .disabled(model.busy || model.codeWait > 0)
                                .padding(.top, Spacing.s)
                            action("Use another email", style: .ghost) {
                                code = ""
                                await model.changeEmail()
                            }
                        }
                        // Keeps the last link clear of the action when the keyboard leaves little room.
                        Spacer().frame(height: Spacing.m)
                    }
                    .padding(.horizontal, Spacing.xxl)
                    .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
            Group {
                if onCode {
                    Button { Task { await model.submitCode(code) } } label: {
                        Text(model.working == .signIn ? String(app: "Signing in…") : String(app: "Sign in"))
                            .frame(maxWidth: .infinity)
                    }
                    .disabled(code.count != 6 || model.busy)
                } else {
                    Button { Task { await model.submitEmail(email) } } label: {
                        Text(sendLabel).frame(maxWidth: .infinity)
                    }
                    .disabled(!email.contains("@") || model.busy || model.codeWait > 0)
                }
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
        }
        .readableWidth()
        .onAppear { focused = onCode ? .code : .email }
        .onChange(of: model.step) { focused = onCode ? .code : .email }
        .onChange(of: code) { _, typed in
            let digits = String(typed.filter(\.isNumber).prefix(6))
            if digits != typed { code = digits }
            // Once per change of the code, so a wrong one is not sent again until it is edited.
            if digits.count == 6, digits == typed, !model.busy { Task { await model.submitCode(digits) } }
        }
    }

    private var sendLabel: String {
        if model.working == .sendCode { return String(app: "Sending code…") }
        if model.codeWait > 0 { return String(app: "Send a new code in \(model.codeWait) seconds") }
        return String(app: "Send code")
    }

    private var resendLabel: String {
        if model.working == .resendCode { return String(app: "Sending code…") }
        if model.codeWait > 0 { return String(app: "Send a new code in \(model.codeWait) seconds") }
        return String(app: "Send a new code")
    }

    /// The naming step's field at body size: the text centred over a rule, a hairline in `outline` at
    /// rest, an emphasis-width ink line while focused, vermilion while a problem shows.
    private func lineField(_ label: String, text: Binding<String>, field: Field) -> some View {
        let isFocused = focused == field
        return TextField(label, text: text, prompt: Text(verbatim: label).foregroundStyle(Palette.inkMuted))
            .font(AppFont.bodyLarge)
            .foregroundStyle(Palette.ink)
            .multilineTextAlignment(.center)
            .padding(Spacing.l)
            .focused($focused, equals: field)
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(model.problem != nil ? Palette.vermilion : isFocused ? Palette.ink : Palette.outline)
                    .frame(height: isFocused || model.problem != nil ? Size.emphasis : Size.hairline)
            }
    }

    /// The steps after sign-in, as a list.
    private var steps: some View {
        List {
            if model.loaded {
                Section {
                    content
                } footer: {
                    if model.step != .done { problemLine(centred: false) }
                }
                .rowOnPaper()
                if model.step == .done { finished }
                if model.step != .done && !model.joining {
                    Section {
                        action("Cancel", style: .tertiary) { await model.cancelSetup() }
                    }
                    .rowOnPaper()
                }
            }
        }
        .font(AppFont.bodyMedium)
    }

    @ViewBuilder private var content: some View {
        switch model.step {
        case .purchase:
            purchase
        case .working:
            heading("Setting up sync")
        case .mergePreview:
            heading("Merge Records")
            if let preview = model.preview {
                let sessions = String(app: "\(preview.newSessions) sessions")
                let habits = String(app: "\(preview.newHabits) habits")
                translated(String(app: "Your account adds \(sessions) and \(habits) to this device. Nothing here is removed."))
            }
            Button(model.working == .merge ? String(app: "Merging…") : String(app: "Merge")) {
                Task { await model.confirmMerge() }
            }
            .buttonStyle(.primary)
            .disabled(model.busy)
        default:
            heading("Sync Is On")
            if let email = model.email { translated(String(app: "Signed in as \(email).")) }
        }
    }

    /// The purchase, with Restore under it.
    @ViewBuilder private var purchase: some View {
        heading("Unlock Sync")
        body("One purchase, yours for good. It covers every device you sign in on with this email.")
        if model.pending { body("Your payment is pending. Sync unlocks once it goes through.") }
        if let price = model.price {
            translatedAction(String(app: "Buy for \(price)")) { await model.buy() }
        } else {
            action("Buy") { await model.buy() }
        }
        Button(model.working == .restore ? String(app: "Checking…") : String(app: "Restore purchase")) {
            Task { await model.restore() }
        }
        .buttonStyle(.tertiary)
        .disabled(model.busy)
    }

    /// Sync once on, as Android's: when this device last synced and whether changes made here wait on
    /// a push; the problem of this screen's call, else of the last round, with its way on; Sync now,
    /// which says so while any round runs; then the account's devices, when the server can list them.
    @ViewBuilder private var finished: some View {
        let status = model.status
        Section {
            Text(verbatim: lastSynced(status?.lastSyncedAt))
            if status?.owesPush == true { body("Changes made here are waiting to sync.") }
        } footer: {
            if let problem = model.problem ?? status?.problem { problemBlock(problem, centred: false) }
        }
        .rowOnPaper()
        if model.offersPurchase { Section { purchase }.rowOnPaper() }
        Section {
            Button(model.syncing || model.working == .sync ? String(app: "Syncing…") : String(app: "Sync now")) {
                Task { await model.syncNow() }
            }
            .buttonStyle(.secondary)
            .disabled(model.busy || model.syncing)
        }
        .rowOnPaper()
        if let devices = model.devices, !devices.isEmpty {
            Section(String(app: "Devices")) {
                ForEach(devices) { device in
                    HStack(spacing: Spacing.m) {
                        Image(systemName: device.platform == "android" ? "smartphone" : "iphone")
                            .foregroundStyle(Palette.ink)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: Spacing.xxs) {
                            Text(verbatim: device.name ?? fallbackName(device.platform))
                                .font(AppFont.bodyMedium)
                            if let detail = detail(device) {
                                Text(verbatim: detail)
                                    .font(AppFont.bodySmall)
                                    .foregroundStyle(Palette.inkMuted)
                            }
                        }
                        .accessibilityElement(children: .combine)
                        if !device.isThisDevice, device.device.remove != nil {
                            Spacer()
                            action("Remove", style: .ghost) { await model.removeDevice(device) }
                        }
                    }
                }
            }
            .rowOnPaper()
        }
        Section { deletion }.rowOnPaper()
    }

    /// The account's deletion: under way, its day and Keep my account; otherwise what deleting does, and
    /// Delete sync account behind device unlock, or the way to set up a screen lock when there is none.
    @ViewBuilder private var deletion: some View {
        if let due = model.deletionDueAt {
            translated(String(app: "Your sync account will be deleted on \(Self.date(Clock.date(ms: due)))."))
            action("Keep my account", style: .secondary) { await model.keepAccount() }
        } else {
            body("In seven days the server’s copy of your record and your sync account are deleted. Your record stays on this device, and your purchase can be restored on a new account.")
            if DeviceUnlock.isAvailable() {
                action("Delete sync account", style: .tertiary) {
                    if await DeviceUnlock.ask(reason: String(app: "Unlock to confirm it’s you")) {
                        await model.deleteAccount()
                    }
                }
            } else {
                body("Set up a screen lock to delete your sync account.")
            }
        }
    }

    /// What a device's row says under its name; nil when the server has not heard from it.
    private func detail(_ device: SyncModel.DeviceRow) -> String? {
        device.isThisDevice ? String(app: "This device") : device.lastSeenAt.map(lastActive)
    }

    private func fallbackName(_ platform: String?) -> String {
        switch platform {
        case "android": String(app: "Android device")
        case "ios": String(app: "iPhone")
        default: String(app: "Device")
        }
    }

    private func lastSynced(_ millis: Int64?) -> String {
        guard let millis else { return String(app: "Not synced yet.") }
        let (day, clock) = Self.moment(millis)
        guard let day else { return String(app: "Last synced at \(clock).") }
        return String(app: "Last synced \(day) at \(clock).")
    }

    private func lastActive(_ millis: Int64) -> String {
        let (day, clock) = Self.moment(millis)
        guard let day else { return String(app: "Last active at \(clock)") }
        return String(app: "Last active \(day) at \(clock)")
    }

    /// `millis` as its clock time, with its date when it is not today, in the app's language and
    /// its fixed date pattern, as Reports' dates are.
    private static func moment(_ millis: Int64) -> (day: String?, clock: String) {
        let date = Clock.date(ms: millis)
        guard !Calendar.current.isDateInToday(date) else { return (nil, AppLocale.clock(date)) }
        return (Self.date(date), AppLocale.clock(date))
    }

    private static func date(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = AppLocale.current
        formatter.dateFormat = String(app: "d MMM yyyy")
        return formatter.string(from: date)
    }

    /// The current problem under a field or a list section, or a line's space held when there is none
    /// on the full-screen pages, so the field does not move.
    @ViewBuilder private func problemLine(centred: Bool) -> some View {
        if let problem = model.problem ?? (model.step == .email ? model.note : nil) {
            problemBlock(problem, centred: centred)
        } else if centred {
            Text(verbatim: " ").font(AppFont.bodySmall).accessibilityHidden(true)
        }
    }

    /// A problem in vermilion, and its way on when retrying the step's own button is not it: Update
    /// the app for a newer record format, Send feedback for a purchase that failed.
    private func problemBlock(_ problem: SyncModel.Problem, centred: Bool) -> some View {
        VStack(alignment: centred ? .center : .leading, spacing: Spacing.s) {
            Text(Self.text(problem))
                .font(AppFont.bodySmall)
                .foregroundStyle(Palette.vermilion)
                .multilineTextAlignment(centred ? .center : .leading)
            switch problem {
            case .updateNeeded:
                Button(String(app: "Update the app")) { openURL(Self.listing) }
                    .buttonStyle(.secondary)
            case .purchaseFailed:
                Button(String(app: "Send feedback"), action: sendFeedback)
                    .buttonStyle(.secondary)
                if noEmailApp {
                    Text(String(app: "No email app found. Address copied: \(Feedback.address)"))
                        .font(AppFont.bodySmall)
                        .foregroundStyle(Palette.inkMuted)
                }
            default:
                EmptyView()
            }
        }
        .frame(maxWidth: .infinity, alignment: centred ? .center : .leading)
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
            .disabled(!enabled || model.busy)
    }

    /// A primary button whose label is already in the app's language.
    private func translatedAction(_ label: String, _ run: @escaping () async -> Void) -> some View {
        Button { Task { await run() } } label: { Text(verbatim: label) }
            .buttonStyle(.primary)
            .disabled(model.busy)
    }

    static func text(_ problem: SyncModel.Problem) -> String {
        switch problem {
        case .offline: String(app: "Can't reach sync. Check your connection and try again.")
        case .timeout: String(app: "Sync took too long to answer. Try again.")
        case .server: String(app: "Sync isn't working right now. Try again in a few minutes.")
        case .rateLimited: String(app: "Too many codes asked for. Wait a minute, then try again.")
        case .badCode: String(app: "That code isn't right.")
        case .codeExpired: String(app: "That code has expired. Send a new one.")
        case .notPaid: String(app: "No purchase found for this account.")
        case .purchaseFailed: String(app: "The purchase didn't go through.")
        case .purchaseClaimed: String(app: "This purchase belongs to another sync account. Cancel, then sign in with the email you bought it with.")
        case .unreadable: String(app: "Sync stopped at a change this device couldn’t read.")
        case .tooLarge: String(app: "Your record is too large for a full copy on the server. Syncing goes on.")
        case .accountDeleted: String(app: "Your sync account was deleted. Your record is still on this device.")
        case .updateNeeded: String(app: "Another device uses a newer version. Update the app to keep syncing.")
        case .signedOut: String(app: "You were signed out. Sign in again to keep syncing.")
        case .device: String(app: "Something went wrong on this device. Try again.")
        }
    }
}
