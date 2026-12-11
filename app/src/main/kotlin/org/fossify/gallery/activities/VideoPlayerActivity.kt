@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package org.fossify.gallery.activities

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
import android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Point
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.util.DisplayMetrics
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.google.android.material.appbar.AppBarLayout
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getFinalUriFromPath
import org.fossify.commons.extensions.getUriMimeType
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.BuildConfig
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.fadeIn
import org.fossify.commons.extensions.fadeOut
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getFilenameFromUri
import org.fossify.commons.extensions.getFormattedDuration
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.onGlobalLayout
import org.fossify.commons.extensions.setDrawablesRelativeWithIntrinsicBounds
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.getRealPathFromURI
import org.fossify.commons.extensions.updateBrightness
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.gallery.R
import org.fossify.gallery.databinding.ActivityVideoPlayerBinding
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.getActionBarHeight
import org.fossify.gallery.extensions.getFormattedDuration
import org.fossify.gallery.extensions.getFriendlyMessage
import org.fossify.gallery.extensions.hideSystemUI
import org.fossify.gallery.extensions.openPath
import org.fossify.gallery.extensions.shareMediumPath
import org.fossify.gallery.extensions.showSystemUI
import org.fossify.gallery.fragments.PlaybackSpeedFragment
import org.fossify.gallery.helpers.DRAG_THRESHOLD
import org.fossify.gallery.helpers.BackgroundPlayback
import org.fossify.gallery.views.DoubleTapSeeker
import org.fossify.gallery.helpers.EXOPLAYER_MAX_BUFFER_MS
import org.fossify.gallery.helpers.EXOPLAYER_MIN_BUFFER_MS
import org.fossify.gallery.helpers.FAST_FORWARD_VIDEO_MS
import org.fossify.gallery.helpers.GO_TO_NEXT_ITEM
import org.fossify.gallery.helpers.GO_TO_PREV_ITEM
import org.fossify.gallery.helpers.HIDE_SYSTEM_UI_DELAY
import org.fossify.gallery.helpers.MAX_CLOSE_DOWN_GESTURE_DURATION
import org.fossify.gallery.helpers.ROTATE_BY_ASPECT_RATIO
import org.fossify.gallery.helpers.ROTATE_BY_DEVICE_ROTATION
import org.fossify.gallery.helpers.ROTATE_BY_SYSTEM_SETTING
import org.fossify.gallery.helpers.SHOW_NEXT_ITEM
import org.fossify.gallery.helpers.SHOW_PREV_ITEM
import org.fossify.gallery.helpers.VideoGestureCallbacks
import org.fossify.gallery.helpers.VideoGestureHelper
import org.fossify.gallery.interfaces.PlaybackSpeedListener
import java.text.DecimalFormat
import kotlin.math.max
import kotlin.math.min

