package dev.kettu.hyangsang.playback.supertonic

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Downloading the Supertonic model zip from the app's releases and unpacking it where
 * [SupertonicModel] reads it. The zip is checked against the hash the app pins, and only
 * unpacked into place once it's whole, so a failed download never leaves half a model.
 */
object SupertonicDownload {
    /** The release of the zip for [SupertonicModel.VERSION]. */
    const val URL = "https://github.com/Gawkat/hyangsang/releases/download/supertonic-1/supertonic-3-int8-v1.zip"
    const val SHA256 = "86840af2e5cb931e75209bd52fa0d0c542c827860b9434954de93f0db3c9590d"

    /** The zip's size, for telling readers before they download it. */
    const val SIZE_BYTES = 124_583_295L

    /** The full text of the model's license, in Supertone's release. */
    const val LICENSE_URL =
        "https://huggingface.co/supertone-oss-archive/supertonic-3/blob/aafc6e32416a594460b32413efc49d7fe4ce6d46/LICENSE"

    // More than the zip has, against a zip that unpacks far larger than it should
    private const val MAX_UNPACKED_BYTES = 400_000_000L

    /** Where a download in progress is kept, under the model's folder in [root]. */
    fun downloadDir(root: File): File = File(root, "download")

    /**
     * Downloads [url] into [part], carrying on from what [part] already has if the server allows
     * it. [onProgress] gets the bytes so far and the total, when known.
     */
    fun download(
        client: OkHttpClient,
        url: String,
        part: File,
        onProgress: (done: Long, total: Long?) -> Unit
    ) {
        part.parentFile?.mkdirs()
        val have = if (part.isFile) part.length() else 0L
        val request = Request.Builder().url(url)
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        client.newCall(request).execute().use { response ->
            // Already whole, from an earlier attempt
            if (response.code == 416 && have > 0) return
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val resumed = response.code == 206
            val start = if (resumed) have else 0L
            val body = response.body
            val length = body.contentLength().takeIf { it >= 0 }
            val total = length?.let { start + it }
            FileOutputStream(part, resumed).use { out ->
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var done = start
                onProgress(done, total)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    done += read
                    onProgress(done, total)
                }
            }
        }
    }

    /** The SHA-256 hash of [file], in lowercase hex. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Unpacks [zip] into [into], which is emptied first. Fails on entries that would land outside
     * it, though the zip's hash is checked before this.
     */
    fun unpack(zip: File, into: File) {
        into.deleteRecursively()
        into.mkdirs()
        val root = into.canonicalFile
        var unpacked = 0L
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val target = File(root, entry.name).canonicalFile
                if (!target.path.startsWith(root.path + File.separator)) {
                    throw IOException("Entry outside the folder: ${entry.name}")
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        unpacked += read
                        if (unpacked > MAX_UNPACKED_BYTES) throw IOException("Unpacks too large")
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    /**
     * Moves the unpacked model in [unpacked] to [target], replacing what's there, and deletes the
     * other versions in [root], the folder of all versions.
     */
    fun install(unpacked: File, target: File, root: File) {
        target.deleteRecursively()
        target.parentFile?.mkdirs()
        if (!unpacked.renameTo(target)) throw IOException("Couldn't move the model to $target")
        removeOtherVersions(root, target.name)
    }

    /** Deletes the model versions in [root] other than [keep], such as one the app no longer reads. */
    fun removeOtherVersions(root: File, keep: String) {
        root.listFiles { file -> file.isDirectory && file.name.all(Char::isDigit) && file.name != keep }
            ?.forEach { it.deleteRecursively() }
    }

    /** The size of [dir]'s files, in bytes. */
    fun size(dir: File): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}
