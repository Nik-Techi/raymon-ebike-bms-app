package dev.t3chi.raymonbms

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.UUID

@SuppressLint("MissingPermission", "SetJavaScriptEnabled")
class MainActivity : Activity() {

    companion object {
        private const val REQ_PERMISSIONS = 1001
        private const val REQ_ENABLE_BT = 1002
        private const val PREFS_NAME = "raymon_jbd_bms_prefs"
        private const val KEY_SAVED_MAC = "saved_mac"
        private const val KEY_SAVED_NAME = "saved_name"
        private const val KEY_AUTO_CONNECT = "auto_connect"

        // Standard JBD / Xiaoxiang BLE UART Service & Characteristics
        private val UUID_JBD_SERVICE = UUID.fromString("0000ff00-0000-1000-8000-00805f9b34fb")
        private val UUID_JBD_RX_NOTIFY = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
        private val UUID_JBD_TX_WRITE = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

        // Fallback HM-10 / JDY BLE UART Service & Characteristic
        private val UUID_HM10_SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val UUID_HM10_CHAR = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")

        // Client Characteristic Configuration Descriptor
        private val UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private lateinit var webView: WebView
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null

    private var isScanning = false
    private var isConnectingOrConnected = false
    private var currentTargetMac: String = ""
    private var currentTargetName: String = ""
    private var pendingAfterPerm: (() -> Unit)? = null

    private val txChunkQueue = ArrayDeque<ByteArray>()
    private var txPumpRunning = false

    private val stopScanRunnable = Runnable {
        stopBleScanInternal(notifyTimeout = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = btManager?.adapter

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            overScrollMode = WebView.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                textZoom = 100
            }
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    notifyBridgeReady()
                }
            }
            addJavascriptInterface(NativeBleBridge(), "NativeBle")
        }

        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")
    }

    private fun prefs() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun notifyBridgeReady() {
        val p = prefs()
        val obj = JSONObject().apply {
            put("savedMac", p.getString(KEY_SAVED_MAC, "") ?: "")
            put("savedName", p.getString(KEY_SAVED_NAME, "") ?: "")
            put("autoConnect", p.getBoolean(KEY_AUTO_CONNECT, true))
            put("btEnabled", bluetoothAdapter?.isEnabled == true)
        }
        evalJs("window.onNativeBridgeReady && window.onNativeBridgeReady($obj);")
    }

    private fun evalJs(script: String) {
        mainHandler.post {
            if (!isDestroyed && ::webView.isInitialized) {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun emitBleStatus(state: String, message: String, mac: String = currentTargetMac, name: String = currentTargetName) {
        val obj = JSONObject().apply {
            put("state", state)
            put("message", message)
            put("mac", mac)
            put("deviceName", name)
        }
        evalJs("window.onNativeBleStatus && window.onNativeBleStatus($obj);")
    }

    private fun requiredBlePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    private fun hasBlePermissions(): Boolean {
        return requiredBlePermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun ensureReadyForBle(action: () -> Unit) {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            emitBleStatus("ERROR", "Kein Bluetooth-Adapter auf diesem Gerät verfügbar")
            return
        }
        if (!hasBlePermissions()) {
            pendingAfterPerm = action
            requestPermissions(requiredBlePermissions(), REQ_PERMISSIONS)
            return
        }
        if (!adapter.isEnabled) {
            pendingAfterPerm = action
            try {
                startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT)
            } catch (_: Exception) {
                emitBleStatus("ERROR", "Bitte Bluetooth in den Schnelleinstellungen aktivieren")
            }
            return
        }
        action()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                val next = pendingAfterPerm
                pendingAfterPerm = null
                if (next != null) ensureReadyForBle(next)
            } else {
                pendingAfterPerm = null
                emitBleStatus("PERMISSION_DENIED", "Bluetooth-Berechtigung wird für die Akku-Verbindung benötigt")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ENABLE_BT) {
            if (bluetoothAdapter?.isEnabled == true) {
                val next = pendingAfterPerm
                pendingAfterPerm = null
                next?.invoke()
            } else {
                pendingAfterPerm = null
                emitBleStatus("BT_OFF", "Bluetooth ist ausgeschaltet")
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val res = result ?: return
            val dev = res.device ?: return
            val address = dev.address ?: return
            val rawName = try { dev.name ?: res.scanRecord?.deviceName ?: "" } catch (_: Exception) { "" }
            val rssi = res.rssi

            val serviceUuids = res.scanRecord?.serviceUuids?.map { it.uuid.toString().lowercase() } ?: emptyList()
            val serviceDataUuids = res.scanRecord?.serviceData?.keys?.map { it.uuid.toString().lowercase() } ?: emptyList()
            val allUuids = serviceUuids + serviceDataUuids
            val nameUpper = rawName.uppercase()
            val savedMac = prefs().getString(KEY_SAVED_MAC, "") ?: ""

            val jbdNamePrefixes = listOf(
                "JBD", "BMS", "YAMAHA", "XIAOXIANG", "OVERKILL", "LLT",
                "SP10", "SP12", "SP13", "SP14", "SP15", "SP16", "SP17",
                "SP20", "SP22", "SP24", "DP04", "AP20", "AP21", "UP16"
            )

            val isJbdBms = address.equals(savedMac, ignoreCase = true) ||
                allUuids.any { it.contains("0000ff00") || it.contains("0000ffe0") } ||
                jbdNamePrefixes.any { nameUpper.contains(it) }

            // Strictly filter out all non-JBD Bluetooth devices
            if (!isJbdBms) return

            val displayName = when {
                address.equals(savedMac, ignoreCase = true) && !(prefs().getString(KEY_SAVED_NAME, "").isNullOrBlank()) ->
                    prefs().getString(KEY_SAVED_NAME, rawName) ?: rawName
                rawName.isNotBlank() -> rawName
                else -> "JBD Smart BMS"
            }

            val devJson = JSONObject().apply {
                put("address", address)
                put("name", displayName)
                put("rawName", rawName)
                put("rssi", rssi)
                put("isBmsCandidate", true)
                put("isSaved", address.equals(savedMac, ignoreCase = true))
            }
            evalJs("window.onNativeBleDeviceFound && window.onNativeBleDeviceFound($devJson);")
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning = false
            emitBleStatus("ERROR", "BLE Scan-Fehler (Code $errorCode)")
        }
    }

    private fun startBleScanInternal() {
        val adapter = bluetoothAdapter ?: return
        if (isScanning) stopBleScanInternal(notifyTimeout = false)

        bleScanner = adapter.bluetoothLeScanner
        val scanner = bleScanner
        if (scanner == null) {
            emitBleStatus("ERROR", "Bluetooth LE Scanner nicht bereit")
            return
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(null, settings, scanCallback)
            isScanning = true
            emitBleStatus("SCANNING", "Suche nach Akkus in Reichweite...")
            mainHandler.removeCallbacks(stopScanRunnable)
            mainHandler.postDelayed(stopScanRunnable, 15000L)
        } catch (e: Exception) {
            isScanning = false
            emitBleStatus("ERROR", "Scan konnte nicht gestartet werden: ${e.message}")
        }
    }

    private fun stopBleScanInternal(notifyTimeout: Boolean = false) {
        mainHandler.removeCallbacks(stopScanRunnable)
        if (isScanning) {
            try {
                bleScanner?.stopScan(scanCallback)
            } catch (_: Exception) {}
            isScanning = false
            if (notifyTimeout && !isConnectingOrConnected) {
                emitBleStatus("SCAN_STOPPED", "Suche abgeschlossen")
            }
        }
    }

    private fun connectToDeviceInternal(mac: String, preferredName: String = "") {
        stopBleScanInternal(notifyTimeout = false)
        disconnectGattOnly()

        val adapter = bluetoothAdapter ?: return
        val device = try {
            adapter.getRemoteDevice(mac.uppercase())
        } catch (_: Exception) {
            emitBleStatus("ERROR", "Ungültige Bluetooth-Adresse: $mac")
            return
        }

        currentTargetMac = device.address
        val devName = try { device.name } catch (_: Exception) { null }
        currentTargetName = when {
            preferredName.isNotBlank() -> preferredName
            !devName.isNullOrBlank() -> devName
            else -> prefs().getString(KEY_SAVED_NAME, "Yamaha Akku") ?: "Yamaha Akku"
        }

        isConnectingOrConnected = true
        emitBleStatus("CONNECTING", "Verbinde mit $currentTargetName...", currentTargetMac, currentTargetName)

        try {
            bluetoothGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(this, false, gattCallback)
            }
        } catch (e: Exception) {
            isConnectingOrConnected = false
            emitBleStatus("ERROR", "Verbindung fehlgeschlagen: ${e.message}")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        private var readySentForSession = false

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                readySentForSession = false
                emitBleStatus("DISCOVERING", "Initialisiere BMS-Telemetrie...", currentTargetMac, currentTargetName)
                mainHandler.postDelayed({
                    try {
                        gatt.discoverServices()
                    } catch (_: Exception) {}
                }, 160L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnectingOrConnected = false
                txChunkQueue.clear()
                txCharacteristic = null
                rxCharacteristic = null
                try { gatt.close() } catch (_: Exception) {}
                if (bluetoothGatt === gatt) bluetoothGatt = null
                emitBleStatus("DISCONNECTED", "Verbindung getrennt", currentTargetMac, currentTargetName)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                emitBleStatus("ERROR", "GATT Service-Fehler ($status)")
                disconnectInternal()
                return
            }

            var rxChar: BluetoothGattCharacteristic? = null
            var txChar: BluetoothGattCharacteristic? = null

            val jbdService = gatt.getService(UUID_JBD_SERVICE)
            if (jbdService != null) {
                rxChar = jbdService.getCharacteristic(UUID_JBD_RX_NOTIFY)
                txChar = jbdService.getCharacteristic(UUID_JBD_TX_WRITE) ?: rxChar
            } else {
                val hmService = gatt.getService(UUID_HM10_SERVICE)
                if (hmService != null) {
                    rxChar = hmService.getCharacteristic(UUID_HM10_CHAR)
                    txChar = rxChar
                }
            }

            if (rxChar == null || txChar == null) {
                emitBleStatus("ERROR", "Kein kompatibles JBD-BMS auf diesem Gerät gefunden")
                disconnectInternal()
                return
            }

            rxCharacteristic = rxChar
            txCharacteristic = txChar

            gatt.setCharacteristicNotification(rxChar, true)
            val cccd = rxChar.getDescriptor(UUID_CCCD)
            if (cccd != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(cccd)
                }
                // Fallback if a clone BLE chip doesn't fire onDescriptorWrite
                mainHandler.postDelayed({
                    if (isConnectingOrConnected && rxCharacteristic != null) {
                        markConnectionReady()
                    }
                }, 420L)
            } else {
                markConnectionReady()
            }
        }

        private fun markConnectionReady() {
            if (readySentForSession) return
            readySentForSession = true

            // Persist battery for future Auto-Connect!
            prefs().edit()
                .putString(KEY_SAVED_MAC, currentTargetMac)
                .putString(KEY_SAVED_NAME, currentTargetName)
                .putBoolean(KEY_AUTO_CONNECT, true)
                .apply()

            emitBleStatus("CONNECTED", "Verbunden mit $currentTargetName", currentTargetMac, currentTargetName)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == UUID_CCCD) {
                readySentForSession = false
                markConnectionReady()
            }
        }

        // Android 13+ callback
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            forwardRxBytes(value)
        }

        // Android 8 - 12 callback
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                forwardRxBytes(bytes)
            }
        }
    }

    private fun forwardRxBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02X", b))
        }
        val hex = sb.toString()
        evalJs("window.onNativeBleRxHex && window.onNativeBleRxHex('$hex');")
    }

    private fun enqueueHexWrite(hexString: String) {
        val clean = hexString.replace("\\s+".toRegex(), "")
        if (clean.length < 2 || clean.length % 2 != 0) return

        val allBytes = ByteArray(clean.length / 2)
        for (i in allBytes.indices) {
            allBytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }

        // Split into 20-byte BLE UART frames so standard MTU=23 BMS modules never truncate frames
        var offset = 0
        while (offset < allBytes.size) {
            val end = minOf(offset + 20, allBytes.size)
            txChunkQueue.addLast(allBytes.copyOfRange(offset, end))
            offset = end
        }
        pumpTxQueue()
    }

    private fun pumpTxQueue() {
        if (txPumpRunning) return
        val chunk = txChunkQueue.pollFirst() ?: return
        val gatt = bluetoothGatt ?: run { txChunkQueue.clear(); return }
        val txChar = txCharacteristic ?: run { txChunkQueue.clear(); return }

        txPumpRunning = true
        try {
            val props = txChar.properties
            val writeType = if ((props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(txChar, chunk, writeType)
            } else {
                @Suppress("DEPRECATION")
                txChar.writeType = writeType
                @Suppress("DEPRECATION")
                txChar.value = chunk
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(txChar)
            }
        } catch (_: Exception) {}

        mainHandler.postDelayed({
            txPumpRunning = false
            if (txChunkQueue.isNotEmpty()) {
                pumpTxQueue()
            }
        }, 35L)
    }

    private fun disconnectGattOnly() {
        isConnectingOrConnected = false
        txChunkQueue.clear()
        txPumpRunning = false
        txCharacteristic = null
        rxCharacteristic = null
        bluetoothGatt?.let { g ->
            try { g.disconnect() } catch (_: Exception) {}
            try { g.close() } catch (_: Exception) {}
        }
        bluetoothGatt = null
    }

    private fun disconnectInternal() {
        stopBleScanInternal(notifyTimeout = false)
        disconnectGattOnly()
        emitBleStatus("DISCONNECTED", "Getrennt", currentTargetMac, currentTargetName)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        webView.evaluateJavascript("(window.handleAndroidBack && window.handleAndroidBack()) ? 'HANDLED' : 'EXIT'") { res ->
            if (res == null || !res.contains("HANDLED")) {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    override fun onDestroy() {
        stopBleScanInternal(notifyTimeout = false)
        disconnectGattOnly()
        super.onDestroy()
    }

    inner class NativeBleBridge {
        @JavascriptInterface
        fun isNativeAndroid(): Boolean = true

        @JavascriptInterface
        fun getSavedDeviceJson(): String {
            val p = prefs()
            return JSONObject().apply {
                put("savedMac", p.getString(KEY_SAVED_MAC, "") ?: "")
                put("savedName", p.getString(KEY_SAVED_NAME, "") ?: "")
                put("autoConnect", p.getBoolean(KEY_AUTO_CONNECT, true))
                put("btEnabled", bluetoothAdapter?.isEnabled == true)
            }.toString()
        }

        @JavascriptInterface
        fun setAutoConnect(enabled: Boolean) {
            prefs().edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()
        }

        @JavascriptInterface
        fun forgetSavedDevice() {
            prefs().edit()
                .remove(KEY_SAVED_MAC)
                .remove(KEY_SAVED_NAME)
                .putBoolean(KEY_AUTO_CONNECT, false)
                .apply()
        }

        @JavascriptInterface
        fun saveDeviceName(name: String) {
            if (name.isNotBlank()) {
                currentTargetName = name.trim()
                prefs().edit().putString(KEY_SAVED_NAME, currentTargetName).apply()
            }
        }

        @JavascriptInterface
        fun startScan() {
            mainHandler.post {
                ensureReadyForBle { startBleScanInternal() }
            }
        }

        @JavascriptInterface
        fun stopScan() {
            mainHandler.post { stopBleScanInternal(notifyTimeout = false) }
        }

        @JavascriptInterface
        fun connectDevice(macAddress: String, deviceName: String) {
            mainHandler.post {
                ensureReadyForBle {
                    connectToDeviceInternal(macAddress.trim(), deviceName.trim())
                }
            }
        }

        @JavascriptInterface
        fun disconnect() {
            mainHandler.post { disconnectInternal() }
        }

        @JavascriptInterface
        fun sendHex(hexString: String) {
            mainHandler.post { enqueueHexWrite(hexString) }
        }
    }
}
