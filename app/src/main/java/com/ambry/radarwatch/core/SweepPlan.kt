package com.ambry.radarwatch.core

/**
 * What to scan while the phone is connected to a hotspot. A scan of all channels at once would silence the connection for
 * about four seconds, so every sweep takes the three channels that reach farthest and only a few of the others in turn.
 */
object SweepPlan {
    val FARTHEST = listOf(2412, 2437, 2462)

    private val others = listOf(
        listOf(2417, 2422, 2427), listOf(2432, 2442, 2447), listOf(2452, 2457, 2467, 2472),
        listOf(5180, 5200, 5220), listOf(5240, 5260, 5280), listOf(5300, 5320, 5500), listOf(5520, 5540, 5560),
        listOf(5580, 5600, 5620), listOf(5640, 5660, 5680), listOf(5700, 5745, 5765), listOf(5785, 5805, 5825),
    )

    /** After so many sweeps every channel has been heard. */
    val ROUND = others.size

    /** Frequencies in MHz for the sweep number [tick]. */
    fun connected(tick: Int): List<Int> = FARTHEST + others[tick.mod(ROUND)]
}
