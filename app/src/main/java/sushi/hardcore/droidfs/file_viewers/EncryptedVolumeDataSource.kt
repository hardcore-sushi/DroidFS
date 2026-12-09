package sushi.hardcore.droidfs.file_viewers

import android.net.Uri
import android.system.OsConstants
import androidx.media3.common.C
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import sushi.hardcore.droidfs.filesystems.EncryptedVolume
import kotlin.math.min

@OptIn(UnstableApi::class)
class EncryptedVolumeDataSource(private val encryptedVolume: EncryptedVolume) : DataSource {
    private var fileHandle = -1L
    private var fileOffset: Long = 0
    private var bytesRemaining: Long = -1
    private lateinit var uri: Uri

    override fun getUri() = uri

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        val filePath = dataSpec.uri.path!!
        fileHandle = encryptedVolume.open(filePath, OsConstants.O_RDONLY)
        fileOffset = dataSpec.position
        val fileSize = encryptedVolume.getAttr(filePath)!!.size
        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            fileSize - fileOffset
        } else {
            min(fileSize, dataSpec.length)
        }
        return bytesRemaining
    }

    override fun close() {
        encryptedVolume.closeFile(fileHandle)
    }

    override fun addTransferListener(transferListener: TransferListener) {
        //too lazy to implement this
    }

    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
        val originalOffset = fileOffset
        while (fileOffset < originalOffset+readLength && encryptedVolume.read(
                fileHandle,
                fileOffset,
                buffer,
                offset+(fileOffset-originalOffset),
                (originalOffset+readLength)-fileOffset
            ).also { fileOffset += it } > 0
        ) {}
        val totalRead = fileOffset-originalOffset
        bytesRemaining -= totalRead
        return if (totalRead == 0L) {
            C.RESULT_END_OF_INPUT
        } else {
            totalRead.toInt()
        }
    }

    companion object {
        fun getUriFor(path: String): Uri = Uri.Builder().path(path).build()
    }

    class Factory(private val encryptedVolume: EncryptedVolume) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return EncryptedVolumeDataSource(encryptedVolume)
        }
    }
}