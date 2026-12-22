package sushi.hardcore.droidfs.explorers

import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import sushi.hardcore.droidfs.BaseActivity
import sushi.hardcore.droidfs.Constants
import sushi.hardcore.droidfs.EncryptedFileProvider
import sushi.hardcore.droidfs.FileShare
import sushi.hardcore.droidfs.FileTypes
import sushi.hardcore.droidfs.LoadingTask
import sushi.hardcore.droidfs.R
import sushi.hardcore.droidfs.VolumeManagerApp
import sushi.hardcore.droidfs.adapters.ExplorerElementAdapter
import sushi.hardcore.droidfs.adapters.OpenAsDialogAdapter
import sushi.hardcore.droidfs.content_providers.TemporaryFileProvider
import sushi.hardcore.droidfs.file_operations.FileOperationService
import sushi.hardcore.droidfs.file_operations.OperationFile
import sushi.hardcore.droidfs.file_operations.TaskResult
import sushi.hardcore.droidfs.file_viewers.AudioPlayer
import sushi.hardcore.droidfs.file_viewers.ImageViewer
import sushi.hardcore.droidfs.file_viewers.PdfViewer
import sushi.hardcore.droidfs.file_viewers.TextEditor
import sushi.hardcore.droidfs.file_viewers.VideoPlayer
import sushi.hardcore.droidfs.filesystems.EncryptedVolume
import sushi.hardcore.droidfs.filesystems.Stat
import sushi.hardcore.droidfs.util.PathUtils
import sushi.hardcore.droidfs.util.finishOnClose
import sushi.hardcore.droidfs.widgets.EditTextDialog
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

