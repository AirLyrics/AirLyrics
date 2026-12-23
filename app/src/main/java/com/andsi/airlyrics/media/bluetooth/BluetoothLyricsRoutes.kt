package com.andsi.airlyrics.media.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import java.util.Locale

/** Watches the local A2DP source. The caller also checks the routing of its playing AudioTrack. */
@MainThread
internal class BluetoothLyricsRoutes(
    context: Context,
    private val onChanged: () -> Unit
) : AutoCloseable {
    private val app = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val audio = app.getSystemService(AudioManager::class.java)
    private var started = false
    private var listener: BluetoothProfile.ServiceListener? = null
    private var a2dp: BluetoothA2dp? = null

    private val notifyChange = Runnable {
        if (started) onChanged()
    }

    private fun changed() {
        if (!started) return
        main.removeCallbacks(notifyChange)
        main.post(notifyChange)
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = changed()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = changed()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Bluetooth broadcasts can originate from a privileged UID outside system_server.
            // Treat them only as invalidations, never as proof of identity or playback.
            ensureProfile()
            changed()
        }
    }

    fun start() {
        if (adapter == null || !hasPermission(app)) return
        if (!started) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
            }
            started = true
            try {
                ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
                audio?.registerAudioDeviceCallback(devices, main)
            } catch (_: RuntimeException) {
                close()
                return
            }
        }
        ensureProfile()
    }

    @SuppressLint("MissingPermission")
    private fun ensureProfile() {
        val bluetooth = adapter ?: return
        if (!started || listener != null || !hasPermission(app)) return
        if (!runCatching { bluetooth.isEnabled }.getOrDefault(false)) return
        val connection = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                main.post {
                    if (listener !== this || profile != BluetoothProfile.A2DP || proxy !is BluetoothA2dp) {
                        release(proxy)
                    } else {
                        a2dp = proxy
                        changed()
                    }
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                main.post {
                    if (listener === this && profile == BluetoothProfile.A2DP) {
                        disconnect()
                        ensureProfile()
                        changed()
                    }
                }
            }
        }
        listener = connection
        val requested = runCatching {
            bluetooth.getProfileProxy(app, connection, BluetoothProfile.A2DP)
        }.getOrDefault(false)
        if (!requested) listener = null
    }

    @SuppressLint("MissingPermission")
    fun activeAddress(allowed: Set<String>): String? {
        val profile = a2dp ?: return null
        if (!started || allowed.isEmpty() || !hasPermission(app)) return null
        return runCatching {
            BluetoothLyricsRoutePolicy.activeAddress(
                allowed = allowed,
                connected = profile.connectedDevices,
                addressOf = { it.address },
                isPlaying = profile::isA2dpPlaying,
                devicesMatchingStates = profile::getDevicesMatchingConnectionStates
            )
        }.getOrNull()
    }

    fun matchesOutput(address: String, outputs: List<AudioDeviceInfo>): Boolean {
        return runCatching {
            BluetoothLyricsRoutePolicy.matchesOutput(
                expected = address,
                active = activeAddress(setOf(address)),
                outputs = outputs,
                isA2dpSink = { it.isSink && it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP },
                addressOf = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.address else null }
            )
        }.getOrDefault(false)
    }

    private fun release(proxy: BluetoothProfile) {
        runCatching { adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
    }

    private fun disconnect() {
        listener = null
        val proxy = a2dp
        a2dp = null
        proxy?.let(::release)
    }

    override fun close() {
        if (!started) return
        started = false
        main.removeCallbacks(notifyChange)
        runCatching { app.unregisterReceiver(receiver) }
        runCatching { audio?.unregisterAudioDeviceCallback(devices) }
        disconnect()
    }

    companion object {
        fun hasPermission(context: Context): Boolean {
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Manifest.permission.BLUETOOTH_CONNECT
            } else {
                Manifest.permission.BLUETOOTH
            }
            return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }

        @SuppressLint("MissingPermission")
        fun pairedDevices(context: Context): List<Pair<String, String>> {
            if (!hasPermission(context)) return emptyList()
            return runCatching {
                val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
                bluetooth?.bondedDevices.orEmpty().mapNotNull { device ->
                    val address = BluetoothLyricsRoutePolicy.normalize(device.address) ?: return@mapNotNull null
                    val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        runCatching { device.alias }.getOrNull()
                    } else null
                    val name = alias?.takeIf(String::isNotBlank) ?: runCatching { device.name }.getOrNull()
                    address to name?.trim().orEmpty().ifEmpty { "Bluetooth " + address.takeLast(5) }
                }.sortedWith(compareBy({ it.second.lowercase(Locale.ROOT) }, { it.first }))
            }.getOrDefault(emptyList())
        }
    }
}

internal object BluetoothLyricsRoutePolicy {
    private val mac = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
    private val hidden = setOf("00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")

    fun normalize(address: String?): String? =
        address?.trim()?.uppercase(Locale.ROOT)?.takeIf { mac.matches(it) && it !in hidden }

    // AVRCP metadata is shared. Even an idle second A2DP connection makes the recipient ambiguous.
    fun <T> activeAddress(
        allowed: Set<String>,
        connected: List<T>,
        addressOf: (T) -> String?,
        isPlaying: (T) -> Boolean,
        devicesMatchingStates: (IntArray) -> List<T>
    ): String? {
        val device = connected.singleOrNull() ?: return null
        val address = normalize(addressOf(device)) ?: return null
        if (allowed.none { normalize(it) == address } || !isPlaying(device)) return null
        // connectedDevices excludes peers in transition, including a second receiver joining or leaving.
        val changing = devicesMatchingStates(
            intArrayOf(BluetoothProfile.STATE_CONNECTING, BluetoothProfile.STATE_DISCONNECTING)
        )
        return address.takeIf { changing.isEmpty() }
    }

    fun <T> matchesOutput(
        expected: String,
        active: String?,
        outputs: List<T>,
        isA2dpSink: (T) -> Boolean,
        addressOf: (T) -> String?
    ): Boolean {
        val output = outputs.singleOrNull() ?: return false
        val address = normalize(expected) ?: return false
        if (!isA2dpSink(output) || normalize(active) != address) return false
        // API 26-27 expose no output address. Some newer devices redact it. Only the independently
        // verified single playing A2DP device can disambiguate those cases, never a device name.
        val routed = addressOf(output)?.trim()?.uppercase(Locale.ROOT)
        return routed.isNullOrEmpty() || routed in hidden || routed == address
    }
}
