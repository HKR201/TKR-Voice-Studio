package com.tkr.voicestudio.data.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Manages:
 * 1. Isolated internal directories per project (/projects/{projectId}/...) & /utility_temp/
 * 2. Persistent copy of user-imported URIs so files never vanish across screen navigation or app restarts
 * 3. Public Downloads export to Download/TKR Voice Studio/ named by Project Title
 */
class ProjectStorageManager(private val context: Context) {

    companion object {
        const val PUBLIC_EXPORT_FOLDER = "TKR Voice Studio"
        private val ILLEGAL_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    }

    data class ProjectDirs(
        val root: File,
        val script: File,
        val takes: File,
        val masters: File,
        val exports: File,
        val waveformCache: File,
        val temp: File
    )

    data class ExportResult(
        val success: Boolean,
        val displayPath: String,
        val fileName: String,
        val errorMessage: String? = null
    )

    fun projectsRoot(): File = File(context.filesDir, "projects").apply { mkdirs() }

    fun utilityTempDir(): File = File(context.filesDir, "utility_temp").apply { mkdirs() }

    fun getProjectDirs(projectId: String): ProjectDirs {
        val root = File(projectsRoot(), projectId).apply { mkdirs() }
        return ProjectDirs(
            root = root,
            script = File(root, "script").apply { mkdirs() },
            takes = File(root, "takes").apply { mkdirs() },
            masters = File(root, "masters").apply { mkdirs() },
            exports = File(root, "exports").apply { mkdirs() },
            waveformCache = File(root, "waveform_cache").apply { mkdirs() },
            temp = File(root, "temp").apply { mkdirs() }
        )
    }

    /**
     * Preserves Myanmar Unicode cleanly while removing filesystem-forbidden characters.
     */
    fun sanitizeProjectTitle(title: String): String {
        val cleaned = title
            .replace(ILLEGAL_FILENAME_CHARS, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimEnd('.')
        return if (cleaned.isEmpty()) "TKR_Project" else cleaned.take(80)
    }

    /**
     * Persistently imports an external content:// URI into internal storage.
     * Guarantees loaded files survive tab switches, back navigation, and process restarts.
     */
    suspend fun persistImportedUri(
        uri: Uri,
        targetDir: File,
        preferredBaseName: String? = null,
        fallbackExtension: String = "audio"
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            targetDir.mkdirs()
            val originalName = queryDisplayName(uri)
            val ext = originalName?.substringAfterLast('.', "")
                ?.lowercase()
                ?.takeIf { it.isNotBlank() && it.length <= 6 }
                ?: fallbackExtension

            val base = sanitizeProjectTitle(
                preferredBaseName
                    ?: originalName?.substringBeforeLast('.')
                    ?: "imported_${System.currentTimeMillis()}"
            )
            val destFile = File(targetDir, "${base}_${System.currentTimeMillis()}.$ext")

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: error("Cannot open selected file stream.")

            destFile
        }
    }

    /**
     * Exports Raw Master, Enhanced/Final Master, or SRT to:
     * Download/TKR Voice Studio/<ProjectTitle><suffix>.<ext>
     */
    suspend fun exportToPublicDownloads(
        sourceFile: File,
        projectTitle: String,
        suffix: String = "",
        extension: String,
        mimeType: String
    ): ExportResult = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return@withContext ExportResult(
                success = false,
                displayPath = "",
                fileName = "",
                errorMessage = "Source file is missing or empty."
            )
        }

        val safeTitle = sanitizeProjectTitle(projectTitle)
        val cleanExt = extension.trimStart('.').lowercase()
        val fileName = "$safeTitle$suffix.$cleanExt"

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_EXPORT_FOLDER"
                val resolver = context.contentResolver

                // Remove older file with exact same display name inside Download/TKR Voice Studio
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
                val selectionArgs = arrayOf(fileName, "$relativePath/")
                runCatching {
                    resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, selection, selectionArgs)
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext ExportResult(false, "", fileName, "MediaStore insert failed.")

                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: return@withContext ExportResult(false, "", fileName, "Cannot open output stream.")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(itemUri, doneValues, null, null)

                ExportResult(
                    success = true,
                    displayPath = "Download/$PUBLIC_EXPORT_FOLDER/$fileName",
                    fileName = fileName
                )
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val appExportDir = File(downloadsDir, PUBLIC_EXPORT_FOLDER).apply { mkdirs() }
                val dest = File(appExportDir, fileName)
                FileInputStream(sourceFile).use { input ->
                    FileOutputStream(dest).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                ExportResult(
                    success = true,
                    displayPath = "Download/$PUBLIC_EXPORT_FOLDER/$fileName",
                    fileName = fileName
                )
            }
        } catch (e: Exception) {
            ExportResult(
                success = false,
                displayPath = "",
                fileName = fileName,
                errorMessage = e.message ?: "Export failed."
            )
        }
    }

    /**
     * Convenience helper for exporting plain text (e.g., .srt) directly to Download/TKR Voice Studio/<ProjectTitle>.srt
     */
    suspend fun exportTextToPublicDownloads(
        content: String,
        projectId: String,
        projectTitle: String,
        suffix: String = "",
        extension: String = "srt",
        mimeType: String = "application/x-subrip"
    ): ExportResult = withContext(Dispatchers.IO) {
        val dirs = getProjectDirs(projectId)
        val safeTitle = sanitizeProjectTitle(projectTitle)
        val localFile = File(dirs.exports, "$safeTitle$suffix.$extension")
        localFile.writeText(content, Charsets.UTF_8)
        exportToPublicDownloads(
            sourceFile = localFile,
            projectTitle = projectTitle,
            suffix = suffix,
            extension = extension,
            mimeType = mimeType
        )
    }

    fun calculateReclaimableBytesOnComplete(projectId: String, keepRawTakes: Boolean): Long {
        val dirs = getProjectDirs(projectId)
        val tempBytes = directorySizeBytes(dirs.temp)
        val takesBytes = if (keepRawTakes) 0L else directorySizeBytes(dirs.takes)
        return tempBytes + takesBytes
    }

    suspend fun cleanupOnComplete(projectId: String, keepRawTakes: Boolean): Long = withContext(Dispatchers.IO) {
        val dirs = getProjectDirs(projectId)
        var freed = 0L
        freed += clearDirectoryContents(dirs.temp)
        if (!keepRawTakes) {
            freed += clearDirectoryContents(dirs.takes)
        }
        freed
    }

    suspend fun deleteProjectDirectory(projectId: String) = withContext(Dispatchers.IO) {
        File(projectsRoot(), projectId).deleteRecursively()
    }

    suspend fun clearUtilityTemp(): Long = withContext(Dispatchers.IO) {
        clearDirectoryContents(utilityTempDir())
    }

    fun totalStorageUsedBytes(): Long {
        return directorySizeBytes(projectsRoot()) + directorySizeBytes(utilityTempDir())
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun clearDirectoryContents(dir: File): Long {
        if (!dir.exists()) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            freed += directorySizeBytes(child)
            child.deleteRecursively()
        }
        return freed
    }
}