open class BaseExplorerActivity : BaseActivity(), ExplorerElementAdapter.Listener {
    private lateinit var sortOrderEntries: Array<String>
    private lateinit var sortOrderValues: Array<String>
    private var foldersFirst = true
    private var mapFolders = true
    private var currentSortOrderIndex = 0
    protected var volumeId = -1
    protected lateinit var encryptedVolume: EncryptedVolume
    private lateinit var volumeName: String
    protected lateinit var explorerViewModel: ExplorerViewModel
    protected var currentDirectoryPath: String = ""
        set(value) {
            field = value
            explorerViewModel.currentDirectoryPath = value
            currentPathText.text = getString(R.string.location, value)
        }
    protected lateinit var fileOperationService: FileOperationService
    protected val activityScope = MainScope()
    private var contentLoadingJob: Job? = null
    protected var updateMenuOnSelectionChange = true
    protected lateinit var menu: Menu
    protected lateinit var explorerAdapter: ExplorerElementAdapter
    protected lateinit var app: VolumeManagerApp
    private var usf_open = false
    private var isUsingListLayout = true
    private lateinit var layoutIcon: ImageButton
    private lateinit var recycler_view_explorer: RecyclerView
    private lateinit var refresher: SwipeRefreshLayout
    private lateinit var loader: ProgressBar
    private lateinit var textDirEmpty: TextView
    private lateinit var currentPathText: TextView
    private lateinit var numberOfFilesText: TextView
    private lateinit var numberOfFoldersText: TextView
    private lateinit var totalSizeText: TextView
    private var fab: View? = null
    private var isRegexSearch = false
    private lateinit var searchPlate: ViewGroup
    private var searchPlateDefaultTint: ColorStateList? = null
    private lateinit var searchRegexToggle: ImageButton
    private var searchRegexToggleDefaultTint: ColorStateList? = null
    private val errorColor by lazy {
        ColorStateList.valueOf(ContextCompat.getColor(this, R.color.red))
    }
    protected val fileShare by lazy { FileShare(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as VolumeManagerApp
        volumeId = intent.getIntExtra("volumeId", -1)
        encryptedVolume = app.volumeManager.getVolume(volumeId)?.also { finishOnClose(it) } ?: return finish()
        volumeName = intent.getStringExtra("volumeName") ?: ""
        sortOrderEntries = resources.getStringArray(R.array.sort_orders_entries)
        sortOrderValues = resources.getStringArray(R.array.sort_orders_values)
        foldersFirst = sharedPrefs.getBoolean("folders_first", true)
        mapFolders = sharedPrefs.getBoolean("map_folders", true)
        loadUnsafeFeatures()
        currentSortOrderIndex = resources.getStringArray(R.array.sort_orders_values).indexOf(sharedPrefs.getString(Constants.SORT_ORDER_KEY, "name"))
        onBackPressedDispatcher.addCallback(this) {
            if (explorerAdapter.selectedItems.isEmpty()) {
                val parentPath = PathUtils.getParentPath(currentDirectoryPath)
                if (parentPath == currentDirectoryPath) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                } else {
                    changeCurrentDirectory(parentPath)
                }
            } else {
                unselectAll()
            }
        }
        init()
        recycler_view_explorer = findViewById(R.id.recycler_view_explorer)
        refresher = findViewById(R.id.refresher)
        loader = findViewById(R.id.loader)
        textDirEmpty = findViewById(R.id.text_dir_empty)
        currentPathText = findViewById(R.id.current_path_text)
        numberOfFilesText = findViewById(R.id.number_of_files_text)
        numberOfFoldersText = findViewById(R.id.number_of_folders_text)
        totalSizeText = findViewById(R.id.total_size_text)
        fab = findViewById(R.id.fab)
        setSupportActionBar(findViewById(R.id.toolbar))
        title = ""
        setVolumeNameTitle()
        explorerAdapter = ExplorerElementAdapter(
            this,
            if (sharedPrefs.getBoolean("thumbnails", true)) {
                app.volumeManager.getImageLoader(volumeId)
            } else {
                null
            },
            sharedPrefs.getBoolean("animate_thumbnails", false),
            this,
        )
        explorerViewModel = ViewModelProvider(this).get(ExplorerViewModel::class.java)
        isRegexSearch = sharedPrefs.getBoolean(Constants.SEARCH_REGEX_KEY, false)
        currentDirectoryPath = explorerViewModel.currentDirectoryPath
        recycler_view_explorer.adapter = explorerAdapter
        isUsingListLayout = sharedPrefs.getBoolean("useListLayout", true)
        layoutIcon = findViewById(R.id.layout_icon)
        setRecyclerViewLayout()
        if (explorerViewModel.contentLoaded) {
            if (explorerViewModel.searchQuery.isNotEmpty()) {
                val invalidRegex = isRegexSearch && compileSearchPattern(explorerViewModel.searchQuery) == null
                textDirEmpty.setText(if (invalidRegex) R.string.invalid_regex else R.string.no_search_results)
            }
            displayNewExplorerElements(RecyclerView.NO_POSITION)
        }
        layoutIcon.setOnClickListener {
            val scrollPosition = getCurrentScrollPosition()
            isUsingListLayout = !isUsingListLayout
            setRecyclerViewLayout()
            scrollPosition?.let {
                (recycler_view_explorer.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(it, 0)
            }
            recycler_view_explorer.recycledViewPool.clear()
            sharedPrefs.edit {
                putBoolean("useListLayout", isUsingListLayout)
            }
        }
        refresher.setOnRefreshListener {
            val prefix = if (currentDirectoryPath == "/") "/" else "$currentDirectoryPath/"
            app.volumeManager.evictImageCache(volumeId) { it.startsWith(prefix) }
            loadContent()
            refresher.isRefreshing = false
        }
        bindFileOperationService()
        findViewById<View>(R.id.info_bar)?.let {
            applyHorizonalDisplayCutoutInsets(it)
        }
    }

    class ExplorerViewModel: ViewModel() {
        var currentDirectoryPath = "/"
        var searchQuery = ""
        val directoryScrollPositions = ArrayDeque<Int>()
        var explorerElements = mutableListOf<ExplorerElement>()
        var contentLoaded = false
        var wasConfigurationChange = false
    }

    private fun setRecyclerViewLayout() {
        layoutIcon.setImageResource(if (isUsingListLayout) {
            recycler_view_explorer.layoutManager = LinearLayoutManager(this@BaseExplorerActivity)
            explorerAdapter.isUsingListLayout = true
            R.drawable.icon_view_grid
        } else {
            val displayMetrics = resources.displayMetrics
            val columnsNumber = (displayMetrics.widthPixels / displayMetrics.density / 200 + 0.5).toInt()
            recycler_view_explorer.layoutManager = GridLayoutManager(this, columnsNumber)
            explorerAdapter.isUsingListLayout = false
            R.drawable.icon_view_list
        })
    }

    protected open fun loadUnsafeFeatures() {
        usf_open = sharedPrefs.getBoolean("usf_open", false)
    }

    protected open fun init() {
        setContentView(R.layout.activity_explorer)
    }

    protected open fun bindFileOperationService() {
        FileOperationService.bind(this) {
            fileOperationService = it
        }
    }

    private fun startFileViewer(intent: Intent, filePath: String) {
        startActivity(intent.apply {
            putExtra("path", filePath)
            putExtra("volumeId", volumeId)
            putExtra("sortOrder", sortOrderValues[currentSortOrderIndex])
        })
    }

    private fun startFileViewer(cls: Class<*>, filePath: String) {
        startFileViewer(Intent(this, cls), filePath)
    }

    private fun startVideoPlayer(filePath: String) {
        startFileViewer(
            VideoPlayer.buildStartActivityIntent(
                this,
                filePath,
                explorerAdapter.explorerElements
            ), filePath
        )
    }

    protected fun onExportFailed(errorResId: Int) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.error)
            .setMessage(getString(R.string.tmp_export_failed, getString(errorResId)))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun openWithExternalApp(path: String, size: Long) {
        app.isExporting = true
        val exportedFile = TemporaryFileProvider.instance.encryptedFileProvider.createFile(path, size)
        if (exportedFile == null) {
            onExportFailed(R.string.export_failed_create)
            return
        }
        val msg = when (exportedFile) {
            is EncryptedFileProvider.ExportedMemFile -> R.string.export_mem
            is EncryptedFileProvider.ExportedDiskFile -> R.string.export_disk
            else -> R.string.loading_msg_export
        }
        object : LoadingTask<Pair<Intent?, Int?>>(this, msg) {
            override suspend fun doTask(): Pair<Intent?, Int?> {
                return fileShare.openWith(exportedFile, size, volumeId)
            }
        }.startTask(lifecycleScope) { (intent, error) ->
            if (intent == null) {
                onExportFailed(error!!)
            } else {
                app.isStartingExternalApp = true
                startActivity(intent)
            }
            app.isExporting = false
        }
    }

