package sushi.hardcore.droidfs.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import sushi.hardcore.droidfs.Constants
import sushi.hardcore.droidfs.R
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Arrays

object Wiper {
    fun wipe(byteBuffer: ByteBuffer) {
        if (byteBuffer.hasArray()) {
            Arrays.fill(byteBuffer.array(), Byte.MIN_VALUE)
        } else {
            for (i in 0 until byteBuffer.limit()) {
                byteBuffer.put(i, Byte.MIN_VALUE)
            }
        }
    }

    fun wipe(context: Context, uri: Uri): String? {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
            ?: return context.getString(R.string.query_failure, uri)
        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
        cursor.moveToFirst()
        val size = cursor.getLong(sizeIndex)
        cursor.close()
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { parcelFileDescriptor ->
                val channel = FileOutputStream(parcelFileDescriptor.fileDescriptor).channel
                val buff = ByteArray(Constants.BUFFER_SIZE)
                Arrays.fill(buff, 0.toByte())
                val buffer = ByteBuffer.wrap(buff)
                val length = channel.size().coerceAtLeast(size)
                repeat(Constants.WIPE_PASSES) {
                    channel.position(0)
                    var remaining = length
                    while (remaining > 0) {
                        buffer.clear()
                        if (remaining < buff.size) {
                            buffer.limit(remaining.toInt())
                        }
                        val written = channel.write(buffer)
                        if (written <= 0) {
                            return context.getString(R.string.write_failed, uri, written)
                        }
                        remaining -= written
                    }
                    channel.force(true)
                }
                try {
                    context.contentResolver.delete(uri, null, null)
                } catch (_: UnsupportedOperationException) {
                    if (DocumentFile.fromSingleUri(context, uri)?.delete() != true) {
                        channel.truncate(0) // truncate to 0 if we can't delete
                        channel.force(true)
                    }
                }
            } ?: return context.getString(R.string.rw_open_failure, uri)
        } catch (e: Exception) {
            return e.message
        }
        return null
    }

    fun wipe(file: File): String? {
        val size = file.length()
        try {
            RandomAccessFile(file, "rw").use { randomAccessFile ->
                val buff = ByteArray(Constants.BUFFER_SIZE)
                Arrays.fill(buff, 0.toByte())
                repeat(Constants.WIPE_PASSES) {
                    randomAccessFile.seek(0)
                    var remaining = size
                    while (remaining > 0) {
                        val count = minOf(buff.size.toLong(), remaining).toInt()
                        randomAccessFile.write(buff, 0, count)
                        remaining -= count
                    }
                    randomAccessFile.fd.sync()
                }
                try {
                    file.delete()
                } catch (_: UnsupportedOperationException) {
                    randomAccessFile.setLength(0) // truncate to 0 if we can't delete
                }
            }
            return null
        } catch (e: Exception) {
            return e.message
        }
    }
}