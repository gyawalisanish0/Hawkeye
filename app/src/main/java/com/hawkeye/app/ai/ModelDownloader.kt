package com.hawkeye.app.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resumable model file downloader.
 *
 * Downloads to a `.part` temp file and renames on completion so a partial
 * download is never left as the real file. Supports Bearer token auth
 * (required for gated HuggingFace models).
 *
 * Resume: if `<name>.part` already exists, sends `Range: bytes=<size>-`
 * and appends. Uses `Content-Range` response header to recover total size.
 */
object ModelDownloader {

    private const val TAG = "ModelDownloader"
    private const val BUFFER_BYTES = 32 * 1024
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000

    /**
     * Ensures [destFile] exists. No-ops if the file is already present.
     *
     * @param destFile   Final destination path.
     * @param downloadUrl Full HTTPS URL of the model binary.
     * @param bearerToken Optional HuggingFace API token for gated models.
     * @param onProgress  Called periodically with (bytesDownloaded, totalBytes).
     *                    [totalBytes] is -1 when the server omits Content-Length.
     */
    suspend fun ensureModel(
        destFile: File,
        downloadUrl: String,
        bearerToken: String?,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (destFile.exists() && destFile.length() > 0L) {
            return@withContext Result.success(destFile)
        }

        destFile.parentFile?.mkdirs()
        val partFile = File(destFile.parent, "${destFile.name}.part")
        val resumeFrom = if (partFile.exists()) partFile.length() else 0L

        runCatching {
            val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Hawkeye/1.0 (Android LiteRT-LM client)")
                if (!bearerToken.isNullOrBlank())
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                if (resumeFrom > 0L)
                    setRequestProperty("Range", "bytes=$resumeFrom-")
                connect()
            }

            val code = conn.responseCode
            check(code in 200..206) { "HTTP $code from $downloadUrl" }

            // Recover true total from Content-Range: bytes start-end/total
            val total: Long = conn.getHeaderField("Content-Range")
                ?.substringAfterLast('/')
                ?.toLongOrNull()
                ?: if (resumeFrom > 0L) resumeFrom + conn.contentLengthLong
                   else conn.contentLengthLong

            Log.i(TAG, "Downloading ${destFile.name}: resumeFrom=$resumeFrom, total=$total bytes")

            conn.inputStream.use { input ->
                FileOutputStream(partFile, resumeFrom > 0L).use { output ->
                    val buf = ByteArray(BUFFER_BYTES)
                    var downloaded = resumeFrom
                    var n: Int
                    while (input.read(buf).also { n = it } != -1) {
                        output.write(buf, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                }
            }

            check(partFile.renameTo(destFile)) { "Failed to rename part file to ${destFile.name}" }
            Log.i(TAG, "Download complete: ${destFile.name} (${destFile.length()} bytes)")
            destFile
        }.onFailure { e ->
            Log.e(TAG, "Download error for ${destFile.name}", e)
        }
    }
}