    private fun showOpenAsDialog(explorerElement: ExplorerElement) {
        val path = explorerElement.fullPath
        val adapter = OpenAsDialogAdapter(this, usf_open)
        MaterialAlertDialogBuilder(this)
            .setSingleChoiceItems(adapter, -1) { dialog, which ->
                when (adapter.getItem(which)) {
                    "image" -> startFileViewer(ImageViewer::class.java, path)
                    "video" -> startVideoPlayer(path)
                    "audio" -> startFileViewer(AudioPlayer::class.java, path)
                    "pdf" -> startFileViewer(PdfViewer::class.java, path)
                    "text" -> startFileViewer(TextEditor::class.java, path)
                    "external" -> if (usf_open) {
                        openWithExternalApp(path, explorerElement.stat.size)
                    }
                }
                dialog.dismiss()
            }
            .setTitle(getString(R.string.open_as) + ':')
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    protected fun createNewFile(flags: Int, callback: (Long) -> Unit) {
        EditTextDialog(this, R.string.enter_file_name)
            .onSubmit {
                if (it.isEmpty()) {
                    Toast.makeText(this, R.string.error_filename_empty, Toast.LENGTH_SHORT).show()
                    createNewFile(flags, callback)
                } else {
                    val filePath = PathUtils.pathJoin(currentDirectoryPath, it)
                    val handleID = encryptedVolume.create(filePath, flags)
                    if (handleID == -1L) {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.error)
                            .setMessage(R.string.file_creation_failed)
                            .setPositiveButton(R.string.ok, null)
                            .show()
                    } else {
                        callback(handleID)
                    }
                }
            }.show()
    }

    private fun setVolumeNameTitle() {
        supportActionBar?.title = getString(R.string.volume, volumeName)
    }

    override fun onSelectionChanged(size: Int) {
        if (size == 0) {
            setVolumeNameTitle()
        } else {
            supportActionBar?.title = getString(R.string.elements_selected, size, explorerViewModel.explorerElements.count { !it.isParentFolder })
        }
        if (updateMenuOnSelectionChange && ::menu.isInitialized) {
            onPrepareOptionsMenu(menu)
        }
    }

