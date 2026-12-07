package co.ke.pharmatrack.hardware

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import co.ke.pharmatrack.domain.printing.PrinterReplies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

enum class PrinterKind { Bluetooth, Network, Usb }

/** Where receipts go. address: MAC (Bluetooth), host (network) or "vendorId:productId" (USB). */
@Serializable
data class PrinterTarget(val kind: PrinterKind, val address: String, val port: Int = 0, val label: String)

data class PrinterChoice(val target: PrinterTarget, val recommended: Boolean, val needsUsbPermission: Boolean)

data class InputDeviceInfo(val id: Int, val name: String, val vendorId: Int, val productId: Int, val likelyScanner: Boolean)

/** A printer problem in words a cashier can act on. */
class PrinterError(val code: String, message: String) : Exception(message)

/**
 * Printer transports (port of apps/mobile/modules/pt-hardware). All I/O runs
 * on one thread so a status poll never interleaves with a print. Bluetooth
 * sockets stay open between prints; TCP and USB connect per job.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Hardware(private val context: Context) {
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val btSockets = ConcurrentHashMap<String, BluetoothSocket>()

    private fun adapter(): BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun bluetoothState(): Pair<Boolean, Boolean> = adapter().let { (it != null) to (it?.isEnabled == true) }

    /** Paired Bluetooth printers and attached USB printers, recommended first (no discovery: pair in Android settings). */
    @SuppressLint("MissingPermission")
    fun findPrinters(): List<PrinterChoice> {
        val bt = try {
            adapter()?.bondedDevices.orEmpty().mapNotNull { d ->
                val major = runCatching { d.bluetoothClass?.majorDeviceClass }.getOrNull()
                val name = runCatching { d.name }.getOrNull() ?: d.address
                val printer = major == BluetoothClass.Device.Major.IMAGING || PRINTER_NAME.containsMatchIn(name)
                val builtIn = name.equals("InnerPrinter", ignoreCase = true)
                if (major == BluetoothClass.Device.Major.PERIPHERAL && !printer) return@mapNotNull null // a keyboard/scanner
                PrinterChoice(PrinterTarget(PrinterKind.Bluetooth, d.address, 0, if (builtIn) "Built-in printer" else "$name (Bluetooth)"), printer || builtIn, false)
            }
        } catch (e: SecurityException) {
            throw PrinterError("permission", "Allow “Nearby devices” for PharmaTrack to find Bluetooth printers.")
        }
        val usb = usbManager().deviceList.values.filter { d -> (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_PRINTER } }
            .map { d -> PrinterChoice(PrinterTarget(PrinterKind.Usb, "${d.vendorId}:${d.productId}", 0, "${d.productName ?: d.deviceName} (USB)"), true, !usbManager().hasPermission(d)) }
        return (bt + usb).sortedByDescending { it.recommended }
    }

    suspend fun send(t: PrinterTarget, bytes: ByteArray) = withContext(io) {
        try {
            when (t.kind) {
                PrinterKind.Bluetooth -> btWrite(t.address, bytes)
                PrinterKind.Network -> tcpSend(t.address, t.port, bytes)
                PrinterKind.Usb -> usbSend(t.address, bytes)
            }
        } catch (e: PrinterError) {
            throw e
        } catch (e: Exception) {
            throw PrinterError("device", friendly(t.kind, e))
        }
    }

    /** Never throws: unreachable printers come back as reachable=false. */
    suspend fun status(t: PrinterTarget): PrinterReplies = withContext(io) {
        try {
            when (t.kind) {
                PrinterKind.Bluetooth -> btStatus(t.address)
                PrinterKind.Network -> tcpStatus(t.address, t.port)
                PrinterKind.Usb -> usbStatus(t.address)
            }
        } catch (e: Exception) {
            PrinterReplies(false, error = e.message ?: "The printer didn't answer")
        }
    }

    fun disconnect(address: String) { btSockets.remove(address)?.let { runCatching { it.close() } } }

    // ── Bluetooth SPP ────────────────────────────────────────────────────────
    @SuppressLint("MissingPermission")
    private fun btConnect(address: String): BluetoothSocket {
        btSockets[address]?.let { if (it.isConnected) return it else runCatching { it.close() } }
        val a = adapter() ?: throw PrinterError("device", "This device has no Bluetooth")
        if (!a.isEnabled) throw PrinterError("device", "Bluetooth is off — switch it on")
        val device = try { a.getRemoteDevice(address) } catch (e: IllegalArgumentException) { throw PrinterError("device", "Invalid printer address") }
        try {
            runCatching { a.cancelDiscovery() }
            val socket = try {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
            } catch (first: IOException) {
                device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() } // cheap printers: insecure RFCOMM only
            }
            btSockets[address] = socket
            return socket
        } catch (e: SecurityException) {
            throw PrinterError("permission", "Allow the Nearby devices (Bluetooth) permission to use the printer")
        }
    }

    private fun btWrite(address: String, bytes: ByteArray) {
        try {
            writeChunked(btConnect(address).outputStream, bytes)
        } catch (e: IOException) {
            disconnect(address) // stale socket after a power cycle: reconnect once
            writeChunked(btConnect(address).outputStream, bytes)
        }
    }

    private fun btStatus(address: String): PrinterReplies {
        val socket = try { btConnect(address) } catch (e: IOException) {
            btSockets.remove(address)
            return PrinterReplies(false, error = "Can't connect — is the printer switched on and in range?")
        }
        return try { askStatus(socket.outputStream, socket.inputStream) } catch (e: IOException) {
            disconnect(address)
            PrinterReplies(false, error = "The printer stopped responding")
        }
    }

    // ── Network (raw TCP 9100) ───────────────────────────────────────────────
    private fun tcpSend(host: String, port: Int, bytes: ByteArray) = Socket().use { s ->
        s.connect(InetSocketAddress(host, if (port > 0) port else 9100), 2500)
        writeChunked(s.getOutputStream(), bytes)
    }

    private fun tcpStatus(host: String, port: Int): PrinterReplies = Socket().use { s ->
        try { s.connect(InetSocketAddress(host, if (port > 0) port else 9100), 2500) } catch (e: IOException) {
            return PrinterReplies(false, error = "Can't reach $host — check the IP address and that this device is on the same network")
        }
        askStatus(s.getOutputStream(), s.getInputStream())
    }

    // ── USB host ─────────────────────────────────────────────────────────────
    private fun usbManager() = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private fun findUsb(address: String): UsbDevice? {
        val (vid, pid) = address.split(":").let { it.getOrNull(0)?.toIntOrNull() to it.getOrNull(1)?.toIntOrNull() }
        return usbManager().deviceList.values.firstOrNull { it.vendorId == vid && it.productId == pid }
    }

    /** Ask Android for access to a USB printer (once per plug-in). Times out after 60 s. */
    suspend fun requestUsbPermission(address: String): Boolean {
        val mgr = usbManager()
        val device = findUsb(address) ?: throw PrinterError("device", "That USB printer isn't plugged in")
        if (mgr.hasPermission(device)) return true
        val action = "${context.packageName}.PT_USB_PERMISSION"
        return withTimeoutOrNull(60_000) {
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent) {
                        if (intent.action != action) return
                        runCatching { context.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
                else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, IntentFilter(action))
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                mgr.requestPermission(device, PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags))
            }
        } ?: false
    }

    private class UsbLink(val conn: UsbDeviceConnection, val intf: UsbInterface, val out: UsbEndpoint, val input: UsbEndpoint?) {
        fun write(bytes: ByteArray) {
            var off = 0
            while (off < bytes.size) {
                val n = conn.bulkTransfer(out, bytes, off, minOf(4096, bytes.size - off), 5000)
                if (n < 0) throw IOException("USB write failed")
                off += n // advance by what was actually sent (the Expo module skipped bytes on a partial write)
            }
        }
        fun close() { runCatching { conn.releaseInterface(intf) }; conn.close() }
    }

    private fun usbOpen(address: String): UsbLink {
        val mgr = usbManager()
        val device = findUsb(address) ?: throw PrinterError("device", "The USB printer isn't plugged in")
        if (!mgr.hasPermission(device)) throw PrinterError("permission", "Allow PharmaTrack to use the USB printer (Settings → Printer & scanner → Connect)")
        val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }.sortedByDescending { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
        for (intf in interfaces) {
            var out: UsbEndpoint? = null
            var input: UsbEndpoint? = null
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_OUT && out == null) out = ep
                if (ep.direction == UsbConstants.USB_DIR_IN && input == null) input = ep
            }
            if (out != null) {
                val conn = mgr.openDevice(device) ?: throw PrinterError("device", "Couldn't open the USB printer")
                if (!conn.claimInterface(intf, true)) { conn.close(); throw PrinterError("device", "The USB printer is busy") }
                return UsbLink(conn, intf, out, input)
            }
        }
        throw PrinterError("device", "That USB device isn't a printer we can drive")
    }

    private fun usbSend(address: String, bytes: ByteArray) { val l = usbOpen(address); try { l.write(bytes) } finally { l.close() } }

    private fun usbStatus(address: String): PrinterReplies {
        val link = usbOpen(address)
        try {
            val input = link.input ?: return PrinterReplies(true)
            fun ask(n: Int): Int? {
                link.write(byteArrayOf(0x10, 0x04, n.toByte()))
                val buf = ByteArray(64)
                val got = link.conn.bulkTransfer(input, buf, buf.size, 600)
                return if (got > 0) buf[got - 1].toInt() and 0xFF else null
            }
            val printer = ask(1) ?: return PrinterReplies(true)
            return PrinterReplies(true, printer, ask(2), ask(4))
        } finally { link.close() }
    }

    // ── Shared ───────────────────────────────────────────────────────────────
    /** DLE EOT 1, 2, 4; stop early when the printer doesn't answer (many cheap ones don't). */
    private fun askStatus(out: OutputStream, input: InputStream): PrinterReplies {
        runCatching { while (input.available() > 0) input.read() }
        fun ask(n: Int): Int? { out.write(byteArrayOf(0x10, 0x04, n.toByte())); out.flush(); return readByte(input, 700) }
        val printer = ask(1) ?: return PrinterReplies(true)
        return PrinterReplies(true, printer, ask(2), ask(4))
    }

    private fun readByte(input: InputStream, timeoutMs: Long): Int? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val available = try { input.available() } catch (e: IOException) { return null }
            if (available > 0) {
                var last = -1
                while (input.available() > 0) last = input.read()
                return if (last >= 0) last else null
            }
            Thread.sleep(20)
        }
        return null
    }

    /** 512-byte chunks with a 15 ms pause: cheap printers have tiny buffers. */
    private fun writeChunked(out: OutputStream, bytes: ByteArray) {
        var off = 0
        while (off < bytes.size) {
            val len = minOf(512, bytes.size - off)
            out.write(bytes, off, len); out.flush(); off += len
            if (off < bytes.size) Thread.sleep(15)
        }
    }

    private fun friendly(kind: PrinterKind, e: Exception) = when (kind) {
        PrinterKind.Bluetooth -> "Can't reach the Bluetooth printer — is it switched on, paired and in range? (${e.message ?: "connection failed"})"
        PrinterKind.Network -> "Can't reach the network printer — check its IP address and the Wi-Fi. (${e.message ?: "connection failed"})"
        PrinterKind.Usb -> "The USB printer didn't respond — check the cable. (${e.message ?: "write failed"})"
    }

    // ── Scanners (HID keyboards) ─────────────────────────────────────────────
    fun inputDevices(): List<InputDeviceInfo> = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
        .filter { d -> !d.isVirtual && (d.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD && (Build.VERSION.SDK_INT < 29 || d.isExternal) }
        .map { d -> InputDeviceInfo(d.id, d.name, d.vendorId, d.productId, SCANNER_NAME.containsMatchIn(d.name) || d.keyboardType == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC) }

    /** Keyboard-like devices plugged in or paired now; updates as they come and go. */
    fun observeInputDevices(): Flow<List<InputDeviceInfo>> = callbackFlow {
        val im = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        val l = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) { trySend(inputDevices()) }
            override fun onInputDeviceRemoved(id: Int) { trySend(inputDevices()) }
            override fun onInputDeviceChanged(id: Int) { trySend(inputDevices()) }
        }
        trySend(inputDevices())
        im.registerInputDeviceListener(l, Handler(Looper.getMainLooper()))
        awaitClose { im.unregisterInputDeviceListener(l) }
    }

    /** The scanner to show: a likely scanner, else the first keyboard (many call themselves "Keyboard"). */
    fun pickScanner(list: List<InputDeviceInfo>) = list.firstOrNull { it.likelyScanner } ?: list.firstOrNull()

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val PRINTER_NAME = Regex("print|pos|xp-|rpp|mtp|innerprinter|thermal", RegexOption.IGNORE_CASE)
        private val SCANNER_NAME = Regex("scan|barcode|netum|eyoyo|honeywell|symcode|zebra|datalogic|inateck|syble|newland|zkt", RegexOption.IGNORE_CASE)

        /** "192.168.1.100" + "9100" → a network target, or the error to show. */
        fun parseNetworkTarget(host: String, port: String): Result<PrinterTarget> {
            val h = host.trim()
            if (h.isEmpty() || !Regex("^([0-9]{1,3}(\\.[0-9]{1,3}){3}|[A-Za-z0-9.-]+)$").matches(h)) return Result.failure(IllegalArgumentException("Enter the printer's IP address, e.g. 192.168.1.100"))
            if (Regex("^[0-9.]+$").matches(h) && h.split(".").any { (it.toIntOrNull() ?: 999) > 255 }) return Result.failure(IllegalArgumentException("That IP address isn't valid"))
            val p = if (port.isBlank()) 9100 else port.trim().toIntOrNull()
            if (p == null || p !in 1..65535) return Result.failure(IllegalArgumentException("The port is a number, usually 9100"))
            return Result.success(PrinterTarget(PrinterKind.Network, h, p, "$h (Network)"))
        }
    }
}
