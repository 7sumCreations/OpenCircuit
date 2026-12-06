package io.github.opencircuit.app.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.InfiniteAnimationPolicy
import kotlin.coroutines.coroutineContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import io.github.opencircuit.app.ui.LocalTones

/** The tag of the hero's heart; present only while heart rate is live. */
const val TODAY_LIVE_HEART_TAG = "today.liveHeart"

/** A heart in a 24 x 24 box (Material's "favorite" outline). */
private const val HEART_PATH =
    "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 " +
        "14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"

/**
 * The hero's beating heart: drawn only while heart rate is live (the caller decides), it grows a
 * little with each beat to the live [bpm] ([HeroHeart.scale]) and is still without a bpm or when
 * [animate] is off (reduced motion, tests) — then no frame callback runs at all. Decorative: a
 * screen reader skips it, the number beside it says what is live.
 */
@Composable
internal fun BeatingHeart(bpm: Int?, animate: Boolean) {
    val colour = Color(LocalTones.current.heart)
    val path = remember { PathParser().parsePathString(HEART_PATH).toPath() }
    var seconds by remember { mutableDoubleStateOf(0.0) }
    val beating = bpm != null && animate
    if (beating) {
        LaunchedEffect(Unit) {
            while (true) seconds = nextFrameSeconds()
        }
    }
    val grown = HeroHeart.scale(bpm, animate, seconds).toFloat()
    Canvas(Modifier.size(22.dp).testTag(TODAY_LIVE_HEART_TAG).clearAndSetSemantics { }) {
        val unit = size.minDimension / HEART_BOX
        withTransform({
            translate(size.width / 2f, size.height / 2f)
            scale(unit * grown, unit * grown, pivot = Offset.Zero)
            translate(-HEART_BOX / 2f, -HEART_BOX / 2f)
        }) { drawPath(path, colour) }
    }
}

/**
 * The next frame's time in seconds, asked through the infinite-animation policy: a UI test's clock is
 * not held busy by a beat that never ends (the policy cancels it there), and on a phone it is simply
 * the next frame.
 */
private suspend fun nextFrameSeconds(): Double {
    val frame: suspend () -> Long = { withFrameNanos { it } }
    val nanos = coroutineContext[InfiniteAnimationPolicy]?.onInfiniteOperation(frame) ?: frame()
    return nanos / NANOS_PER_SECOND
}

private const val HEART_BOX = 24f
private const val NANOS_PER_SECOND = 1_000_000_000.0
