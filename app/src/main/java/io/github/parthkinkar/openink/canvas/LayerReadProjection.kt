package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.LayerPolicy

/** Visible content for recognition/search, not painting. InkLines uses input order as
 * writing chronology, so reordering the layers must never reorder the pen samples it sees.
 * The ordinary Notes-only path returns the original list without a membership lookup.
 */
internal fun <T> visibleReadOrder(policy: LayerPolicy, input: List<T>, membership: (T) -> String?): List<T> =
    if (policy.notesOnly) input else input.filter { policy.visible(membership(it)) }
