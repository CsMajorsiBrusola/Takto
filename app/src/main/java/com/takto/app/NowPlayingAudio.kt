package com.takto.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi

internal class NowPlayingAudio(
    private val context: Context,
    private val output: ImageButton,
    private val routeName: TextView,
    private val volume: SeekBar,
) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }
    private val routes = if (Build.VERSION.SDK_INT >= 30) Routes(context, ::refresh) else null
    private var active = false

    init {
        output.setOnClickListener {
            val shown = Build.VERSION.SDK_INT >= 34 && runCatching {
                MediaRouter2.getInstance(context).showSystemOutputSwitcher()
            }.getOrDefault(false)
            if (!shown) {
                Toast.makeText(context, R.string.now_output_unavailable, Toast.LENGTH_SHORT).show()
                runCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
            }
        }
        initTouchVolume()
        volume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = refresh()
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && !manager.isVolumeFixed) runCatching {
                    manager.setStreamVolume(AudioManager.STREAM_MUSIC, progress + minimum(), 0)
                }
            }
        })
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initTouchVolume() {
        volume.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            false
        }
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (value) {
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
            manager.registerAudioDeviceCallback(devices, handler)
            if (Build.VERSION.SDK_INT >= 30) routes?.start()
            refresh()
        } else {
            context.contentResolver.unregisterContentObserver(observer)
            manager.unregisterAudioDeviceCallback(devices)
            if (Build.VERSION.SDK_INT >= 30) routes?.stop()
        }
    }

    private fun minimum() = if (Build.VERSION.SDK_INT >= 28) manager.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0

    fun refresh() {
        if (!active) return
        val min = minimum()
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volume.max = (max - min).coerceAtLeast(0)
        volume.progress = (manager.getStreamVolume(AudioManager.STREAM_MUSIC) - min).coerceAtLeast(0)
        volume.isEnabled = !manager.isVolumeFixed && max > min
        val route = if (Build.VERSION.SDK_INT >= 30) routes?.selected() else null
        val title = route?.name ?: context.getText(R.string.now_audio_output)
        if (routeName.text != title) routeName.text = title
        val icon = if (Build.VERSION.SDK_INT >= 34) when (route?.type) {
            MediaRoute2Info.TYPE_WIRED_HEADPHONES, MediaRoute2Info.TYPE_WIRED_HEADSET -> R.drawable.ic_home_headphones
            MediaRoute2Info.TYPE_USB_DEVICE, MediaRoute2Info.TYPE_USB_HEADSET, MediaRoute2Info.TYPE_USB_ACCESSORY ->
                R.drawable.now_route_usb
            MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> R.drawable.now_route_phone
            MediaRoute2Info.TYPE_HDMI, MediaRoute2Info.TYPE_REMOTE_SPEAKER ->
                R.drawable.now_route_speaker
            MediaRoute2Info.TYPE_BLUETOOTH_A2DP, MediaRoute2Info.TYPE_BLE_HEADSET -> R.drawable.now_route_bluetooth
            else -> R.drawable.ic_player_sound
        } else R.drawable.ic_player_sound
        if (output.tag != icon) {
            output.setImageResource(icon)
            output.tag = icon
        }
        output.contentDescription = if (route == null) title else
            context.getString(R.string.now_audio_output) + " · " + title
    }

    @RequiresApi(30)
    private class Routes(context: Context, onChanged: () -> Unit) {
        data class Selected(val name: CharSequence, val type: Int?)
        private val router = MediaRouter2.getInstance(context)
        private val executor = context.mainExecutor
        private val callback = object : MediaRouter2.ControllerCallback() {
            override fun onControllerUpdated(controller: MediaRouter2.RoutingController) = onChanged()
        }
        fun selected(): Selected? = router.systemController.selectedRoutes.singleOrNull()?.let {
            Selected(it.name, if (Build.VERSION.SDK_INT >= 34) it.type else null)
        }
        fun start() = router.registerControllerCallback(executor, callback)
        fun stop() = router.unregisterControllerCallback(callback)
    }
}
