import AVFoundation
import LocalAuthentication
import Shared
import SwiftUI

/// The presence check every check-in and check-out passes through, with Android's rules from the
/// shared `PresenceCheckRules`: the first face the camera reports passes, with nothing to press;
/// device unlock is offered after `DEVICE_UNLOCK_OFFERED_AFTER_MS`, or at once when the camera
/// cannot look; and it is never a dead end. A pass plays the shared confirmation (the viewfinder
/// closing, the brand mark settling in it, a success haptic) before handing back. With no passcode set, iOS gives an app no way to open
/// passcode settings, so the fallback says where to set one (iOS rule 6). **Not now** always leaves
/// with nothing written. The gate is titled with what it will write, and a gate left for longer than
/// the shared `REQUEST_EXPIRY_MS` is dismissed when the app comes back, as Android's is.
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

    private var rules: PresenceCheckRules { PresenceCheckRules.shared }

    /// The scrim under everything drawn over the preview, dense enough that the vermilion error still
    /// reads 4.5:1 over a white wall.
    private static let scrimAlpha = 0.88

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
            // What sits over the preview is in the night scheme on a scrim, whatever the appearance,
            // so it reads over a white wall as over a dark room. The preview itself stays visible.
            VStack(spacing: 20) {
                HStack {
                    Spacer()
                    Button("Not now", action: onDismiss)
                        .font(AppFont.labelLarge)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 48)
                        .background(Palette.nightPaper.opacity(Self.scrimAlpha), in: Capsule())
                }
                Spacer()
                VStack(spacing: 16) {
                    Text(title)
                        .font(AppFont.titleMedium)
                        .multilineTextAlignment(.center)
                    if needsPasscode {
                        passcodeHelp
                    } else {
                        Text(message)
                            .font(AppFont.bodyLarge)
                            .foregroundStyle(cameraUsable == false ? Palette.nightVermilion : Palette.nightInk)
                            .multilineTextAlignment(.center)
                        if rules.offersFallback(passed: passed != nil, usingDeviceUnlock: usingDeviceUnlock, searchTimedOut: searchTimedOut) {
                            Button(action: useDeviceUnlock) {
                                Text("Use device unlock").frame(maxWidth: .infinity)
                            }
                            .buttonStyle(NightPrimaryButtonStyle())
                        }
                    }
                }
                .padding(20)
                .frame(maxWidth: .infinity)
                .background(Palette.nightPaper.opacity(Self.scrimAlpha), in: RoundedRectangle(cornerRadius: Corner.surface))
                .readableWidth()
            }
            .padding(16)
            .foregroundStyle(Palette.nightInk)
            .environment(\.colorScheme, .dark)
        }
        .task { await startLooking() }
        .task(id: cameraUsable) { await waitForFallback() }
        // Scoped to the view, so a gate dismissed inside the confirmation never goes on to pass.
        .task(id: passed) { await confirm() }
        .sensoryFeedback(.success, trigger: stage) { _, new in new == .confirmed }
        .onDisappear { watcher?.stop() }
        .onChange(of: face != nil) { _, present in
            guard rules.passes(facePresent: present, usingDeviceUnlock: usingDeviceUnlock), passed == nil else { return }
            passed = .face
        }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active else { return }
            // The unlock prompt itself leaves and returns to active, and its answer is never stale.
            if !usingDeviceUnlock, passed == nil,
               rules.isStale(raisedAtMs: openedAtMs, nowMs: Clock.nowMs(Date())) {
                onDismiss()
                return
            }
            // Back from Settings: a passcode set there makes device unlock available.
            if needsPasscode, DeviceUnlock.isAvailable() { needsPasscode = false }
        }
    }

    private var message: String {
        if stage != .looking { return String(app: "You're here!") }
        if cameraUsable == false { return String(app: "This camera can't check for a face. Use device unlock instead.") }
        if searchTimedOut { return String(app: "Still looking. You can use device unlock instead.") }
        return String(app: "Looking for a face…")
    }

    private var passcodeHelp: some View {
        VStack(spacing: 12) {
            Text("Set a passcode to use device unlock").font(AppFont.titleMedium)
            Text("Open Settings, then \(passcodeSettingsName), and turn on a passcode. Then come back here.")
                .multilineTextAlignment(.center)
        }
    }

    /// The Settings entry for this device, which names its biometry.
    private var passcodeSettingsName: String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
        switch context.biometryType {
        case .touchID: return String(app: "Touch ID & Passcode")
        case .faceID: return String(app: "Face ID & Passcode")
        default: return String(app: "Passcode")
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
            let unlocked = await DeviceUnlock.ask(reason: String(app: "Use your device unlock to verify your presence"))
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

/// The gate's one filled button, in the night scheme: cream under night paper.
private struct NightPrimaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(AppFont.titleMedium)
            .padding(.horizontal, 24)
            .frame(minHeight: 56)
            .foregroundStyle(Palette.nightPaper)
            .background(Palette.nightInk, in: Capsule())
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}
