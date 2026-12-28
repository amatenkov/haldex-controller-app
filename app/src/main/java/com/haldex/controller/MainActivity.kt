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
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.material.button.MaterialButton
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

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

    @Volatile private var isConnected = false
    @Volatile private var isConnecting = false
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
    private var currentBenchMode = false
    private var currentPumpHealth = 0
    private var currentPumpDeltaMv = 0

    // Сниффер CAN
    data class CanEntry(val id: String, val dlc: Int, val hexData: String, val count: Long)
    private val canMap = LinkedHashMap<String, CanEntry>()
    private var snifferAutoRefresh = false

    private val snifferAutoRunnable = object : Runnable {
        override fun run() {
            if (snifferAutoRefresh && isConnected && currentScreenIndex == 2) {
                sendCommand("S", silent = true)
                mainHandler.postDelayed(this, 1500L)
            }
        }
    }

    // Настраиваемые параметры алгоритма
    private var pSlipStart = 1.0f
    private var pSlipFull = 3.0f
    private var pGasStart = 45
    private var pGasLaunch = 25
    private var pOvertakeMs = 1200
    private var pMinCurrentA = 0.40f
    private var pMaxCurrentA = 1.35f
    private var pMaxTempC = 105
    private var pPumpTempMvOff = 0
    private var paramsDirty = false
    private val paramValueViews = mutableListOf<() -> Unit>()

    private val autoReconnectRunnable = Runnable { startAutoConnectScan() }
    private val connectTimeoutRunnable = Runnable {
        if (isConnecting && !isConnected) {
            isConnecting = false
            disconnect(userInitiated = false)
            scheduleAutoReconnect(2000L)
        }
    }

    // Верхняя строка
    private lateinit var btnConnect: MaterialButton
    private lateinit var tvAlerts: TextView

    // Вкладки (4 шт.)
    private lateinit var tabButtons: Array<MaterialButton>
    private lateinit var pageInfo: View
    private lateinit var graphView: GraphView
    private lateinit var pageSniffer: View
    private lateinit var pageSettings: View

    // Элементы вкладки ИНФО
    private lateinit var tvSpeed: TextView
    private lateinit var tvRpm: TextView
    private lateinit var tvEngTemp: TextView
    private lateinit var tvHaldexTemp: TextView
    private lateinit var tvHaldexMv: TextView
    private lateinit var tvPwm: TextView
    private lateinit var tvSlip: TextView
    private lateinit var pumpDot: View
    private lateinit var tvPumpShort: TextView
    private lateinit var tvPumpDelta: TextView
    private lateinit var tvCurrentPair: TextView
    private lateinit var tvPressure: TextView
    private lateinit var tvFl: TextView
    private lateinit var tvFr: TextView
    private lateinit var tvRl: TextView
    private lateinit var tvRr: TextView
    private lateinit var barGasFill: View
    private lateinit var barGasEmpty: View
    private lateinit var tvBarGas: TextView
    private lateinit var barLockFill: View
    private lateinit var barLockEmpty: View
    private lateinit var tvBarLock: TextView
    private lateinit var tvBrakeBox: TextView

    // Сниффер и Настройки
    private lateinit var tvSnifferCount: TextView
    private lateinit var tvSnifferList: TextView
    private lateinit var btnSnifferAuto: MaterialButton
    private lateinit var paramsContainer: LinearLayout
    private lateinit var btnParamsApply: MaterialButton

    // Нижние кнопки
    private lateinit var layoutAwdAdjust: View
    private lateinit var btnEco: MaterialButton
    private lateinit var btnAuto: MaterialButton
    private lateinit var btnAwd: MaterialButton
    private lateinit var btnPump: MaterialButton
    private lateinit var btnBench: MaterialButton
    private lateinit var btnReadOnly: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        bluetoothAdapter = getSystemService(BluetoothManager::class.java)?.adapter

        btnConnect = findViewById(R.id.btnConnect)
        tvAlerts = findViewById(R.id.tvAlerts)

        tabButtons = arrayOf(
            findViewById(R.id.tabInfo),
            findViewById(R.id.tabGraph),
            findViewById(R.id.tabSniffer),
            findViewById(R.id.tabSettings)
        )
        tabButtons.forEachIndexed { idx, btn -> btn.setOnClickListener { switchScreen(idx) } }

        pageInfo = findViewById(R.id.pageInfo)
        graphView = findViewById(R.id.graphView)
        pageSniffer = findViewById(R.id.pageSniffer)
        pageSettings = findViewById(R.id.pageSettings)

        tvSpeed = findViewById(R.id.tvSpeed)
        tvRpm = findViewById(R.id.tvRpm)
        tvEngTemp = findViewById(R.id.tvEngTemp)
        tvHaldexTemp = findViewById(R.id.tvHaldexTemp)
        tvHaldexMv = findViewById(R.id.tvHaldexMv)
        tvPwm = findViewById(R.id.tvPwm)
        tvSlip = findViewById(R.id.tvSlip)
        pumpDot = findViewById(R.id.pumpDot)
        tvPumpShort = findViewById(R.id.tvPumpShort)
        tvPumpDelta = findViewById(R.id.tvPumpDelta)
        tvCurrentPair = findViewById(R.id.tvCurrentPair)
        tvPressure = findViewById(R.id.tvPressure)
        tvFl = findViewById(R.id.tvFl)
        tvFr = findViewById(R.id.tvFr)
        tvRl = findViewById(R.id.tvRl)
        tvRr = findViewById(R.id.tvRr)
        barGasFill = findViewById(R.id.barGasFill)
        barGasEmpty = findViewById(R.id.barGasEmpty)
        tvBarGas = findViewById(R.id.tvBarGas)
        barLockFill = findViewById(R.id.barLockFill)
        barLockEmpty = findViewById(R.id.barLockEmpty)
        tvBarLock = findViewById(R.id.tvBarLock)
        tvBrakeBox = findViewById(R.id.tvBrakeBox)

        tvSnifferCount = findViewById(R.id.tvSnifferCount)
        tvSnifferList = findViewById(R.id.tvSnifferList)
        btnSnifferAuto = findViewById(R.id.btnSnifferAuto)
        paramsContainer = findViewById(R.id.paramsContainer)
        btnParamsApply = findViewById(R.id.btnParamsApply)

        layoutAwdAdjust = findViewById(R.id.layoutAwdAdjust)
        btnEco = findViewById(R.id.btnEco)
        btnAuto = findViewById(R.id.btnAuto)
        btnAwd = findViewById(R.id.btnAwd)
        btnPump = findViewById(R.id.btnPump)
        btnBench = findViewById(R.id.btnBench)
        btnReadOnly = findViewById(R.id.btnReadOnly)

        buildSettingsRows()

        btnConnect.setOnClickListener {
            manualDisconnect = false
            cancelAutoReconnect()
            checkPermissionsAndShowDevicePicker()
        }

        findViewById<Button>(R.id.btnSnifferRefresh).setOnClickListener { sendCommand("S") }
        btnSnifferAuto.setOnClickListener {
            snifferAutoRefresh = !snifferAutoRefresh
            btnSnifferAuto.backgroundTintList = ColorStateList.valueOf(
                Color.parseColor(if (snifferAutoRefresh) "#22C55E" else "#1A1F29")
            )
            btnSnifferAuto.setTextColor(Color.parseColor(if (snifferAutoRefresh) "#0A0C10" else "#CBD5E1"))
            mainHandler.removeCallbacks(snifferAutoRunnable)
            if (snifferAutoRefresh) mainHandler.post(snifferAutoRunnable)
        }
        findViewById<Button>(R.id.btnSnifferClear).setOnClickListener {
            canMap.clear()
            renderSnifferList()
        }

        btnParamsApply.setOnClickListener {
            val cmd = String.format(
                Locale.US,
                "\$SET,%.1f,%.1f,%d,%d,%d,%.2f,%.2f,%d,%d*\n",
                pSlipStart, pSlipFull, pGasStart, pGasLaunch, pOvertakeMs,
                pMinCurrentA, pMaxCurrentA, pMaxTempC, pPumpTempMvOff
            )
            sendCommand(cmd)
            paramsDirty = false
            updateApplyButtonState()
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnParamsDefault).setOnClickListener {
            sendCommand("\$DEF*\n")
            paramsDirty = false
            updateApplyButtonState()
        }

        btnEco.setOnClickListener { sendCommand("E") }
        btnAuto.setOnClickListener {
            if (isFaultBlocked) Toast.makeText(this, "Сначала сбросьте ошибку", Toast.LENGTH_SHORT).show()
            else sendCommand("A")
        }
        btnAwd.setOnClickListener { sendCommand("W") }

        findViewById<Button>(R.id.btnMinus).setOnClickListener { sendCommand("-") }
        findViewById<Button>(R.id.btnPlus).setOnClickListener { sendCommand("+") }

        btnPump.setOnClickListener { sendCommand("P") }
        btnBench.setOnClickListener { sendCommand("B") }
        btnReadOnly.setOnClickListener { sendCommand("C") }
        findViewById<Button>(R.id.btnReset).setOnClickListener { sendCommand("R") }

        val btnKill: Button = findViewById(R.id.btnKill)
        btnKill.setOnClickListener {
            Toast.makeText(this, "Удерживайте для KILL", Toast.LENGTH_SHORT).show()
        }
        btnKill.setOnLongClickListener {
            sendCommand("K")
            Toast.makeText(this, "KILL отправлен", Toast.LENGTH_SHORT).show()
            true
        }

        switchScreen(0)
    }

    private fun setBar(fill: View, empty: View, pct: Int, fillHex: String) {
        val clamped = pct.coerceIn(0, 100)
        (fill.layoutParams as LinearLayout.LayoutParams).weight = clamped.toFloat()
        (empty.layoutParams as LinearLayout.LayoutParams).weight = (100 - clamped).toFloat()
        fill.setBackgroundColor(Color.parseColor(fillHex))
        fill.requestLayout()
        empty.requestLayout()
    }

    private fun setConnectBtnState(label: String, bgHex: String, strokeHex: String, textHex: String) {
        btnConnect.text = label
        btnConnect.backgroundTintList = ColorStateList.valueOf(Color.parseColor(bgHex))
        btnConnect.strokeColor = ColorStateList.valueOf(Color.parseColor(strokeHex))
        btnConnect.setTextColor(Color.parseColor(textHex))
    }

    private fun buildSettingsRows() {
        paramsContainer.removeAllViews()
        paramValueViews.clear()

        addStepperRow("Старт букса", "Разница осей начала зажима",
            { String.format(Locale.US, "%.1f км/ч", pSlipStart) },
            { d ->
                pSlipStart = (((pSlipStart + d * 0.1f) * 10f).roundToInt() / 10f).coerceIn(0.3f, 3.0f)
                if (pSlipFull < pSlipStart + 0.5f) pSlipFull = (pSlipStart + 0.5f).coerceAtMost(6.0f)
            })
        addStepperRow("Полный букс", "Разница осей на 100%",
            { String.format(Locale.US, "%.1f км/ч", pSlipFull) },
            { d -> pSlipFull = (((pSlipFull + d * 0.2f) * 10f).roundToInt() / 10f).coerceIn(pSlipStart + 0.5f, 6.0f) })
        addStepperRow("Газ (ход)", "Преднатяг при ≥ 20 км/ч",
            { "$pGasStart%" },
            { d -> pGasStart = (pGasStart + d * 5).coerceIn(15, 85) })
        addStepperRow("Газ (старт)", "Преднатяг при < 20 км/ч",
            { "$pGasLaunch%" },
            { d -> pGasLaunch = (pGasLaunch + d * 5).coerceIn(10, 60) })
        addStepperRow("Удержание обгона", "0 = отключено",
            { "$pOvertakeMs мс" },
            { d -> pOvertakeMs = (pOvertakeMs + d * 100).coerceIn(0, 3000) })
        addStepperRow("Мин. ток", "Точка касания N373",
            { String.format(Locale.US, "%.2f А", pMinCurrentA) },
            { d ->
                pMinCurrentA = (((pMinCurrentA + d * 0.05f) * 100f).roundToInt() / 100f).coerceIn(0.15f, 0.65f)
                if (pMaxCurrentA < pMinCurrentA + 0.20f) pMaxCurrentA = (pMinCurrentA + 0.20f).coerceAtMost(1.60f)
            })
        addStepperRow("Макс. ток", "Ток 100% блокировки",
            { String.format(Locale.US, "%.2f А", pMaxCurrentA) },
            { d -> pMaxCurrentA = (((pMaxCurrentA + d * 0.05f) * 100f).roundToInt() / 100f).coerceIn(pMinCurrentA + 0.20f, 1.60f) })
        addStepperRow("Перегрев масла", "Порог отключения",
            { "$pMaxTempC °C" },
            { d -> pMaxTempC = (pMaxTempC + d * 5).coerceIn(85, 125) })
        addStepperRow("Сдвиг G437", "Компенсация массы насоса",
            { "$pPumpTempMvOff мВ" },
            { d -> pPumpTempMvOff = (pPumpTempMvOff + d * 10).coerceIn(-300, 400) })
    }

    private fun addStepperRow(title: String, sub: String, valueProvider: () -> String, onStep: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1A1F29"))
            setPadding(16, 12, 10, 12)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, 6)
            layoutParams = lp
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = sub
            setTextColor(Color.parseColor("#6E7787"))
            textSize = 10.5f
        })

        val tvVal = TextView(this).apply {
            text = valueProvider()
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = 140
        }

        fun stepBtn(label: String, dir: Int): MaterialButton {
            return MaterialButton(this).apply {
                text = label
                setTextColor(Color.parseColor("#F1F5F9"))
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#262C36"))
                cornerRadius = 0
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(82, 76)
                setOnClickListener {
                    onStep(dir)
                    refreshAllParamViews()
                    paramsDirty = true
                    updateApplyButtonState()
                }
            }
        }

        row.addView(col)
        row.addView(stepBtn("−", -1))
        row.addView(tvVal)
        row.addView(stepBtn("+", +1))
        paramsContainer.addView(row)
        paramValueViews.add { tvVal.text = valueProvider() }
    }

    private fun refreshAllParamViews() = paramValueViews.forEach { it.invoke() }

    private fun updateApplyButtonState() {
        if (paramsDirty) {
            btnParamsApply.text = "Сохранить в блок *"
            btnParamsApply.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
        } else {
            btnParamsApply.text = "Сохранить в блок"
            btnParamsApply.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
        }
    }

    override fun onStart() {
        super.onStart()
        isUiVisible = true
        if (!isConnected && !isConnecting && !manualDisconnect) scheduleAutoReconnect(300L)
    }

    override fun onStop() {
        super.onStop()
        isUiVisible = false
        cancelAutoReconnect()
        mainHandler.removeCallbacks(snifferAutoRunnable)
    }

    private fun switchScreen(index: Int) {
        currentScreenIndex = index
        tabButtons.forEachIndexed { i, btn ->
            val active = (i == index)
            btn.backgroundTintList = ColorStateList.valueOf(
                Color.parseColor(if (active) "#38BDF8" else "#12161D")
            )
            btn.setTextColor(Color.parseColor(if (active) "#0A0C10" else "#94A3B8"))
        }

        pageInfo.visibility = if (index == 0) View.VISIBLE else View.GONE
        graphView.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageSniffer.visibility = if (index == 2) View.VISIBLE else View.GONE
        pageSettings.visibility = if (index == 3) View.VISIBLE else View.GONE

        mainHandler.removeCallbacks(snifferAutoRunnable)
        if (index == 2 && isConnected) {
            sendCommand("S", silent = true)
            if (snifferAutoRefresh) mainHandler.postDelayed(snifferAutoRunnable, 1500L)
        }
        if (index == 3 && isConnected && !paramsDirty) {
            sendCommand("?", silent = true)
        }
    }

    private fun requiredBlePermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.BLUETOOTH_SCAN)
        } else {
            listOf(android.Manifest.permission.BLUETOOTH, android.Manifest.permission.BLUETOOTH_ADMIN, android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun hasBlePermissions(): Boolean = requiredBlePermissions().all {
        ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkPermissionsAndShowDevicePicker() {
        val needed = requiredBlePermissions().filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
        else showBleDeviceScannerDialog()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            showBleDeviceScannerDialog()
        }
    }

    private fun scheduleAutoReconnect(delayMs: Long) {
        if (!isUiVisible || manualDisconnect || isConnected || isConnecting) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_ADDR, null) == null) return
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasBlePermissions()) return

        mainHandler.removeCallbacks(autoReconnectRunnable)
        mainHandler.postDelayed(autoReconnectRunnable, delayMs)
        runOnUiThread {
            if (!isConnected && !isConnecting) {
                setConnectBtnState("Поиск...", "#2B210B", "#F59E0B", "#F59E0B")
                tvAlerts.text = "SEARCH"
                tvAlerts.setTextColor(Color.parseColor("#F59E0B"))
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
        val lastAddr = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LAST_ADDR, null) ?: return

        stopBleScan()
        bleScanner = adapter.bluetoothLeScanner ?: return
        var found = false
        val scanCb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (found || isConnected || isConnecting || manualDisconnect) return
                val dev = result.device ?: return
                if (dev.address.equals(lastAddr, ignoreCase = true)) {
                    found = true
                    stopBleScan()
                    runOnUiThread { connectToBleDevice(dev) }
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
        bleScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)

        mainHandler.postDelayed({
            if (isScanning && activeScanCallback === scanCb) {
                stopBleScan()
                if (!isConnected && !isConnecting && !manualDisconnect && isUiVisible) scheduleAutoReconnect(1500L)
            }
        }, 3500L)
    }

    @SuppressLint("MissingPermission")
    private fun showBleDeviceScannerDialog() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Включите Bluetooth", Toast.LENGTH_SHORT).show()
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
            .setTitle("Выбор контроллера BLE")
            .setAdapter(listAdapter) { _, which ->
                stopBleScan()
                connectToBleDevice(foundDevices[which])
            }
            .setNegativeButton("Отмена") { _, _ ->
                stopBleScan()
                if (!isConnected && !isConnecting && !manualDisconnect) scheduleAutoReconnect(1000L)
            }
            .setOnDismissListener { stopBleScan() }

        if (isConnected || isConnecting) {
            builder.setNeutralButton("Отключить") { _, _ ->
                stopBleScan()
                disconnect(userInitiated = true)
            }
        }
        builder.create().show()

        bleScanner = adapter.bluetoothLeScanner
        val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val devName = dev.name ?: result.scanRecord?.deviceName ?: return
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
        bleScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
        mainHandler.postDelayed({ if (isScanning && activeScanCallback === scanCallback) stopBleScan() }, 10_000L)
    }

    @SuppressLint("MissingPermission")
    private fun stopBleScan() {
        if (isScanning) {
            isScanning = false
            activeScanCallback?.let { try { bleScanner?.stopScan(it) } catch (_: Exception) {} }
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
        setConnectBtnState("Коннект...", "#2B210B", "#F59E0B", "#F59E0B")

        mainHandler.removeCallbacks(connectTimeoutRunnable)
        mainHandler.postDelayed(connectTimeoutRunnable, 8000L)
        bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!gatt.requestMtu(256)) gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mainHandler.removeCallbacks(connectTimeoutRunnable)
                val wasManual = manualDisconnect
                disconnect(userInitiated = wasManual)
                runOnUiThread {
                    setConnectBtnState("BLE", "#1A1F29", "#38BDF8", "#38BDF8")
                    tvAlerts.text = if (wasManual) "OFF" else "NO CONN"
                    tvAlerts.setTextColor(Color.parseColor("#EF4444"))
                }
                if (!wasManual) scheduleAutoReconnect(2000L)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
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

            val nus = gatt.getService(nusServiceUuid)
            if (nus != null) {
                writeChar = nus.getCharacteristic(nusRxUuid)
                notifyChar = nus.getCharacteristic(nusTxUuid)
            }

            if (notifyChar == null || writeChar == null) {
                for (service in gatt.services) {
                    val sUuid = service.uuid.toString().lowercase()
                    if (sUuid.startsWith("00001800") || sUuid.startsWith("00001801") || sUuid.startsWith("0000180a")) continue
                    for (ch in service.characteristics) {
                        val p = ch.properties
                        if (writeChar == null && (ch.uuid == ffe1Uuid || ch.uuid == nusRxUuid ||
                                    (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) ||
                                    (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0))) writeChar = ch
                        if (notifyChar == null && ((p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) ||
                                    (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0))) notifyChar = ch
                    }
                }
            }

            writeCharacteristic = writeChar
            if (notifyChar != null && writeChar != null) {
                gatt.setCharacteristicNotification(notifyChar, true)
                val desc = notifyChar.getDescriptor(cccdUuid)
                if (desc != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(desc)
                    }
                } else markReady(gatt)
            } else disconnect(userInitiated = false)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) markReady(gatt)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            synchronized(writeLock) { isWriting = false }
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

        runOnUiThread { setConnectBtnState(devName, "#16A34A", "#22C55E", "#052E16") }
        sendCommand("T", silent = true)
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val str = String(bytes, Charsets.UTF_8)
        val lines = mutableListOf<String>()
        synchronized(rxLock) {
            rxBuffer.append(str)
            if (rxBuffer.length > 2048) { rxBuffer.setLength(0); return }
            while (true) {
                val idx = rxBuffer.indexOf("\n")
                if (idx == -1) break
                val l = rxBuffer.substring(0, idx).trim()
                rxBuffer.delete(0, idx + 1)
                if (l.isNotEmpty()) lines.add(l)
            }
        }
        lines.forEach { parseTelemetry(it) }
    }

    private fun parseTelemetry(line: String) {
        if (line.startsWith("\$PAR,") && line.endsWith("*")) {
            val d = line.removePrefix("\$PAR,").removeSuffix("*").split(",")
            if (d.size >= 9) {
                runOnUiThread {
                    try {
                        pSlipStart = d[0].toFloat()
                        pSlipFull = d[1].toFloat()
                        pGasStart = d[2].toInt()
                        pGasLaunch = d[3].toInt()
                        pOvertakeMs = d[4].toInt()
                        pMinCurrentA = d[5].toFloat()
                        pMaxCurrentA = d[6].toFloat()
                        pMaxTempC = d[7].toInt()
                        pPumpTempMvOff = d[8].toInt()
                        paramsDirty = false
                        refreshAllParamViews()
                        updateApplyButtonState()
                    } catch (_: Exception) {}
                }
            }
            return
        }

        if (line.startsWith("\$CFG,") && line.endsWith("*")) {
            val d = line.removePrefix("\$CFG,").removeSuffix("*").split(",")
            if (d.size >= 3) {
                runOnUiThread {
                    try {
                        val canRo = d[0].toInt() == 1
                        currentBenchMode = d[1].toInt() == 1
                        val customLock = d[2].toInt()

                        if (d.size >= 5) {
                            currentPumpHealth = d[3].toInt()
                            currentPumpDeltaMv = d[4].toInt()
                            updatePumpIndicator()
                        }

                        if (canRo) {
                            btnReadOnly.text = "CAN RX"
                            btnReadOnly.setTextColor(Color.parseColor("#38BDF8"))
                            btnReadOnly.strokeColor = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                            btnReadOnly.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#12161D"))
                        } else {
                            btnReadOnly.text = "CAN TX 2C0"
                            btnReadOnly.setTextColor(Color.parseColor("#0A0C10"))
                            btnReadOnly.strokeColor = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                            btnReadOnly.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                        }

                        btnBench.text = if (currentBenchMode) "СТЕНД ВКЛ" else "Стенд"
                        btnBench.setTextColor(Color.parseColor(if (currentBenchMode) "#0A0C10" else "#94A3B8"))
                        btnBench.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (currentBenchMode) "#F59E0B" else "#12161D"))
                        btnAwd.text = if (currentMode == 2) "AWD $customLock%" else "AWD"
                    } catch (_: Exception) {}
                }
            }
            return
        }

        if (line == "\$CAN_EMPTY*") {
            runOnUiThread { canMap.clear(); renderSnifferList() }
            return
        }
        if (line.startsWith("\$CAN,") && line.endsWith("*")) {
            val d = line.removePrefix("\$CAN,").removeSuffix("*").split(",")
            if (d.size >= 4) {
                runOnUiThread {
                    try {
                        canMap[d[0]] = CanEntry(d[0], d[1].toInt(), d[2].chunked(2).joinToString(" "), d[3].toLong())
                        while (canMap.size > 50) canMap.remove(canMap.keys.first())
                        renderSnifferList()
                    } catch (_: Exception) {}
                }
            }
            return
        }

        if (line.startsWith("Tgt_A:")) {
            try {
                val p = line.split(",")
                runOnUiThread { graphView.addPoints(p[0].removePrefix("Tgt_A:").toFloat(), p[1].removePrefix("Act_A:").toFloat()) }
            } catch (_: Exception) {}
            return
        }

        if (!line.startsWith("\$HDX,") || !line.endsWith("*")) return
        val d = line.removePrefix("\$HDX,").removeSuffix("*").split(",")
        if (d.size < 21) return

        runOnUiThread {
            try {
                currentMode = d[0].toInt()
                val lockPct = d[1].toInt()
                val actA = d[2].toFloat()
                val tgtA = d[3].toFloat()
                val haldexTempC = d[4].toInt()
                val tempMv = d[5].toInt()
                val speed = d[6].toInt()
                val rpm = d[7].toInt()
                val gasPct = d[8].toInt()
                val slip = d[9].toFloat()
                val engTemp = d[10].toFloat().roundToInt()
                val isBraking = d[11].toInt() == 1
                val isPumpOn = d[12].toInt() == 1
                val fl = d[13].toFloat()
                val fr = d[14].toFloat()
                val rl = d[15].toFloat()
                val rr = d[16].toFloat()
                val hydrFault = d[17].toInt() == 1
                val canOnline = d[18].toInt() == 1
                val emergencyCut = d[19].toInt() == 1
                val pwm = d[20].toInt()

                isFaultBlocked = (emergencyCut || hydrFault)

                // Верхняя строка: показываем ТОЛЬКО проблемы (и СТЕНД)
                val alerts = mutableListOf<String>()
                if (!canOnline) alerts.add("NO CAN")
                if (emergencyCut) alerts.add("KILL")
                if (hydrFault) alerts.add("ГИДР!")
                if (currentPumpHealth == 3) alerts.add("НАСОС!")
                if (haldexTempC > pMaxTempC - 10) alerts.add("${haldexTempC}°!")
                if (currentBenchMode) alerts.add("СТЕНД")

                if (alerts.isEmpty()) {
                    tvAlerts.text = "OK"
                    tvAlerts.setTextColor(Color.parseColor("#22C55E"))
                } else {
                    tvAlerts.text = alerts.joinToString(" · ")
                    tvAlerts.setTextColor(Color.parseColor(if (alerts.size == 1 && alerts[0] == "СТЕНД") "#F59E0B" else "#EF4444"))
                }

                // Строка А: авто (только значения + ед. изм.)
                tvSpeed.text = "$speed км/ч"
                tvRpm.text = "$rpm rpm"
                tvEngTemp.text = "$engTemp °C"

                // Строка Б: Haldex
                tvHaldexTemp.text = "$haldexTempC °C"
                tvHaldexTemp.setTextColor(Color.parseColor(if (haldexTempC > pMaxTempC - 10) "#EF4444" else "#F1F5F9"))
                tvHaldexMv.text = "$tempMv мВ"
                tvPwm.text = "$pwm"
                tvSlip.text = String.format(Locale.US, "%+.1f", slip)
                tvSlip.setTextColor(Color.parseColor(if (abs(slip) > pSlipStart) "#F59E0B" else "#22C55E"))

                if (currentPumpHealth == 0 && isPumpOn) {
                    pumpDot.setBackgroundColor(Color.parseColor("#22C55E"))
                    tvPumpShort.textColorState(true)
                    tvPumpDelta.text = "ON"
                }

                // Строка В: ток и давление
                tvCurrentPair.text = String.format(Locale.US, "%.2f / %.2f A", actA, tgtA)
                tvPressure.text = String.format(Locale.US, "%.1f bar", (lockPct / 100.0) * 35.0)

                // Строка Г: 4 колеса
                tvFl.text = String.format(Locale.US, "FL %.1f", fl)
                tvFr.text = String.format(Locale.US, "FR %.1f", fr)
                tvRl.text = String.format(Locale.US, "RL %.1f", rl)
                tvRr.text = String.format(Locale.US, "RR %.1f", rr)

                // Строка Д: полоски газа, блокировки и индикатор тормоза
                setBar(barGasFill, barGasEmpty, gasPct, "#2563EB")
                tvBarGas.text = "ГАЗ $gasPct%"

                val lockColor = when {
                    lockPct > 60 -> "#F59E0B"
                    lockPct > 0 -> "#22C55E"
                    else -> "#1A1F29"
                }
                setBar(barLockFill, barLockEmpty, lockPct, lockColor)
                tvBarLock.text = "БЛОК $lockPct%"

                if (isBraking) {
                    tvBrakeBox.setBackgroundColor(Color.parseColor("#DC2626"))
                    tvBrakeBox.setTextColor(Color.WHITE)
                } else {
                    tvBrakeBox.setBackgroundColor(Color.parseColor("#1A1F29"))
                    tvBrakeBox.setTextColor(Color.parseColor("#475569"))
                }

                // График
                graphView.addPoints(tgtA, actA)

                // Кнопки -5% / +5% видны ТОЛЬКО в режиме AWD
                layoutAwdAdjust.visibility = if (currentMode == 2) View.VISIBLE else View.GONE

                // Подсветка режимов
                btnEco.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (currentMode == 0) "#22C55E" else "#12161D"))
                btnEco.setTextColor(Color.parseColor(if (currentMode == 0) "#0A0C10" else "#94A3B8"))

                if (isFaultBlocked) {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#0F1218"))
                    btnAuto.setTextColor(Color.parseColor("#3E4654"))
                } else {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (currentMode == 1) "#38BDF8" else "#12161D"))
                    btnAuto.setTextColor(Color.parseColor(if (currentMode == 1) "#0A0C10" else "#94A3B8"))
                }

                btnAwd.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (currentMode == 2) "#F59E0B" else "#12161D"))
                btnAwd.setTextColor(Color.parseColor(if (currentMode == 2) "#0A0C10" else "#94A3B8"))

                btnPump.text = if (isPumpOn) "Насос ВКЛ" else "Насос ВЫКЛ"
                btnPump.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (isPumpOn) "#22C55E" else "#12161D"))
                btnPump.setTextColor(Color.parseColor(if (isPumpOn) "#0A0C10" else "#94A3B8"))
            } catch (_: Exception) {}
        }
    }

    private fun TextView.textColorState(active: Boolean) {
        setTextColor(Color.parseColor(if (active) "#22C55E" else "#94A3B8"))
    }

    private fun updatePumpIndicator() {
        when (currentPumpHealth) {
            0 -> {
                pumpDot.setBackgroundColor(Color.parseColor("#475569"))
                tvPumpShort.setTextColor(Color.parseColor("#94A3B8"))
                tvPumpDelta.text = "OFF"
            }
            1 -> {
                pumpDot.setBackgroundColor(Color.parseColor("#F59E0B"))
                tvPumpShort.setTextColor(Color.parseColor("#F59E0B"))
                tvPumpDelta.text = "CHK..."
            }
            2 -> {
                pumpDot.setBackgroundColor(Color.parseColor("#22C55E"))
                tvPumpShort.setTextColor(Color.parseColor("#22C55E"))
                tvPumpDelta.text = "+${currentPumpDeltaMv} мВ"
            }
            3 -> {
                pumpDot.setBackgroundColor(Color.parseColor("#EF4444"))
                tvPumpShort.setTextColor(Color.parseColor("#EF4444"))
                tvPumpDelta.text = "${if (currentPumpDeltaMv >= 0) "+" else ""}${currentPumpDeltaMv} мВ"
            }
        }
    }

    private fun renderSnifferList() {
        tvSnifferCount.text = "ID: ${canMap.size}/50"
        if (canMap.isEmpty()) {
            tvSnifferList.text = "Буфер пуст. Нажмите «Обновить» при вкл. зажигании."
            return
        }
        val sb = StringBuilder()
        canMap.values.sortedBy { it.id }.forEach { e ->
            sb.append(String.format(Locale.US, "0x%-4s [%d] %-23s #%d\n", e.id, e.dlc, e.hexData, e.count))
        }
        tvSnifferList.text = sb.toString().trimEnd()
    }

    private fun sendCommand(cmd: String, silent: Boolean = false) {
        if (!isConnected || writeCharacteristic == null || bluetoothGatt == null) {
            if (!silent) Toast.makeText(this, "Нет связи", Toast.LENGTH_SHORT).show()
            return
        }
        synchronized(writeLock) { writeQueue.addLast(cmd.toByteArray(Charsets.UTF_8)) }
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
        val type = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(ch, bytes, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.value = bytes
            @Suppress("DEPRECATION")
            ch.writeType = type
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(ch)
        }
        if (!ok) synchronized(writeLock) { isWriting = false }
    }

    @SuppressLint("MissingPermission")
    private fun disconnect(userInitiated: Boolean) {
        manualDisconnect = userInitiated
        mainHandler.removeCallbacks(connectTimeoutRunnable)
        mainHandler.removeCallbacks(snifferAutoRunnable)
        stopBleScan()
        isConnected = false
        isConnecting = false
        writeCharacteristic = null
        synchronized(writeLock) { writeQueue.clear(); isWriting = false }
        synchronized(rxLock) { rxBuffer.setLength(0) }
        try { bluetoothGatt?.disconnect() } catch (_: Exception) {}
        try { bluetoothGatt?.close() } catch (_: Exception) {}
        bluetoothGatt = null
        if (userInitiated) {
            runOnUiThread {
                setConnectBtnState("BLE", "#1A1F29", "#38BDF8", "#38BDF8")
                tvAlerts.text = "OFF"
                tvAlerts.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        disconnect(userInitiated = true)
    }
}