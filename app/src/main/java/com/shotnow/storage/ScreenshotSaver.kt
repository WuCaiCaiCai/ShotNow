package com.shotnow.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SaveResult(
    val success: Boolean,
    val displayLocation: String,
    val errorMessage: String? = null,
)

object ScreenshotSaver {

    const val DEFAULT_SUBDIR = "ShotNow"
    const val DEFAULT_DISPLAY_PATH = "Pictures/ShotNow"

    fun hasPersistedWritePermission(context: Context, uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return true
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == uri && perm.isWritePermission
        }
    }

    fun formatTreeUriDisplayName(uriString: String?): String {
        if (uriString.isNullOrBlank()) return DEFAULT_DISPLAY_PATH
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return DEFAULT_DISPLAY_PATH
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        if (!docId.isNullOrBlank()) {
            val colonIndex = docId.indexOf(':')
            if (colonIndex >= 0 && colonIndex < docId.length - 1) {
                val volume = docId.substring(0, colonIndex)
                val path = docId.substring(colonIndex + 1).trim('/')
                return if (volume.equals("primary", ignoreCase = true)) {
                    path.ifEmpty { "内部存储根目录" }
                } else {
                    "$volume/$path"
                }
            }
            return docId
        }
        return uri.lastPathSegment ?: DEFAULT_DISPLAY_PATH
    }

    fun saveFullscreen(
        context: Context,
        bitmap: Bitmap,
        customTreeUri: String?,
    ): SaveResult {
        val fileName = buildFileName()
        return if (!customTreeUri.isNullOrBlank()) {
            saveToCustomTree(context, bitmap, customTreeUri, fileName)
        } else {
            saveToDefaultPictures(context, bitmap, fileName)
        }
    }

    private fun saveToDefaultPictures(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
    ): SaveResult {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_PICTURES}/$DEFAULT_SUBDIR"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (t: Throwable) {
            return SaveResult(false, DEFAULT_DISPLAY_PATH, "创建图片失败：${t.message}")
        } ?: return SaveResult(false, DEFAULT_DISPLAY_PATH, "无法写入 $DEFAULT_DISPLAY_PATH")

        val written = try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            return SaveResult(false, DEFAULT_DISPLAY_PATH, "保存失败：${t.message}")
        }

        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return SaveResult(false, DEFAULT_DISPLAY_PATH, "写入图片数据失败")
        }

        val doneValues = ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        runCatching { resolver.update(uri, doneValues, null, null) }
        return SaveResult(true, DEFAULT_DISPLAY_PATH)
    }

    private fun saveToCustomTree(
        context: Context,
        bitmap: Bitmap,
        treeUriString: String,
        fileName: String,
    ): SaveResult {
        val displayLocation = formatTreeUriDisplayName(treeUriString)
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            ?: return SaveResult(false, displayLocation, "保存目录无效，请重新选择")

        if (!hasPersistedWritePermission(context, treeUriString)) {
            return SaveResult(false, displayLocation, "自定义目录权限已失效，请重新选择")
        }

        val resolver = context.contentResolver
        val docUri = try {
            val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            DocumentsContract.createDocument(resolver, parentDocUri, "image/png", fileName)
        } catch (t: Throwable) {
            return SaveResult(false, displayLocation, "无法在自定义目录创建文件，请重新选择目录")
        } ?: return SaveResult(false, displayLocation, "无法在自定义目录创建文件")

        val written = try {
            resolver.openOutputStream(docUri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, docUri) }
            return SaveResult(false, displayLocation, "写入自定义目录失败：${t.message}")
        }

        if (!written) {
            runCatching { DocumentsContract.deleteDocument(resolver, docUri) }
            return SaveResult(false, displayLocation, "写入图片数据失败")
        }

        return SaveResult(true, displayLocation)
    }

    private fun buildFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "ShotNow_$stamp.png"
    }
}
