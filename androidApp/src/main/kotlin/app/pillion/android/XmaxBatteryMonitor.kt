package app.pillion.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import app.pillion.core.xmax.XmaxPhoneBattery

/**
 * Lightweight, permission-free monitor reading live phone battery level and charging state
 * via Android's sticky `ACTION_BATTERY_CHANGED` broadcast.
 */
class XmaxBatteryMonitor(
    context: Context,
    private val onBatteryChanged: (XmaxPhoneBattery?) -> Unit,
) {
    private val appContext = context.applicationContext
    private var receiver: BroadcastReceiver? = null

    fun start() {
        if (receiver != null) return
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val br = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                onBatteryChanged(parseBatteryIntent(intent))
            }
        }
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(br, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(br, filter)
        }
        receiver = br
        onBatteryChanged(parseBatteryIntent(sticky))
    }

    fun stop() {
        val br = receiver ?: return
        receiver = null
        runCatching { appContext.unregisterReceiver(br) }
    }

    companion object {
        /** One-shot read using the sticky battery broadcast (useful for initial preview seed). */
        fun readOnce(context: Context): XmaxPhoneBattery? {
            val sticky = runCatching {
                context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            }.getOrNull()
            return parseBatteryIntent(sticky)
        }

        internal fun parseBatteryIntent(intent: Intent?): XmaxPhoneBattery? {
            if (intent == null) return null
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return null
            val percent = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
            val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                .takeIf { it in 1..1500 }
            return XmaxPhoneBattery(
                percent = percent,
                isCharging = charging,
                temperatureTenthsC = tempTenths,
            )
        }
    }
}
