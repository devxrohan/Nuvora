package com.devxrohan.nuvora

import android.content.Context
import java.io.File
import java.io.IOException

internal enum class AppTempBucket(val directoryName: String) {
    Subtitles("subtitles"),
    NuvioScripts("nuvio_scripts_v1"),
}

internal fun appTempDirectory(context: Context, bucket: AppTempBucket): File =
    File(context.applicationContext.cacheDir, bucket.directoryName)

internal fun File.ensureTempDirectory(): File {
    if (!isDirectory && !mkdirs() && !isDirectory) throw IOException("Could not create the app cache directory")
    return this
}
