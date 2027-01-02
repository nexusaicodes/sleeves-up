import AVFoundation
import LocalAuthentication
import Shared
import SwiftUI

/// The presence check every check-in and check-out passes through, with Android's rules from the
/// shared `PresenceCheckRules`: the first face the camera reports passes, with nothing to press;
/// device unlock is offered after `DEVICE_UNLOCK_OFFERED_AFTER_MS`, or at once when the camera
/// cannot look; and it is never a dead end. A pass plays the shared confirmation (the viewfinder
/// closing, the brand mark settling in it, a success haptic) before handing back. With no passcode set, iOS
/// gives an app no way to open passcode settings, so the fallback says where to set one (iOS rule 6). **Not
/// now** always leaves with nothing written. The gate is titled with what it will write, and a gate left for
/// longer than the shared `REQUEST_EXPIRY_MS` is dismissed when the app comes back, as Android's is.
struct PresenceGateView: View {

    /// The action and the habit it writes to, in the Check-In button's words.
    let title: String
    let onPassed: () -> Void
    let onDismiss: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @State private var watcher: FaceWatcher?
    @State private var cameraUsable: Bool?
    /// The whole face in view, in the preview's coordinates; nil while there is none.
    @State private var face: CGRect?
    /// Where the viewfinder fades from once the pass is shown: the face as it was then.
    @State private var lockedFace: CGRect?
    @State private var startedAt = Date()
    @State private var openedAtMs = Clock.nowMs(Date())
    @State private var searchTimedOut = false
    @State private var usingDeviceUnlock = false
    @State private var passed: Pass?
    @State private var stage = GateStage.looking
    @State private var needsPasscode = false
    /// Whether the device has an unlock to fall back on, re-read on every return to the app.
    @State private var unlockAvailable = DeviceUnlock.isAvailable()
    @State private var biometry = Biometry.current
    @ScaledMetric(relativeTo: .subheadline) private var biometryIconSize: CGFloat = Size.icon

    private var rules: PresenceCheckRules { PresenceCheckRules.shared }

    /// Night paper under the title, the message and the fallback drawn over the preview; its strength
    /// is `Opacity.overlayPanel`'s.
    private static let panel = Palette.nightPaper.opacity(Opacity.overlayPanel)

    /// How the check passed, which decides whether the looking state's minimum still applies.
    private enum Pass { case face, deviceUnlock }

