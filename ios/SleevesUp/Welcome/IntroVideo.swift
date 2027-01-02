import AVFoundation
import SwiftUI
import UIKit

/// The welcome tour's clip, Android's `VideoPlayback`: the bundled `welcome_intro.mp4` (Android's own
/// file, referenced by `project.yml`) on the platform's `AVPlayer`, silent, played once while
/// `playing`, paused while the app is not in front or a finger holds the tour, played from its start
/// again by `restart`, and reported through `progress` for the tour's bar. `onEnded` runs once it has played
/// through, or at once if it cannot play, so the tour never waits on a clip that will not come.
@MainActor
@Observable
final class VideoPlayback {

    /// How far through the clip playback is, 0 to 1.
    private(set) var progress: Double = 0

    let player: AVPlayer
    private let item: AVPlayerItem?
    private var finished = false
    private var observers: [NSObjectProtocol] = []
    private var statusObservation: NSKeyValueObservation?
    private var ticker: Any?
    /// Whether the clip is meant to play: set by `play` and `restart`, cleared by `pause`, so a seek
    /// landing after a pause leaves it paused.
    private var wantsPlay = false
    /// The seek back to the start under way, if any, by its order; the clip plays only once the
    /// latest has landed.
    private var seeking: Int?
    private var seeks = 0
    var onEnded: () -> Void = {}

    init(resource: String = "welcome_intro", ext: String = "mp4") {
        if let url = Bundle.main.url(forResource: resource, withExtension: ext) {
            item = AVPlayerItem(url: url)
        } else {
            item = nil
        }
        player = AVPlayer(playerItem: item)
        player.isMuted = true
        player.preventsDisplaySleepDuringVideoPlayback = false
        player.actionAtItemEnd = .pause
        // Ambient, so a silent clip never stops the music the user already has playing.
        recorded("IntroVideo.audioCategory") {
            try AVAudioSession.sharedInstance().setCategory(.ambient, options: [.mixWithOthers])
        }
        guard let item else { return }
        observers.append(NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.end() }
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.end() }
        })
        statusObservation = item.observe(\.status) { [weak self] item, _ in
            guard item.status == .failed else { return }
            Task { @MainActor in self?.end() }
        }
        ticker = player.addPeriodicTimeObserver(
            forInterval: CMTime(value: 1, timescale: 60), queue: .main
        ) { [weak self] time in
            MainActor.assumeIsolated { self?.tick(time) }
        }
    }

    /// Plays from the start if the clip has played through, otherwise from where it paused; or ends
    /// at once with no clip to play.
    func play() {
        guard let item, item.status != .failed else { end(); return }
        wantsPlay = true
        if finished {
            finished = false
            progress = 0
            toStart()
        } else if seeking == nil {
            player.play()
        }
    }

    /// Plays from the start wherever it was; or ends at once with no clip to play.
    func restart() {
        guard let item, item.status != .failed else { end(); return }
        wantsPlay = true
        finished = false
        progress = 0
        toStart()
    }

    func pause() {
        wantsPlay = false
        player.pause()
    }

    /// Seeks exactly to the first frame and plays only once it has landed, the bar held at 0 until
    /// then. Played straight after a seek, the clip runs on while its picture stays frozen up to the
    /// next keyframe (2.7s in), most of all on a view just back on screen.
    private func toStart() {
        player.pause()
        seeks += 1
        let seek = seeks
        seeking = seek
        player.seek(to: .zero, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.seeking == seek else { return }
                self.seeking = nil
                if self.wantsPlay { self.player.play() }
            }
        }
    }

    /// Whether there is no clip to play, so the tour never steps back onto one.
    var failed: Bool { item == nil || item?.status == .failed }

    func stop() {
        wantsPlay = false
        player.pause()
        if let ticker { player.removeTimeObserver(ticker) }
        ticker = nil
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        statusObservation = nil
    }

    private func tick(_ time: CMTime) {
        guard !finished, seeking == nil, let duration = item?.duration, duration.isNumeric, duration.seconds > 0
        else { return }
        progress = min(1, max(0, time.seconds / duration.seconds))
    }

    private func end() {
        guard !finished else { return }
        finished = true
        progress = 1
        onEnded()
    }
}

/// The clip edge to edge, cropped to fill whatever the screen's shape, on the night paper until its
/// first frame; silent to VoiceOver, which never meets it (the still tour leaves it out).
struct IntroVideo: UIViewRepresentable {
    let playback: VideoPlayback

    func makeUIView(context: Context) -> PlayerView {
        let view = PlayerView()
        view.playerLayer.player = playback.player
        view.playerLayer.videoGravity = .resizeAspectFill
        view.backgroundColor = UIColor(Palette.nightPaper)
        view.isAccessibilityElement = false
        return view
    }

    func updateUIView(_ view: PlayerView, context: Context) {}

    final class PlayerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        // swiftlint:disable:next force_cast - `layerClass` above is what makes the layer.
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}