    override fun onExplorerElementClick(position: Int) {
        if (explorerAdapter.selectedItems.isEmpty()) {
            val fullPath = explorerViewModel.explorerElements[position].fullPath
            when {
                explorerViewModel.explorerElements[position].isDirectory -> {
                    changeCurrentDirectory(fullPath)
                }
                explorerViewModel.explorerElements[position].isParentFolder -> {
                    changeCurrentDirectory(PathUtils.getParentPath(currentDirectoryPath))
                }
                FileTypes.isImage(fullPath) -> {
                    startFileViewer(ImageViewer::class.java, fullPath)
                }
                FileTypes.isVideo(fullPath) -> {
                    startVideoPlayer(fullPath)
                }
                FileTypes.isText(fullPath) -> {
                    startFileViewer(TextEditor::class.java, fullPath)
                }
                FileTypes.isPDF(fullPath) -> {
                    startFileViewer(PdfViewer::class.java, fullPath)
                }
                FileTypes.isAudio(fullPath) -> {
                    startFileViewer(AudioPlayer::class.java, fullPath)
                }
                else -> showOpenAsDialog(explorerViewModel.explorerElements[position])
            }
        }
    }

    override fun onExplorerElementLongClick(position: Int) {}

    protected fun unselectAll(notifyChange: Boolean = true) = explorerAdapter.unSelectAll(notifyChange)

    protected fun unselectAllAsyncMenuUpdate() {
        updateMenuOnSelectionChange = false
        unselectAll()
        updateMenuOnSelectionChange = true
        recycler_view_explorer.post {
            onPrepareOptionsMenu(menu)
        }
    }

    private fun displayExplorerElements() {
        ExplorerElement.sortBy(sortOrderValues[currentSortOrderIndex], foldersFirst, explorerViewModel.explorerElements)
        explorerAdapter.explorerElements = explorerViewModel.explorerElements
    }

