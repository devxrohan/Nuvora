package com.devxrohan.nuvora

internal enum class CatalogSourcePriority {
    Balanced, Cloudstream, Nuvio, Stremio;

    fun prefers(source: CatalogSource) = name == source.name
}

internal fun catalogSourceLimit(value: Int): Int =
    if (value == 0) Int.MAX_VALUE else value.coerceIn(100, 400)

internal fun selectCatalogLinks(
    links: List<StreamResult>, priority: CatalogSourcePriority, limit: Int, preferredFinished: Boolean,
): List<StreamResult> {
    if (priority == CatalogSourcePriority.Balanced) return links.take(limit)
    val (preferred, others) = links.partition { priority.prefers(it.catalogSource()) }
    if (limit == Int.MAX_VALUE) return preferred + others
    val reserved = limit * 2 / 3
    val otherLimit = if (preferredFinished) limit - minOf(preferred.size, reserved) else limit - reserved
    val extra = others.take(otherLimit)
    return preferred.take(limit - extra.size) + extra
}
