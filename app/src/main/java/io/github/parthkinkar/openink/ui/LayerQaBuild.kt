package io.github.parthkinkar.openink.ui

/**
 * Temporary manual test controls for Part 2 only. In releaseTest and the independent Part 2
 * QA package, testers can exercise the runtime before Part 3 brings the finished UI.
 */
internal fun layerQaEnabled(packageName: String) =
    packageName == "io.github.parthkinkar.openink.releasetest" ||
    packageName == "io.github.parthkinkar.openink.layers57runtimeqa"
