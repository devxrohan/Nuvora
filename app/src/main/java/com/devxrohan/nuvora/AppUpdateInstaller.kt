package com.devxrohan.nuvora

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class UpdateFileProvider : FileProvider()

internal object AppUpdateInstaller {
    private const val maxBytes = 512L * 1024 * 1024
    private val downloads = Mutex()
    private val client by lazy {
        AppNetwork.builder().followSslRedirects(false)
            .readTimeout(30, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build()
    }
    private val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    fun asset(release: GithubRelease): ReleaseApk? {
        fun ReleaseApk.abi(): String? {
            val file = name.lowercase().replace("arm64_v8a", "arm64-v8a")
                .replace("armeabi_v7a", "armeabi-v7a").replace("x86-64", "x86_64")
            return knownAbis.firstOrNull { abi -> Regex("(?<![a-z0-9_])" + abi + "(?![a-z0-9_])").containsMatchIn(file) }
        }
        val eligible = release.apks.filter { it.size <= maxBytes }
        return Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> eligible.firstOrNull { it.abi() == abi } }
            ?: eligible.firstOrNull { "universal" in it.name.lowercase() && it.abi() == null }
            ?: eligible.singleOrNull { it.abi() == null }
    }

    suspend fun prepare(context: Context, release: GithubRelease, asset: ReleaseApk): File = withContext(Dispatchers.IO) {
        downloads.withLock {
            val folder = File(context.cacheDir, "app-updates")
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Couldn't open update storage")
            val apk = File(folder, "nuvora-${release.tag}.apk")
            if (apk.isFile && validApk(context, apk, release)) return@withLock apk
            val staged = File.createTempFile("update-", ".apk", folder)
            try {
                val request = Request.Builder().url(asset.url).build()
                client.read(request) { response ->
                    if (!response.isSuccessful) throw IOException("Update HTTP ${response.code}")
                    val length = response.body.contentLength()
                    if (length > maxBytes) throw IOException("Update is too large")
                    response.body.byteStream().use { input ->
                        staged.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                if (written > maxBytes) throw IOException("Update is too large")
                                output.write(buffer, 0, count)
                            }
                            if (written == 0L || asset.size > 0L && written != asset.size) throw IOException("Incomplete update")
                        }
                    }
                }
                if (!validApk(context, staged, release)) throw IOException("APK does not match this installation")
                if (apk.exists() && !apk.delete() || !staged.renameTo(apk)) throw IOException("Couldn't save update")
                folder.listFiles()?.filter { it != apk }?.forEach { it.delete() }
                apk
            } finally {
                staged.delete()
            }
        }
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    @Suppress("DEPRECATION")
    private fun validApk(context: Context, file: File, release: GithubRelease): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return false
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (candidate.packageName != context.packageName ||
            parseAppVersion(candidate.versionName.orEmpty()) != release.version ||
            PackageInfoCompat.getLongVersionCode(candidate) <= PackageInfoCompat.getLongVersionCode(installed)) return false
        fun signers(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners.orEmpty().toSet()
            else info.signatures.orEmpty().toSet()
        val installedSigners = signers(installed)
        return installedSigners.isNotEmpty() && signers(candidate) == installedSigners
    }
}
