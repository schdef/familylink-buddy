package com.familylink.buddy.parent

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException

/**
 * Handles local and Storage Access Framework (SAF) settings backup operations
 * over MethodChannel `com.familylink.buddy.parent/backup`.
 */
class BackupStorageHelper(private val activity: Activity) {

    companion object {
        const val CHANNEL_NAME = "com.familylink.buddy.parent/backup"
        const val REQUEST_CODE_OPEN_DOCUMENT_TREE = 3001
        const val REQUEST_CODE_CREATE_DOCUMENT = 3002
        const val REQUEST_CODE_OPEN_DOCUMENT = 3003

        private const val BACKUP_FILE_PREFIX = "familylink-backup-"
        private const val BACKUP_FILE_SUFFIX = ".json"
        private const val DEFAULT_MAX_KEEP = 7
    }

    private var pendingTreeResult: MethodChannel.Result? = null
    private var pendingCreateResult: MethodChannel.Result? = null
    private var pendingCreateContent: String? = null
    private var pendingOpenResult: MethodChannel.Result? = null

    fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "pickBackupFolder" -> handlePickBackupFolder(result)
            "writeBackupFile" -> {
                val fileName = call.argument<String>("fileName")?.trim().orEmpty()
                val content = call.argument<String>("content")
                val treeUri = call.argument<String>("treeUri")?.trim()
                val maxKeep = (call.argument<Number>("maxKeep")?.toInt() ?: DEFAULT_MAX_KEEP)
                    .coerceIn(1, 365)
                if (fileName.isEmpty() || content == null) {
                    result.error("INVALID_ARGUMENT", "fileName and content are required.", null)
                    return
                }
                handleWriteBackupFile(fileName, content, treeUri, maxKeep, result)
            }
            "listBackupFiles" -> {
                val treeUri = call.argument<String>("treeUri")?.trim()
                handleListBackupFiles(treeUri, result)
            }
            "readBackupFile" -> {
                val uriOrPath = call.argument<String>("uriOrPath")?.trim().orEmpty()
                if (uriOrPath.isEmpty()) {
                    result.error("INVALID_ARGUMENT", "uriOrPath is required.", null)
                    return
                }
                handleReadBackupFile(uriOrPath, result)
            }
            "exportBackupFile" -> {
                val fileName = call.argument<String>("fileName")?.trim()
                    .takeUnless { it.isNullOrEmpty() } ?: "familylink-backup.json"
                val content = call.argument<String>("content")
                if (content == null) {
                    result.error("INVALID_ARGUMENT", "content is required.", null)
                    return
                }
                handleExportBackupFile(fileName, content, result)
            }
            "pickAndReadBackupFile" -> handlePickAndReadBackupFile(result)
            else -> result.notImplemented()
        }
    }

    private fun handlePickBackupFolder(result: MethodChannel.Result) {
        if (pendingTreeResult != null) {
            result.error("ALREADY_ACTIVE", "Folder picker is already active.", null)
            return
        }
        pendingTreeResult = result
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
            }
            activity.startActivityForResult(intent, REQUEST_CODE_OPEN_DOCUMENT_TREE)
        } catch (e: Exception) {
            pendingTreeResult = null
            result.error("PICK_FOLDER_ERROR", "Could not open folder picker: ${e.message}", null)
        }
    }

    private fun handleExportBackupFile(
        fileName: String,
        content: String,
        result: MethodChannel.Result
    ) {
        if (pendingCreateResult != null) {
            result.error("ALREADY_ACTIVE", "Export picker is already active.", null)
            return
        }
        pendingCreateResult = result
        pendingCreateContent = content
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, sanitizeFileName(fileName))
            }
            activity.startActivityForResult(intent, REQUEST_CODE_CREATE_DOCUMENT)
        } catch (e: Exception) {
            pendingCreateResult = null
            pendingCreateContent = null
            result.error("EXPORT_ERROR", "Could not open export picker: ${e.message}", null)
        }
    }

    private fun handlePickAndReadBackupFile(result: MethodChannel.Result) {
        if (pendingOpenResult != null) {
            result.error("ALREADY_ACTIVE", "Backup file picker is already active.", null)
            return
        }
        pendingOpenResult = result
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/json", "text/plain", "*/*")
                )
            }
            activity.startActivityForResult(intent, REQUEST_CODE_OPEN_DOCUMENT)
        } catch (e: Exception) {
            pendingOpenResult = null
            result.error("PICK_FILE_ERROR", "Could not open backup file picker: ${e.message}", null)
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        return when (requestCode) {
            REQUEST_CODE_OPEN_DOCUMENT_TREE -> {
                val callback = pendingTreeResult
                pendingTreeResult = null
                if (callback == null) return true
                if (resultCode != Activity.RESULT_OK || data?.data == null) {
                    callback.success(null)
                    return true
                }
                val treeUri = data.data!!
                try {
                    val requestedFlags = data.flags and (
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    val persistFlags = if (requestedFlags != 0) {
                        requestedFlags
                    } else {
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    }
                    activity.contentResolver.takePersistableUriPermission(treeUri, persistFlags)
                } catch (_: SecurityException) {
                    // Best-effort persistable grant; continue with readable name.
                }
                val displayName = resolveTreeDisplayName(treeUri)
                callback.success(
                    mapOf(
                        "uri" to treeUri.toString(),
                        "displayName" to displayName
                    )
                )
                true
            }

            REQUEST_CODE_CREATE_DOCUMENT -> {
                val callback = pendingCreateResult
                val content = pendingCreateContent
                pendingCreateResult = null
                pendingCreateContent = null
                if (callback == null) return true
                if (resultCode != Activity.RESULT_OK || data?.data == null || content == null) {
                    callback.success(null)
                    return true
                }
                val targetUri = data.data!!
                Thread({
                    try {
                        writeUtf8ToUri(targetUri, content)
                        activity.runOnUiThread {
                            callback.success(
                                mapOf(
                                    "success" to true,
                                    "uri" to targetUri.toString()
                                )
                            )
                        }
                    } catch (e: Exception) {
                        activity.runOnUiThread {
                            callback.error("EXPORT_WRITE_ERROR", "Failed to export backup: ${e.message}", null)
                        }
                    }
                }, "BackupExportWriter").start()
                true
            }

            REQUEST_CODE_OPEN_DOCUMENT -> {
                val callback = pendingOpenResult
                pendingOpenResult = null
                if (callback == null) return true
                if (resultCode != Activity.RESULT_OK || data?.data == null) {
                    callback.success(null)
                    return true
                }
                val sourceUri = data.data!!
                Thread({
                    try {
                        val fileName = queryDocumentDisplayName(sourceUri) ?: "backup.json"
                        val content = readUtf8FromUri(sourceUri)
                        activity.runOnUiThread {
                            callback.success(
                                mapOf(
                                    "fileName" to fileName,
                                    "content" to content
                                )
                            )
                        }
                    } catch (e: Exception) {
                        activity.runOnUiThread {
                            callback.error("READ_BACKUP_ERROR", "Failed to read backup file: ${e.message}", null)
                        }
                    }
                }, "BackupImportReader").start()
                true
            }

            else -> false
        }
    }

    private fun handleWriteBackupFile(
        fileName: String,
        content: String,
        treeUri: String?,
        maxKeep: Int,
        result: MethodChannel.Result
    ) {
        val safeName = sanitizeFileName(fileName)
        Thread({
            try {
                val response = if (!treeUri.isNullOrBlank()) {
                    writeToSafTree(Uri.parse(treeUri), safeName, content, maxKeep)
                } else {
                    writeToLocalBackupsDir(safeName, content, maxKeep)
                }
                activity.runOnUiThread {
                    result.success(response)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    result.error("WRITE_BACKUP_ERROR", "Failed to write backup: ${e.message}", null)
                }
            }
        }, "BackupFileWriter").start()
    }

    private fun handleListBackupFiles(treeUri: String?, result: MethodChannel.Result) {
        Thread({
            try {
                val entries = if (!treeUri.isNullOrBlank()) {
                    listSafBackupFiles(Uri.parse(treeUri))
                } else {
                    listLocalBackupFiles()
                }
                activity.runOnUiThread {
                    result.success(entries)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    result.error("LIST_BACKUP_ERROR", "Failed to list backups: ${e.message}", null)
                }
            }
        }, "BackupFileLister").start()
    }

    private fun handleReadBackupFile(uriOrPath: String, result: MethodChannel.Result) {
        Thread({
            try {
                val content = if (uriOrPath.startsWith("content://")) {
                    readUtf8FromUri(Uri.parse(uriOrPath))
                } else {
                    File(uriOrPath).readText(Charsets.UTF_8)
                }
                activity.runOnUiThread {
                    result.success(content)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    result.error("READ_BACKUP_ERROR", "Failed to read backup: ${e.message}", null)
                }
            }
        }, "BackupFileReader").start()
    }

    private data class SafChild(
        val documentId: String,
        val displayName: String,
        val lastModifiedMs: Long,
        val uri: Uri
    )

    private fun writeToSafTree(
        treeUri: Uri,
        fileName: String,
        content: String,
        maxKeep: Int
    ): Map<String, Any> {
        val resolver = activity.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val existingChildren = querySafChildren(treeUri, treeDocId)

        val existingMatch = existingChildren.firstOrNull { it.displayName == fileName }
        val targetUri: Uri = if (existingMatch != null) {
            existingMatch.uri
        } else {
            DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                "application/json",
                fileName
            ) ?: throw IOException("Could not create document '$fileName' in selected folder.")
        }

        writeUtf8ToUri(targetUri, content)

        // Re-query to rotate oldest daily backup files beyond maxKeep.
        val updatedChildren = querySafChildren(treeUri, treeDocId)
            .filter { isRotatingBackupName(it.displayName) }
            .sortedWith(
                compareByDescending<SafChild> { it.lastModifiedMs }
                    .thenByDescending { it.displayName }
            )

        var rotatedDeleted = 0
        if (updatedChildren.size > maxKeep) {
            for (old in updatedChildren.drop(maxKeep)) {
                if (old.displayName == fileName) continue
                try {
                    if (DocumentsContract.deleteDocument(resolver, old.uri)) {
                        rotatedDeleted++
                    }
                } catch (_: Exception) {
                    // Best-effort rotation cleanup.
                }
            }
        }

        return mapOf(
            "success" to true,
            "path" to targetUri.toString(),
            "rotatedDeleted" to rotatedDeleted
        )
    }

    private fun writeToLocalBackupsDir(
        fileName: String,
        content: String,
        maxKeep: Int
    ): Map<String, Any> {
        val backupsDir = getDefaultBackupsDir()
        if (!backupsDir.exists()) {
            backupsDir.mkdirs()
        }
        val targetFile = File(backupsDir, fileName)
        targetFile.writeText(content, Charsets.UTF_8)

        val backupFiles = backupsDir.listFiles()
            ?.filter { it.isFile && isRotatingBackupName(it.name) }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenByDescending { it.name }
            )
            ?: emptyList()

        var rotatedDeleted = 0
        if (backupFiles.size > maxKeep) {
            for (oldFile in backupFiles.drop(maxKeep)) {
                if (oldFile.name == fileName) continue
                if (oldFile.delete()) {
                    rotatedDeleted++
                }
            }
        }

        return mapOf(
            "success" to true,
            "path" to targetFile.absolutePath,
            "rotatedDeleted" to rotatedDeleted
        )
    }

    private fun listSafBackupFiles(treeUri: Uri): List<Map<String, Any>> {
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        return querySafChildren(treeUri, treeDocId)
            .filter { it.displayName.endsWith(BACKUP_FILE_SUFFIX, ignoreCase = true) }
            .sortedWith(
                compareByDescending<SafChild> { it.lastModifiedMs }
                    .thenByDescending { it.displayName }
            )
            .map { child ->
                mapOf(
                    "name" to child.displayName,
                    "uri" to child.uri.toString(),
                    "lastModifiedMs" to child.lastModifiedMs
                )
            }
    }

    private fun listLocalBackupFiles(): List<Map<String, Any>> {
        val backupsDir = getDefaultBackupsDir()
        if (!backupsDir.exists()) return emptyList()
        return backupsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(BACKUP_FILE_SUFFIX, ignoreCase = true) }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenByDescending { it.name }
            )
            ?.map { file ->
                mapOf(
                    "name" to file.name,
                    "uri" to file.absolutePath,
                    "lastModifiedMs" to file.lastModified()
                )
            }
            ?: emptyList()
    }

    private fun querySafChildren(treeUri: Uri, treeDocId: String): List<SafChild> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val result = mutableListOf<SafChild>()
        activity.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val docId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getString(idIdx) else continue
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else continue
                val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result.add(SafChild(docId, name, lastMod, docUri))
            }
        }
        return result
    }

    private fun getDefaultBackupsDir(): File {
        return activity.getExternalFilesDir("backups") ?: File(activity.filesDir, "backups")
    }

    private fun writeUtf8ToUri(uri: Uri, content: String) {
        val resolver = activity.contentResolver
        val stream = try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: Exception) {
            resolver.openOutputStream(uri, "w")
        } ?: throw IOException("Could not open output stream for $uri")
        stream.use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            out.flush()
        }
    }

    private fun readUtf8FromUri(uri: Uri): String {
        val stream = activity.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open input stream for $uri")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun queryDocumentDisplayName(uri: Uri): String? {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0 && !cursor.isNull(idx)) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveTreeDisplayName(treeUri: Uri): String {
        try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            activity.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (cursor.moveToFirst() && idx >= 0 && !cursor.isNull(idx)) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
            if (!docId.isNullOrBlank()) {
                return docId.substringAfter(':').ifBlank { docId }
            }
        } catch (_: Exception) {
            // Fall back to URI segment.
        }
        return treeUri.lastPathSegment?.substringAfter(':') ?: treeUri.toString()
    }

    private fun isRotatingBackupName(name: String): Boolean {
        return name.startsWith(BACKUP_FILE_PREFIX, ignoreCase = true) &&
            name.endsWith(BACKUP_FILE_SUFFIX, ignoreCase = true)
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_')
        return if (cleaned.isEmpty()) "familylink-backup.json" else cleaned
    }

    fun destroy() {
        pendingTreeResult = null
        pendingCreateResult = null
        pendingCreateContent = null
        pendingOpenResult = null
    }
}
