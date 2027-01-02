import Shared
import SwiftUI

/// The Sync screen, pushed from Settings: each step of the shared setup flow in turn (email, code,
/// purchase, merge preview), then where sync stands once it is on. Its state is `SyncModel`'s, as
/// Android's `SyncScreen` reads `SyncViewModel`'s. On the email step it opens on `SyncIntroView` each
/// time, unless the model `skipsIntro`, and `PaidMomentView` greets a payment made there; the email and
/// code steps are full-screen pages in Android's `FullScreenMessage` rhythm, and the steps after them a
/// column on the paper, a list once sync is on. First run's sign-in (`JoinAccountView`) shows it too, with
/// no introduction (the naming page's button already said what this is) and no Cancel, since its Back is
/// the way out.
///
/// While a call runs, its own button says what it is doing and only the step's actions wait on it:
/// the screen and the navigation bar's Back stay live. Before setup finishes, Cancel on the purchase
/// and merge steps leaves it, signed out; once it has finished there is no way out.
struct SyncView: View {
    let model: SyncModel

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var email = ""
    @State private var code = ""
    /// The introduction has been passed, for as long as this screen is open. The code step counts as past
    /// it, so that Use another email leads to the email page.
    @State private var introDone = false
    /// The paid email page has begun to arrive, for as long as this screen is open.
    @State private var arrived = false
    /// The unlock that Delete sync account asks for was not given, other than by the user's own Cancel.
    @State private var unlockFailed = false
    /// The page's one field, by which it is: each page's field takes focus on arrival.
    enum Field { case email, code }
    @FocusState private var focused: Field?
    /// The code's digits as last handled, so that only a real change of them counts as an edit.
    @State private var handled = ""
    /// The code the server last called wrong, which no button offers to send again.
    @State private var refusedCode = ""
    @State private var wrongCodes = 0
    /// Try again was tapped for the code under way.
    @State private var retrying = false

