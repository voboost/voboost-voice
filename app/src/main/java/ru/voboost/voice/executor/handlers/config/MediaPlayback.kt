package ru.voboost.voice.executor.handlers.config

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Управление музыкой стандартными средствами Android.
 *
 * Медиа-кнопки ([sendKey]) — как кнопки на руле: система доставляет их приложению, которое сейчас играет.
 * Переключение источника ([play]) — как в штатном медиа-центре: подключение к MediaBrowserService плеера
 * и play() (плеер забирает аудиофокус и становится текущим источником); отказал — медиа-кнопка PLAY.
 * Вызывать не из главного потока: [play] ждёт подключения.
 */
class MediaPlayback(private val context: Context) {

    companion object {
        const val TAG = "MediaPlayback"
        private const val CONNECT_TIMEOUT_MS = 3000L
        // Подключение держим немного после команды: часть плееров останавливается при мгновенном отключении
        private const val DISCONNECT_DELAY_MS = 5000L
        private val KEYS = mapOf("next" to KeyEvent.KEYCODE_MEDIA_NEXT,
                                 "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                                 "play" to KeyEvent.KEYCODE_MEDIA_PLAY,
                                 "pause" to KeyEvent.KEYCODE_MEDIA_PAUSE,
                                 "play_pause" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                 "stop" to KeyEvent.KEYCODE_MEDIA_STOP)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** key: next, previous, play, pause, play_pause, stop */
    fun sendKey(key: String?): Boolean {
        val code = KEYS[key] ?: return false.also { Log.e(TAG, "Unknown media key: $key") }
        val time = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0))
        Log.d(TAG, "Media key $key")
        return true
    }

    /** Включить плеер packageName/serviceClass (его MediaBrowserService) */
    fun play(packageName: String, serviceClass: String): Boolean {
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        var browser: MediaBrowser? = null

        val callback = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                try {
                    MediaController(context, browser!!.sessionToken).transportControls.play()
                    result.set(true)
                    Log.i(TAG, "Play $packageName")
                }
                catch (e: Exception) {
                    Log.e(TAG, "Play failed: $packageName", e)
                }
                latch.countDown()
                mainHandler.postDelayed({ browser?.disconnect() }, DISCONNECT_DELAY_MS)
            }

            override fun onConnectionFailed() {
                Log.w(TAG, "Connection refused: $packageName/$serviceClass")
                latch.countDown()
            }
        }

        // MediaBrowser отдаёт колбэки в поток, где создан: главный
        mainHandler.post {
            browser = MediaBrowser(context, ComponentName(packageName, serviceClass), callback, null)
            browser!!.connect()
        }
        if (!latch.await(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            Log.w(TAG, "Connection timeout: $packageName/$serviceClass")
            mainHandler.post { browser?.disconnect() }
        }
        if (result.get()) return true
        // Яндекс Музыка пускает в MediaBrowserService только своих (медиа-центр — системный), нам отказывает.
        // Медиа-кнопки остаются у неё и когда играет телефон (BT-плеер их не забирает): PLAY включает её
        // без открытия на экране. Проверено на машине 2026-10-28.
        Log.i(TAG, "Fallback: media key PLAY for $packageName")
        return sendKey("play")
    }
}
