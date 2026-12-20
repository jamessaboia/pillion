package app.pillion.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import app.pillion.MainActivity
import app.pillion.R
import app.pillion.core.CastMode
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.XmaxAutoStopPolicy
import java.util.Collections

/**
 * Shows a Heads-Up 1-tap notification with a firm jacket-friendly double-tap haptic signature
 * (`320 ms` + `160 ms` pause + `450 ms` at full amplitude 255) and a synchronized cockpit-ready
 * chime (respecting phone silent/vibrate/DND mode, with 30 s burst debounce) when the bonded
 * Yamaha XMAX 300 CCU connects over Bluetooth while the Cockpit is idle.
 */
class XmaxBluetoothPromptReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        if (CaptureService.mode.value != CastMode.NONE) return
        val appContext = context.applicationContext
        val settings = AndroidSettingsStore(appContext)
        if (!settings.btPromptEnabled()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val deviceName = runCatching { device?.name }.getOrNull().orEmpty()
        if (!isYamahaCcuDeviceName(deviceName)) return

        val nowMs = System.currentTimeMillis()
        if (!tryClaimPromptSlot(appContext, nowMs)) {
            Log.d(TAG, "bt-prompt: suppressed burst for $deviceName within ${XmaxAutoStopPolicy.BT_PROMPT_DEBOUNCE_MS / 1000}s window")
            return
        }

        Log.i(TAG, "bt-prompt: Yamaha CCU connected ($deviceName) while idle -> showing 1-tap launch prompt")
        showPromptNotification(appContext, forceFreshAlert = false)
    }

    private fun showPromptNotification(context: Context, forceFreshAlert: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val strings = AppStrings.current()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            LEGACY_CHANNEL_IDS.forEach { legacyId ->
                runCatching { nm.deleteNotificationChannel(legacyId) }
            }
            // Keep channel sound & vibration off so we deliver the chime via MediaPlayer and
            // full-amplitude 255 waveform vibration via VibratorManager directly (Samsung One UI
            // silently drops raw WAV channel sounds and softens channel vibration patterns).
            val channel = NotificationChannel(
                CHANNEL_ID,
                strings.notifBtPromptChannelName,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }

        if (forceFreshAlert) {
            runCatching { nm.cancel(NOTIF_ID) }
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_AUTO_START_COCKPIT, true)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val contentPi = PendingIntent.getActivity(context, NOTIF_ID, launchIntent, piFlags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
                .setPriority(Notification.PRIORITY_HIGH)
        }

        val action = Notification.Action.Builder(
            null,
            strings.notifBtPromptAction,
            contentPi,
        ).build()

        val notification = builder
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(strings.notifBtPromptTitle)
            .setContentText(strings.notifBtPromptBody)
            .setContentIntent(contentPi)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action)
            .setOnlyAlertOnce(!forceFreshAlert)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIF_ID, notification)
        playJacketHaptic(context, nm)
        playCockpitChime(context, nm)
    }

    private fun playJacketHaptic(context: Context, nm: NotificationManager) {
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            if (audio?.ringerMode == AudioManager.RINGER_MODE_SILENT) return
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) return

            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            if (vibrator == null || !vibrator.hasVibrator()) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = VibrationEffect.createWaveform(
                    JACKET_HAPTIC_TIMINGS_MS,
                    JACKET_HAPTIC_AMPLITUDES,
                    -1,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val attrs = VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_NOTIFICATION)
                        .build()
                    vibrator.vibrate(effect, attrs)
                } else {
                    vibrator.vibrate(effect)
                }
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(JACKET_HAPTIC_TIMINGS_MS, -1)
            }
        }.onFailure {
            Log.w(TAG, "bt-prompt: haptic playback skipped (${it.message})")
        }
    }

    private fun playCockpitChime(context: Context, nm: NotificationManager) {
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) return

            val afd = context.resources.openRawResourceFd(R.raw.xmax_ready_chime) ?: return
            val player = MediaPlayer()
            activePlayers.add(player)
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                player.setOnCompletionListener { mp ->
                    activePlayers.remove(mp)
                    runCatching { mp.release() }
                }
                player.setOnErrorListener { mp, _, _ ->
                    activePlayers.remove(mp)
                    runCatching { mp.release() }
                    true
                }
                player.prepare()
                player.start()
            } catch (t: Throwable) {
                activePlayers.remove(player)
                runCatching { afd.close() }
                runCatching { player.release() }
                throw t
            }
        }.onFailure {
            Log.w(TAG, "bt-prompt: chime playback skipped (${it.message})")
        }
    }

    companion object {
        private const val TAG = "Pillion"
        private val LEGACY_CHANNEL_IDS = listOf(
            "xmax_bt_prompt",
            "xmax_bt_prompt_v2",
            "xmax_bt_prompt_v3",
            "xmax_bt_prompt_v4",
        )
        private const val CHANNEL_ID = "xmax_bt_prompt_v5"
        private const val NOTIF_ID = 1201
        private const val PREFS_NAME = "pillion.settings"
        private const val KEY_LAST_PROMPT_MS = "bt_prompt_last_shown_ms"
        /** Firm jacket-friendly double pulse (`320 ms` + `160 ms` gap + `450 ms`) at max amplitude 255. */
        private val JACKET_HAPTIC_TIMINGS_MS = longArrayOf(0L, 320L, 160L, 450L)
        private val JACKET_HAPTIC_AMPLITUDES = intArrayOf(0, 255, 0, 255)
        private val activePlayers: MutableSet<MediaPlayer> = Collections.synchronizedSet(mutableSetOf())

        /** Triggers a live preview of the 1-tap notification (Heads-Up + chime + full-amplitude haptic). */
        fun showTestPrompt(context: Context): Boolean {
            val appContext = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            XmaxBluetoothPromptReceiver().showPromptNotification(appContext, forceFreshAlert = true)
            return true
        }

        private val debounceLock = Any()
        @Volatile private var lastPromptAtMsMemory: Long = 0L

        /**
         * Atomically checks and records the 30 s debounce slot across both in-memory broadcasts
         * and process restarts (via SharedPreferences) so Yamaha's multi-profile handshake triggers
         * at most one chime + haptic notification.
         */
        private fun tryClaimPromptSlot(context: Context, nowMs: Long): Boolean = synchronized(debounceLock) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val persisted = prefs.getLong(KEY_LAST_PROMPT_MS, 0L)
            val effectiveLast = maxOf(lastPromptAtMsMemory, persisted)
            if (XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs, effectiveLast)) {
                return false
            }
            lastPromptAtMsMemory = nowMs
            prefs.edit().putLong(KEY_LAST_PROMPT_MS, nowMs).apply()
            true
        }

        /** Mirrors `RfcommByteChannel`'s bonded Yamaha CCU filter (`YCCU*` / `*CCU*`). */
        fun isYamahaCcuDeviceName(name: String?): Boolean {
            if (name.isNullOrBlank()) return false
            return name.startsWith("YCCU") || name.contains("CCU")
        }

        /** Dismisses any lingering 1-tap connect prompt once the Cockpit session starts. */
        fun dismiss(context: Context) {
            runCatching {
                context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
            }
        }
    }
}
