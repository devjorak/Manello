package com.manello.piano

import com.manello.core.HandSize
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivePianoTest {
    @Test fun `a key may still come up after the app was left`() {
        val live = LivePiano(HandSize.MEDIUM)
        live.press(60, 90)
        live.close()
        live.lift(60)
        live.press(62, 90)
    }
}
