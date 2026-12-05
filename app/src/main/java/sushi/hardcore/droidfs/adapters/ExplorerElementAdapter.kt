package sushi.hardcore.droidfs.adapters

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.RecyclerView
import coil3.Image
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.Decoder
import coil3.load
import coil3.request.Disposable
import sushi.hardcore.droidfs.FileTypes
import sushi.hardcore.droidfs.R
import sushi.hardcore.droidfs.explorers.ExplorerElement
import sushi.hardcore.droidfs.filesystems.Stat
import sushi.hardcore.droidfs.util.PathUtils
import java.text.DateFormat
import java.util.Locale

class ExplorerElementAdapter(
    val activity: AppCompatActivity,
    val thumbnailsLoader: ImageLoader?,
    private val animateThumbnails: Boolean,
    private val listener: Listener,
) : SelectableAdapter<ExplorerElement>(listener::onSelectionChanged) {
    val dateFormat: DateFormat = DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.DEFAULT, Locale.getDefault())
    var explorerElements = listOf<ExplorerElement>()
    @SuppressLint("NotifyDataSetChanged")
    set(value) {
        field = value
        notifyDataSetChanged()
    }
    var isUsingListLayout = true
    var loadThumbnails = true
    private var iconImage: Image? = null
    private var iconVideo: Image? = null

    init {
        if (thumbnailsLoader != null) {
            iconImage = AppCompatResources.getDrawable(activity, R.drawable.icon_file_image)?.asImage()
            iconVideo = AppCompatResources.getDrawable(activity, R.drawable.icon_file_video)?.asImage()
        }
    }

    interface Listener {
        fun onSelectionChanged(size: Int)
        fun onExplorerElementClick(position: Int)
        fun onExplorerElementLongClick(position: Int)
    }

    override fun getItems(): List<ExplorerElement> {
        return explorerElements
    }

    override fun toggleSelection(position: Int): Boolean {
        return if (!explorerElements[position].isParentFolder) {
            super.toggleSelection(position)
        } else {
            false
        }
    }

    override fun onItemClick(position: Int): Boolean {
        listener.onExplorerElementClick(position)
        return super.onItemClick(position)
    }

    override fun onItemLongClick(position: Int): Boolean {
        listener.onExplorerElementLongClick(position)
        return super.onItemLongClick(position)
    }

    override fun isSelectable(position: Int): Boolean {
        return !explorerElements[position].isParentFolder
    }

    open class ExplorerElementViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val textElementName by lazy {
            itemView.findViewById<TextView>(R.id.text_element_name)
        }
        protected val textElementSize: TextView by lazy {
            itemView.findViewById(R.id.text_element_size)
        }
        protected val textElementMtime: TextView by lazy {
            itemView.findViewById(R.id.text_element_mtime)
        }
        protected val icon: ImageView by lazy {
            itemView.findViewById(R.id.icon_element)
        }

        open fun bind(explorerElement: ExplorerElement, position: Int) {
            textElementName.text = explorerElement.displayName
            (bindingAdapter as ExplorerElementAdapter?)?.setSelectable(itemView, position)
        }
    }

    open class RegularElementViewHolder(itemView: View) : ExplorerElementViewHolder(itemView) {
        open fun bind(explorerElement: ExplorerElement, position: Int, isSelected: Boolean) {
            super.bind(explorerElement, position)
            textElementSize.text = PathUtils.formatSize(explorerElement.stat.size)
            (bindingAdapter as ExplorerElementAdapter?)?.let {
                textElementMtime.text = it.dateFormat.format(explorerElement.stat.mTime)
            }
        }
    }

    class FileViewHolder(itemView: View) : RegularElementViewHolder(itemView) {
        companion object {
            private val bitmapDecoderFactory = Decoder.Factory { result, options, _ ->
                BitmapFactoryDecoder(result.source, options)
            }
        }

        private var thumbnailLoadingTask: Disposable? = null

        fun cancelThumbnailLoading() {
            thumbnailLoadingTask?.dispose()
        }

        private fun setThumbnailOrDefaultIcon(
            fullPath: String,
            defaultIconId: Int,
            placeholder: Image?,
            static: Boolean,
        ): Disposable? {
            val adapter = (bindingAdapter as ExplorerElementAdapter?)!!
            return if (adapter.loadThumbnails && adapter.thumbnailsLoader != null) {
                icon.load(fullPath, adapter.thumbnailsLoader) {
                    placeholder(placeholder)
                    if (static) {
                        decoderFactory(bitmapDecoderFactory)
                        memoryCacheKeyExtra("static", "true")
                    }
                }
            } else {
                icon.setImageResource(defaultIconId)
                null
            }
        }

        override fun bind(explorerElement: ExplorerElement, position: Int, isSelected: Boolean) {
            super.bind(explorerElement, position, isSelected)
            // Cancel the task from the previous bind to prevent the new
            // thumbnail from being overwritten by the old one.
            cancelThumbnailLoading()
            val adapter = bindingAdapter as ExplorerElementAdapter
            thumbnailLoadingTask = when {
                FileTypes.isImage(explorerElement.name) -> {
                    setThumbnailOrDefaultIcon(
                        explorerElement.fullPath,
                        R.drawable.icon_file_image,
                        adapter.iconImage,
                        !adapter.animateThumbnails,
                    )
                }
                FileTypes.isVideo(explorerElement.name) -> {
                    setThumbnailOrDefaultIcon(
                        explorerElement.fullPath,
                        R.drawable.icon_file_video,
                        adapter.iconVideo,
                        false,
                    )
                }
                else -> {
                    icon.setImageResource(
                        when {
                            FileTypes.isText(explorerElement.name) -> R.drawable.icon_file_text
                            FileTypes.isPDF(explorerElement.name) -> R.drawable.icon_file_pdf
                            FileTypes.isAudio(explorerElement.name) -> R.drawable.icon_file_audio
                            else -> R.drawable.icon_file_unknown
                        }
                    )
                    null
                }
            }
        }
    }

    class DirectoryViewHolder(itemView: View) : RegularElementViewHolder(itemView) {
        override fun bind(explorerElement: ExplorerElement, position: Int, isSelected: Boolean) {
            super.bind(explorerElement, position, isSelected)
            icon.setImageResource(R.drawable.icon_folder)
        }
    }

    class ParentFolderViewHolder(itemView: View): ExplorerElementViewHolder(itemView) {
        override fun bind(explorerElement: ExplorerElement, position: Int) {
            super.bind(explorerElement, position)
            textElementSize.text = ""
            textElementMtime.setText(R.string.parent_folder)
            icon.setImageResource(R.drawable.icon_folder)
        }
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is FileViewHolder) {
            holder.cancelThumbnailLoading()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view = activity.layoutInflater.inflate(
            if (isUsingListLayout) {
                R.layout.adapter_explorer_element_list
            } else {
                R.layout.adapter_explorer_element_grid
            }, parent, false
        )
        return when (viewType) {
            Stat.S_IFREG -> FileViewHolder(view)
            Stat.S_IFDIR -> DirectoryViewHolder(view)
            Stat.PARENT_FOLDER_TYPE -> ParentFolderViewHolder(view)
            else -> throw IllegalArgumentException()
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val element = explorerElements[position]
        if (element.isParentFolder) {
            (holder as ParentFolderViewHolder).bind(element, position)
        } else {
            (holder as RegularElementViewHolder).bind(element, position, selectedItems.contains(position))
        }
    }

    override fun getItemViewType(position: Int): Int {
        return explorerElements[position].stat.type
    }
}