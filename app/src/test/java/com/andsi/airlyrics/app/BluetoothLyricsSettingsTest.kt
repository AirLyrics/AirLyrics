package com.andsi.airlyrics.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.widget.TextView
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.settings.store.BluetoothLyricsStore
import com.andsi.airlyrics.testutil.awaitUiCondition
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BluetoothLyricsSettingsTest {
    private val connect = Manifest.permission.BLUETOOTH_CONNECT
    private val car = "A0:B1:C2:D3:E4:F5"
    private val headset = "10:20:30:40:50:60"

    @Test
    fun disabledByDefaultAndRequestsOnlyConnectAfterExplicitPermissionClick() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(connect)
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            activity.pair(car to "Car")
            activity.openSystemSettings()
            assertFalse(activity.toggle().isChecked)
            assertFalse(BluetoothLyricsStore.isEnabled(activity))
            assertNull(activity.label(R.string.ui_bluetooth_allow))
            assertTrue(activity.boxes().isEmpty())

            activity.toggle().performClick()
            assertTrue(BluetoothLyricsStore.isEnabled(activity))
            assertTrue(activity.boxes().isEmpty())
            assertNull(shadowOf(activity).lastRequestedPermission)
            activity.respondToPermission(granted = false)
            assertNotNull(activity.label(R.string.ui_bluetooth_allow))
            assertTrue(activity.boxes().isEmpty())
            assertTrue(BluetoothLyricsStore.selectedDevices(activity).isEmpty())
        }
    }

    @Test
    fun grantShowsOptionsImmediatelyAndResumeRefreshesPairingsAndPermission() {
        val permissions = shadowOf(RuntimeEnvironment.getApplication())
        permissions.denyPermissions(connect)
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            activity.pair()
            activity.openSystemSettings()
            activity.toggle().performClick()
            activity.respondToPermission(granted = true)
            awaitUiCondition { activity.label(R.string.ui_bluetooth_no_devices) != null }
            assertNull(activity.label(R.string.ui_bluetooth_allow))

            controller.pause()
            activity.pair(car to "Audio", headset to "Audio")
            controller.resume()
            awaitUiCondition { activity.boxes().size == 2 }
            assertEquals(2, activity.boxes().map { it.text.toString() }.distinct().size)
            activity.boxes().single { it.text.endsWith(car.takeLast(5)) }.performClick()
            assertEquals(setOf(car), BluetoothLyricsStore.selectedDevices(activity))

            controller.pause()
            permissions.denyPermissions(connect)
            controller.resume()
            awaitUiCondition { activity.label(R.string.ui_bluetooth_allow) != null }
            assertTrue(activity.boxes().isEmpty())
        }
    }

    @Test
    fun individualChoicesSurviveRecreationAndDisablingNotifiesRunningObservers() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(connect)
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            activity.pair(car to "Car", headset to "Headset")
            activity.openSystemSettings()
            activity.toggle().performClick()
            assertNull(activity.label(R.string.ui_bluetooth_allow))
            assertEquals(2, activity.boxes().size)
            assertTrue(activity.boxes().none { it.isChecked })
            activity.box("Car").performClick()
            activity.box("Headset").performClick()
            assertEquals(setOf(car, headset), BluetoothLyricsStore.selectedDevices(activity))
            activity.box("Headset").performClick()
            assertEquals(setOf(car), BluetoothLyricsStore.selectedDevices(activity))

            controller.recreate()
            val restored = controller.get()
            restored.openSystemSettings()
            assertTrue(restored.toggle().isChecked)
            assertTrue(restored.box("Car").isChecked)
            assertFalse(restored.box("Headset").isChecked)

            val states = mutableListOf<Boolean>()
            BluetoothLyricsStore.observe { states += BluetoothLyricsStore.isEnabled(restored) }.use {
                restored.toggle().performClick()
                assertFalse(BluetoothLyricsStore.isEnabled(restored))
                assertTrue(restored.boxes().isEmpty())
                assertNull(restored.label(R.string.ui_bluetooth_devices))
                assertEquals(listOf(false), states)
            }
            restored.toggle().performClick()
            assertTrue(restored.box("Car").isChecked)
            assertFalse(restored.box("Headset").isChecked)
            assertEquals(listOf(false), states)
        }
    }

    private fun MainActivity.openSystemSettings() {
        graph.viewModel.selectPage(Page.SETTINGS)
        graph.viewModel.openSettingsSubPage(SettingsSubPage.SYSTEM)
        awaitUiCondition { label(R.string.ui_bluetooth_lyrics) is SwitchCompat }
    }

    private fun MainActivity.label(resource: Int): TextView? =
        descendants(window.decorView).filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.text.toString() == getString(resource) }

    private fun MainActivity.toggle() = label(R.string.ui_bluetooth_lyrics) as SwitchCompat

    private fun MainActivity.boxes() =
        descendants(window.decorView).filterIsInstance<AppCompatCheckBox>().filter { it.isShown }

    private fun MainActivity.box(name: String) = boxes().single { it.text.toString() == name }

    private fun MainActivity.pair(vararg devices: Pair<String, String>) {
        val adapter = requireNotNull(getSystemService(BluetoothManager::class.java)?.adapter)
        val bluetooth = shadowOf(adapter)
        bluetooth.setState(BluetoothAdapter.STATE_ON)
        bluetooth.setBondedDevices(devices.map { (address, name) ->
            adapter.getRemoteDevice(address).also { shadowOf(it).setName(name) }
        }.toSet())
    }

    @Suppress("DEPRECATION")
    private fun MainActivity.respondToPermission(granted: Boolean) {
        requireNotNull(label(R.string.ui_bluetooth_allow)).performClick()
        val request = requireNotNull(shadowOf(this).lastRequestedPermission)
        assertEquals(listOf(connect), request.requestedPermissions.toList())
        if (granted) shadowOf(application).grantPermissions(connect)
        val result = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(result))
    }
}
