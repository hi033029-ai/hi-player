package com.example.player

/**
 * The video equalizer's presets as five gains in dB (low, low-mid, mid, high-mid, high).
 * The engine spreads them over the phone's own bands, and over LibVLC's ten bands.
 * The first eleven are the presets HiOne already had, unchanged.
 */
object VideoEqualizerPresets {
    val gains: Map<String, FloatArray> = linkedMapOf(
        "Flat" to floatArrayOf(0f, 0f, 0f, 0f, 0f),
        "Bass Boost" to floatArrayOf(8f, 5f, 2f, 0f, -1f),
        "Jazz" to floatArrayOf(4f, 2f, 0f, 2f, 4f),
        "Rock" to floatArrayOf(6f, 3f, -1f, 3f, 5f),
        "Classical" to floatArrayOf(3f, 0f, 2f, 4f, 3f),
        "Vocal" to floatArrayOf(-1f, 2f, 5f, 2f, -1f),
        "Dance" to floatArrayOf(6f, 3f, 0f, 4f, 6f),
        "Electronic" to floatArrayOf(5f, 1f, -2f, 3f, 7f),
        "Acoustic" to floatArrayOf(2f, 3f, 4f, 3f, 1f),
        "Podcast" to floatArrayOf(-2f, 1f, 5f, 3f, -3f),
        "Movie" to floatArrayOf(5f, 2f, 0f, 3f, 5f),
        // Added in 1.0.197
        "Pop" to floatArrayOf(-1f, 2f, 4f, 2f, -1f),
        "Hip-Hop" to floatArrayOf(6f, 3f, -1f, 2f, 3f),
        "R&B" to floatArrayOf(5f, 3f, -1f, 2f, 3f),
        "Treble Boost" to floatArrayOf(0f, 0f, 1f, 4f, 7f),
        "Loud" to floatArrayOf(4f, 1f, 0f, 2f, 3f),
        "Night" to floatArrayOf(-4f, -1f, 3f, 2f, -1f),
        "Dialogue" to floatArrayOf(-3f, 0f, 6f, 4f, -2f),
        "Headphones" to floatArrayOf(3f, 1f, -1f, 2f, 3f),
        "Small Speakers" to floatArrayOf(-4f, 1f, 4f, 3f, 1f),
    )
}
