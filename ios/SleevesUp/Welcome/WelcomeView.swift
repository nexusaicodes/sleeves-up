import Shared
import SwiftUI

/// A message page: today only the widget page, shown alone once after the first check-out.
struct WelcomePage: Identifiable {
    let id: Int
    /// The page's icon, or nil for the brand mark.
    let symbol: String?
    let title: String
    let body: String
    /// Below the body, behind an Add widget button: how to place the widget, which iOS gives an app
    /// no way to do for the user.
    var widgetSteps: String?

    /// The widget's page, shown alone once after the first check-out (`FirstRun.widgetPageOwed`),
    /// never in the tour.
    static var widget: WelcomePage {
        WelcomePage(
            id: 2,
            symbol: "square.grid.2x2",
            title: String(app: "Checking in or out can be easier"),
            body: String(app: "Add the widget to do it right from your home screen."),
            widgetSteps: String(app: "Touch and hold an empty part of your Home Screen, tap Edit, then Add Widget.")
        )
    }
}

/// The first-run tour, Android's `WelcomeScreen`: two pages, shown once, ahead of the naming step and
/// the notification ask. It names nothing itself; naming the first habit is the step that follows.
///
/// The first page is a clip (`IntroVideo`) played once, edge to edge behind the bar and Skip, under
/// a scrim of night paper; then the typed page slides in by itself, its lines type out (the shared
/// `TypingTimeline`), and the tour finishes when they have played. A bar at the top holds a segment
/// a page, each filling over exactly that page's length. Neither page is swiped; it is tapped, as a
/// status reel is (the shared `TourTaps`): the reading-start third steps back (the clip from its
/// start, from either page), the rest steps forward (to the typed page, then finishing the tour),
/// each step a cut, and a press holds the page where it is until it lifts. Skip is the one way out
/// that is not a finish. The bar and Skip fade out with the last line, and the naming step rises in
/// on its own. The status bar is hidden over the clip, where its dark symbols would not read, as a
/// full-screen video hides it, and as Android's tour does. With Reduce Motion or VoiceOver on, the
/// clip is left out and the tour is the typed lines standing still, stacked, over Get started.
/// While the app is away, or a finger rests on it, the tour holds where it is, the clip paused and
/// the typed page's clock (`TypedClock`) stopped, and continues from there.
///
/// A finish and a skip differ only in the notification ask that follows
/// (`FirstRun.asksNotificationsAfter`).
struct WelcomeView: View {

