import Foundation

/// Where the gate's confirmation stands; the gate moves it forward and never back.
enum GateStage {
    /// Searching: the viewfinder breathes in muted cream.
    case looking
    /// A pass is shown: the viewfinder lets go of the face, turning brass and then fading, and the preview dims.
    case locked
    /// The brand mark lands where the idle viewfinder sits, over the dimmed preview.
    case confirmed
}
