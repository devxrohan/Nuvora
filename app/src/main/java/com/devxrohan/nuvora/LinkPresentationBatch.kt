package com.devxrohan.nuvora

/** Keep existing rows and admit a bounded number of new links per presentation. */
internal fun nextPresentedLinks(
    previous: List<StreamResult>?, latest: List<StreamResult>, batchSize: Int = 20,
): List<StreamResult> {
    if (previous == null) return latest.take(batchSize.coerceAtLeast(1))
    if (previous === latest || previous == latest) return latest
    val admitted = previous.mapTo(hashSetOf(), StreamResult::sourceChoiceKey)
    var remaining = batchSize.coerceAtLeast(1)
    return latest.filter { stream ->
        val key = stream.sourceChoiceKey()
        key in admitted || remaining > 0 && admitted.add(key).also { if (it) remaining-- }
    }
}
