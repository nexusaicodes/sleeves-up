import ActivityKit
import SwiftUI
import WidgetKit

/// The open session on the Lock Screen and in the Dynamic Island (iOS rule 4): the habit, a clock
/// counting the session up from check-in, and Check Out, which opens the gate in the app. Like
/// Android's timer notification it says one thing, that a session is open, and nothing ticks but
/// the clock. The clock stops at the session's own midnight, where the record closes it.
struct SessionLiveActivity: Widget {

    var body: some WidgetConfiguration {
        ActivityConfiguration(for: SessionActivityAttributes.self) { context in
            HStack(alignment: .center, spacing: Spacing.l) {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    HStack(spacing: Spacing.s) {
                        MarkImage().frame(width: 18, height: 18).foregroundStyle(Palette.ink)
                        Text(SessionActivityText.title(context.state.habitName))
                            .font(.headline)
                            .lineLimit(2)
                    }
                    LiveSessionClock(attributes: context.attributes, alignment: .leading)
                        .font(.title2.weight(.semibold).monospacedDigit())
                }
                .foregroundStyle(Palette.ink)
                Spacer()
                Link(destination: LinkKey.signed(SessionActivityLink.checkOut)) {
                    Text(SessionActivityText.checkOut)
                        .font(.callout.weight(.semibold))
                        .padding(.horizontal, Spacing.l)
                        .padding(.vertical, Spacing.m)
                        .frame(minHeight: Size.minTouchTarget)
                        .background(Palette.ink, in: Capsule())
                        .foregroundStyle(Palette.paper)
                }
            }
            .padding(Spacing.l)
            .activityBackgroundTint(Palette.paper)
            .activitySystemActionForegroundColor(Palette.ink)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    MarkImage().frame(width: 24, height: 24).foregroundStyle(Palette.nightInk)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    LiveSessionClock(attributes: context.attributes, alignment: .trailing)
                        .font(.title3.monospacedDigit())
                        .foregroundStyle(Palette.nightInk)
                        .frame(maxWidth: 110)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    HStack {
                        Text(SessionActivityText.title(context.state.habitName)).lineLimit(1)
                        Spacer()
                        Link(destination: LinkKey.signed(SessionActivityLink.checkOut)) {
                            Text(SessionActivityText.checkOut)
                                .font(.callout.weight(.semibold))
                                .frame(minHeight: Size.minTouchTarget)
                                .contentShape(Rectangle())
                        }
                    }
                    .foregroundStyle(Palette.nightInk)
                }
            } compactLeading: {
                MarkImage().frame(width: 16, height: 16).foregroundStyle(Palette.nightInk)
            } compactTrailing: {
                LiveSessionClock(attributes: context.attributes, alignment: .trailing)
                    .monospacedDigit()
                    .foregroundStyle(Palette.nightInk)
                    .frame(maxWidth: 64)
            } minimal: {
                MarkImage().frame(width: 16, height: 16).foregroundStyle(Palette.nightInk)
            }
            .keylineTint(Palette.nightInk)
        }
    }
}

/// The brand mark as the generated template image, tinted by its caller.
private struct MarkImage: View {
    var body: some View {
        Image("Mark").renderingMode(.template).resizable().accessibilityHidden(true)
    }
}

/// The session's clock, counting up from check-in and stopping at its own midnight, in Latin digits.
/// A timer text takes the whole width it is offered, so `alignment` places the figures in it: under
/// the title on the lock screen, against the edge in the Dynamic Island. It is the system's timer
/// format ("0:35"), the only text a Live Activity can keep ticking, as Android's chronometer is.
private struct LiveSessionClock: View {
    let attributes: SessionActivityAttributes
    let alignment: TextAlignment

    var body: some View {
        Text(
            timerInterval: attributes.startedAt...max(attributes.startedAt, attributes.endsAt),
            countsDown: false
        )
        .multilineTextAlignment(alignment)
        .environment(\.locale, AppLocale.current)
    }
}

/// The activity's copy, Android's timer notification strings in the app's language.
enum SessionActivityText {
    static func title(_ habitName: String?) -> String {
        habitName.map { String(app: "\($0): checked in") } ?? String(app: "Checked in")
    }

    static var checkOut: String { String(app: "Check Out") }
}