    let onExit: (FirstRun.Exit) -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.scenePhase) private var scenePhase

    /// How far the tour has slid from the clip to the typed page, 0 to 1.
    @State private var slide: Double = 0
    /// Whether the typed page has slid in and landed.
    @State private var typedLanded = false
    /// The typed page's clock, running only while it has landed and the app is active.
    @State private var typedClock = TypedClock.idle
    /// Whether the typed page has played through and the tour has finished, so a later resume never
    /// finishes it again.
    @State private var typedFinished = false
    @State private var video: VideoPlayback?
    /// Where the bar and Skip end, in the window's points, for the scrim under them on the clip.
    @State private var chromeBottom: CGFloat = 0
    /// Whether a page is sliding in, when a tap would land on neither.
    @State private var sliding = false
    /// A finger resting on the playing tour, which holds whichever page it is on until it lifts. A
    /// gesture state, so a press the system cancels lets go too.
    @GestureState private var held = false
    /// Where and when the press under way landed, from its first touch event, so a tap quicker than a
    /// frame is timed as briefly as it was. A press the system cancels never ends, so a press landing
    /// elsewhere starts its own.
    @State private var pressStart: (at: Date, location: CGPoint)?
    /// The width of the tapped area, in its own points, for `TourTaps`' zones.
    @State private var tapWidth: CGFloat = 0

    private let lines = WelcomeTour.lines

    @Environment(\.layoutDirection) private var layoutDirection

    /// Whether the tour plays, followed live: turning VoiceOver on mid-tour stills it, since typing
    /// and moving on by itself would cut a listener off.
    private var playing: Bool { !(reduceMotion || voiceOver) }

    /// Whether the typed page's clock runs: landed and the app active. Read in the body, where the
    /// scene phase is current; a closure set at the first render holds the phase from then, which on
    /// a device is still inactive.
    private var typedRuns: Bool { typedLanded && scenePhase == .active && !held }

    var body: some View {
        Group {
            if playing {
                playingTour
            } else {
                stillTour
            }
        }
        .background(Palette.paper.ignoresSafeArea())
        .onAppear { if playing { startClip() } }
        .onChange(of: playing) { _, now in
            if now {
                startClip()
            } else {
                // Stilled mid-tour: a return to playing starts the tour over.
                video?.stop()
                video = nil
                sliding = false
                slide = 0
                typedLanded = false
                typedClock = .idle
                typedFinished = false
            }
        }
        .onDisappear { video?.stop() }
    }

    // MARK: Playing

    private var playingTour: some View {
        let stage = WelcomeTour.stage(lines)
        let timeline = stage.timeline
        return TimelineView(.animation(paused: !typedClock.isRunning)) { context in
            let elapsedMs = typedClock.elapsedMs(at: context.date)
            let frame = timeline.frameAt(elapsedMs: Int64(elapsedMs))
            let ending = Int(frame.line) == Int(timeline.lastLine) ? Double(frame.rise) : 0
            let typedProgress = Double(timeline.progressAt(elapsedMs: Int64(elapsedMs)))
            GeometryReader { proxy in
                ZStack(alignment: .top) {
                    // The clip leaves with its page, drawn full-bleed behind the tour, outside its
                    // readable width, and moved as far as the tour has slid.
                    if let video {
                        ZStack(alignment: .top) {
                            IntroVideo(playback: video)
                            ClipScrim(bottom: chromeBottom)
                        }
                        .ignoresSafeArea()
                        // `offset` is mirrored under right-to-left, so the next page always lies at the end.
                        .offset(x: -slide * proxy.size.width)
                    }
                    VStack(spacing: 0) {
                        VStack(spacing: 0) {
                            TourProgressBar(
                                progress: [slide > 0 ? 1 : (video?.progress ?? 0), typedProgress],
                                visibility: 1 - ending,
                                overVideo: 1 - slide
                            )
                            HStack {
                                Spacer()
                                SkipButton(overVideo: 1 - slide) { onExit(.skipped) }
                                    .opacity(1 - ending)
                            }
                            .frame(minHeight: Size.minTouchTarget)
                            .padding(.horizontal, Spacing.xxl)
                        }
                        .onGeometryChange(for: CGFloat.self) { $0.frame(in: .global).maxY } action: {
                            chromeBottom = $0
                        }
                        TypedLinesContent(lines: lines, stage: stage, elapsedMs: elapsedMs)
                            // The still tour's Get started, its height held empty, so the lines rest where
                            // they do when still, as on Android.
                            .padding(.bottom, Spacing.xl + AppButtonStyle.fullScreenHeight + Spacing.l)
                            .offset(x: (1 - slide) * proxy.size.width)
                    }
                    .readableWidth()
                    // The whole screen below the bar and Skip takes the tour's taps, on a still
                    // layer over the pages: the clip's page and its margins beside the readable
                    // width included, and the zones thirds of the screen. The bar and Skip, above
                    // it, keep their own.
                    Color.clear
                        .contentShape(Rectangle())
                        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { tapWidth = $0 }
                        .gesture(tourTaps)
                        .ignoresSafeArea(edges: [.horizontal, .bottom])
                        .padding(.top, max(chromeBottom - proxy.frame(in: .global).minY, 0))
                }
            }
        }
        .statusBarHidden(slide < 0.5)
        // Restarted whenever the clock pauses or resumes, so a sleep never spans time away.
        .task(id: typedClock) {
            guard typedClock.isRunning, !typedFinished else { return }
            let remainingMs = max(Double(timeline.totalMs) - typedClock.bankedMs, 0)
            try? await Task.sleep(for: .milliseconds(remainingMs))
            guard !Task.isCancelled else { return }
            typedFinished = true
            onExit(.finished)
        }
        .onChange(of: typedRuns) { _, runs in
            typedClock = runs ? typedClock.resumed(at: Date()) : typedClock.paused(at: Date())
        }
        .onChange(of: scenePhase) { _, phase in
            guard !typedLanded, slide == 0 else { return }
            if phase == .active && !held { video?.play() } else { video?.pause() }
        }
        .onChange(of: held) { _, isHeld in
            guard !typedLanded, slide == 0, scenePhase == .active else { return }
            if isHeld { video?.pause() } else { video?.play() }
        }
    }

    /// A press anywhere below the chrome: held from the moment it lands, then read by `TourTaps` once it
    /// lifts, where it landed and how long it stayed.
    private var tourTaps: some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($held) { _, isHeld, _ in isHeld = true }
            .onChanged { value in
                if pressStart?.location != value.startLocation {
                    pressStart = (value.time, value.startLocation)
                }
            }
            .onEnded { value in
                let landed = pressStart.flatMap { $0.location == value.startLocation ? $0.at : nil }
                    ?? value.time
                pressStart = nil
                let pressMs = Int64((value.time.timeIntervalSince(landed) * 1000).rounded())
                tap(TourTaps.shared.at(
                    x: Float(value.startLocation.x),
                    width: Float(tapWidth),
                    rtl: layoutDirection == .rightToLeft,
                    pressMs: pressMs
                ))
            }
    }

    /// What a lifted press asked for: forward to the typed page or out of the tour as a finish, back to
    /// the clip's start, or nothing for a hold, a slide under way or a tour already finished.
    private func tap(_ tap: TourTap) {
        guard !sliding, !typedFinished else { return }
        if tap == .forward {
            if typedLanded {
                typedFinished = true
                onExit(.finished)
            } else if slide == 0 {
                toTypedPage(cut: true)
            }
        } else if tap == .back {
            if typedLanded {
                toClip()
            } else if slide == 0 {
                video?.restart()
            }
        }
    }

    private func startClip() {
        guard video == nil, slide == 0 else { return }
        let playback = VideoPlayback()
        playback.onEnded = { toTypedPage() }
        video = playback
        playback.play()
    }

    /// Brings the typed page in and marks it landed, which starts its clock (`typedRuns`); the clip
    /// pauses where it is. The clip's own end slides it in; a tap cuts to it, as a status reel's does.
    private func toTypedPage(cut: Bool = false) {
        guard slide == 0 else { return }
        // A tap can leave the clip before its end; it waits, paused, for a step back to it.
        video?.pause()
        if cut {
            slide = 1
            typedLanded = true
            return
        }
        sliding = true
        withAnimation(.default) {
            slide = 1
        } completion: {
            // Stilled mid-slide, the tour has started over; nothing has landed.
            guard sliding else { return }
            typedLanded = true
            sliding = false
        }
    }

    /// Cuts back to the clip, a tap's step back, and plays it from its start, its bar empty at once;
    /// the typed page starts over the next time it lands. Never onto a clip that cannot play.
    private func toClip() {
        guard typedLanded, let video, !video.failed else { return }
        typedLanded = false
        slide = 0
        typedClock = .idle
        typedFinished = false
        video.restart()
        if scenePhase != .active { video.pause() }
    }

    // MARK: Still

    /// The typed lines stacked, each under its element's last frame, over Get started: no clip, no
    /// bar, no Skip (Get started is a button away, so Skip would only lose the notification ask), and
    /// nothing moves on unasked, which would cut a listener off.
    private var stillTour: some View {
        StillLinesContent(lines: lines)
            .padding(.top, Size.minTouchTarget)
            .readableWidth()
            .safeAreaInset(edge: .bottom) {
                Button {
                    onExit(.finished)
                } label: {
                    Text("Get started").frame(maxWidth: .infinity)
                }
                .buttonStyle(.fullScreen)
                .fullScreenActionPadding()
                .accessibilityIdentifier("welcomeAction")
            }
    }
}

