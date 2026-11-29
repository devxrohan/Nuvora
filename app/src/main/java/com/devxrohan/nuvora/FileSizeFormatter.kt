package com.devxrohan.nuvora

import java.util.Locale

private enum class FileSizeUnit(val bytes: Long) {
    GB(1_000_000_000), MB(1_000_000), KB(1_000), B(1);

    fun amount(bytes: Long, fractionDigits: Int): String {
        val digits = if (this == B) 0 else fractionDigits
        return String.format(Locale.getDefault(), "%.${digits}f", bytes.toDouble() / this.bytes)
    }
}

internal fun formatFileSize(bytes: Long, fractionDigits: Int = 2): String {
    val safeBytes = bytes.coerceAtLeast(0)
    val unit = FileSizeUnit.entries.first { safeBytes >= it.bytes || it == FileSizeUnit.B }
    return "${unit.amount(safeBytes, fractionDigits)} $unit"
}

internal fun formatDownloadSizePair(downloaded: Long, total: Long, fractionDigits: Int = 1): String {
    if (total <= 0) return formatFileSize(downloaded, fractionDigits)
    val unit = FileSizeUnit.entries.first { total >= it.bytes }
    val done = unit.amount(downloaded.coerceIn(0, total), fractionDigits)
    return "$done / ${unit.amount(total, fractionDigits)} $unit"
}