open class VideoPlayerActivity : BaseViewerActivity(), SeekBar.OnSeekBarChangeListener,
    TextureView.SurfaceTextureListener, PlaybackSpeedListener {
    companion object {
        private const val PLAY_WHEN_READY_DRAG_DELAY = 100L
        private const val EXTRA_QUEUE_AUTOPLAY = "fg_queue_autoplay"
        // fast34: the previous or next button was pressed with the controls showing: the next video keeps them showing
        private const val EXTRA_KEEP_CONTROLS = "fg_keep_controls"
        // fast34: on seek bar release, a key frame this close to the chosen spot is played from as it is (no second seek)
        private const val SEEK_RELEASE_SYNC_SLACK_MS = 1000L
        private const val UPDATE_INTERVAL_MS = 250L
        private const val TOUCH_SLOP_DIVIDER = 3
    }

    private var mIsFullscreen = false
    private var mIsPlaying = false
    private var mWasVideoStarted = false
    private var mIsDragged = false
    // fast19: true while a swipe or seek bar drag holds playback; the player listener must not read that hold as a pause
    private var mSeekHold = false
    private var mScrubbing = false
    private var mSwipeTarget = 0L
    private var mIsOrientationLocked = false
    private var mHasAudio = true
    private var mScreenWidth = 0
    private var mCurrTime = 0L
    private var mDuration = 0L
    private var mDragThreshold = 0f
    private var mTouchDownX = 0f
    private var mTouchDownY = 0f
    private var mTouchDownTime = 0L
    private var mProgressAtDown = 0L
    private var mCloseDownThreshold = 100f

    private var mUri: Uri? = null
    private var mExoPlayer: ExoPlayer? = null
    private var mVideoSize = Point(0, 0)
    private var mTimerHandler = Handler()
    private var mPlayWhenReadyHandler = Handler()

    private var mIgnoreCloseDown = false
    private var mTouchSlop = 0
    private var mOriginalBrightness: Float? = null
    private lateinit var mPlaybackSpeedPill: TextView
    private lateinit var videoGestureHelper: VideoGestureHelper

    private val binding by viewBinding(ActivityVideoPlayerBinding::inflate)

    override val contentHolder: View
        get() = binding.videoPlayerHolder

    override val appBarLayout: AppBarLayout
        get() = binding.videoAppbar

    private var mFirstFrameRendered = false
    private var mRevealPending = false

    // fast17: YouTube style double tap seeking and screen off playback
    private var mSeeker: DoubleTapSeeker? = null
    private var mTapUpConsumed = false
    private var mPlayingInBackground = false

    public override fun onCreate(savedInstanceState: Bundle?) {
        org.fossify.gallery.helpers.PerfTrace.mark("player_create")
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        mPlaybackSpeedPill = binding.playbackSpeedPill
        mTouchSlop = (ViewConfiguration.get(this).scaledTouchSlop) / TOUCH_SLOP_DIVIDER
        videoGestureHelper = VideoGestureHelper(
            touchSlop = mTouchSlop,
            callbacks = VideoGestureCallbacks(
                isPlaying = { mIsPlaying },
                getCurrentSpeed = { config.playbackSpeed },
                setPlaybackSpeed = { speed ->
                    mExoPlayer?.setPlaybackSpeed(speed) // Set to 2x speed
                    updatePlaybackSpeed(speed)
                },
                showPill = { mPlaybackSpeedPill.fadeIn() },
                hidePill = { mPlaybackSpeedPill.fadeOut() },
                performHaptic = { contentHolder.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) },
                disallowParentIntercept = { contentHolder.parent.requestDisallowInterceptTouchEvent(true) })
        )
        setupEdgeToEdge(
            padBottomSystem = listOf(binding.bottomVideoTimeHolder.root),
        )
        setupOptionsMenu()
        setupOrientation()
        initPlayer()
    }

    override fun onResume() {
        super.onResume()
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (config.blackBackground) {
            binding.videoPlayerHolder.background = ColorDrawable(Color.BLACK)
        }

        mOriginalBrightness = window.updateBrightness(config.maxBrightness, mOriginalBrightness)
        updateTextColors(binding.videoPlayerHolder)

        if (mPlayingInBackground) {
            // fast17: back from the screen off / background stretch: give the player its picture back
            mPlayingInBackground = false
            binding.videoSurface.surfaceTexture?.let { mExoPlayer?.setVideoSurface(Surface(it)) }
            if (mIsPlaying) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (mScrubbing) endScrub(mExoPlayer?.currentPosition ?: 0L)   // fast27: never left on key frame seeks
        if (shouldKeepPlayingInBackground()) {
            // fast17: screen off or app in the background: audio and position carry on under the media session;
            // the picture is detached so the decoder never waits on a TextureView nobody is drawing
            mPlayingInBackground = true
            mExoPlayer?.clearVideoSurface()
        } else {
            pauseVideo()
        }

        if (config.rememberLastVideoPosition && mWasVideoStarted) {
            saveVideoProgress()
        }
    }

    private fun shouldKeepPlayingInBackground(): Boolean {
        return config.backgroundVideoPlayback && mIsPlaying && mExoPlayer != null && !isFinishing &&
            !isChangingConfigurations && BackgroundPlayback.player === mExoPlayer
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) {
            pauseVideo()
            binding.bottomVideoTimeHolder.videoCurrTime.text = 0.getFormattedDuration()
            releaseExoPlayer()
            binding.bottomVideoTimeHolder.videoSeekbar.progress = 0
            mTimerHandler.removeCallbacksAndMessages(null)
            mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
        }
    }

    private fun setupOptionsMenu() {
        binding.videoToolbar.apply {
            setTitleTextColor(Color.WHITE)
            overflowIcon = resources.getColoredDrawableWithColor(
                org.fossify.commons.R.drawable.ic_three_dots_vector,
                Color.WHITE
            )
            navigationIcon = resources.getColoredDrawableWithColor(
                org.fossify.commons.R.drawable.ic_arrow_left_vector,
                Color.WHITE
            )
        }

        updateMenuItemColors(binding.videoToolbar.menu, forceWhiteIcons = true)
        binding.videoToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.menu_force_portrait -> toggleOrientation(SCREEN_ORIENTATION_PORTRAIT)
                R.id.menu_force_landscape -> toggleOrientation(SCREEN_ORIENTATION_LANDSCAPE)
                R.id.menu_force_landscape_reverse -> toggleOrientation(SCREEN_ORIENTATION_REVERSE_LANDSCAPE)
                R.id.menu_default_orientation -> toggleOrientation(SCREEN_ORIENTATION_UNSPECIFIED)
                R.id.menu_open_with -> openPath(mUri!!.toString(), true)
                R.id.menu_share -> shareMediumPath(mUri!!.toString())
                R.id.menu_properties -> showVideoProperties()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }

        binding.videoToolbar.setNavigationOnClickListener {
            finish()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        setVideoSize()
        initTimeHolder()
        binding.videoSurfaceFrame.onGlobalLayout {
            binding.videoSurfaceFrame.controller.resetState()
        }
    }

    private fun setupOrientation() {
        if (!mIsOrientationLocked) {
            if (config.screenRotation == ROTATE_BY_DEVICE_ROTATION) {
                requestedOrientation = SCREEN_ORIENTATION_SENSOR
            } else if (config.screenRotation == ROTATE_BY_SYSTEM_SETTING) {
                requestedOrientation = SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    private fun initPlayer() {
        mUri = intent.data ?: return
        // fast12: the TextureView stays transparent until it has the video's size, otherwise the first decoded frame
        // is drawn stretched to the full screen for one frame (upstream glitch, seen in every recording)
        binding.videoSurface.alpha = 0f
        org.fossify.gallery.helpers.VideoPoster.load(this, intent, mUri!!, onSize = { w, h ->
            if (mVideoSize.x == 0 || mVideoSize.y == 0) {
                mVideoSize.x = w
                mVideoSize.y = h
                setVideoSize()
                revealSurfaceAfterLayout()
            }
        }) { poster ->
            if (!mFirstFrameRendered) {
                binding.videoPoster.setImageDrawable(poster)
                binding.videoPoster.beVisible()
            }
        }
        binding.videoToolbar.title = getFilenameFromUri(mUri!!)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            // Calculate the top margin using the safe inset value
            val pillTopMargin = systemBars.top + resources.getActionBarHeight(this) +
                resources.getDimension(org.fossify.commons.R.dimen.normal_margin).toInt()

            // Apply the margin to the pill
            (mPlaybackSpeedPill.layoutParams as? RelativeLayout.LayoutParams)?.apply {
                setMargins(0, pillTopMargin, 0, 0)
            }

            // fast41 (owner 11-20 and 12-05-2026: the video kept playing while he dragged the seek bar): the seek bar sat
            // inside the bottom system gesture strip (the home handle), so a sideways drag along it was taken by the
            // system's app switch gesture, the bar got a cancel, the scrub ended and playback resumed under his finger.
            // The controls now sit just above that strip, so the bar keeps the whole drag (paused) until he lets go.
            val gestureBottom = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures()).bottom
            (binding.bottomVideoTimeHolder.root.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                if (lp.bottomMargin != gestureBottom) {
                    lp.bottomMargin = gestureBottom
                    binding.bottomVideoTimeHolder.root.layoutParams = lp
                }
            }

            // Return the insets so other views can consume them if needed
            insets
        }
        initTimeHolder()

        showSystemUI()
        window.decorView.setOnSystemUiVisibilityChangeListener { visibility ->
            val isFullscreen = visibility and View.SYSTEM_UI_FLAG_FULLSCREEN != 0
            fullscreenToggled(isFullscreen)
        }

        binding.bottomVideoTimeHolder.videoCurrTime.setOnClickListener { doSkip(false) }
        binding.bottomVideoTimeHolder.videoDuration.setOnClickListener { doSkip(true) }
        binding.bottomVideoTimeHolder.videoTogglePlayPause.setOnClickListener { togglePlayPause() }
        binding.bottomVideoTimeHolder.videoPlaybackSpeed.setOnClickListener { showPlaybackSpeedPicker() }
        binding.bottomVideoTimeHolder.videoToggleMute.setOnClickListener {
            config.muteVideos = !config.muteVideos
            updatePlayerMuteState(showToast = true)
        }

        // fast17: single taps go through the gesture detector (confirmed taps) so a double tap seek does not flip
        // the controls on its first tap
        binding.videoSurfaceFrame.controller.settings.swallowDoubleTaps = true
        mSeeker = DoubleTapSeeker(
            overlay = binding.doubleTapSeekOverlay,
            stepMs = FAST_FORWARD_VIDEO_MS.toLong(),
            viewWidth = { binding.doubleTapSeekOverlay.width },
            seekBy = { delta -> seekBy(delta) },
        )

        binding.bottomVideoTimeHolder.videoNextFile.beVisibleIf(
            intent.getBooleanExtra(
                SHOW_NEXT_ITEM,
                false
            )
        )
        binding.bottomVideoTimeHolder.videoNextFile.setOnClickListener { handleNextFile() }

        binding.bottomVideoTimeHolder.videoPrevFile.beVisibleIf(
            intent.getBooleanExtra(
                SHOW_PREV_ITEM,
                false
            )
        )
        binding.bottomVideoTimeHolder.videoPrevFile.setOnClickListener { handlePrevFile() }
        setupQueueButtons()

        val gestureDetector =
            GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean {
                    mTapUpConsumed = false
                    return super.onDown(e)
                }

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    // fast17: while the seek overlay is up every tap on a side keeps seeking (YouTube behaviour)
                    val seeker = mSeeker
                    if (config.doubleTapSeek && seeker != null && seeker.isActive()) {
                        seeker.tap(seeker.zoneOf(e.rawX), e.rawX, e.rawY)
                        mTapUpConsumed = true
                        return true
                    }
                    return false
                }

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (mTapUpConsumed) {
                        mTapUpConsumed = false
                        return true
                    }
                    toggleFullscreen()
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    handleDoubleTap(e.rawX, e.rawY)
                    return true
                }
            })

        binding.videoSurfaceFrame.setOnTouchListener { view, event ->
            videoGestureHelper.onTouchEvent(event)

            if (videoGestureHelper.isLongPressActive) {
                return@setOnTouchListener true
            }

            handleEvent(event)
            gestureDetector.onTouchEvent(event)
            false
        }

        initExoPlayer()
        binding.videoSurface.surfaceTextureListener = this

        if (config.allowVideoGestures) {
            binding.videoBrightnessController.initialize(
                this,
                binding.slideInfo,
                true,
                binding.videoPlayerHolder,
                singleTap = { x, y ->
                    if (!sideTapWhileSeeking(false, x, y)) {
                        toggleFullscreen()
                    }
                },
                doubleTap = { x, y ->
                    doubleTapSeek(false, x, y)
                })

            binding.videoVolumeController.initialize(
                this,
                binding.slideInfo,
                false,
                binding.videoPlayerHolder,
                singleTap = { x, y ->
                    if (!sideTapWhileSeeking(true, x, y)) {
                        toggleFullscreen()
                    }
                },
                doubleTap = { x, y ->
                    doubleTapSeek(true, x, y)
                })
        } else {
            binding.videoBrightnessController.beGone()
            binding.videoVolumeController.beGone()
        }

        // fast34 (owner 12-05-2026: "If I cycle between videos in fg, the controls ui should stay up"): a video opened
        // with the previous or next button while the controls were showing does not hide them by itself
        if (config.hideSystemUI && !intent.getBooleanExtra(EXTRA_KEEP_CONTROLS, false)) {
            Handler().postDelayed({
                fullscreenToggled(true)
            }, HIDE_SYSTEM_UI_DELAY)
        }

        mDragThreshold = DRAG_THRESHOLD * resources.displayMetrics.density
    }

    private fun initExoPlayer() {
        val dataSpec = DataSpec(mUri!!)
        val fileDataSource = ContentDataSource(applicationContext)
        try {
            fileDataSource.open(dataSpec)
        } catch (e: Exception) {
            showErrorToast(e)
        }

        val factory = DataSource.Factory { fileDataSource }
        val title = try {
            getFilenameFromUri(mUri!!)
        } catch (e: Exception) {
            ""
        }
        val mediaItem = MediaItem.Builder()
            .setUri(fileDataSource.uri!!)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        val mediaSource: MediaSource = ProgressiveMediaSource.Factory(factory)
            .createMediaSource(mediaItem)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                EXOPLAYER_MIN_BUFFER_MS,
                EXOPLAYER_MAX_BUFFER_MS,
                EXOPLAYER_MIN_BUFFER_MS,
                EXOPLAYER_MIN_BUFFER_MS
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // fast17: WAKE_MODE_LOCAL keeps the CPU awake for screen off playback; audio focus is handled so the video
        // pauses for a call or another player and the others pause for it
        val backgroundPlayback = config.backgroundVideoPlayback
        mExoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(applicationContext))
            .setSeekParameters(SeekParameters.EXACT)
            .setLoadControl(loadControl)
            .setWakeMode(if (backgroundPlayback) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE)
            .build()
            .apply {
                setPlaybackSpeed(config.playbackSpeed)
                setMediaSource(mediaSource)
                setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(if (backgroundPlayback) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), backgroundPlayback
                )
                if (config.loopVideos) {
                    repeatMode = Player.REPEAT_MODE_ONE
                }
                prepare()
                initListeners()
            }

        updatePlayerMuteState()
    }

    private fun ExoPlayer.initListeners() {
        addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                @Player.DiscontinuityReason reason: Int
            ) {
                // Reset progress views when video loops.
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    binding.bottomVideoTimeHolder.videoSeekbar.progress = 0
                    binding.bottomVideoTimeHolder.videoCurrTime.text = 0.getFormattedDuration()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && mSeekReleaseAt != 0L) {
                    org.fossify.gallery.helpers.PerfTrace.mark("seek_resumed", "ms=${android.os.SystemClock.uptimeMillis() - mSeekReleaseAt}")
                    mSeekReleaseAt = 0L
                }
            }

            override fun onRenderedFirstFrame() {
                org.fossify.gallery.helpers.PerfTrace.mark("player_first_frame")
                mFirstFrameRendered = true
                revealSurfaceAfterLayout()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // fast17: the media notification, a headset button or audio focus changed playback outside the UI
                if (!mWasVideoStarted || isFinishing || isDestroyed) return
                if (mSeekHold) return
                if (playWhenReady && !mIsPlaying && !didVideoEnd()) {
                    resumeVideo()
                } else if (!playWhenReady && mIsPlaying) {
                    pauseVideo()
                }
            }

            override fun onPlaybackStateChanged(@Player.State playbackState: Int) {
                if (playbackState == Player.STATE_READY && !mWasVideoStarted) org.fossify.gallery.helpers.PerfTrace.mark("player_ready")
                if ((playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) && mReleaseTarget >= 0L) {
                    mExoPlayer?.let { finishSeekRelease(it, mReleaseTarget) }
                }
                when (playbackState) {
                    Player.STATE_READY -> videoPrepared()
                    Player.STATE_ENDED -> videoCompleted()
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                mVideoSize.x = videoSize.width
                mVideoSize.y = videoSize.height
                setVideoSize()
                revealSurfaceAfterLayout()
            }

            override fun onPlayerErrorChanged(error: PlaybackException?) {
                binding.errorMessageHolder.errorMessage.apply {
                    if (error != null) {
                        text = error.getFriendlyMessage(context)
                        setTextColor(if (context.config.blackBackground) Color.WHITE else context.getProperTextColor())
                        fadeIn()
                    } else {
                        beGone()
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                super.onTracksChanged(tracks)
                mHasAudio = tracks.containsType(C.TRACK_TYPE_AUDIO)
                updatePlayerMuteState()
            }
        })
    }

    private fun videoPrepared() {
        if (!mWasVideoStarted) {
            binding.bottomVideoTimeHolder.videoTogglePlayPause.beVisible()
            binding.bottomVideoTimeHolder.videoPlaybackSpeed.beVisible()
            binding.bottomVideoTimeHolder.videoToggleMute.beVisible()
            binding.bottomVideoTimeHolder.videoPlaybackSpeed.text =
                "${DecimalFormat("#.##").format(config.playbackSpeed)}x"
            mDuration = mExoPlayer!!.duration
            binding.bottomVideoTimeHolder.videoSeekbar.max = mDuration.toInt()
            binding.bottomVideoTimeHolder.videoDuration.text = mDuration.getFormattedDuration()
            setPosition(mCurrTime)
            updatePlaybackSpeed(config.playbackSpeed)

            if (config.rememberLastVideoPosition) {
                setLastVideoSavedPosition()
            }

            if (config.autoplayVideos || intent.getBooleanExtra(EXTRA_QUEUE_AUTOPLAY, false)) {
                resumeVideo()
            } else {
                binding.bottomVideoTimeHolder.videoTogglePlayPause.setImageResource(org.fossify.commons.R.drawable.ic_play_outline_vector)
            }
        }
    }

    private fun handleDoubleTap(x: Float, y: Float) {
        val seeker = mSeeker
        if (config.doubleTapSeek && seeker != null) {
            // fast17: thirds, like YouTube: left back, right forward, middle play/pause
            if (!seeker.tap(seeker.zoneOf(x), x, y)) {
                togglePlayPause()
            }
            return
        }

        val instantWidth = mScreenWidth / 7
        when {
            x <= instantWidth -> doSkip(false)
            x >= mScreenWidth - instantWidth -> doSkip(true)
            else -> togglePlayPause()
        }
    }

    /** fast17: a double tap on one of the side sliders (volume / brightness strips). */
    private fun doubleTapSeek(forward: Boolean, rawX: Float, rawY: Float) {
        val seeker = mSeeker
        if (config.doubleTapSeek && seeker != null) {
            seeker.seek(forward, rawX, rawY)
        } else {
            doSkip(forward)
        }
    }

    /** fast17: a single tap on a side slider while the seek overlay is up keeps seeking. Returns true when consumed. */
    private fun sideTapWhileSeeking(forward: Boolean, rawX: Float, rawY: Float): Boolean {
        val seeker = mSeeker ?: return false
        if (!config.doubleTapSeek || !seeker.isActive()) return false
        seeker.seek(forward, rawX, rawY)
        return true
    }

    private fun seekBy(deltaMs: Long) {
        val player = mExoPlayer ?: return
        val duration = maxOf(player.duration, 0)
        val newPosition = (player.currentPosition + deltaMs).coerceIn(0, duration)
        setPosition(newPosition)
    }

    private fun resumeVideo() {
        binding.bottomVideoTimeHolder.videoTogglePlayPause.setImageResource(org.fossify.commons.R.drawable.ic_pause_outline_vector)
        if (mExoPlayer == null) {
            return
        }

        val wasEnded = didVideoEnd()
        if (wasEnded) {
            setPosition(0)
        }

        mWasVideoStarted = true
        mIsPlaying = true
        mExoPlayer?.playWhenReady = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // fast17: media session + foreground service start here, on the first real play, never earlier
        mExoPlayer?.let { BackgroundPlayback.onPlaybackStarted(this, it) }
    }

    private fun pauseVideo() {
        binding.bottomVideoTimeHolder.videoTogglePlayPause.setImageResource(org.fossify.commons.R.drawable.ic_play_outline_vector)
        if (mExoPlayer == null) {
            return
        }

        mIsPlaying = false
        if (!didVideoEnd()) {
            mExoPlayer?.playWhenReady = false
        }

        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun togglePlayPause() {
        mIsPlaying = !mIsPlaying
        if (mIsPlaying) {
            resumeVideo()
        } else {
            pauseVideo()
        }
    }

    private fun updatePlayerMuteState(showToast: Boolean = false) {
        val isMuted = config.muteVideos
        if (mHasAudio) {
            if (isMuted) mExoPlayer?.mute() else mExoPlayer?.unmute()
        } else if (showToast && mWasVideoStarted) {
            toast(R.string.video_no_sound)
        }

        val drawableId = when {
            !mHasAudio -> R.drawable.ic_vector_no_sound
            isMuted -> R.drawable.ic_vector_speaker_off
            else -> R.drawable.ic_vector_speaker_on
        }

        binding.bottomVideoTimeHolder.videoToggleMute.setImageResource(drawableId)
    }

    private fun setPosition(milliseconds: Long) {
        mExoPlayer?.seekTo(milliseconds)
        binding.bottomVideoTimeHolder.videoSeekbar.progress = milliseconds.toInt()
        binding.bottomVideoTimeHolder.videoCurrTime.text = milliseconds.getFormattedDuration()
    }

    private fun setLastVideoSavedPosition() {
        val seconds = config.getLastVideoPosition(mUri.toString())
        if (seconds > 0) {
            setPosition(seconds * 1000L)
        }
    }

    private fun videoCompleted() {
        if (mExoPlayer == null) {
            return
        }

        clearLastVideoSavedProgress()
        mCurrTime = mExoPlayer!!.duration
        binding.bottomVideoTimeHolder.videoSeekbar.progress =
            binding.bottomVideoTimeHolder.videoSeekbar.max
        binding.bottomVideoTimeHolder.videoCurrTime.text = mDuration.getFormattedDuration()
        pauseVideo()
    }

    private fun didVideoEnd(): Boolean {
        val currentPos = mExoPlayer?.currentPosition ?: 0
        val duration = mExoPlayer?.duration ?: 0
        return currentPos != 0L && currentPos >= duration
    }

    private fun saveVideoProgress() {
        if (!didVideoEnd()) {
            config.saveLastVideoPosition(
                mUri.toString(),
                mExoPlayer!!.currentPosition.toInt() / 1000
            )
        }
    }

    private fun clearLastVideoSavedProgress() {
        config.removeLastVideoPosition(mUri.toString())
    }

    private fun setVideoSize() {
        val videoProportion = mVideoSize.x.toFloat() / mVideoSize.y.toFloat()
        val display = windowManager.defaultDisplay
        val screenWidth: Int
        val screenHeight: Int

        val realMetrics = DisplayMetrics()
        display.getRealMetrics(realMetrics)
        screenWidth = realMetrics.widthPixels
        screenHeight = realMetrics.heightPixels

        val screenProportion = screenWidth.toFloat() / screenHeight.toFloat()

        binding.videoSurface.layoutParams.apply {
            if (videoProportion > screenProportion) {
                width = screenWidth
                height = (screenWidth.toFloat() / videoProportion).toInt()
            } else {
                width = (videoProportion * screenHeight.toFloat()).toInt()
                height = screenHeight
            }
            binding.videoSurface.layoutParams = this
        }

        val multiplier = if (screenWidth > screenHeight) 0.5 else 0.8
        mScreenWidth = (screenWidth * multiplier).toInt()

        if (config.screenRotation == ROTATE_BY_ASPECT_RATIO) {
            if (mVideoSize.x > mVideoSize.y) {
                requestedOrientation = SCREEN_ORIENTATION_LANDSCAPE
            } else if (mVideoSize.x < mVideoSize.y) {
                requestedOrientation = SCREEN_ORIENTATION_PORTRAIT
            }
        }
    }

    private fun toggleOrientation(orientation: Int) {
        mIsOrientationLocked = orientation != SCREEN_ORIENTATION_UNSPECIFIED
        requestedOrientation = orientation
    }

    private fun toggleFullscreen() {
        if (!videoGestureHelper.wasLongPressHandled()) {
            fullscreenToggled(!mIsFullscreen)
        } else {
            videoGestureHelper.updateLongPressHandled()
        }
    }

    private fun fullscreenToggled(isFullScreen: Boolean) {
        mIsFullscreen = isFullScreen
        if (isFullScreen) {
            hideSystemUI()
        } else {
            showSystemUI()
        }

        val newAlpha = if (isFullScreen) 0f else 1f
        arrayOf(
            binding.bottomVideoTimeHolder.videoPrevFile,
            binding.bottomVideoTimeHolder.videoTogglePlayPause,
            binding.bottomVideoTimeHolder.videoNextFile,
            binding.bottomVideoTimeHolder.videoPlaybackSpeed,
            binding.bottomVideoTimeHolder.videoToggleMute,
            binding.bottomVideoTimeHolder.videoCurrTime,
            binding.bottomVideoTimeHolder.videoSeekbar,
            binding.bottomVideoTimeHolder.videoDuration,
            binding.topShadow,
            binding.videoBottomGradient
        ).forEach {
            it.animate().alpha(newAlpha).start()
        }
        binding.bottomVideoTimeHolder.videoSeekbar.setOnSeekBarChangeListener(if (mIsFullscreen) null else this)
        arrayOf(
            binding.bottomVideoTimeHolder.videoPrevFile,
            binding.bottomVideoTimeHolder.videoNextFile,
            binding.bottomVideoTimeHolder.videoPlaybackSpeed,
            binding.bottomVideoTimeHolder.videoToggleMute,
            binding.bottomVideoTimeHolder.videoCurrTime,
            binding.bottomVideoTimeHolder.videoDuration,
        ).forEach {
            it.isClickable = !mIsFullscreen
        }

        binding.videoAppbar.animate().alpha(newAlpha).withStartAction {
            binding.videoAppbar.beVisible()
        }.withEndAction {
            binding.videoAppbar.beVisibleIf(newAlpha == 1f)
        }.start()
    }

    private fun showPlaybackSpeedPicker() {
        val fragment = PlaybackSpeedFragment()
        fragment.show(supportFragmentManager, PlaybackSpeedFragment::class.java.simpleName)
        fragment.setListener(this)
    }

    override fun updatePlaybackSpeed(speed: Float) {
        val isSlow = speed < 1f
        if (isSlow != binding.bottomVideoTimeHolder.videoPlaybackSpeed.tag as? Boolean) {
            binding.bottomVideoTimeHolder.videoPlaybackSpeed.tag = isSlow

            val drawableId =
                if (isSlow) R.drawable.ic_playback_speed_slow_vector else R.drawable.ic_playback_speed_vector
            binding.bottomVideoTimeHolder.videoPlaybackSpeed
                .setDrawablesRelativeWithIntrinsicBounds(
                    AppCompatResources.getDrawable(
                        this,
                        drawableId
                    )
                )
        }

        @SuppressLint("SetTextI18n")
        binding.bottomVideoTimeHolder.videoPlaybackSpeed.text =
            "${DecimalFormat("#.##").format(speed)}x"
        mExoPlayer?.setPlaybackSpeed(speed)
    }

    private fun initTimeHolder() {
        binding.bottomVideoTimeHolder.videoSeekbar.setOnSeekBarChangeListener(this)
        binding.bottomVideoTimeHolder.videoSeekbar.max = mDuration.toInt()
        binding.bottomVideoTimeHolder.videoDuration.text = mDuration.getFormattedDuration()
        binding.bottomVideoTimeHolder.videoCurrTime.text = mCurrTime.getFormattedDuration()
        applyProperHorizontalInsets(binding.bottomVideoTimeHolder.videoTimeHolder)
        setupTimer()
    }

    private fun setupTimer() {
        runOnUiThread(object : Runnable {
            override fun run() {
                if (mExoPlayer != null && !mIsDragged && mIsPlaying) {
                    mCurrTime = mExoPlayer!!.currentPosition
                    binding.bottomVideoTimeHolder.videoSeekbar.progress = mCurrTime.toInt()
                    binding.bottomVideoTimeHolder.videoCurrTime.text =
                        mCurrTime.getFormattedDuration()
                }

                mTimerHandler.postDelayed(this, UPDATE_INTERVAL_MS)
            }
        })
    }

    private fun doSkip(forward: Boolean) {
        if (mExoPlayer == null) {
            return
        }

        val curr = mExoPlayer!!.currentPosition
        var newPosition =
            if (forward) curr + FAST_FORWARD_VIDEO_MS else curr - FAST_FORWARD_VIDEO_MS
        newPosition = newPosition.coerceIn(0, mExoPlayer!!.duration)
        setPosition(newPosition)
    }

    private fun handleEvent(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mTouchDownX = event.rawX
                mTouchDownY = event.rawY
                mTouchDownTime = System.currentTimeMillis()
                mProgressAtDown = mExoPlayer!!.currentPosition
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                mIgnoreCloseDown = true
            }
            MotionEvent.ACTION_MOVE -> {
                val diffX = event.rawX - mTouchDownX
                val diffY = event.rawY - mTouchDownY

                if (mIsDragged || (Math.abs(diffX) > mDragThreshold && Math.abs(diffX) > Math.abs(
                        diffY
                    )) && binding.videoSurfaceFrame.controller.state.zoom == 1f
                ) {
                    if (!mIsDragged) {
                        arrayOf(
                            binding.bottomVideoTimeHolder.videoCurrTime,
                            binding.bottomVideoTimeHolder.videoSeekbar,
                            binding.bottomVideoTimeHolder.videoDuration,
                        ).forEach {
                            it.animate().alpha(1f).start()
                        }
                    }
                    mIgnoreCloseDown = true
                    mIsDragged = true
                    var percent = ((diffX / mScreenWidth) * 100).toInt()
                    percent = min(100, max(-100, percent))

                    val skipLength = mDuration * (percent.toDouble() / 100)
                    var newProgress = mProgressAtDown + skipLength
                    newProgress = newProgress.coerceIn(0.0, mExoPlayer!!.duration.toDouble())
                    if (org.fossify.gallery.helpers.PerfTrace.legacy) {
                        setPosition(newProgress.toLong())
                        resetPlayWhenReady()
                    } else {
                        mSwipeTarget = newProgress.toLong()
                        binding.bottomVideoTimeHolder.videoSeekbar.progress = mSwipeTarget.toInt()
                        scrubTo(mSwipeTarget)
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                val diffX = mTouchDownX - event.rawX
                val diffY = mTouchDownY - event.rawY

                val downGestureDuration = System.currentTimeMillis() - mTouchDownTime
                if (config.allowDownGesture && !mIgnoreCloseDown && Math.abs(diffY) > Math.abs(diffX) && diffY < -mCloseDownThreshold &&
                    downGestureDuration < MAX_CLOSE_DOWN_GESTURE_DURATION &&
                    binding.videoSurfaceFrame.controller.state.zoom == 1f
                ) {
                    supportFinishAfterTransition()
                }

                mIgnoreCloseDown = false
                if (mIsDragged && mScrubbing) endScrub(mSwipeTarget)
                if (mIsDragged) {
                    if (mIsFullscreen) {
                        arrayOf(
                            binding.bottomVideoTimeHolder.videoCurrTime,
                            binding.bottomVideoTimeHolder.videoSeekbar,
                            binding.bottomVideoTimeHolder.videoDuration,
                        ).forEach {
                            it.animate().alpha(0f).start()
                        }
                    }

                    if (!mIsPlaying) {
                        mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
                        mSeekHold = false
                    }
                }
                mIsDragged = false
            }
        }
    }

    /**
     * fast27: opened from an album grid (not from the photo viewer, which has its own next and previous result), the
     * previous and next buttons step through the album's videos (VideoQueue); dimmed at either end, no wrap around.
     */
    private fun setupQueueButtons() {
        if (intent.getBooleanExtra(SHOW_NEXT_ITEM, false) || intent.getBooleanExtra(SHOW_PREV_ITEM, false)) return
        val index = org.fossify.gallery.helpers.VideoQueue.indexOf(org.fossify.gallery.helpers.VideoPoster.pathOf(intent))
        if (index < 0 || org.fossify.gallery.helpers.VideoQueue.size() < 2) return
        val prev = binding.bottomVideoTimeHolder.videoPrevFile
        val next = binding.bottomVideoTimeHolder.videoNextFile
        val hasPrev = index > 0
        val hasNext = index < org.fossify.gallery.helpers.VideoQueue.size() - 1
        prev.beVisible(); next.beVisible()
        prev.isEnabled = hasPrev; prev.alpha = if (hasPrev) 1f else 0.3f
        next.isEnabled = hasNext; next.alpha = if (hasNext) 1f else 0.3f
        prev.setOnClickListener { openQueued(index - 1) }
        next.setOnClickListener { openQueued(index + 1) }
    }

    private var mOpeningQueued = false
    private var mSeekReleaseAt = 0L
    private var mReleaseTarget = -1L

    private fun openQueued(index: Int) {
        val medium = org.fossify.gallery.helpers.VideoQueue.at(index) ?: return
        if (mOpeningQueued || isFinishing || isDestroyed) return
        mOpeningQueued = true
        saveVideoProgress()
        mExoPlayer?.playWhenReady = false
        org.fossify.gallery.helpers.PerfTrace.mark("queue_open", "index=$index")
        ensureBackgroundThread {
            val uri = try {
                getFinalUriFromPath(medium.path, BuildConfig.APPLICATION_ID)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (uri == null || isFinishing || isDestroyed) {
                    mOpeningQueued = false
                    return@runOnUiThread
                }
                try {
                    Intent(applicationContext, VideoPlayerActivity::class.java).apply {
                        setDataAndType(uri, getUriMimeType(medium.path, uri))
                        putExtra(EXTRA_QUEUE_AUTOPLAY, true)
                        putExtra(EXTRA_KEEP_CONTROLS, !mIsFullscreen)
                        org.fossify.gallery.helpers.VideoPoster.putExtras(this, medium)
                        startActivity(this)
                    }
                    overridePendingTransition(0, 0)
                    finish()
                    overridePendingTransition(0, 0)
                } catch (e: Exception) {
                    mOpeningQueued = false
                }
            }
        }
    }

    private fun handleNextFile() {
        Intent().apply {
            putExtra(GO_TO_NEXT_ITEM, true)
            setResult(RESULT_OK, this)
        }
        finish()
    }

    private fun handlePrevFile() {
        Intent().apply {
            putExtra(GO_TO_PREV_ITEM, true)
            setResult(RESULT_OK, this)
        }
        finish()
    }

    private fun resetPlayWhenReady() {
        mSeekHold = true
        mExoPlayer?.playWhenReady = false
        mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
        mPlayWhenReadyHandler.postDelayed({
            // fast19: a video that was playing keeps playing after the seek; a paused one stays paused
            if (mIsPlaying) {
                mExoPlayer?.playWhenReady = true
            }
            mSeekHold = false
        }, PLAY_WHEN_READY_DRAG_DELAY)
    }

    private fun releaseExoPlayer() {
        mPlayingInBackground = false
        mExoPlayer?.apply {
            BackgroundPlayback.onPlayerReleasing(this)
            stop()
            release()
        }
        mExoPlayer = null
    }

    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
        if (mExoPlayer != null && fromUser) {
            if (mIsDragged && !org.fossify.gallery.helpers.PerfTrace.legacy) {
                scrubTo(progress.toLong())
            } else {
                setPosition(progress.toLong())
                resetPlayWhenReady()
            }
        }
    }

    /**
     * fast27 (owner 11-23-2026: "Seeking with the seek bar also delayed from seek to play"). While a finger drags the seek
     * bar or the video, each step jumps to the nearest key frame (CLOSEST_SYNC): the frame shows at once instead of the
     * decoder working through every frame up to an exact spot on each step. The player stays paused during the drag
     * (one pause, not one per step); on release one EXACT seek lands on the chosen spot and playback resumes at once.
     */
    private fun scrubTo(ms: Long) {
        val player = mExoPlayer ?: return
        if (!mScrubbing) {
            mScrubbing = true
            mReleaseTarget = -1L
            mSeekHold = true
            mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
            player.playWhenReady = false
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        }
        player.seekTo(ms)
        binding.bottomVideoTimeHolder.videoCurrTime.text = ms.getFormattedDuration()
    }

    private fun endScrub(ms: Long) {
        val player = mExoPlayer ?: return
        if (!mScrubbing) return
        mScrubbing = false
        mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
        player.setSeekParameters(SeekParameters.EXACT)
        // fast34 (owner 12-05-2026: "seeking with the seek bar causes a delay after position is set before playing"):
        // the drag already left the player on the key frame nearest the chosen spot, with that frame on screen. When
        // that frame is within a second of the spot, playback resumes from it at once; the old second (exact) seek made
        // the decoder work through every frame from the key frame up to the spot before anything moved.
        mSeekReleaseAt = android.os.SystemClock.uptimeMillis()
        mCurrTime = ms
        if (org.fossify.gallery.helpers.PerfTrace.seekExact) {
            org.fossify.gallery.helpers.PerfTrace.mark("seek_release", "to=$ms exact=forced playing=$mIsPlaying")
            player.seekTo(ms)
            if (mIsPlaying) player.playWhenReady = true
        } else if (player.playbackState == Player.STATE_READY) {
            finishSeekRelease(player, ms)
        } else {
            // the last drag step is still landing on its key frame (a few ms): decide the moment it has
            mReleaseTarget = ms
        }
        mSeekHold = false
    }

    /** fast34: the drag's key frame is on screen. Close enough to the chosen spot = play from it; else one exact seek. */
    private fun finishSeekRelease(player: ExoPlayer, ms: Long) {
        mReleaseTarget = -1L
        val shown = player.currentPosition
        val resumeFromShown = Math.abs(shown - ms) <= SEEK_RELEASE_SYNC_SLACK_MS
        org.fossify.gallery.helpers.PerfTrace.mark("seek_release", "to=$ms shown=$shown exact=${!resumeFromShown} playing=$mIsPlaying")
        if (resumeFromShown) mCurrTime = shown else player.seekTo(ms)
        if (mIsPlaying) player.playWhenReady = true
    }

    override fun onStartTrackingTouch(seekBar: SeekBar?) {
        mIsDragged = true
    }

    override fun onStopTrackingTouch(seekBar: SeekBar?) {
        if (mExoPlayer == null)
            return

        if (mScrubbing) {
            endScrub(seekBar?.progress?.toLong() ?: mExoPlayer!!.currentPosition)
        } else {
            mPlayWhenReadyHandler.removeCallbacksAndMessages(null)
            if (mIsPlaying) {
                mExoPlayer!!.playWhenReady = true
            }
        }

        mSeekHold = false
        mIsDragged = false
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        // fast12: the TextureView latched a video frame in this draw; drop the poster from the next frame on
        if (mFirstFrameRendered && binding.videoSurface.alpha == 1f) hidePosterNextFrame()
    }

    private fun hidePosterNextFrame() {
        if (binding.videoPoster.visibility != View.VISIBLE) return
        binding.videoPoster.post {
            binding.videoPoster.beGone()
            binding.videoPoster.setImageDrawable(null)
        }
    }

    /** fast12: make the TextureView visible in the first draw after its new size has been laid out */
    private fun revealSurfaceAfterLayout() {
        val v = binding.videoSurface
        if (v.alpha == 1f || mRevealPending) return
        mRevealPending = true
        v.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (v.isLayoutRequested) return true
                v.viewTreeObserver.removeOnPreDrawListener(this)
                mRevealPending = false
                v.alpha = 1f
                if (mFirstFrameRendered) hidePosterNextFrame()
                return true
            }
        })
        v.invalidate()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = false

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        org.fossify.gallery.helpers.PerfTrace.mark("player_surface")
        mExoPlayer?.setVideoSurface(Surface(binding.videoSurface.surfaceTexture))
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

    // fast39: the (i) button opens the same properties sheet as the image viewer. The player gets a FileProvider uri
    // (content://<app>.provider/external_files/<path>), so the real path is read from it; never throws.
    private fun showVideoProperties() {
        try {
            val uri = mUri ?: return
            var path: String? = null
            if (uri.scheme == "file") path = uri.path
            if (path == null) {
                val seg = uri.pathSegments
                if (seg.size > 1 && seg[0] == "external_files") {
                    val rest = seg.drop(1).joinToString("/")
                    val ext = java.io.File(android.os.Environment.getExternalStorageDirectory(), rest)
                    path = if (ext.exists()) ext.absolutePath else "/$rest"
                }
            }
            if (path == null) path = try { getRealPathFromURI(uri) } catch (_: Throwable) { null }
            if (path == null || !java.io.File(path).exists()) {
                toast(org.fossify.commons.R.string.unknown_error_occurred)
                return
            }
            org.fossify.commons.dialogs.PropertiesDialog(this, path, false)
        } catch (_: Throwable) {
        }
    }
}
