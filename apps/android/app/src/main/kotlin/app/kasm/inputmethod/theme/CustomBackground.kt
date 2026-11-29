package app.kasm.inputmethod.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.kasm.inputmethod.settings.Settings
import java.io.File

/**
 * 用户自己上传的键盘背景与键位皮肤。图片复制到应用私有目录，系统文件选择器只负责
 * 读一次；之后不依赖原文件或 URI 权限。
 */
object CustomBackground {
    private const val DIR = "custom_backgrounds"
    private const val MAX_SAVED_BYTES = 20L * 1024 * 1024

    fun file(context: Context, key: String): File? {
        val name = Settings.preferences(context).getString(key, null) ?: return null
        return File(directory(context), name).takeIf { it.isFile }
    }

    fun isSet(context: Context, key: String): Boolean = file(context, key) != null

    /** 把系统选择器返回的图片复制进私有目录；失败返回 null。 */
    fun save(context: Context, key: String, uri: Uri): File? {
        val directory = directory(context).apply { mkdirs() }
        val destination = File(directory, "$key.img")
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                destination.outputStream().use { sink ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_SAVED_BYTES) {
                            destination.delete()
                            return null
                        }
                        sink.write(buffer, 0, read)
                    }
                }
            }
            if (!isImage(destination)) {
                destination.delete()
                return null
            }
            Settings.preferences(context).edit().putString(key, destination.name).apply()
            destination
        } catch (_: Exception) {
            destination.delete()
            null
        }
    }

    fun clear(context: Context, key: String) {
        file(context, key)?.delete()
        Settings.preferences(context).edit().remove(key).apply()
    }

    /** 按屏幕需要采样解码，避免 4K 原图直接吃满输入法内存。 */
    fun load(context: Context, key: String): Bitmap? {
        val file = file(context, key) ?: return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val sample = sampleSize(bounds.outWidth, bounds.outHeight)
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun isImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= 2048 || height / (sample * 2) >= 2048) {
            sample *= 2
        }
        return sample
    }

    private fun directory(context: Context): File = File(context.filesDir, DIR)
}
