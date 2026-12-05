package sushi.hardcore.droidfs.file_operations

import sushi.hardcore.droidfs.explorers.ExplorerElement
import sushi.hardcore.droidfs.filesystems.Stat
import java.io.File

class PendingOperationFile(val srcPath: String, val type: Int) {
    val isDirectory = type == Stat.S_IFDIR
    val name: String by lazy {
        File(srcPath).name
    }

    fun setDstPath(dstPath: String) = OperationFile(srcPath, type, dstPath)

    companion object {
        fun fromExplorerElement(e: ExplorerElement): PendingOperationFile {
            return PendingOperationFile(e.fullPath, e.stat.type)
        }
    }
}