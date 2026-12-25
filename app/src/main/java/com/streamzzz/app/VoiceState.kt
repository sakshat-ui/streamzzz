package com.streamzzz.app

// Live audio settings shared by the app, the overlay and the audio engine.
object VoiceState {
    // 0 Original, 1 Deep, 2 Low, 3 High, 4 Chipmunk, 5 Robot
    @Volatile var preset = 0
    @Volatile var micGain = 1f
    @Volatile var gameGain = 1f

    // True while our own audio engine is mixing the stream audio.
    @Volatile var hookActive = false
}