    var body: some View {
        Group {
            if !model.loaded {
                Color.clear
            } else if model.step == .email && !introDone && !model.skipsIntro && !model.joining {
                SyncIntroView(model: model) {
                    model.beginSignIn()
                    introDone = true
                }
            } else if !introDone && model.step == .email && model.justPaid && model.paidAwaitingAccount {
                // Only from the introduction: on the email page it would cut in on someone typing.
                PaidMomentView(onDone: model.endPaidMoment)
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
        .onDisappear(perform: model.onDisappear)
        .onChange(of: model.step, initial: true) {
            // A code belongs to the email it was sent to, so none outlives its page.
            if onCode { introDone = true } else { (code, handled) = ("", "") }
        }
        // Each round that ends, whoever started it, refreshes the finished page.
        .onChange(of: model.roundsEnded) { Task { await model.roundEnded() } }
    }

    /// The email or code step is on screen, past the introduction.
    private var onSignIn: Bool {
        model.loaded && (model.step == .email || model.step == .code)
    }

    private var onCode: Bool { model.step == .code }

    /// The email or code step, as Android's `FullScreenMessage` with `anchorTop`: the hero icon's top at the
    /// full-screen anchor, 24 to the title, 16 to the line under it, 24 to the field, 8 to the problem under
    /// it, 32 from the sides; the primary pinned 16 above the bottom inset. Once paid for
    /// (`paidAwaitingAccount`), the page is shorter: the title, `PaidSymbols` 24 under it, the field 16 below,
    /// and 8 under that what the email is for, until a problem takes that line; it arrives a part at a time.
    /// The code page has no icon: its title is at the anchor, Use another email under the address, then the
    /// boxes 8 below (`CodeField`), and Try again at the foot only while a whole code stands unsent for a
    /// reason that is not the code's. The field takes focus on arrival.
    private var signIn: some View {
        // The page scrolls in its own area above the action, clipped there as Android's column is,
        // so with the keyboard up the links never draw over the pinned button.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    VStack(spacing: 0) {
                        Spacer().frame(height: proxy.size.height * Size.fullScreenAnchor)
                        if !showsPaid && !onCode {
                            Image(systemName: "envelope")
                                .resizable().scaledToFit()
                                .foregroundStyle(Palette.ink)
                                .frame(width: Size.heroIcon, height: Size.heroIcon)
                                .accessibilityHidden(true)
                                .padding(.bottom, Spacing.xl)
                        }
                        Text(signInTitle)
                            .font(AppFont.headlineSmall)
                            .foregroundStyle(Palette.ink)
                            .multilineTextAlignment(.center)
                            .accessibilityAddTraits(.isHeader)
                            .paidPart(0, arrived: arrived || !showsPaid)
                        if showsPaid {
                            PaidSymbols()
                                .paidPart(1, arrived: arrived)
                                .padding(.top, Spacing.xl)
                        } else {
                            Text(
                                onCode
                                    ? String(app: "Enter the 6-digit code sent to \(model.email ?? "").")
                                    : String(app: "We'll send you a 6-digit code. If you already have an account, use the same email.")
                            )
                            .font(AppFont.bodyMedium)
                            .foregroundStyle(Palette.inkMuted)
                            .multilineTextAlignment(.center)
                            .padding(.top, Spacing.l)
                        }
                        if onCode {
                            Button(String(app: "Use another email")) { Task { await model.changeEmail() } }
                                .buttonStyle(.ghost)
                                .disabled(model.busy)
                        }
                        Group {
                            if onCode {
                                CodeField(
                                    code: $code, focused: $focused, signingIn: signingIn, refused: codeRefused,
                                    problem: fieldProblem, wrongCodes: wrongCodes
                                )
                            } else {
                                lineField(emailLabel, text: $email, field: .email)
                                    .textContentType(.emailAddress)
                                    .keyboardType(.emailAddress)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .submitLabel(.send)
                                    .onSubmit {
                                        // Return gives focus up; the page keeps it until its step moves on.
                                        focused = .email
                                        if canSendCode { Task { await model.submitEmail(email) } }
                                    }
                            }
                        }
                        .padding(.top, onCode ? Spacing.s : showsPaid ? Spacing.l : Spacing.xl)
                        .paidPart(2, arrived: arrived || !showsPaid)
                        fieldNote
                            .padding(.top, Spacing.s)
                            .paidPart(2, arrived: arrived || !showsPaid)
                        if onCode {
                            Button(resendLabel) {
                                // The new code replaces the one these digits are from.
                                code = ""
                                Task { await model.resendCode() }
                            }
                            .buttonStyle(.ghost)
                            .disabled(model.busy || codeWait > 0)
                            .padding(.top, Spacing.s)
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
                    // Not shown, it keeps its place, since the anchor is a share of the height above it.
                    Button {
                        retrying = true
                        submitCode()
                    } label: {
                        Text(signingIn ? String(app: "Signing in…") : String(app: "Try again"))
                            .frame(maxWidth: .infinity)
                    }
                    .disabled(!canRetry)
                    .opacity(showsRetry ? 1 : 0)
                    .accessibilityHidden(!showsRetry)
                    .animation(reduceMotion ? nil : .quick, value: showsRetry)
                } else {
                    Button { Task { await model.submitEmail(email) } } label: {
                        Text(sendLabel).frame(maxWidth: .infinity)
                    }
                    .disabled(!canSendCode)
                }
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
            .paidPart(3, arrived: arrived || !showsPaid)
        }
        .readableWidth()
        .onAppear {
            focused = onCode ? .code : .email
            arrived = true
        }
        .onChange(of: model.step) { focused = onCode ? .code : .email }
        .onChange(of: fieldProblem) { _, problem in
            if let problem { AccessibilityNotification.Announcement(problem).post() }
        }
        .onChange(of: signingIn) { _, started in
            if started { AccessibilityNotification.Announcement(String(app: "Signing in…")).post() }
        }
        .onChange(of: code) { codeChanged() }
    }

    /// The code signs in by itself once its sixth digit is in. Only a change of its digits counts, so a
    /// wrong one is not sent again until it is edited. The one under way is not edited.
    private func codeChanged() {
        guard onCode else { return }
        let digits = signingIn ? handled : SignInCode.shared.digitsOf(typed: code)
        if digits != code { code = digits }
        guard digits != handled else { return }
        handled = digits
        retrying = false
        refusedCode = ""
        if !digits.isEmpty { model.codeEdited() }
        if digits.count == codeLength { submitCode() }
    }

    /// Sends the code: a wrong one stays to be edited, and an expired one is cleared.
    private func submitCode() {
        let sent = code
        Task {
            await model.submitCode(sent)
            guard onCode else { return }
            switch model.problem {
            case .badCode:
                refusedCode = sent
                wrongCodes += 1
            case .codeExpired: code = ""
            default: break
            }
        }
    }

    private var signingIn: Bool { model.working == .signIn }

    private var codeRefused: Bool { model.problem == .badCode || model.problem == .codeExpired }

    private var canRetry: Bool {
        SignInCode.shared.canRetry(
            code: code, isRefused: codeRefused || code == refusedCode, isBusy: model.busy,
            needsUpdate: model.problem == .updateNeeded
        )
    }

    private var showsRetry: Bool { canRetry || (signingIn && retrying) }

    /// The email page of someone who has paid and has no account yet to take the purchase.
    private var showsPaid: Bool { !onCode && model.paidAwaitingAccount }

    private var emailLabel: String { showsPaid ? String(app: "Your email") : String(app: "Email") }

    private var signInTitle: String {
        if onCode { return String(app: "Check your email") }
        return showsPaid ? String(app: "Let's set up your account") : String(app: "Enter your email")
    }

    private var codeLength: Int { Int(SignInCode.shared.LENGTH) }

    /// The seconds the email on this page must still wait for a code.
    private var codeWait: Int { model.codeWait(for: onCode ? model.email ?? "" : email) }

    private var canSendCode: Bool { email.contains("@") && !model.busy && codeWait == 0 }

    /// The words of the problem that turns the field vermilion.
    private var fieldProblem: String? { model.problem.map { SyncProblemView.text($0, model.message) } }

    /// The wait in minutes while it is over one.
    private var waitLabel: String {
        if let minutes = CodeWait.shared.minutes(seconds: Int32(codeWait)) {
            return String(app: "Send a new code in \(minutes.intValue) minutes")
        }
        return String(app: "Send a new code in \(codeWait) seconds")
    }

    private var sendLabel: String {
        if model.working == .sendCode { return String(app: "Sending code…") }
        if codeWait > 0 { return waitLabel }
        return String(app: "Send code")
    }

    private var resendLabel: String {
        if model.working == .resendCode { return String(app: "Sending code…") }
        if codeWait > 0 { return waitLabel }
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
            .accessibilityLabel(label)
            .accessibilityHint(fieldProblem ?? "")
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(model.problem != nil ? Palette.vermilion : isFocused ? Palette.ink : Palette.outline)
                    .frame(height: isFocused || model.problem != nil ? Size.emphasis : Size.hairline)
            }
    }

