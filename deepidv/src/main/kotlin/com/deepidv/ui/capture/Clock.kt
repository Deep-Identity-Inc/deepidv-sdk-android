package com.deepidv.ui.capture

/**
 * Seconds on the monotonic clock, for the pure capture rules that take `now`.
 *
 * One absolute clock for the capture model and the classifier scanner, because
 * the model hands its `now` to the scanner. Tests pass a virtual clock instead.
 */
internal val MonotonicSeconds: () -> Double = { System.nanoTime() / 1e9 }