    private fun displayNewExplorerElements(scrollPosition: Int) {
        if (explorerViewModel.explorerElements.isEmpty()) {
            textDirEmpty.isVisible = true
        }
        displayNumberOfElements(
            numberOfFilesText,
            R.string.one_file,
            R.string.multiple_files,
            explorerViewModel.explorerElements.count { it.isRegularFile }
        )
        displayNumberOfElements(
            numberOfFoldersText,
            R.string.one_folder,
            R.string.multiple_folders,
            explorerViewModel.explorerElements.count { it.isDirectory }
        )
        val totalSize = explorerViewModel.explorerElements.filter { !it.isParentFolder }.sumOf { it.stat.size }
        totalSizeText.text = getString(R.string.total_size, PathUtils.formatSize(totalSize))
        displayExplorerElements()
        if (scrollPosition != RecyclerView.NO_POSITION) {
            (recycler_view_explorer.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(scrollPosition, 0)
        }
        loader.isVisible = false
        recycler_view_explorer.isVisible = true
    }

    private suspend fun setExplorerElements(elements: MutableList<ExplorerElement>, scrollPosition: Int) {
        // In search mode, elements can contain both a directory and
        // its child. In this case, the following simple algorithm would count
        // its size twice. To avoid implementing a more complex and costly
        // algorithm, we just skip recursion in search mode.
        if (mapFolders && explorerViewModel.searchQuery.isEmpty()) {
            withContext(Dispatchers.IO) {
                elements.filter { !it.isParentFolder }.forEach { element ->
                    if (element.isDirectory) {
                        recursiveSetSize(element)
                    }
                }
            }
        }
        explorerViewModel.explorerElements = elements
        explorerViewModel.contentLoaded = true
        unselectAll(false)
        displayNewExplorerElements(scrollPosition)
    }

    private suspend fun recursiveSetSize(directory: ExplorerElement) {
        yield()
        for (child in encryptedVolume.readDir(directory.fullPath) ?: return) {
            if (child.isDirectory) {
                recursiveSetSize(child)
            }
            directory.stat.size += child.stat.size
        }
    }

    private fun compileSearchPattern(query: String): Pattern? {
        return try {
            Pattern.compile(query)
        } catch (_: PatternSyntaxException) {
            null
        }
    }

    private fun setSearchPlateError(isError: Boolean) {
        if (!::searchRegexToggle.isInitialized) return
        searchRegexToggle.imageTintList = if (isError) {
            errorColor
        } else {
            searchRegexToggleDefaultTint
        }
        ViewCompat.setBackgroundTintList(
            searchPlate, if (isError) errorColor else searchPlateDefaultTint
        )
    }

    private suspend fun recursiveSearchExplorerElements(
        rootPath: String,
        filter: (String) -> Boolean,
        results: MutableList<ExplorerElement>,
        path: String = rootPath
    ) {
        yield()
        val children = encryptedVolume.readDir(path) ?: return
        results.addAll(children.filter { filter(it.name) }
            .onEach { it.displayName = PathUtils.getRelativePath(rootPath, it.fullPath) }
            .toMutableList())
        for (child in children.filter { it.isDirectory }) {
            recursiveSearchExplorerElements(rootPath, filter, results, child.fullPath)
        }
    }

    protected fun loadContent(scrollPosition: Int = RecyclerView.NO_POSITION) {
        explorerViewModel.contentLoaded = false
        val previousJob = contentLoadingJob
        contentLoadingJob = lifecycleScope.launch {
            previousJob?.cancelAndJoin()
            textDirEmpty.isVisible = false
            recycler_view_explorer.isVisible = false
            loader.isVisible = true
            val query = explorerViewModel.searchQuery
            var searchFilter: ((String) -> Boolean)? = null
            if (query.isNotEmpty()) {
                if (isRegexSearch) {
                    val pattern = compileSearchPattern(query)
                    if (pattern == null) {
                        setSearchPlateError(true)
                        textDirEmpty.setText(R.string.invalid_regex)
                    } else {
                        setSearchPlateError(false)
                        textDirEmpty.setText(R.string.no_search_results)
                        searchFilter = { name -> pattern.matcher(name).find() }
                    }
                } else {
                    textDirEmpty.setText(R.string.no_search_results)
                    searchFilter = { name -> name.contains(query, ignoreCase = true) }
                }
            }
            val elements = if (query.isNotEmpty() && searchFilter == null) { // invalid regex
                mutableListOf()
            } else {
                val directory = currentDirectoryPath
                withContext(Dispatchers.IO) {
                    if (searchFilter == null) {
                        encryptedVolume.readDir(directory)?.also {
                            if (directory != "/") {
                                it.add(
                                    0,
                                    ExplorerElement("..", Stat.parentFolderStat(), parentPath = directory)
                                )
                            }
                        }
                    } else {
                        mutableListOf<ExplorerElement>().also {
                            recursiveSearchExplorerElements(directory, searchFilter, it)
                        }
                    }
                } ?: return@launch
            }
            ensureActive()
            setExplorerElements(elements, scrollPosition)
        }
    }

    protected fun clearSearch(restoreDirectory: Boolean = true) {
        explorerViewModel.searchQuery = ""
        contentLoadingJob?.cancel()
        if (isRegexSearch) {
            setSearchPlateError(false)
        }
        if (restoreDirectory) {
            loadContent(explorerViewModel.directoryScrollPositions.removeLastOrNull() ?: 0)
        }
    }

    private fun setupSearchView(item: MenuItem) {
        val view = item.actionView as SearchView
        view.maxWidth = resources.displayMetrics.widthPixels
        view.queryHint = getString(R.string.search_hint)
        searchPlate = view.findViewById(androidx.appcompat.R.id.search_plate)
        searchPlateDefaultTint = ViewCompat.getBackgroundTintList(searchPlate)
        setupSearchRegexToggle()
        // fix AppCompat bug not triggering the hiding of action menu items
        item.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
            override fun onMenuItemActionExpand(item: MenuItem): Boolean {
                fab?.isVisible = false
                view.post {
                    onPrepareOptionsMenu(menu)
                    @SuppressLint("RestrictedApi")
                    (menu as MenuBuilder).onItemsChanged(true)
                }
                return true
            }
            override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                if (explorerAdapter.selectedItems.isNotEmpty()) {
                    // When pressing back while the search bar is focused, the
                    // default onBackPressedDispatcher callback is not called,
                    // but this one is. So we have to hook it to clear the
                    // current selection instead of cancelling the whole
                    // search. As a side effect, calling collapseActionView()
                    // before unselectAll() would only clear selection, not
                    // cancel the search.
                    unselectAll()
                    return false
                }
                fab?.isVisible = true
                view.post {
                    onPrepareOptionsMenu(menu)
                    @SuppressLint("RestrictedApi")
                    (menu as MenuBuilder).onItemsChanged(true)
                }
                return true
            }
        })
        if (explorerViewModel.searchQuery.isNotEmpty()) {
            item.expandActionView()
            view.setQuery(explorerViewModel.searchQuery, false)
            if (isRegexSearch && compileSearchPattern(explorerViewModel.searchQuery) == null) {
                setSearchPlateError(true)
            }
        }
        view.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                view.clearFocus()
                return true
            }
            override fun onQueryTextChange(query: String): Boolean {
                if (query.isEmpty()) {
                    textDirEmpty.setText(R.string.dir_empty)
                    // When expanding the search bar, onQueryTextChange() is
                    // called with an empty string. To avoid triggering a
                    // directory refresh, we don't call clearSearch() if the
                    // viewModel's query is already empty.
                    if (explorerViewModel.searchQuery.isNotEmpty()) {
                        clearSearch()
                    }
                } else {
                    if (explorerViewModel.searchQuery.isEmpty()) {
                        // first non-empty query
                        saveCurrentScrollPosition()
                    }
                    explorerViewModel.searchQuery = query
                    loadContent(0)
                }
                return true
            }
        })
    }

    private fun setupSearchRegexToggle() {
        val toggle = searchPlate.findViewById(R.id.regex_toggle_button)
            ?: (layoutInflater.inflate(R.layout.regex_toggle_button, searchPlate, false) as ImageButton).also {
                searchPlate.addView(it)
            }
        searchRegexToggle = toggle
        searchRegexToggleDefaultTint = toggle.imageTintList
        toggle.isSelected = isRegexSearch
        toggle.setOnClickListener {
            if (isRegexSearch) {
                setSearchPlateError(false)
            }
            isRegexSearch = !isRegexSearch
            toggle.isSelected = isRegexSearch
            sharedPrefs.edit {
                putBoolean(Constants.SEARCH_REGEX_KEY, isRegexSearch)
            }
            if (explorerViewModel.searchQuery.isNotEmpty()) {
                loadContent()
            }
        }
    }

    private fun displayNumberOfElements(textView: TextView, stringIdSingular: Int, stringIdPlural: Int, count: Int) {
        with(textView) {
            visibility = if (count == 0) {
                View.GONE
            } else {
                text = if (count == 1) {
                    getString(stringIdSingular)
                } else {
                    getString(stringIdPlural, count)
                }
                View.VISIBLE
            }
        }
    }

    private fun getCurrentScrollPosition(): Int? {
        return (recycler_view_explorer.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()
            ?.takeIf { it != RecyclerView.NO_POSITION }
    }

    private fun saveCurrentScrollPosition() {
        explorerViewModel.directoryScrollPositions.addLast(getCurrentScrollPosition() ?: 0)
    }

    protected fun changeCurrentDirectory(path: String) {
        var scrollPosition = 0
        when {
            explorerViewModel.searchQuery.isNotEmpty() -> {
                clearSearch(false)
                menu.findItem(R.id.search).collapseActionView()
                repeat(PathUtils.getRelativeDepth(currentDirectoryPath, path) - 1) {
                    explorerViewModel.directoryScrollPositions.addLast(0)
                }
            }
            PathUtils.isChildOf(path, currentDirectoryPath) -> { // going down, save scroll position
                saveCurrentScrollPosition()
            }
            else -> { // going up, restore scroll position
                explorerViewModel.directoryScrollPositions.removeLastOrNull()?.let { scrollPosition = it }
            }
        }
        currentDirectoryPath = path
        loadContent(scrollPosition)
    }

    private fun askLockVolume() {
        MaterialAlertDialogBuilder(this)
                .setTitle(R.string.warning)
                .setMessage(R.string.ask_lock_volume)
                .setPositiveButton(R.string.ok) { _, _ ->
                    app.volumeManager.closeVolume(volumeId)
                    finish()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
    }

    private fun createFolder(folderName: String){
        if (folderName.isEmpty()) {
            Toast.makeText(this, R.string.error_filename_empty, Toast.LENGTH_SHORT).show()
        } else {
            if (!encryptedVolume.mkdir(PathUtils.pathJoin(currentDirectoryPath, folderName))) {
                MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.error)
                        .setMessage(R.string.error_mkdir)
                        .setPositiveButton(R.string.ok, null)
                        .show()
            } else {
                loadContent()
            }
        }
    }

    protected fun openDialogCreateFolder() {
        EditTextDialog(this, R.string.enter_folder_name)
            .onSubmit(::createFolder)
            .show()
    }

    protected fun checkPathOverwrite(items: List<OperationFile>, callback: (List<OperationFile>?) -> Unit) {
        val dstPaths = HashSet<String>()
        for (i in items.indices) {
            val collision = items[i].dstPath in dstPaths
            if (items[i].overwriteConfirmed || !(collision || encryptedVolume.pathExists(items[i].dstPath))) {
                dstPaths.add(items[i].dstPath)
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.warning)
                    .setMessage(getString(
                        if (collision) {
                            // No collision should happen on directories since we can't select multiple directories
                            R.string.file_collision_question
                        } else {
                            if (items[i].isDirectory) {
                                R.string.dir_overwrite_question
                            } else {
                                R.string.file_overwrite_question
                            }
                        }, items[i].dstPath
                    ))
                    .setPositiveButton(R.string.yes) {_, _ ->
                        items[i].overwriteConfirmed = true
                        checkPathOverwrite(items, callback)
                    }
                    .setNegativeButton(R.string.no) { _, _ ->
                        EditTextDialog(this, R.string.enter_new_name)
                            .setSelectedText(
                                items[i].name,
                                PathUtils.getBasenameEnd(items[i].name, items[i].isDirectory)
                            )
                            .onSubmit {
                                val newDstPath = PathUtils.pathJoin(PathUtils.getParentPath(items[i].dstPath), it)
                                if (items[i].isDirectory) {
                                    for (j in items.indices) {
                                        if (PathUtils.isChildOf(items[j].dstPath, items[i].dstPath)) {
                                            items[j].dstPath = PathUtils.pathJoin(newDstPath, PathUtils.getRelativePath(items[i].dstPath, items[j].dstPath))
                                        }
                                    }
                                }
                                items[i].dstPath = newDstPath
                                checkPathOverwrite(items, callback)
                            }
                            .setOnCancelListener {
                                callback(null)
                            }.show()
                    }
                    .setOnCancelListener{
                        callback(null)
                    }
                    .show()
                return
            }
        }
        callback(items)
    }

    protected fun onTaskResult(
        result: TaskResult<out String?>,
        failedErrorMessage: Int,
        successMessage: Int = -1,
        onSuccess: (() -> Unit)? = null,
    ) {
        when (result.state) {
            TaskResult.State.SUCCESS -> {
                if (onSuccess == null) {
                    Toast.makeText(this, successMessage, Toast.LENGTH_SHORT).show()
                } else {
                    onSuccess()
                }
            }
            TaskResult.State.FAILED -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.error)
                    .setMessage(getString(failedErrorMessage, result.failedItem))
                    .setPositiveButton(R.string.ok, null)
                    .show()
            }
            TaskResult.State.ERROR -> result.showErrorAlertDialog(this)
            TaskResult.State.CANCELLED -> {}
        }
    }

    protected fun importFilesFromUris(uris: List<Uri>, callback: () -> Unit) {
        val items = ArrayList<OperationFile>()
        for (uri in uris) {
            val fileName = PathUtils.getFilenameFromURI(this, uri)
            if (fileName == null) {
                MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.error)
                        .setMessage(getString(R.string.error_retrieving_filename, uri))
                        .setPositiveButton(R.string.ok, null)
                        .show()
                items.clear()
                break
            } else {
                items.add(OperationFile(null, Stat.S_IFREG, PathUtils.pathJoin(currentDirectoryPath, fileName)))
            }
        }
        if (items.size > 0) {
            checkPathOverwrite(items) { checkedItems ->
                checkedItems?.let {
                    activityScope.launch {
                        val result = fileOperationService.importFilesFromUris(volumeId, checkedItems.map { it.dstPath }, uris)
                        onTaskResult(result, R.string.import_failed, onSuccess = callback)
                        loadContent()
                    }
                }
            }
        }
    }

    private fun showRenameDialog(element: ExplorerElement, preselectedText: String) {
        EditTextDialog(this, R.string.rename_title)
            .setSelectedText(
                preselectedText,
                PathUtils.getBasenameEnd(preselectedText, element.isDirectory)
            )
            .onSubmit { newName ->
                if (newName.isEmpty()) {
                    Toast.makeText(this, R.string.error_filename_empty, Toast.LENGTH_SHORT).show()
                    showRenameDialog(element, element.name)
                    return@onSubmit
                }
                val dstPath = if (newName.startsWith("/")) {
                    newName
                } else {
                    PathUtils.pathJoin(element.parentPath, newName)
                }
                val lastComponent = newName.substringAfterLast('/')
                // if a directory is explicitly requested, rename into it with the original file name
                if (lastComponent.isEmpty() || lastComponent == "." || lastComponent == "..") {
                    checkRenameOverwrite(element, newName, PathUtils.pathJoin(dstPath, element.name))
                } else {
                    checkRenameOverwrite(element, newName, dstPath)
                }
            }
            .show()
    }

    private fun askRenameOverwrite(messageResId: Int, dstPath: String, element: ExplorerElement, newName: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.warning)
            .setMessage(getString(messageResId, dstPath, element.name))
            .setPositiveButton(R.string.yes) { _, _ -> onConfirm() }
            .setNegativeButton(R.string.no) { _, _ -> showRenameDialog(element, newName) }
            .show()
    }

    private fun checkRenameOverwrite(element: ExplorerElement, newName: String, dstPath: String) {
        val attr = encryptedVolume.getAttr(dstPath)
        when {
            attr == null -> rename(element, dstPath)
            attr.type == Stat.S_IFDIR ->
                askRenameOverwrite(R.string.rename_into_dir_question, dstPath, element, newName) {
                    checkRenameOverwrite(element, newName, PathUtils.pathJoin(dstPath, element.name))
                }
            element.isDirectory -> {
                Toast.makeText(this, R.string.error_is_file, Toast.LENGTH_SHORT).show()
                showRenameDialog(element, newName)
            }
            else ->
                askRenameOverwrite(R.string.file_overwrite_question, dstPath, element, newName) {
                    rename(element, dstPath)
                }
        }
    }

    private fun rename(element: ExplorerElement, dstPath: String) {
        if (!encryptedVolume.rename(element.fullPath, dstPath)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.error)
                .setMessage(getString(R.string.rename_failed, element.name))
                .setPositiveButton(R.string.ok, null)
                .show()
        } else {
            val normalizedPath = PathUtils.normalizePath(dstPath)
            app.volumeManager.evictImageCache(volumeId) { it == normalizedPath }
            loadContent()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        this.menu = menu
        setupSearchView(menu.findItem(R.id.search))
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.rename).isVisible = false
        menu.findItem(R.id.open_as)?.isVisible = false
        if (usf_open){
            menu.findItem(R.id.external_open)?.isVisible = false
        }
        val noItemSelected = explorerAdapter.selectedItems.isEmpty()
        menu.findItem(R.id.sort).isVisible = noItemSelected
        menu.findItem(R.id.lock).isVisible = noItemSelected
        menu.findItem(R.id.close).isVisible = noItemSelected
        menu.findItem(R.id.search).isVisible = noItemSelected
        supportActionBar?.setDisplayHomeAsUpEnabled(!noItemSelected)
        if (!noItemSelected) {
            if (explorerAdapter.selectedItems.size == 1) {
                menu.findItem(R.id.rename).isVisible = true
                if (explorerViewModel.explorerElements[explorerAdapter.selectedItems.first()].isRegularFile) {
                    menu.findItem(R.id.open_as)?.isVisible = true
                    if (usf_open) {
                        menu.findItem(R.id.external_open)?.isVisible = true
                    }
                }
            }
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                unselectAll()
                true
            }
            R.id.sort -> {
                MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.sort_order)
                        .setSingleChoiceItems(sortOrderEntries, currentSortOrderIndex) { dialog, which ->
                            currentSortOrderIndex = which
                            // displayExplorerElements must not be called while a content loading job is running
                            if (contentLoadingJob?.isActive != true) {
                                displayExplorerElements()
                            }
                            sharedPrefs.edit {
                                putString(Constants.SORT_ORDER_KEY, sortOrderValues[currentSortOrderIndex])
                            }
                            dialog.dismiss()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                true
            }
            R.id.rename -> {
                val explorerElement = explorerViewModel.explorerElements[explorerAdapter.selectedItems.first()]
                showRenameDialog(explorerElement, explorerElement.name)
                true
            }
            R.id.open_as -> {
                showOpenAsDialog(explorerViewModel.explorerElements[explorerAdapter.selectedItems.first()])
                true
            }
            R.id.external_open -> {
                if (usf_open){
                    val explorerElement = explorerViewModel.explorerElements[explorerAdapter.selectedItems.first()]
                    openWithExternalApp(explorerElement.fullPath, explorerElement.stat.size)
                    unselectAllAsyncMenuUpdate()
                }
                true
            }
            R.id.close -> {
                finish()
                true
            }
            R.id.lock -> {
                askLockVolume()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onPause() {
        super.onPause()
        explorerViewModel.wasConfigurationChange = isChangingConfigurations
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) { //activity won't be recreated
            activityScope.cancel()
        }
    }

    override fun onResume() {
        super.onResume()
        if (app.isStartingExternalApp) {
            TemporaryFileProvider.instance.wipe()
        }
        val reloadContent = !explorerViewModel.wasConfigurationChange || !explorerViewModel.contentLoaded
        explorerViewModel.wasConfigurationChange = false
        if (reloadContent) {
            loadContent()
        }
    }
}
