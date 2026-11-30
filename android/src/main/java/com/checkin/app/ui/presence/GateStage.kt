package com.checkin.app.ui.presence

/** Where the gate's confirmation stands; the screen moves it forward and never back. */
internal enum class GateStage {
    /** Searching: the viewfinder breathes in muted cream. */
    LOOKING,

    /** A pass is shown: the viewfinder closes in and turns brass. */
    LOCKED,

    /** The brand mark lands inside the closed viewfinder. */
    CONFIRMED,
}
