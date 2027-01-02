import AVFoundation
import Shared
import UIKit

/// The front camera, asked only where a face is in view. It runs an `AVCaptureMetadataOutput`
/// for `.face` and nothing else: the app receives face bounds, never a frame, so no image exists
/// for it to keep or lose. The preview the user sees is drawn by the system's preview layer, and each
/// face is mapped into that layer's coordinates, so what counts is what is on screen: only a face
/// wholly inside the preview (the shared `PresenceCheckRules.wholeFaceVisible`) is reported.
final class FaceWatcher: NSObject, AVCaptureMetadataOutputObjectsDelegate, @unchecked Sendable {

    /// The session the preview layer shows. Configured once; started and stopped off the main thread.
    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "presence.camera")
    /// The preview the user sees, filling its view. Read only on the main thread.
    let previewLayer: AVCaptureVideoPreviewLayer
    private let onFace: @MainActor (CGRect?) -> Void
    /// Keeps the preview upright as an iPad turns; faces map through the same layer, so they follow.
    private var rotation: AVCaptureDevice.RotationCoordinator?
    private var rotationObservation: NSKeyValueObservation?

    /// `onFace` is told, on the main actor, the largest whole face in the latest metadata, in the
    /// preview layer's coordinates, or nil when there is none.
    init(onFace: @escaping @MainActor (CGRect?) -> Void) {
        self.onFace = onFace
        previewLayer = AVCaptureVideoPreviewLayer(session: session)
        previewLayer.videoGravity = .resizeAspectFill
    }

    /// Whether the device has a front camera at all. Asked before camera permission, so a device
    /// without one (and the simulator) is never asked for a camera it cannot use.
    static var hasFrontCamera: Bool {
        AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front) != nil
    }

    /// Whether a front camera that reports faces could be set up. False where the camera reports
    /// no faces, and the gate then offers device unlock at once.
    func configure() -> Bool {
        guard let camera = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front),
              let input = recorded("FaceWatcher.input", { try AVCaptureDeviceInput(device: camera) }),
              session.canAddInput(input) else { return false }
        let output = AVCaptureMetadataOutput()
        session.beginConfiguration()
        session.addInput(input)
        guard session.canAddOutput(output) else {
            session.commitConfiguration()
            return false
        }
        session.addOutput(output)
        session.commitConfiguration()
        followRotation(of: camera)
        guard output.availableMetadataObjectTypes.contains(.face) else { return false }
        output.metadataObjectTypes = [.face]
        output.setMetadataObjectsDelegate(self, queue: .main)
        return true
    }

    /// Starts the session on its own queue. `self` crosses rather than the session, which is not
    /// `Sendable`: the watcher vouches for it, since only that queue starts and stops it.
    func start() {
        queue.async { self.session.startRunning() }
    }

    private func followRotation(of camera: AVCaptureDevice) {
        let coordinator = AVCaptureDevice.RotationCoordinator(device: camera, previewLayer: previewLayer)
        rotation = coordinator
        rotationObservation = coordinator.observe(
            \.videoRotationAngleForHorizonLevelPreview, options: [.initial, .new]
        ) { [weak self] coordinator, _ in
            let angle = coordinator.videoRotationAngleForHorizonLevelPreview
            DispatchQueue.main.async {
                guard let connection = self?.previewLayer.connection,
                      connection.isVideoRotationAngleSupported(angle) else { return }
                connection.videoRotationAngle = angle
            }
        }
    }

    func stop() {
        queue.async { self.session.stopRunning() }
    }

    nonisolated func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        // The delegate queue is the main queue, which the preview layer is read on, so the objects
        // never leave the thread they arrived on.
        nonisolated(unsafe) let objects = metadataObjects
        MainActor.assumeIsolated {
            let frame = previewLayer.bounds
            let faces: [CGRect] = objects
                .filter { $0.type == .face }
                .compactMap { previewLayer.transformedMetadataObject(for: $0)?.bounds }
            let whole = faces
                .filter { Self.isWhole($0, in: frame) }
                .max { $0.width * $0.height < $1.width * $1.height }
            onFace(whole)
        }
    }

    /// The shared whole-face rule, asked of a face already in the preview layer's coordinates.
    private static func isWhole(_ face: CGRect, in frame: CGRect) -> Bool {
        let box = FaceBox(
            left: Float(face.minX), top: Float(face.minY), right: Float(face.maxX), bottom: Float(face.maxY)
        )
        return PresenceCheckRules.shared.wholeFaceVisible(
            face: box, width: Float(frame.width), height: Float(frame.height)
        )
    }
}
