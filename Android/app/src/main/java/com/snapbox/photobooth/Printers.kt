package com.snapbox.photobooth

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.coroutines.resume

/** A printer the operator can pick in Setup. */
data class PrinterChoice(val key: String, val name: String)

/**
 * Raw bytes to the printer over whichever link is set: a USB bulk endpoint,
 * a Bluetooth serial socket, or port 9100 on the network. No driver and no
 * Android print service in between — the job is already in the printer's own
 * language by the time it gets here.
 */
object Printers {
    private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    class PrintError(message: String) : Exception(message)

    suspend fun send(ctx: Context, s: BoothSettings, bytes: ByteArray) = withContext(Dispatchers.IO) {
        when (s.link) {
            Link.USB -> usb(ctx, s, bytes)
            Link.BLUETOOTH -> bluetooth(ctx, s, bytes)
            Link.WIFI -> wifi(s, bytes)
        }
    }

    fun describe(s: BoothSettings): String = when (s.link) {
        Link.USB -> "USB" + if (s.usbDevice.isNotEmpty()) " ${s.usbDevice}" else ""
        Link.BLUETOOTH -> "BT " + s.btName.ifEmpty { if (s.btAddress.isEmpty()) "NOT SET" else s.btAddress }
        Link.WIFI -> "WIFI ${s.wifiHost}:${s.wifiPort}"
    }

    // MARK: USB

    fun usbKey(d: UsbDevice) = "%04X:%04X".format(d.vendorId, d.productId)

    fun usbDevices(ctx: Context): List<PrinterChoice> {
        val um = ctx.getSystemService(UsbManager::class.java) ?: return emptyList()
        return um.deviceList.values.filter { bulkOut(it) != null }.map { d ->
            val name = runCatching { d.productName }.getOrNull()
                ?: runCatching { d.manufacturerName }.getOrNull() ?: "USB DEVICE"
            PrinterChoice(usbKey(d), name)
        }
    }

    private suspend fun usb(ctx: Context, s: BoothSettings, bytes: ByteArray) {
        val um = ctx.getSystemService(UsbManager::class.java) ?: throw PrintError("USB HOST NOT SUPPORTED")
        val all = um.deviceList.values
        val dev = all.firstOrNull { usbKey(it) == s.usbDevice }
            ?: all.firstOrNull { d -> (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_PRINTER } }
            ?: all.firstOrNull { bulkOut(it) != null }
            ?: throw PrintError("NO USB PRINTER — CHECK THE OTG CABLE")

        if (!um.hasPermission(dev) && !askUsb(ctx, um, dev)) throw PrintError("USB ACCESS REFUSED")
        val (intf, ep) = bulkOut(dev) ?: throw PrintError("USB DEVICE HAS NO PRINTER PORT")
        val conn = um.openDevice(dev) ?: throw PrintError("COULD NOT OPEN USB PRINTER")
        try {
            if (!conn.claimInterface(intf, true)) throw PrintError("USB PRINTER IS BUSY")
            var off = 0
            while (off < bytes.size) {
                val n = minOf(16 * 1024, bytes.size - off)
                val sent = conn.bulkTransfer(ep, bytes, off, n, 15_000)
                if (sent <= 0) throw PrintError("USB WRITE FAILED")
                off += sent
            }
        } finally {
            runCatching { conn.releaseInterface(intf) }
            conn.close()
        }
    }

    /** The printer-class interface if there is one, otherwise any with a bulk OUT endpoint. */
    private fun bulkOut(d: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
        val interfaces = (0 until d.interfaceCount).map { d.getInterface(it) }
            .sortedByDescending { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
        for (intf in interfaces) for (e in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(e)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT) return intf to ep
        }
        return null
    }

    private suspend fun askUsb(ctx: Context, um: UsbManager, dev: UsbDevice): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val action = "${ctx.packageName}.USB_PERMISSION"
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        if (i.action != action) return
                        runCatching { ctx.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
                ContextCompat.registerReceiver(ctx, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val pi = PendingIntent.getBroadcast(ctx, 0, Intent(action).setPackage(ctx.packageName), flags)
                um.requestPermission(dev, pi)
                cont.invokeOnCancellation { runCatching { ctx.unregisterReceiver(receiver) } }
            }
        }

    // MARK: Bluetooth

    fun hasBluetoothPermission(ctx: Context) = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Paired devices only: pairing a printer is done once, in Android's own Bluetooth settings. */
    @SuppressLint("MissingPermission")
    fun bondedDevices(ctx: Context): List<PrinterChoice> {
        if (!hasBluetoothPermission(ctx)) return emptyList()
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return runCatching {
            adapter.bondedDevices.map { PrinterChoice(it.address, it.name ?: it.address) }
                .sortedByDescending { looksLikePrinter(it.name) }
        }.getOrDefault(emptyList())
    }

    private fun looksLikePrinter(name: String) =
        listOf("VOZY", "U9", "PRINT", "LABEL", "POS", "XP-", "TSC").any { name.uppercase().contains(it) }

    @SuppressLint("MissingPermission")
    private suspend fun bluetooth(ctx: Context, s: BoothSettings, bytes: ByteArray) {
        if (!hasBluetoothPermission(ctx)) throw PrintError("BLUETOOTH PERMISSION NEEDED")
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: throw PrintError("NO BLUETOOTH")
        if (!adapter.isEnabled) throw PrintError("BLUETOOTH IS OFF")
        if (s.btAddress.isEmpty()) throw PrintError("NO BLUETOOTH PRINTER CHOSEN IN SETUP")
        val dev = adapter.getRemoteDevice(s.btAddress)
        runCatching { adapter.cancelDiscovery() }

        val socket = connect(dev)
        try {
            val out = socket.outputStream
            var off = 0
            while (off < bytes.size) {
                val n = minOf(4096, bytes.size - off)
                out.write(bytes, off, n)
                off += n
            }
            out.flush()
            // The socket returns before the radio has emptied its buffer, and
            // closing early cuts the bottom off the label. Classic SPP to a
            // label printer manages roughly 20 KB/s.
            delay((bytes.size / 20L).coerceIn(1500L, 15_000L))
        } finally {
            runCatching { socket.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connect(dev: BluetoothDevice): BluetoothSocket {
        val attempts: List<() -> BluetoothSocket> = listOf(
            { dev.createRfcommSocketToServiceRecord(SPP) },
            { dev.createInsecureRfcommSocketToServiceRecord(SPP) },
            // Some cheap modules only answer on channel 1 and never publish an SDP record.
            { dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(dev, 1) as BluetoothSocket },
        )
        var last: Exception? = null
        for (make in attempts) {
            try {
                val sock = make()
                sock.connect()
                return sock
            } catch (e: Exception) {
                last = e
            }
        }
        throw PrintError("BLUETOOTH PRINTER NOT ANSWERING" + (last?.message?.let { " ($it)" } ?: ""))
    }

    // MARK: Wi-Fi

    private suspend fun wifi(s: BoothSettings, bytes: ByteArray) {
        if (s.wifiHost.isBlank()) throw PrintError("NO PRINTER ADDRESS IN SETUP")
        try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(s.wifiHost.trim(), s.wifiPort), 5000)
                sock.soTimeout = 15_000
                val out = sock.getOutputStream()
                out.write(bytes)
                out.flush()
                delay(500)
            }
        } catch (e: java.io.IOException) {
            throw PrintError("NETWORK PRINTER ${s.wifiHost}:${s.wifiPort} NOT ANSWERING")
        }
    }
}
