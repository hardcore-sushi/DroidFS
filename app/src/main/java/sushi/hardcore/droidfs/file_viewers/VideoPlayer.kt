package sushi.hardcore.droidfs.file_viewers

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import sushi.hardcore.droidfs.R
import sushi.hardcore.droidfs.databinding.ActivityVideoPlayerBinding
import sushi.hardcore.droidfs.explorers.ExplorerElement
import java.io.File
import kotlin.text.get

class VideoPlayer: MediaPlayer() {
    companion object {
        private fun getSubtitleMimeType(fileName: String): String? {
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "vtt" -> MimeTypes.TEXT_VTT
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                "ttml" -> MimeTypes.APPLICATION_TTML
                else -> null
            }
        }

        fun buildStartActivityIntent(context: Context, videoPath: String, explorerElements: List<ExplorerElement>): Intent {
            val baseName = File(videoPath).nameWithoutExtension
            val subtitles = ArrayList<String>()
            explorerElements.forEach { e ->
                if (e.isRegularFile && getSubtitleMimeType(e.name) != null && e.name.startsWith("$baseName.", true)) {
                    subtitles.add(e.fullPath)
                }
            }
            return Intent(context, VideoPlayer::class.java).putStringArrayListExtra(
                "subtitles", subtitles
            )
        }
    }

    private val autoFit by lazy {
        sharedPrefs.getBoolean("autoFit", false)
    }
    private lateinit var binding: ActivityVideoPlayerBinding
    private val subtitleFiles = mutableMapOf<String, MutableList<ExplorerElement>>()

    @OptIn(UnstableApi::class)
    override fun viewFile() {
        binding = ActivityVideoPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.topBar.fitsSystemWindows = true
        binding.videoPlayer.doubleTapOverlay = binding.doubleTapOverlay
        binding.videoPlayer.setShowSubtitleButton(true)
        val bottomBar = findViewById<FrameLayout>(R.id.exo_bottom_bar)
        val progressBar = findViewById<View>(R.id.exo_progress)
        ViewCompat.setOnApplyWindowInsetsListener(binding.videoPlayer) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            bottomBar.apply {
                updatePadding(left = insets.left, right = insets.right, bottom = insets.bottom)
                updateLayoutParams<FrameLayout.LayoutParams> {
                    @SuppressLint("PrivateResource")
                    height = resources.getDimensionPixelSize(R.dimen.exo_styled_bottom_bar_height) + insets.bottom
                }
            }
            progressBar.apply {
                updatePadding(left = insets.left, right = insets.right)
                updateLayoutParams<FrameLayout.LayoutParams> {
                    @SuppressLint("PrivateResource")
                    bottomMargin = resources.getDimensionPixelSize(R.dimen.exo_styled_progress_margin_bottom) + insets.bottom
                }
            }
            windowInsets
        }

        binding.videoPlayer.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            binding.topBar.visibility = visibility
            if (visibility == View.VISIBLE) {
                showPartialSystemUi()
            } else {
                hideSystemUi()
            }
        })
        binding.subtitleHelpButton.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.external_subtitles_help)
                .setPositiveButton(R.string.ok, null)
                .show()
        }
        binding.rotateButton.setOnClickListener {
            requestedOrientation =
                if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
                }
        }
        super.viewFile()
    }

    override fun bindPlayer(player: ExoPlayer) {
        binding.videoPlayer.player = player
    }

    override fun onNewFileName(fileName: String) {
        binding.textFileName.text = fileName
    }

    override fun getFileType(): String {
        return "video"
    }

    override fun onVideoSizeChanged(width: Int, height: Int) {
        if (autoFit) {
            requestedOrientation = if (width < height)
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            else
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        }
    }

    override fun getSubtitles(file: File): List<MediaItem.SubtitleConfiguration> {
        val subtitleConfigurations = mutableListOf<MediaItem.SubtitleConfiguration>()
        val result = subtitleFiles[file.parent.orEmpty()]?.let {
            val mediaBaseName = file.nameWithoutExtension
            it.forEach { e ->
                val mimeType = getSubtitleMimeType(e.name) ?: return@forEach
                if (e.name.startsWith("$mediaBaseName.", true)) {
                    subtitleConfigurations.add(
                        MediaItem.SubtitleConfiguration.Builder(EncryptedVolumeDataSource.getUriFor(e.fullPath))
                            .setMimeType(mimeType)
                            .setLabel(e.name)
                            .build()
                    )
                }
            }
        }
        if (result == null && file.path == intent.getStringExtra("path")) {
            // first launch, get subtitle paths from intent
            intent.getStringArrayListExtra("subtitles")?.forEach {
                val name = File(it).name
                val mimeType = getSubtitleMimeType(name) ?: return@forEach
                subtitleConfigurations.add(
                    MediaItem.SubtitleConfiguration.Builder(EncryptedVolumeDataSource.getUriFor(it))
                        .setMimeType(mimeType)
                        .setLabel(name)
                        .build()
                )
            }
        }
        return subtitleConfigurations
    }

    override fun onEachExplorerElement(element: ExplorerElement) {
        if (element.isRegularFile && getSubtitleMimeType(element.name) != null) {
            if (subtitleFiles[element.parentPath]?.add(element) == null) {
                subtitleFiles[element.parentPath] = mutableListOf(element)
            }
        }
    }
}