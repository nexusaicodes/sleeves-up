package com.checkin.app.ui.presence

/** Where the gate's confirmation stands; the screen moves it forward and never back. */
internal enum class GateStage {
    /** Searching: the viewfinder breathes in muted cream. */
    LOOKING,

    /** A pass is shown: the viewfinder lets go of the face, turning brass and then fading, and the preview dims. */
    LOCKED,

    /** The brand mark lands where the idle viewfinder sits, over the dimmed preview. */
    CONFIRMED,
}