    /// The steps after sign-in: the purchase and the merge a plain column on the paper, as Android's, and
    /// the finished page a list, for its tiles.
    @ViewBuilder private var steps: some View {
        if model.step == .done {
            finished
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.l) {
                    step
                    if let problem = model.problem { SyncProblemView(problem: problem, message: model.message) }
                    if !model.joining {
                        // Never held by a call under way: it stops one.
                        Button(model.working == .cancel ? String(app: "Cancelling…") : String(app: "Cancel")) {
                            Task { await model.cancelSetup() }
                        }
                        .buttonStyle(.tertiary)
                        .disabled(model.working == .cancel)
                    }
                    if model.offersDeletion { deletionSetApart }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                // First run's page keeps a full-screen message's sides.
                .padding(.horizontal, model.joining ? Spacing.xxl - Spacing.gutter : 0)
                .screenPadding()
                .readableWidth()
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    @ViewBuilder private var step: some View {
        switch model.step {
        case .purchase:
            purchase
        case .mergePreview:
            title(String(app: "Merge Records"))
            if let preview = model.preview { line(Self.mergeLine(preview)) }
            action(String(app: "Merge"), .merge, String(app: "Merging…"), style: .primary) {
                await model.confirmMerge()
            }
        default:
            title(String(app: "Setting up sync"))
        }
    }

    /// The purchase, with Restore under it. As a step of setup it names the email signed in with, so that
    /// someone who paid under another one notices before paying again; the finished page already names it.
    /// A purchase the store already holds is never sold again: Restore alone is offered, to register it.
    @ViewBuilder private var purchase: some View {
        title(String(app: "Unlock Sync"))
        line(String(app: "One purchase, yours for good. It covers every device you sign in on with this email."))
        if model.step == .purchase, let email = model.email { line(String(app: "Signed in as \(email).")) }
        if model.pending { line(String(app: "Your payment is pending. Sync unlocks once it goes through.")) }
        if !model.held {
            action(
                model.price.map { String(app: "Buy for \($0)") } ?? String(app: "Buy"),
                .buy, String(app: "Buying…"), style: .primary
            ) { await model.buy() }
        }
        action(String(app: "Restore purchase"), .restore, String(app: "Checking…"), style: .secondary) {
            await model.restore()
        }
    }

    /// Sync once on, as Android's: who is signed in; when this device last synced and whether changes made
    /// here wait on a push; the problem of this screen's call, else of the last round, with its way on;
    /// Sync now, which says so while any round runs; then the account's devices, when the server can list
    /// them, and the account's deletion. Only the status and the devices are tiles.
    private var finished: some View {
        List {
            Section {
                Text(verbatim: lastSynced(model.status?.lastSyncedAt))
                if model.status?.owesPush == true { Text(String(app: "Changes made here are waiting to sync.")) }
            } header: {
                onPaper {
                    title(String(app: "Sync Is On"))
                    if let email = model.email { line(String(app: "Signed in as \(email).")) }
                    if model.paidTwice { paidTwice }
                }
                .padding(.vertical, Spacing.l)
            } footer: {
                onPaper {
                    if let problem = model.problem ?? model.status?.problem {
                        SyncProblemView(problem: problem, message: model.message)
                    }
                    if model.offersPurchase { purchase }
                    Button(
                        model.syncing || model.working == .sync ? String(app: "Syncing…") : String(app: "Sync now")
                    ) {
                        Task { await model.syncNow() }
                    }
                    .buttonStyle(.secondary)
                    .disabled(model.busy || model.syncing)
                    if !listsDevices { deletionSetApart }
                }
                .padding(.top, Spacing.l)
                .padding(.bottom, Spacing.m)
            }
            .foregroundStyle(Palette.ink)
            .rowOnPaper()
            if listsDevices {
                Section {
                    ForEach(model.devices ?? []) { deviceRow($0) }
                } header: {
                    SectionHeader("Devices")
                } footer: {
                    onPaper { deletion }.padding(.top, Spacing.xl)
                }
                .rowOnPaper()
            }
        }
        .font(AppFont.bodyMedium)
        .listGutter()
    }

    private var listsDevices: Bool { model.devices?.isEmpty == false }

    /// The account's deletion, 24 below the part above it in a column whose parts are 16 apart.
    private var deletionSetApart: some View {
        VStack(alignment: .leading, spacing: Spacing.l) { deletion }.padding(.top, Spacing.s)
    }

    /// Content between the list's tiles, on the paper itself: Android's column between its `RowGroup`s. A
    /// section's header or footer, never a row, whose rounded corners would clip it.
    private func onPaper(@ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: Spacing.l, content: content)
            .frame(maxWidth: .infinity, alignment: .leading)
            .textCase(nil)
            .listRowInsets(EdgeInsets())
    }

    private func deviceRow(_ device: SyncModel.DeviceRow) -> some View {
        HStack(spacing: Spacing.m) {
            InlineIcon(device.platform == "ios" ? "iphone" : "smartphone")
                // Outlined, as Android's: the phone symbols otherwise fill their screens.
                .symbolRenderingMode(.monochrome)
            VStack(alignment: .leading, spacing: 0) {
                Text(verbatim: device.name ?? fallbackName(device.platform))
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.ink)
                if let detail = detail(device) {
                    Text(verbatim: detail)
                        .font(AppFont.bodySmall)
                        .foregroundStyle(Palette.inkMuted)
                }
            }
            .accessibilityElement(children: .combine)
            if !device.isThisDevice, device.device.remove != nil {
                Spacer()
                Button(model.removing == device.id ? String(app: "Removing…") : String(app: "Remove")) {
                    Task { await model.removeDevice(device) }
                }
                .buttonStyle(.ghost)
                .disabled(model.busy)
                // Out of the list's 16 inset, to end 8 from the tile's edge.
                .padding(.trailing, -Spacing.s)
            }
        }
    }

