package sushi.hardcore.droidfs.file_viewers

import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sushi.hardcore.droidfs.R
import java.io.File

@OptIn(UnstableApi::class)
abstract class MediaPlayer: FileViewerActivity() {
    override val blackBackground: Boolean = true
    private lateinit var player: ExoPlayer

    override fun viewFile() {
        initializePlayer()
        refreshFileName()
    }

    abstract fun bindPlayer(player: ExoPlayer)
    abstract fun onNewFileName(fileName: String)
    protected open fun onVideoSizeChanged(width: Int, height: Int) {}
    protected open fun getSubtitles(file: File): List<MediaItem.SubtitleConfiguration> = emptyList()

    private fun createMediaSource(filePath: String): MediaSource {
        val file = File(filePath)
        return DefaultMediaSourceFactory(
            EncryptedVolumeDataSource.Factory(encryptedVolume)
        ).createMediaSource(
            MediaItem.Builder()
                .setUri(EncryptedVolumeDataSource.getUriFor(filePath))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(file.name).build())
                .setSubtitleConfigurations(getSubtitles(file)).build()
        )
    }

    private fun initializePlayer(){
        player = ExoPlayer.Builder(this).setSeekForwardIncrementMs(5000).build()
        bindPlayer(player)
        player.addMediaSource(createMediaSource(fileViewerViewModel.filePath!!))
        lifecycleScope.launch {
            createPlaylist()
            withContext(Dispatchers.Default) {
                fileViewerViewModel.playlist.forEachIndexed { index, e ->
                    if (index != fileViewerViewModel.currentPlaylistIndex) {
                        val mediaSource = createMediaSource(e.fullPath)
                        withContext(Dispatchers.Main) {
                            player.addMediaSource(index, mediaSource)
                        }
                    }
                }
            }
        }
        player.repeatMode = sharedPrefs.getInt("playerRepeatMode", Player.REPEAT_MODE_ALL)
        player.playWhenReady = true
        player.addListener(object : Player.Listener{
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    onVideoSizeChanged(videoSize.width, videoSize.height)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                MaterialAlertDialogBuilder(this@MediaPlayer)
                        .setTitle(R.string.error)
                        .setMessage(getString(R.string.playing_failed, error.errorCodeName))
                        .setCancelable(false)
                        .setPositiveButton(R.string.ok) { _, _ -> goBackToExplorer()}
                        .show()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying){
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                setCurrentPlaylistIndex(player.currentMediaItemIndex)
                refreshFileName()
            }
            override fun onRepeatModeChanged(repeatMode: Int) {
                with (sharedPrefs.edit()) {
                    putInt("playerRepeatMode", repeatMode)
                    apply()
                }
            }
        })
        player.prepare()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::player.isInitialized) {
            player.release()
        }
    }

    private fun refreshFileName() {
        onNewFileName(player.currentMediaItem?.mediaMetadata?.title.toString())
    }
}