/// The tour's one control while it plays: a ghost Skip, in the night scheme's ink over the clip,
/// crossing to the page's ink as the typed page slides in.
private struct SkipButton: View, Animatable {
    var overVideo: Double
    let action: () -> Void

    nonisolated var animatableData: Double {
        get { overVideo }
        set { overVideo = newValue }
    }

    @Environment(\.self) private var environment

    var body: some View {
        Button("Skip", action: action)
            .buttonStyle(AppButtonStyle(
                kind: .ghost, tint: Palette.ink.lerp(to: Palette.nightInk, overVideo, in: environment)
            ))
            .accessibilityIdentifier("welcomeSkip")
    }
}

/// The scrim at the top of the clip: night paper at `overlayDim` from the screen's top edge to
/// `bottom`, under the status bar's place, the bar and Skip, so they read over any frame, then fading
/// to nothing over `Spacing.xxl`.
private struct ClipScrim: View {
    let bottom: CGFloat

    var body: some View {
        let end = bottom + Spacing.xxl
        let dim = Palette.nightPaper.opacity(Opacity.overlayDim)
        LinearGradient(
            stops: [
                .init(color: dim, location: 0),
                .init(color: dim, location: end > 0 ? bottom / end : 0),
                .init(color: dim.opacity(0), location: 1),
            ],
            startPoint: .top, endPoint: .bottom
        )
        .frame(height: max(end, 0))
        .frame(maxHeight: .infinity, alignment: .top)
        .allowsHitTesting(false)
    }
}

