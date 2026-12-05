package sushi.hardcore.droidfs.file_operations

import sushi.hardcore.droidfs.explorers.ExplorerElement
import sushi.hardcore.droidfs.filesystems.Stat
import java.io.File

class OperationFile(val srcPath: String? = null, val type: Int, var dstPath: String, var overwriteConfirmed: Boolean = false) {
    val isDirectory = type == Stat.S_IFDIR
    val name: String by lazy {
        File(dstPath).name
    }

    companion object {
        fun fromExplorerElement(e: ExplorerElement, dstPath: String): OperationFile {
            return OperationFile(e.fullPath, e.stat.type, dstPath)
        }
    }
}