package com.zweb.browser.service

import android.content.Context
import android.content.Intent
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@OptIn(UnstableApi::class)
class MediaPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    private fun isTrustedController(controllerInfo: MediaSession.ControllerInfo): Boolean {
        val pkg = controllerInfo.packageName
        if (pkg == applicationContext.packageName ||
            pkg == "android" ||
            pkg == "com.android.systemui" ||
            pkg == "com.android.bluetooth" ||
            pkg == "com.google.android.bluetooth" ||
            controllerInfo.isTrusted
        ) {
            return true
        }
        return false
    }

    override fun onCreate() {
        super.onCreate()
        val player = SharedPlaybackHolder.getOrCreatePlayer(this)
        mediaSession = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    if (!isTrustedController(controller)) {
                        return MediaSession.ConnectionResult.reject()
                    }
                    return super.onConnect(session, controller)
                }
            })
            .build()
        SharedPlaybackHolder.setOnPlayerChanged { nextPlayer ->
            val session = mediaSession ?: return@setOnPlayerChanged
            if (session.player !== nextPlayer) {
                session.player = nextPlayer
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (isTrustedController(controllerInfo)) mediaSession else null

    override fun onDestroy() {
        SharedPlaybackHolder.setOnPlayerChanged(null)
        mediaSession?.release()
        mediaSession = null
        SharedPlaybackHolder.releaseFallbackIfUnused()
        super.onDestroy()
    }

    companion object {
        fun ensureRunning(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.startService(Intent(appCtx, MediaPlaybackService::class.java))
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, MediaPlaybackService::class.java))
            }
        }
    }
}

object SharedPlaybackHolder {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var player: ExoPlayer? = null

    @Volatile
    private var ownedFallback: ExoPlayer? = null

    @Volatile
    private var listener: ((ExoPlayer) -> Unit)? = null

    fun getOrCreatePlayer(context: Context): ExoPlayer {
        player?.let { return it }
        return ExoPlayer.Builder(context.applicationContext).build().also {
            ownedFallback = it
            player = it
        }
    }

    fun attachPrimaryPlayer(primary: ExoPlayer) {
        val oldFallback = ownedFallback
        ownedFallback = null
        player = primary
        val cb = listener
        if (cb != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cb(primary)
                if (oldFallback != null && oldFallback !== primary) {
                    runCatching { oldFallback.release() }
                }
            } else {
                mainHandler.post {
                    cb(primary)
                    if (oldFallback != null && oldFallback !== primary) {
                        runCatching { oldFallback.release() }
                    }
                }
            }
        } else if (oldFallback != null && oldFallback !== primary) {
            mainHandler.post { runCatching { oldFallback.release() } }
        }
    }

    fun setOnPlayerChanged(cb: ((ExoPlayer) -> Unit)?) {
        listener = cb
    }

    fun releaseFallbackIfUnused() {
        val fb = ownedFallback ?: return
        if (player === fb) {
            player = null
        }
        ownedFallback = null
        runCatching { fb.release() }
    }
}
