package com.andsi.airlyrics.media.bluetooth

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothLyricsRoutesTest {
    private val car = "A0:B1:C2:D3:E4:F5"
    private val headphones = "10:20:30:40:50:60"
    private val hiddenAddresses = listOf(null, "", " ", "00:00:00:00:00:00", "02:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")

    private data class Device(val address: String?, val playing: Boolean = true)
    private data class Output(val address: String?, val a2dpSink: Boolean = true)

    private fun active(
        connected: List<Device>,
        allowed: Set<String> = setOf(car),
        otherStates: Map<Device, Int> = emptyMap()
    ) = BluetoothLyricsRoutePolicy.activeAddress(allowed, connected, Device::address, Device::playing) { states ->
        (connected.associateWith { BluetoothProfile.STATE_CONNECTED } + otherStates)
            .filterValues { it in states }.keys.toList()
    }

    private fun matches(outputs: List<Output>, playing: String? = car, expected: String = car) =
        BluetoothLyricsRoutePolicy.matchesOutput(expected, playing, outputs, Output::a2dpSink, Output::address)

    @Test
    fun matchesOnePlayingDeviceFromSeveralSelectionsAndNormalizesCase() {
        assertEquals(car, active(listOf(Device(car.lowercase())), setOf(headphones, car)))
        assertEquals(car, active(listOf(Device(car)), setOf(car.lowercase())))
        assertTrue(matches(listOf(Output(car.lowercase())), expected = car.lowercase()))
    }

    @Test
    fun connectionAloneOrUnselectedPlaybackCannotPublish() {
        assertNull(active(emptyList()))
        assertNull(active(listOf(Device(car, playing = false))))
        assertNull(active(listOf(Device(car)), emptySet()))
        assertNull(active(listOf(Device(headphones))))
    }

    @Test
    fun secondA2dpConnectionBlocksEvenWhenIdleOrAlsoSelected() {
        assertNull(active(listOf(Device(car), Device(headphones, playing = false))))
        assertNull(active(listOf(Device(car), Device(headphones)), setOf(car, headphones)))
        assertNull(active(listOf(Device(car), Device(null))))
    }

    @Test
    fun connectingOrDisconnectingSecondReceiverBlocksEvenWhenTrackStillPointsToTheCar() {
        val connected = listOf(Device(car))
        val second = Device(headphones, playing = false)
        for (state in listOf(BluetoothProfile.STATE_CONNECTING, BluetoothProfile.STATE_DISCONNECTING)) {
            val playing = active(connected, otherStates = mapOf(second to state))
            assertNull(playing)
            assertFalse(matches(listOf(Output(car)), playing))
            assertFalse(matches(listOf(Output(null)), playing))
            assertNull(active(connected, setOf(car, headphones), mapOf(second to state)))
            assertNull(active(connected, otherStates = mapOf(Device(null) to state)))
        }
    }

    @Test
    fun resumesAfterSecondReceiverHasFullyDisconnected() {
        val connected = listOf(Device(car))
        val second = Device(headphones, playing = false)
        assertNull(active(connected, otherStates = mapOf(second to BluetoothProfile.STATE_DISCONNECTING)))
        assertEquals(car, active(connected, otherStates = mapOf(second to BluetoothProfile.STATE_DISCONNECTED)))
    }

    @Test
    fun hiddenOrMalformedProfileIdentityIsNeverSelectable() {
        for (address in hiddenAddresses + listOf("not a MAC", "A0:B1:C2:D3:E4", "XX:XX:XX:XX:E4:F5")) {
            assertNull(active(listOf(Device(address)), setOf(address.orEmpty())))
            assertFalse(matches(listOf(Output(null)), playing = address, expected = address.orEmpty()))
        }
    }

    @Test
    fun legacyOrRedactedTrackAddressRequiresIndependentlyVerifiedA2dpPlayback() {
        for (address in hiddenAddresses) {
            val outputs = listOf(Output(address))
            assertTrue(matches(outputs))
            assertFalse(matches(outputs, playing = null))
            assertFalse(matches(outputs, playing = headphones))
            assertFalse(matches(listOf(Output(address, a2dpSink = false))))
        }
    }

    @Test
    fun rejectsEmptyMixedOrMultipleOutputs() {
        assertFalse(matches(emptyList()))
        assertFalse(matches(listOf(Output(car, a2dpSink = false))))
        assertFalse(matches(listOf(Output(car), Output(headphones))))
        assertFalse(matches(listOf(Output(car), Output(null, a2dpSink = false))))
    }

    @Test
    fun explicitTrackMismatchOrUnknownFormatNeverFallsBackToProfile() {
        assertFalse(matches(listOf(Output(headphones))))
        assertFalse(matches(listOf(Output("XX:XX:XX:XX:E4:F5"))))
        assertFalse(matches(listOf(Output("car"))))
    }

    @Test
    fun staleTrackCannotPublishAfterProfileSwitchedOrDisconnected() {
        assertFalse(matches(listOf(Output(car)), playing = headphones))
        assertFalse(matches(listOf(Output(car)), playing = null))
    }
}