    var body: some View {
        ZStack {
            if let watcher, cameraUsable == true {
                CameraPreview(layer: watcher.previewLayer).ignoresSafeArea()
            } else {
                Palette.nightPaper.ignoresSafeArea()
            }
            // Not over a camera that cannot look, where a breathing viewfinder would promise a search
            // that is not happening; a device-unlock pass there still shows its confirmation.
            if cameraUsable != false || stage != .looking {
                Viewfinder(stage: stage, face: stage == .looking ? face : lockedFace)
                    .ignoresSafeArea()
            }
            statusScrim
            // What sits over the preview is in the night scheme on night paper, whatever the
            // appearance, so it reads over a white wall as over a dark room. The preview itself stays
            // visible. **Not now** sits 16 below the status bar and the card 16 above the bottom safe
            // area, both 20 from the screen's sides, as on Android.
            VStack(spacing: Spacing.l) {
                HStack {
                    Spacer()
                    Button(action: onDismiss) {
                        Text("Not now")
                            .font(AppFont.labelLarge)
                            .padding(.horizontal, Spacing.l)
                            .frame(minHeight: Size.minTouchTarget)
                            .background(Self.panel, in: Capsule())
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.pressed)
                }
                Spacer()
                VStack(spacing: Spacing.m) {
                    Text(title)
                        .font(AppFont.titleMedium)
                        .multilineTextAlignment(.center)
                    if needsPasscode {
                        passcodeHelp
                    } else {
                        Text(message)
                            .font(AppFont.bodyMedium)
                            .foregroundStyle(stage == .looking ? Palette.nightInkMuted : Palette.nightInk)
                            .multilineTextAlignment(.center)
                        if rules.offersFallback(
                            passed: passed != nil, usingDeviceUnlock: usingDeviceUnlock, searchTimedOut: searchTimedOut
                        ) {
                            Button(action: useDeviceUnlock) {
                                HStack(spacing: Spacing.s) {
                                    Image(systemName: biometrySymbol)
                                        .resizable()
                                        .scaledToFit()
                                        .frame(width: biometryIconSize, height: biometryIconSize)
                                        .accessibilityHidden(true)
                                    Text("Use device unlock")
                                }
                            }
                            .buttonStyle(.tertiary)
                        }
                    }
                }
                .padding(Spacing.l)
                .frame(maxWidth: .infinity)
                .background(Self.panel, in: RoundedRectangle(cornerRadius: Corner.surface))
                .readableWidth()
            }
            .padding(.horizontal, Spacing.gutter)
            .padding(.vertical, Spacing.l)
            .foregroundStyle(Palette.nightInk)
            .environment(\.colorScheme, .dark)
        }
        // The preview runs under the status bar in both appearances, so its symbols are light
        // throughout the check, over the scrim.
        .preferredColorScheme(.dark)
        .task { await startLooking() }
        .task(id: cameraUsable) { await waitForFallback() }
        // Scoped to the view, so a gate dismissed inside the confirmation never goes on to pass.
        .task(id: passed) { await confirm() }
        .sensoryFeedback(.success, trigger: stage) { _, new in new == .confirmed }
        .onDisappear { watcher?.stop() }
        .onChange(of: face != nil) { _, present in
            guard rules.passes(facePresent: present, usingDeviceUnlock: usingDeviceUnlock), passed == nil
            else { return }
            passed = .face
        }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active else { return }
            // The unlock prompt itself leaves and returns to active, and its answer is never stale.
            if !usingDeviceUnlock, passed == nil,
               GateExpiry.shared.isStale(raisedAtMs: openedAtMs, nowMs: Clock.nowMs(Date())) {
                onDismiss()
                return
            }
            // Back from Settings: a passcode set there makes device unlock available.
            biometry = Biometry.current
            unlockAvailable = DeviceUnlock.isAvailable()
            if needsPasscode, unlockAvailable { needsPasscode = false }
        }
    }

    private var message: String {
        if stage != .looking { return String(app: "You're here!") }
        // With no passcode, the button beneath is the route to set one, so both fallback lines name it.
        if cameraUsable == false {
            return unlockAvailable
                ? String(app: "This camera is unsupported. Use device unlock instead.")
                : String(app: "This camera is unsupported. Set a passcode to use device unlock instead.")
        }
        if searchTimedOut {
            return unlockAvailable
                ? String(app: "Still looking. You can use device unlock instead.")
                : String(app: "Still looking. Set a passcode to use device unlock instead.")
        }
        return String(app: "Looking for you…")
    }

    /// Night paper at `Opacity.overlayDim` behind the status bar, the status bar's height, so its
    /// light symbols read over a white wall as over a dark room.
    private var statusScrim: some View {
        GeometryReader { proxy in
            VStack(spacing: 0) {
                Palette.nightPaper.opacity(Opacity.overlayDim).frame(height: proxy.safeAreaInsets.top)
                Spacer(minLength: 0)
            }
            .ignoresSafeArea(edges: .top)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private var passcodeHelp: some View {
        Group {
            Text("Set a passcode to use device unlock").font(AppFont.titleMedium).accessibilityAddTraits(.isHeader)
            Text("Open Settings, then \(passcodeSettingsName), and turn on a passcode. Then come back here.")
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.nightInkMuted)
                .multilineTextAlignment(.center)
        }
    }

    /// The device's biometry: the hardware it has, which names its Settings entry, and whether that
    /// biometry can unlock right now (enrolled, not locked out, a passcode set). `LAContext` reports
    /// the hardware whether or not it can be used.
    private struct Biometry {
        let hardware: LABiometryType
        let usable: Bool

        static var current: Biometry {
            let context = LAContext()
            let usable = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
            return Biometry(hardware: context.biometryType, usable: usable)
        }
    }

    /// The Settings entry for this device, which names its biometry.
    private var passcodeSettingsName: String {
        switch biometry.hardware {
        case .touchID: return String(app: "Touch ID & Passcode")
        case .faceID: return String(app: "Face ID & Passcode")
        default: return String(app: "Passcode")
        }
    }

    /// The fallback's icon, Android's fingerprint in this device's own biometry, or a lock where the
    /// unlock is a passcode alone.
    private var biometrySymbol: String {
        guard biometry.usable else { return "lock" }
        switch biometry.hardware {
        case .touchID: return "touchid"
        case .faceID: return "faceid"
        default: return "lock"
        }
    }

    private func startLooking() async {
        startedAt = Date()
        guard FaceWatcher.hasFrontCamera else {
            cameraUsable = false
            searchTimedOut = true
            return
        }
        let granted: Bool
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized: granted = true
        case .notDetermined: granted = await AVCaptureDevice.requestAccess(for: .video)
        default: granted = false
        }
        let faces = FaceWatcher { found in face = found }
        guard granted, faces.configure() else {
            cameraUsable = false
            searchTimedOut = true
            return
        }
        watcher = faces
        cameraUsable = true
        faces.start()
    }

    /// Latches the fallback once the wait runs out, timed from the gate opening, not from the first
    /// camera result, so a camera that delivers nothing still reaches it.
    private func waitForFallback() async {
        guard cameraUsable == true else { return }
        let waitMs = rules.remainingWaitMs(startedAtMs: Clock.nowMs(startedAt), nowMs: Clock.nowMs(Date()))
        try? await Task.sleep(for: .milliseconds(waitMs))
        if !Task.isCancelled { searchTimedOut = true }
    }

    private func useDeviceUnlock() {
        guard DeviceUnlock.isAvailable() else {
            needsPasscode = true
            return
        }
        // Set before the prompt, so a face found behind it cannot pass the gate under the dialog.
        usingDeviceUnlock = true
        Task {
            // The prompt names what the unlock will write, in the gate's own title.
            let unlocked = await DeviceUnlock.ask(reason: title) == .unlocked
            usingDeviceUnlock = false
            if unlocked, passed == nil { passed = .deviceUnlock }
        }
    }

    /// Plays the confirmation once the check has passed, then hands back. The pass is latched at the
    /// first face; a face found before the looking state's minimum is only shown then. A device unlock
    /// has already been waited through, so it skips the minimum.
    private func confirm() async {
        guard let passed else { return }
        do {
            if passed == .face {
                let delay = rules.confirmationDelayMs(startedAtMs: Clock.nowMs(startedAt), nowMs: Clock.nowMs(Date()))
                try await Task.sleep(for: .milliseconds(delay))
            }
            lockedFace = face
            stage = .locked
            AccessibilityNotification.Announcement(String(app: "You're here!")).post()
            try await Task.sleep(for: .milliseconds(rules.LOCK_MS))
            stage = .confirmed
            try await Task.sleep(for: .milliseconds(rules.CONFIRMATION_MS - rules.LOCK_MS))
        } catch {
            return
        }
        watcher?.stop()
        onPassed()
    }
}

/// The camera's live preview: the watcher's own preview layer, so the faces it reports are in the
/// coordinates of what is on screen.
private struct CameraPreview: UIViewRepresentable {
    let layer: AVCaptureVideoPreviewLayer

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        view.layer.addSublayer(layer)
        view.preview = layer
        return view
    }

    func updateUIView(_ uiView: PreviewView, context: Context) {}

    final class PreviewView: UIView {
        var preview: AVCaptureVideoPreviewLayer?

        override func layoutSubviews() {
            super.layoutSubviews()
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            preview?.frame = bounds
            CATransaction.commit()
        }
    }
}
