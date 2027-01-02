import LocalAuthentication

/// The gate's fallback: the device's own unlock, Face ID or Touch ID with the passcode behind it,
/// as Android's `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`.
enum DeviceUnlock {

    /// Whether the device can unlock at all. False when no passcode is set, the case where the
    /// fallback becomes instructions for setting one (iOS rule 6).
    static func isAvailable() -> Bool {
        LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
    }

    /// Whether the device has a passcode at all. False only on the system's word that none is set, never
    /// for an unlock that cannot be asked for right now.
    static func hasPasscode() -> Bool {
        var error: NSError?
        if LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) { return true }
        return (error as? LAError)?.code != .passcodeNotSet
    }

    enum Answer { case unlocked, cancelled, failed }

    /// Asks for the device's unlock.
    static func ask(reason: String) async -> Answer {
        do {
            let given = try await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)
            return given ? .unlocked : .failed
        } catch {
            return answer(for: error)
        }
    }

    /// Only the user's own Cancel is one; the system taking the prompt away is a failure to report.
    static func answer(for error: Error) -> Answer {
        (error as? LAError)?.code == .userCancel ? .cancelled : .failed
    }
}