struct WelcomePageView: View {
    let page: WelcomePage

    /// Holds the icon's top at the full-screen anchor, for a run of pages that must not shift, rather
    /// than centring the page.
    var anchorTop = false

    /// The height something under this page takes that the pages after it do not give up. The anchor counts
    /// it, so the icon stays still from one to the next.
    var anchorAllowance: CGFloat = 0

    /// The widget page's Not now, under its Add widget; nil in the tour.
    var onNotNow: (() -> Void)?

    @State private var showingSteps = false
    @AccessibilityFocusState private var addWidgetFocused: Bool

    /// Android's `FullScreenMessage`: the hero icon drawn bare in ink, 24 from the icon to the title,
    /// 16 from the title to the body, 32 at the sides, centred down the page unless
    /// `anchorTop`; it scrolls when the text outgrows the page.
    /// The widget page's Add widget sits 24 below the body, as Android's, and opens the steps in a
    /// sheet; closing it returns VoiceOver's focus to the button. Not now sits 8 below it.
    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    Group {
                        if let symbol = page.symbol {
                            Image(systemName: symbol).resizable().scaledToFit().foregroundStyle(Palette.ink)
                        } else {
                            BrandMark(color: Palette.ink)
                        }
                    }
                    .frame(width: Size.heroIcon, height: Size.heroIcon)
                    .accessibilityHidden(true)
                    Text(page.title)
                        .font(AppFont.headlineSmall)
                        .foregroundStyle(Palette.ink)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.xl)
                    Text(page.body)
                        .font(AppFont.bodyMedium)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(Palette.inkMuted)
                        .padding(.top, Spacing.l)
                    if let steps = page.widgetSteps {
                        // The page's one primary, at the in-content size.
                        Button("Add widget") { showingSteps = true }
                            .buttonStyle(.primary)
                            .accessibilityFocused($addWidgetFocused)
                            .padding(.top, Spacing.xl)
                            .sheet(isPresented: $showingSteps, onDismiss: { addWidgetFocused = true }, content: {
                                WidgetStepsSheet(steps: steps)
                            })
                    }
                    if let onNotNow {
                        Button("Not now", action: onNotNow)
                            .buttonStyle(.ghost)
                            .padding(.top, Spacing.s)
                    }
                }
                .padding(.horizontal, Spacing.xxl)
                .padding(.top, anchorTop ? (proxy.size.height + anchorAllowance) * Size.fullScreenAnchor : Spacing.xxl)
                .padding(.bottom, Spacing.xxl)
                .frame(maxWidth: .infinity, minHeight: proxy.size.height, alignment: anchorTop ? .top : .center)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }
}

/// How to place the widget, behind the widget page's Add widget: a content-height sheet titled
/// Add Widget, Done trailing, the steps in `bodyMedium`.
private struct WidgetStepsSheet: View {
    let steps: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(steps)
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .screenPadding()
            }
            .navigationTitle(Text("Add Widget"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .fitsSheetToContent()
            .screenBackground()
        }
        .presentationDragIndicator(.visible)
    }
}

/// The widget page, once, after the first check-out, when `FirstRun.widgetPageOwed` says so. Not
/// now, or swiping it away, marks it seen.
struct WidgetPageView: View {

    let onDone: () -> Void

    var body: some View {
        WelcomePageView(page: WelcomePage.widget, onNotNow: onDone)
        .readableWidth()
        .background(Palette.paper.ignoresSafeArea())
    }
}
