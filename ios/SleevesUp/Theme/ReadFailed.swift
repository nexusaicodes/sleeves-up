import SwiftUI

/// A tab's line for a read that failed, in vermilion on the page: the same on Check-In, History and
/// Reports, so one failure never reads as three.
struct ReadFailed: View {
    var body: some View {
        Text(String(app: "That didn't load. Try again.")).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
    }
}
