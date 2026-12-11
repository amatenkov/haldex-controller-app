package com.haldex.controller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "haldex_prefs"
        private const val KEY_LAST_ADDR = "last_ble_addr"
        private const val KEY_LAST_NAME = "last_ble_name"
    }

    private val cccdUuid: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val ffe1Uuid: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
    private val nusServiceUuid: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val nusRxUuid: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val nusTxUuid: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")

    private val mainHandler = Handler(Looper.getMainLooper())
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var isScanning = false
    private var activeScanCallback: ScanCallback? = null

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null

    @Volatile
    private var isConnected = false
    @Volatile
    private var isConnecting = false
    private var isUiVisible = false
    private var manualDisconnect = false

    private val rxLock = Any()
    private val rxBuffer = StringBuilder()

    private val writeLock = Any()
    private val writeQueue = ArrayDeque<ByteArray>()
    private var isWriting = false

    private var isFaultBlocked = false
    private var currentMode = 0

    private var currentScreenIndex = 0
    private val totalScreens = 5
    private val screenTitles = arrayOf(
        "1/5 ГРАФИК ТОКА",
        "2/5 КОЛЁСА КРУПНО",
        "3/5 CAN ТЕЛЕМЕТРИЯ",
        "4/5 ДИАГНОСТИКА",
        "5/5 НАСТРОЙКА AWD"
    )

    private val autoReconnectRunnable = Runnable {
        startAutoConnectScan()
    }

    private val connectTimeoutRunnable = Runnable {
        if (isConnecting && !isConnected) {
            isConnecting = false
            disconnect(userInitiated = false)
            scheduleAutoReconnect(2000L)
        }
    }

    private lateinit var tvStatus: TextView
    private lateinit var tvTitleView: TextView
    private lateinit var btnPrevScreen: Button
    private lateinit var btnNextScreen: Button
    private lateinit var carouselContainer: FrameLayout

    private lateinit var graphView: GraphView
    private lateinit var pageWheels: View
    private lateinit var pageTelemetry: View
    private lateinit var pageDiagnostic: View
    private lateinit var pageAwdSetup: View

    private lateinit var tvFl: TextView
    private lateinit var tvFr: TextView
    private lateinit var tvRl: TextView
    private lateinit var tvRr: TextView
    private lateinit var tvWheelSlip: TextView

    private lateinit var tvCanSpeed: TextView
    private lateinit var tvCanRpm: TextView
    private lateinit var tvCanGas: TextView
    private lateinit var tvCanSteer: TextView
    private lateinit var tvCanBrake: TextView
    private lateinit var tvCanPwm: TextView

    private lateinit var tvDiagHydr: TextView
    private lateinit var tvDiagCan: TextView
    private lateinit var tvDiagOil: TextView
    private lateinit var tvDiagPump: TextView
    private lateinit var tvDiagCut: TextView
    private lateinit var tvDiagCurrent: TextView

    private lateinit var tvAwdLockValue: TextView
    private lateinit var tvAwdPressure: TextView
    private lateinit var tvAwdAmps: TextView

    private lateinit var btnEco: Button
    private lateinit var btnAuto: Button
    private lateinit var btnAwd: Button
    private lateinit var btnMinus: Button
    private lateinit var btnPlus: Button
    private lateinit var btnPump: Button
    private lateinit var btnBench: Button
    private lateinit var btnKill: Button
    private lateinit var btnReset: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        val btManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = btManager?.adapter

        tvStatus = findViewById(R.id.tvStatus)
        tvTitleView = findViewById(R.id.tvScreenTitle)
        btnPrevScreen = findViewById(R.id.btnPrevScreen)
        btnNextScreen = findViewById(R.id.btnNextScreen)
        carouselContainer = findViewById(R.id.carouselContainer)

        graphView = findViewById(R.id.graphView)
        pageWheels = findViewById(R.id.pageWheels)
        pageTelemetry = findViewById(R.id.pageTelemetry)
        pageDiagnostic = findViewById(R.id.pageDiagnostic)
        pageAwdSetup = findViewById(R.id.pageAwdSetup)

        tvFl = findViewById(R.id.tvFl)
        tvFr = findViewById(R.id.tvFr)
        tvRl = findViewById(R.id.tvRl)
        tvRr = findViewById(R.id.tvRr)
        tvWheelSlip = findViewById(R.id.tvWheelSlip)

        tvCanSpeed = findViewById(R.id.tvCanSpeed)
        tvCanRpm = findViewById(R.id.tvCanRpm)
        tvCanGas = findViewById(R.id.tvCanGas)
        tvCanSteer = findViewById(R.id.tvCanSteer)
        tvCanBrake = findViewById(R.id.tvCanBrake)
        tvCanPwm = findViewById(R.id.tvCanPwm)

        tvDiagHydr = findViewById(R.id.tvDiagHydr)
        tvDiagCan = findViewById(R.id.tvDiagCan)
        tvDiagOil = findViewById(R.id.tvDiagOil)
        tvDiagPump = findViewById(R.id.tvDiagPump)
        tvDiagCut = findViewById(R.id.tvDiagCut)
        tvDiagCurrent = findViewById(R.id.tvDiagCurrent)

        tvAwdLockValue = findViewById(R.id.tvAwdLockValue)
        tvAwdPressure = findViewById(R.id.tvAwdPressure)
        tvAwdAmps = findViewById(R.id.tvAwdAmps)

        btnEco = findViewById(R.id.btnEco)
        btnAuto = findViewById(R.id.btnAuto)
        btnAwd = findViewById(R.id.btnAwd)
        btnMinus = findViewById(R.id.btnMinus)
        btnPlus = findViewById(R.id.btnPlus)
        btnPump = findViewById(R.id.btnPump)
        btnBench = findViewById(R.id.btnBench)
        btnKill = findViewById(R.id.btnKill)
        btnReset = findViewById(R.id.btnReset)

        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            manualDisconnect = false
            cancelAutoReconnect()
            checkPermissionsAndShowDevicePicker()
        }

        btnPrevScreen.setOnClickListener { switchScreen((currentScreenIndex - 1 + totalScreens) % totalScreens) }
        btnNextScreen.setOnClickListener { switchScreen((currentScreenIndex + 1) % totalScreens) }

        setupSwipeDetector()

        btnEco.setOnClickListener { sendCommand("E") }
        btnAuto.setOnClickListener {
            if (isFaultBlocked) {
                Toast.makeText(this, "Сначала сбросьте аварию!", Toast.LENGTH_SHORT).show()
            } else {
                sendCommand("A")
            }
        }
        btnAwd.setOnClickListener { sendCommand("W") }

        btnMinus.setOnClickListener {
            if (currentMode != 2) sendCommand("W")
            sendCommand("-")
        }
        btnPlus.setOnClickListener {
            if (currentMode != 2) sendCommand("W")
            sendCommand("+")
        }

        btnPump.setOnClickListener { sendCommand("P") }
        btnBench.setOnClickListener { sendCommand("B") }
        btnKill.setOnClickListener { sendCommand("K") }
        btnReset.setOnClickListener { sendCommand("R") }
    }

    override fun onStart() {
        super.onStart()
        isUiVisible = true
        if (!isConnected && !isConnecting && !manualDisconnect) {
            scheduleAutoReconnect(300L)
        }
    }

    override fun onStop() {
        super.onStop()
        isUiVisible = false
        cancelAutoReconnect()
    }

    private fun switchScreen(index: Int) {
        currentScreenIndex = index
        tvTitleView.text = screenTitles[currentScreenIndex]

        graphView.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageWheels.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageTelemetry.visibility = if (index == 2) View.VISIBLE else View.GONE
        pageDiagnostic.visibility = if (index == 3) View.VISIBLE else View.GONE
        pageAwdSetup.visibility = if (index == 4) View.VISIBLE else View.GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeDetector() {
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val diffX = e2.x - e1.x
                if (abs(diffX) > 80 && abs(velocityX) > 100) {
                    if (diffX < 0) {
                        switchScreen((currentScreenIndex + 1) % totalScreens)
                    } else {
                        switchScreen((currentScreenIndex - 1 + totalScreens) % totalScreens)
                    }
                    return true
                }
                return false
            }
        })

        carouselContainer.setOnTouchListener { v, event ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    private fun requiredBlePermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            listOf(
                android.Manifest.permission.BLUETOOTH,
                android.Manifest.permission.BLUETOOTH_ADMIN,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }

    private fun hasBlePermissions(): Boolean {
        return requiredBlePermissions().all {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun checkPermissionsAndShowDevicePicker() {
        val needed = requiredBlePermissions().filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
        } else {
            showBleDeviceScannerDialog()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            showBleDeviceScannerDialog()
        } else {
            Toast.makeText(this, "Разрешите доступ к Bluetooth!", Toast.LENGTH_SHORT).show()
        }
    }

    // =============================================================
    // АВТОПОДКЛЮЧЕНИЕ К ПОСЛЕДНЕМУ СОХРАНЁННОМУ МОДУЛЮ
    // =============================================================
    private fun scheduleAutoReconnect(delayMs: Long) {
        if (!isUiVisible || manualDisconnect || isConnected || isConnecting) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastAddr = prefs.getString(KEY_LAST_ADDR, null) ?: return

        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled || !hasBlePermissions()) return

        mainHandler.removeCallbacks(autoReconnectRunnable)
        mainHandler.postDelayed(autoReconnectRunnable, delayMs)

        val lastName = prefs.getString(KEY_LAST_NAME, lastAddr)
        runOnUiThread {
            if (!isConnected && !isConnecting) {
                tvStatus.text = "Поиск $lastName..."
                tvStatus.setTextColor(Color.parseColor("#FFD600"))
            }
        }
    }

    private fun cancelAutoReconnect() {
        mainHandler.removeCallbacks(autoReconnectRunnable)
        stopBleScan()
    }

    @SuppressLint("MissingPermission")
    private fun startAutoConnectScan() {
        if (!isUiVisible || manualDisconnect || isConnected || isConnecting) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasBlePermissions()) return

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastAddr = prefs.getString(KEY_LAST_ADDR, null) ?: return
        val lastName = prefs.getString(KEY_LAST_NAME, lastAddr) ?: lastAddr

        stopBleScan()
        bleScanner = adapter.bluetoothLeScanner
        if (bleScanner == null) return

        var found = false
        val scanCb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (found || isConnected || isConnecting || manualDisconnect) return
                val dev = result.device ?: return
                if (dev.address.equals(lastAddr, ignoreCase = true)) {
                    found = true
                    stopBleScan()
                    runOnUiThread {
                        connectToBleDevice(dev)
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                isScanning = false
                activeScanCallback = null
                scheduleAutoReconnect(4000L)
            }
        }

        activeScanCallback = scanCb
        isScanning = true
        runOnUiThread {
            if (!isConnected && !isConnecting) {
                tvStatus.text = "Автопоиск $lastName..."
                tvStatus.setTextColor(Color.parseColor("#FFD600"))
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        bleScanner?.startScan(null, settings, scanCb)

        // Скан идёт 3.5 сек, затем короткая пауза 1.5 сек и повтор, если авто ещё не заведено
        mainHandler.postDelayed({
            if (isScanning && activeScanCallback === scanCb) {
                stopBleScan()
                if (!isConnected && !isConnecting && !manualDisconnect && isUiVisible) {
                    scheduleAutoReconnect(1500L)
                }
            }
        }, 3500L)
    }

    // =============================================================
    // РУЧНОЙ ВЫБОР УСТРОЙСТВА (КНОПКА "СВЯЗЬ")
    // =============================================================
    @SuppressLint("MissingPermission")
    private fun showBleDeviceScannerDialog() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Включите Bluetooth на телефоне!", Toast.LENGTH_LONG).show()
            return
        }

        val foundDevices = mutableListOf<BluetoothDevice>()
        val seenAddresses = HashSet<String>()
        val displayItems = mutableListOf<String>()
        val listAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayItems)

        adapter.bondedDevices?.forEach { dev ->
            if (seenAddresses.add(dev.address)) {
                foundDevices.add(dev)
                displayItems.add("${dev.name ?: "BLE Device"} [Сопр.]\n${dev.address}")
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("Поиск BLE (Haldex_BT)...")
            .setAdapter(listAdapter) { _, which ->
                stopBleScan()
                connectToBleDevice(foundDevices[which])
            }
            .setNegativeButton("Отмена") { _, _ ->
                stopBleScan()
                if (!isConnected && !isConnecting && !manualDisconnect) {
                    scheduleAutoReconnect(1000L)
                }
            }
            .setOnDismissListener { stopBleScan() }

        if (isConnected || isConnecting) {
            builder.setNeutralButton("Отключиться") { _, _ ->
                stopBleScan()
                disconnect(userInitiated = true)
            }
        }

        builder.create().show()

        bleScanner = adapter.bluetoothLeScanner
        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val devName = dev.name ?: result.scanRecord?.deviceName
                if (devName.isNullOrBlank()) return

                if (seenAddresses.add(dev.address)) {
                    runOnUiThread {
                        foundDevices.add(dev)
                        displayItems.add("$devName (${result.rssi} dBm)\n${dev.address}")
                        listAdapter.notifyDataSetChanged()
                    }
                }
            }
        }

        activeScanCallback = scanCallback
        isScanning = true
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        bleScanner?.startScan(null, settings, scanCallback)

        mainHandler.postDelayed({
            if (isScanning && activeScanCallback === scanCallback) {
                stopBleScan()
            }
        }, 10_000L)
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (isScanning) {
            isScanning = false
            activeScanCallback?.let { cb ->
                try { bleScanner?.stopScan(cb) } catch (_: Exception) {}
            }
            activeScanCallback = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectToBleDevice(device: BluetoothDevice) {
        disconnect(userInitiated = false)

        manualDisconnect = false
        isConnecting = true
        synchronized(rxLock) { rxBuffer.setLength(0) }
        mainHandler.post { graphView.clear() }

        val devName = device.name ?: device.address
        tvStatus.text = "Подключение к $devName..."
        tvStatus.setTextColor(Color.parseColor("#FFD600"))

        mainHandler.removeCallbacks(connectTimeoutRunnable)
        mainHandler.postDelayed(connectTimeoutRunnable, 8000L)

        bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread {
                    tvStatus.text = "ПОДКЛЮЧЕНО. Запрос MTU..."
                    tvStatus.setTextColor(Color.parseColor("#FFD600"))
                }
                if (!gatt.requestMtu(256)) {
                    gatt.discoverServices()
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mainHandler.removeCallbacks(connectTimeoutRunnable)
                val wasManual = manualDisconnect
                disconnect(userInitiated = wasManual)
                runOnUiThread {
                    tvStatus.text = if (wasManual) "Отключено вручную" else "Связь потеряна!"
                    tvStatus.setTextColor(Color.parseColor("#FF1744"))
                }
                if (!wasManual) {
                    scheduleAutoReconnect(2000L)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            runOnUiThread {
                tvStatus.text = "MTU=$mtu. Поиск каналов..."
            }
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                disconnect(userInitiated = false)
                scheduleAutoReconnect(2000L)
                return
            }

            var notifyChar: BluetoothGattCharacteristic? = null
            var writeChar: BluetoothGattCharacteristic? = null

            val nusService = gatt.getService(nusServiceUuid)
            if (nusService != null) {
                writeChar = nusService.getCharacteristic(nusRxUuid)
                notifyChar = nusService.getCharacteristic(nusTxUuid)
            }

            if (notifyChar == null || writeChar == null) {
                for (service in gatt.services) {
                    val sUuid = service.uuid.toString().lowercase()
                    if (sUuid.startsWith("00001800") || sUuid.startsWith("00001801") || sUuid.startsWith("0000180a")) continue

                    for (ch in service.characteristics) {
                        val props = ch.properties
                        if (writeChar == null && (ch.uuid == ffe1Uuid || ch.uuid == nusRxUuid ||
                                    (props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) ||
                                    (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0))) {
                            writeChar = ch
                        }
                        if (notifyChar == null && ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) ||
                                    (props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0))) {
                            notifyChar = ch
                        }
                    }
                }
            }

            writeCharacteristic = writeChar

            if (notifyChar != null && writeChar != null) {
                gatt.setCharacteristicNotification(notifyChar, true)
                val descriptor = notifyChar.getDescriptor(cccdUuid)
                if (descriptor != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(descriptor)
                    }
                } else {
                    markReady(gatt)
                }
            } else {
                runOnUiThread {
                    tvStatus.text = "Ошибка: не найден UART канал"
                    tvStatus.setTextColor(Color.parseColor("#FF1744"))
                }
                disconnect(userInitiated = false)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                markReady(gatt)
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            synchronized(writeLock) {
                isWriting = false
            }
            processWriteQueue()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            handleIncomingBytes(data)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleIncomingBytes(value)
        }
    }

    @SuppressLint("MissingPermission")
    private fun markReady(gatt: BluetoothGatt) {
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        isConnecting = false
        isConnected = true
        manualDisconnect = false

        val devName = gatt.device.name ?: "Haldex_BT"
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_ADDR, gatt.device.address)
            .putString(KEY_LAST_NAME, devName)
            .apply()

        runOnUiThread {
            tvStatus.text = "ГОТОВО: $devName"
            tvStatus.setTextColor(Color.parseColor("#00E676"))
        }
        sendCommand("T")
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val str = String(bytes, Charsets.UTF_8)
        val readyLines = mutableListOf<String>()

        synchronized(rxLock) {
            rxBuffer.append(str)
            if (rxBuffer.length > 1024) {
                rxBuffer.setLength(0)
                return
            }

            while (true) {
                val nlIdx = rxBuffer.indexOf("\n")
                if (nlIdx == -1) break
                val line = rxBuffer.substring(0, nlIdx).trim()
                rxBuffer.delete(0, nlIdx + 1)
                if (line.isNotEmpty()) {
                    readyLines.add(line)
                }
            }
        }

        for (line in readyLines) {
            parseTelemetry(line)
        }
    }

    private fun parseTelemetry(line: String) {
        if (line.startsWith("Tgt_A:")) {
            try {
                val parts = line.split(",")
                val tgt = parts[0].removePrefix("Tgt_A:").toFloat()
                val act = parts[1].removePrefix("Act_A:").toFloat()
                runOnUiThread { graphView.addPoints(tgt, act) }
            } catch (_: Exception) {}
            return
        }

        if (!line.startsWith("\$HDX,") || !line.endsWith("*")) return
        val payload = line.removePrefix("\$HDX,").removeSuffix("*")
        val d = payload.split(",")
        if (d.size < 21) return

        runOnUiThread {
            try {
                currentMode = d[0].toInt()
                val targetLock = d[1].toInt()
                val measuredCurrentA = d[2].toFloat()
                val targetCurrentA = d[3].toFloat()
                val currentTempC = d[4].toInt()
                val tempMv = d[5].toInt()
                val vehicleSpeed = d[6].toInt()
                val engineRPM = d[7].toInt()
                val pedalPercent = d[8].toInt()
                val slipDiff = d[9].toFloat()
                val engineOilTempC = d[10].toFloat()
                val isBraking = d[11].toInt() == 1
                val isPumpActive = d[12].toInt() == 1

                val flSpeed = d[13].toFloat()
                val frSpeed = d[14].toFloat()
                val rlSpeed = d[15].toFloat()
                val rrSpeed = d[16].toFloat()

                val hydrFault = d[17].toInt() == 1
                val canOnline = d[18].toInt() == 1
                val emergencyCut = d[19].toInt() == 1
                val currentPWM = d[20].toInt()

                isFaultBlocked = (emergencyCut || hydrFault)

                graphView.addPoints(targetCurrentA, measuredCurrentA)

                tvFl.text = String.format(Locale.US, "%.1f км/ч", flSpeed)
                tvFr.text = String.format(Locale.US, "%.1f км/ч", frSpeed)
                tvRl.text = String.format(Locale.US, "%.1f км/ч", rlSpeed)
                tvRr.text = String.format(Locale.US, "%.1f км/ч", rrSpeed)
                tvWheelSlip.text = String.format(Locale.US, "БУКС: %+.1f км/ч", slipDiff)

                tvCanSpeed.text = "Скорость: $vehicleSpeed км/ч"
                tvCanRpm.text = "Обороты: $engineRPM RPM"
                tvCanGas.text = "Педаль газа: $pedalPercent%"
                tvCanSteer.text = String.format(Locale.US, "Масло ДВС: %.0f °C", engineOilTempC)
                tvCanBrake.text = "Педаль тормоза: " + (if (isBraking) "АКТИВЕН" else "ОТПУЩЕН")
                tvCanBrake.setTextColor(if (isBraking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
                tvCanPwm.text = "ШИМ клапана N373: $currentPWM / 255"

                tvDiagHydr.text = if (hydrFault) "Гидравлика: ! АВАРИЯ ДАВЛЕНИЯ" else "Гидравлика: OK"
                tvDiagHydr.setTextColor(if (hydrFault) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))

                tvDiagCan.text = if (canOnline) "CAN-шина: ONLINE" else "CAN-шина: ! НЕТ ДАННЫХ"
                tvDiagCan.setTextColor(if (canOnline) Color.parseColor("#00E676") else Color.parseColor("#FF1744"))

                tvDiagOil.text = "Масло Haldex: $currentTempC °C ($tempMv мВ)"
                tvDiagPump.text = if (isPumpActive) "Насос V181: ВКЛ" else "Насос V181: ВЫКЛ"
                tvDiagCut.text = if (emergencyCut) "Отсечки: ! EMERGENCY CUT" else "Отсечки: НЕТ"
                tvDiagCurrent.text = String.format(Locale.US, "Ток соленоида: %.2f А (Цель: %.2f А)", measuredCurrentA, targetCurrentA)

                tvAwdLockValue.text = "$targetLock%"
                tvAwdPressure.text = String.format(Locale.US, "P(est): ~%.1f bar", (targetLock / 100.0) * 35.0)
                tvAwdAmps.text = String.format(Locale.US, "Ток: %.2f А", targetCurrentA)

                btnEco.backgroundTintList = ColorStateList.valueOf(
                    if (currentMode == 0) Color.parseColor("#00E676") else Color.parseColor("#2E334D")
                )
                btnEco.setTextColor(if (currentMode == 0) Color.parseColor("#0F111A") else Color.WHITE)

                if (isFaultBlocked) {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#151722"))
                    btnAuto.setTextColor(Color.parseColor("#4A4D5E"))
                } else {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(
                        if (currentMode == 1) Color.parseColor("#00E5FF") else Color.parseColor("#2E334D")
                    )
                    btnAuto.setTextColor(if (currentMode == 1) Color.parseColor("#0F111A") else Color.WHITE)
                }

                btnAwd.backgroundTintList = ColorStateList.valueOf(
                    if (currentMode == 2) Color.parseColor("#FFD600") else Color.parseColor("#2E334D")
                )
                btnAwd.setTextColor(if (currentMode == 2) Color.parseColor("#0F111A") else Color.WHITE)

                if (isPumpActive) {
                    btnPump.text = "НАСОС: ВКЛ (РАБОТАЕТ)"
                    btnPump.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#00E676"))
                    btnPump.setTextColor(Color.parseColor("#0F111A"))
                } else {
                    btnPump.text = "НАСОС: ВЫКЛ"
                    btnPump.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1B1E2E"))
                    btnPump.setTextColor(Color.parseColor("#8A8D9F"))
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun sendCommand(cmd: String) {
        if (!isConnected || writeCharacteristic == null || bluetoothGatt == null) {
            Toast.makeText(this, "Нет связи с модулем!", Toast.LENGTH_SHORT).show()
            return
        }
        synchronized(writeLock) {
            writeQueue.addLast(cmd.toByteArray(Charsets.UTF_8))
        }
        processWriteQueue()
    }

    @SuppressLint("MissingPermission")
    private fun processWriteQueue() {
        val bytes: ByteArray
        synchronized(writeLock) {
            if (isWriting || writeQueue.isEmpty()) return
            bytes = writeQueue.removeFirst()
            isWriting = true
        }

        val ch = writeCharacteristic
        val gatt = bluetoothGatt
        if (!isConnected || ch == null || gatt == null) {
            synchronized(writeLock) { isWriting = false }
            return
        }

        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(ch, bytes, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.value = bytes
            @Suppress("DEPRECATION")
            ch.writeType = writeType
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(ch)
        }

        if (!started) {
            synchronized(writeLock) { isWriting = false }
        }
    }

    @SuppressLint("MissingPermission")
    private fun disconnect(userInitiated: Boolean) {
        manualDisconnect = userInitiated
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        stopBleScan()
        isConnected = false
        isConnecting = false
        writeCharacteristic = null
        synchronized(writeLock) {
            writeQueue.clear()
            isWriting = false
        }
        synchronized(rxLock) {
            rxBuffer.setLength(0)
        }
        try { bluetoothGatt?.disconnect() } catch (_: Exception) {}
        try { bluetoothGatt?.close() } catch (_: Exception) {}
        bluetoothGatt = null

        if (userInitiated) {
            runOnUiThread {
                tvStatus.text = "Отключено вручную"
                tvStatus.setTextColor(Color.parseColor("#8A8D9F"))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        disconnect(userInitiated = true)
    }
}
