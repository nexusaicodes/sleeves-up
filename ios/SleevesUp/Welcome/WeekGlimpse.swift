import Shared
import SwiftUI

/// One week of the History calendar, trimmed to a row, Android's `WeekGlimpse`: seven cells in the
/// calendar's shape, labelled with the weekdays from the device's first. The tiles lay out quickly from
/// the start edge, then each fills with the recorded-day brass from the bottom at its own pace, some
/// swelling past the top before they settle, every one ending full, all before the line types.
/// Weekdays rather than dates, so the page shows no record the user has not made. Every day fills: the
/// record has no target, so a full week is a week shown up for, not a goal met.
///
/// While the line types the cells lift a little in a wave from the start edge. Once it has held, and
/// before it rises, they slide into the middle cell, their labels fading, and the cell they make
/// rounds into a solid brass dot (`Size.glimpseDot`), which the reminder card grows from as the line
/// rises.
struct WeekGlimpse: View {
    let frame: GlimpseStage.WeekFrame

    /// How much of the squash the labels take to fade, so the cells meet bare.
    private static let labelsFadeBy = 0.5
    /// The row's height; its dot rests at half of it above the stage's floor.
    static let rowHeight = Size.minTouchTarget

    var body: some View {
        let days = HistoryText.weekdayInitials()
        let middle = days.count / 2
        let squash = MotionCurve.fastOutSlowIn(Double(frame.squash))
        let round = MotionCurve.fastOutSlowIn(Double(frame.round))
        let labels = 1 - min(Double(frame.squash) / Self.labelsFadeBy, 1)
        let stagger = Int64(BrandGridMotion.shared.STAGGER_MS)
        // Seven cells at the recorded-day alpha, stacked in one place, read as this solid a fill.
        let stacked = 1 - pow(1 - Palette.recordedDayAlpha, Double(days.count))

        GeometryReader { proxy in
            let cellWidth = proxy.size.width / CGFloat(days.count)
            ZStack {
                HStack(spacing: 0) {
                    ForEach(Array(days.enumerated()), id: \.offset) { index, day in
                        let level = CGFloat(frame.fill[index].floatValue)
                        Text(day)
                            .font(AppFont.bodyMedium)
                            .foregroundStyle(Palette.ink)
                            .opacity(labels * Double(frame.tiles[index].floatValue))
                            .frame(maxWidth: .infinity, minHeight: Self.rowHeight - 2 * Spacing.xxs)
                            .background {
                                // A level of the tile from its bottom: past the top while it swells.
                                GeometryReader { tile in
                                    let height = tile.size.height * level
                                    RoundedRectangle(cornerRadius: min(Corner.cell, height / 2))
                                        .fill(Palette.dayColor.opacity(Palette.recordedDayAlpha))
                                        .frame(height: height)
                                        .frame(maxHeight: .infinity, alignment: .bottom)
                                }
                            }
                            .padding(Spacing.xxs)
                            .offset(
                                // `offset` is mirrored under right-to-left, as the row is.
                                x: CGFloat(middle - index) * cellWidth * squash,
                                y: -Spacing.xxs * CGFloat(frame.idle.wave(offsetMs: Int64(index) * stagger))
                            )
                    }
                }
                .opacity(frame.round > 0 ? 0 : 1)
                if frame.round > 0 {
                    // The cells met in the middle, rounding into the dot.
                    let cell = CGSize(width: cellWidth - 2 * Spacing.xxs, height: Self.rowHeight - 2 * Spacing.xxs)
                    let side = CGSize(
                        width: cell.width + (Size.glimpseDot - cell.width) * round,
                        height: cell.height + (Size.glimpseDot - cell.height) * round
                    )
                    RoundedRectangle(cornerRadius: Corner.cell + (Size.glimpseDot / 2 - Corner.cell) * round)
                        .fill(Palette.dayColor.opacity(stacked + (1 - stacked) * round))
                        .frame(width: side.width, height: side.height)
                }
            }
            .frame(width: proxy.size.width, height: proxy.size.height)
        }
        .frame(height: Self.rowHeight)
        .opacity(frame.shown ? 1 : 0)
    }
}
