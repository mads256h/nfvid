package io.github.mads256h.nfvid.player

import kotlin.math.pow

/** [nits] as a PQ code value (SMPTE ST 2084), 0 to 1. */
internal fun pq(nits: Int): Double {
    val y = (nits / 10_000.0).pow(0.1593017578125)
    return ((0.8359375 + 18.8515625 * y) / (1 + 18.6875 * y)).pow(78.84375)
}

/**
 * The curve that brightens HDR video, on PQ code values from 0 (black) to 1
 * (10,000 nits). Up to the [KNEE] they are multiplied by 1 + [boost]; from there
 * the curve bends and ends at exactly 1. It always rises, so highlights are
 * compressed but never cut off, whatever brightness the video has.
 *
 * @param boost 0 (no change) to [MAX_BOOST]
 */
internal class BrightnessCurve(private val boost: Double) {
    // The bend is a parabola from the knee to (1, 1). With the knee at 0.2 it
    // ends with a slope of 1 - 1.5 * boost: at least 0.4 of the contrast stays.
    private val bend = -boost / (1 - KNEE) / (1 - KNEE)
    private val endSlope = 1 - 1.5 * boost

    init {
        require(boost in 0.0..MAX_BOOST)
    }

    operator fun invoke(pq: Double): Double {
        // Video signals go a little below 0 and above 1; the curve runs on straight there.
        if (pq > 1) return 1 + endSlope * (pq - 1)
        val straight = (1 + boost) * pq
        return if (pq <= KNEE) straight else straight + bend * (pq - KNEE) * (pq - KNEE)
    }

    companion object {
        const val MAX_BOOST = 0.4

        /** About 2 nits. */
        private const val KNEE = 0.2

        /** What most HDR films are graded for, and about the most TVs reach. */
        val PQ_1000_NITS = pq(1000)
    }
}