    /// Paid here, then signed in to an account that had already paid. Apple alone decides a refund, and its
    /// form is the way to ask.
    @ViewBuilder private var paidTwice: some View {
        line(String(app: "This account had already paid for Sync. You can ask Apple to refund your new payment."))
        action(String(app: "Request a refund"), .refund, String(app: "Request a refund"), style: .secondary) {
            await model.requestRefund()
        }
        Button(String(app: "Dismiss")) { model.dismissPaidTwice() }
            .buttonStyle(.tertiary)
            .disabled(model.busy)
    }

    /// The account's deletion: under way, its day and Keep my account; otherwise what deleting does, and
    /// Delete sync account behind device unlock. A device with no passcode deletes at the tap: the seven
    /// days and Keep my account are its way back. An unlock that fails never does.
    @ViewBuilder private var deletion: some View {
        if let due = model.deletionDueAt {
            line(String(app: "Your sync account will be deleted on \(Self.date(Clock.date(ms: due)))."))
            action(String(app: "Keep my account"), .keep, String(app: "Keeping…"), style: .secondary) {
                await model.keepAccount()
            }
        } else {
            line(String(app: "In seven days the server’s copy of your record and your sync account are deleted. Your record stays on this device, and your purchase can be restored on a new account."))
            action(String(app: "Delete sync account"), .delete, String(app: "Deleting…"), style: .tertiary) {
                unlockFailed = false
                if DeviceUnlock.hasPasscode() {
                    let answer = await DeviceUnlock.ask(reason: String(app: "Unlock to confirm it’s you"))
                    guard answer == .unlocked else {
                        unlockFailed = answer == .failed
                        if unlockFailed { AccessibilityNotification.Announcement(Self.notDeleted).post() }
                        return
                    }
                }
                await model.deleteAccount()
            }
            if unlockFailed {
                Text(verbatim: Self.notDeleted).font(AppFont.bodyMedium).foregroundStyle(Palette.vermilion)
            }
        }
    }

