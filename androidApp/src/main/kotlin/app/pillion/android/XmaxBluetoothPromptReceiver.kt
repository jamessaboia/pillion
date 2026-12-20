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
import android.os.Build
import android.util.Log
import app.pillion.MainActivity
import app.pillion.core.CastMode
import app.pillion.core.i18n.AppStrings

/**
 * Shows a gentle 1-tap notification when the bonded Yamaha XMAX 300 CCU connects over Bluetooth
 * while the Cockpit is idle, letting the rider start XMAX Ride quickly before putting on gloves.
 */
class XmaxBluetoothPromptReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        if (CaptureService.mode.value != CastMode.NONE) return
        val settings = AndroidSettingsStore(context.applicationContext)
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

        Log.i(TAG, "bt-prompt: Yamaha CCU connected ($deviceName) while idle -> showing 1-tap launch prompt")
        showPromptNotification(context.applicationContext)
    }

    private fun showPromptNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val strings = AppStrings.current()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                strings.notifBtPromptChannelName,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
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
            .addAction(action)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIF_ID, notification)
    }

    companion object {
        private const val TAG = "Pillion"
        private const val CHANNEL_ID = "xmax_bt_prompt"
        private const val NOTIF_ID = 1201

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
