package com.allulator.core

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log

/**
 * Sends a report to a DualSense on the cable. Android's own driver holds the controller and brings its buttons to every game, and that is to
 * stay so. There are two ways:
 *
 * - past the driver, as a request to the whole device. Linux lets an app do that, and whether the controller listens to it is found out by
 *   asking it for its firmware's version the same way;
 * - else the driver is sent away for the moment that the report takes, and comes back at once. The controller is gone and back for the games
 *   too, so this is for what is told once and stays: how the triggers feel.
 */
internal class DualSenseCable private constructor(private val usb: UsbDeviceConnection, private val hid: UsbInterface) : AutoCloseable {
    /** It takes reports without the driver noticing, as many as there are. */
    val quiet: Boolean by lazy {
        val answer = ByteArray(DualSenseReport.FIRMWARE_SIZE)
        val n = usb.controlTransfer(TO_DEVICE or UsbConstants.USB_DIR_IN, GET_REPORT, FEATURE or DualSenseReport.FIRMWARE_ID, hid.id, answer, answer.size, WAIT_MS)
        (n > 1 && answer[0].toInt() == DualSenseReport.FIRMWARE_ID).also { Log.i(TAG, "past the driver: $it ($n)") }
    }

    /** @return whether the controller took it */
    fun send(report: ByteArray): Boolean = quiet && past(report) || instead(report)

    /** Only without the driver noticing. */
    fun past(report: ByteArray): Boolean = usb.controlTransfer(TO_DEVICE, SET_REPORT, OUTPUT or DualSenseReport.ID, hid.id, report, report.size, WAIT_MS) == report.size

    private fun instead(report: ByteArray): Boolean {
        val out = (0 until hid.endpointCount).map(hid::getEndpoint).firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return false
        if (!usb.claimInterface(hid, true)) return false
        // Android calls its driver back when the interface is let go
        return try { usb.bulkTransfer(out, report, report.size, WAIT_MS) == report.size } finally { usb.releaseInterface(hid) }.also { Log.i(TAG, "instead of the driver: $it") }
    }

    override fun close() = usb.close()

    companion object {
        private const val TAG = "PadFeel"
        private const val WAIT_MS = 200
        // From the HID specification: a request of the class, here to the device and not to its interface
        private const val TO_DEVICE = 0x20
        private const val GET_REPORT = 0x01
        private const val SET_REPORT = 0x09
        private const val OUTPUT = 0x0200
        private const val FEATURE = 0x0300

        fun find(manager: UsbManager): UsbDevice? = manager.deviceList.values.firstOrNull { PlayStation.feels(it.vendorId, it.productId) }

        /** The person has allowed it before. */
        fun open(manager: UsbManager, device: UsbDevice): DualSenseCable? {
            val hid = (0 until device.interfaceCount).map(device::getInterface).firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID } ?: return null
            return manager.openDevice(device)?.let { DualSenseCable(it, hid) }
        }
    }
}