    private static var notDeleted: String { String(app: "Your account wasn't deleted. Try again.") }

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

    /// `millis` as its clock time, with its date when it is not today.
    private static func moment(_ millis: Int64) -> (day: String?, clock: String) {
        let date = Clock.date(ms: millis)
        guard !Calendar.current.isDateInToday(date) else { return (nil, AppLocale.clock(date)) }
        return (Self.date(date), AppLocale.clock(date))
    }

    private static func date(_ date: Date) -> String {
        DateText.dateWithYear(Clock.localDate(date, in: .current))
    }

    /// What stands under the field while no problem does.
    private var fieldHint: String? {
        if onCode { return signingIn && !retrying ? String(app: "Signing in…") : nil }
        return showsPaid ? String(app: "We'll use it to turn on Sync.") : nil
    }

    /// The current problem under a field, else `fieldHint`, else a line's space so what is under it does not
    /// move.
    @ViewBuilder private var fieldNote: some View {
        if let problem = model.problem ?? (model.step == .email ? model.note : nil) {
            SyncProblemView(problem: problem, message: model.message, centred: true)
        } else if let hint = fieldHint {
            Text(verbatim: hint)
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .multilineTextAlignment(.center)
        } else {
            Text(verbatim: " ").font(AppFont.bodyMedium).accessibilityHidden(true)
        }
    }

    private func title(_ text: String) -> some View {
        Text(verbatim: text)
            .font(AppFont.headlineSmall)
            .foregroundStyle(Palette.ink)
            .accessibilityAddTraits(.isHeader)
    }

    private func line(_ text: String) -> some View {
        Text(verbatim: text).font(AppFont.bodyLarge).foregroundStyle(Palette.ink)
    }

    /// A step's button: `busyLabel` while its own `doing` runs, and held while any call does.
    private func action(
        _ label: String, _ doing: SyncModel.Action, _ busyLabel: String, style: AppButtonStyle,
        _ run: @escaping () async -> Void
    ) -> some View {
        Button(model.working == doing ? busyLabel : label) { Task { await run() } }
            .buttonStyle(style)
            .disabled(model.busy)
    }

    /// What a merge adds here. The counts are made `Int`, since a Kotlin `Int` arrives as `Int32`, whose
    /// `%d` finds no key in the catalog.
    static func mergeLine(_ preview: JoinPreview) -> String {
        let sessions = Int(preview.newSessions), habits = Int(preview.newHabits)
        return String(app: "Your account adds \(sessions) sessions and \(habits) habits to this device. Nothing here is removed.")
    }

    static func text(_ problem: SyncModel.Problem) -> String {
        switch problem {
        case .offline: String(app: "Can't reach sync. Check your connection and try again.")
        case .timeout: String(app: "Sync took too long to answer. Try again.")
        case .server: String(app: "Sync isn't working right now. Try again in a few minutes.")
        case .rateLimited: String(app: "Too many requests. Wait a little, then try again.")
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
