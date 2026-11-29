package com.devxrohan.nuvora

internal data class CencTrackInfo(val format: String, val keyId: ByteArray, val ivBytes: Int)

internal fun inspectCencTracks(init: ByteArray): List<CencTrackInfo> {
    if (init.size !in 8..524_288) return emptyList()
    val movie = isoMediaBoxes(init).firstOrNull { it.type == "moov" } ?: return emptyList()
    return isoMediaBoxes(init, movie.payloadStart, movie.end)
        .filter { it.type == "trak" }.take(16).mapNotNull { track ->
            val media = track.child(init, "mdia") ?: return@mapNotNull null
            val table = media.child(init, "minf")?.child(init, "stbl")?.child(init, "stsd") ?: return@mapNotNull null
            isoMediaBoxes(init, table.payloadStart + 8, table.end)
                .filter { it.type == "encv" || it.type == "enca" }.take(8).firstNotNullOfOrNull { entry ->
                    val start = entry.payloadStart
                    val offset = if (entry.type == "encv") 78 else {
                        when (init.getOrNull(start + 9)?.toInt()) {
                            0 -> 28
                            1 -> 44
                            2 -> 64
                            else -> return@firstNotNullOfOrNull null
                        }
                    }
                    val info = isoMediaBoxes(init, start + offset, entry.end).firstOrNull { it.type == "sinf" }
                        ?: return@firstNotNullOfOrNull null
                    val original = info.child(init, "frma")?.takeIf { it.end - it.payloadStart >= 4 }
                        ?: return@firstNotNullOfOrNull null
                    val scheme = info.child(init, "schm")?.takeIf { it.end - it.payloadStart >= 8 }
                        ?: return@firstNotNullOfOrNull null
                    if (init.decodeToString(scheme.payloadStart + 4, scheme.payloadStart + 8) != "cenc") {
                        return@firstNotNullOfOrNull null
                    }
                    val protection = info.child(init, "schi")?.child(init, "tenc")
                        ?.takeIf { it.end - it.payloadStart >= 24 } ?: return@firstNotNullOfOrNull null
                    val body = protection.payloadStart
                    if (init[body].toInt() !in 0..1 || init[body + 6].toInt() != 1) return@firstNotNullOfOrNull null
                    val iv = init[body + 7].toInt()
                    if (iv !in setOf(0, 8, 16)) return@firstNotNullOfOrNull null
                    CencTrackInfo(init.decodeToString(original.payloadStart, original.payloadStart + 4),
                        init.copyOfRange(body + 8, body + 24), iv)
                }
        }.toList()
}

private fun IsoMediaBox.child(data: ByteArray, kind: String): IsoMediaBox? =
    isoMediaBoxes(data, payloadStart, end).firstOrNull { it.type == kind }
