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
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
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
    private val totalScreens = 7

    // Сниффер CAN
    data class CanEntry(val id: String, val dlc: Int, val hexData: String, val count: Long, val updatedAt: Long)
    private val canMap = LinkedHashMap<String, CanEntry>()
    private var snifferAutoRefresh = false

    private val snifferAutoRunnable = object : Runnable {
        override fun run() {
            if (snifferAutoRefresh && isConnected && currentScreenIndex == 5) {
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

    private lateinit var statusDot: View
    private lateinit var tvStatus: TextView
    private lateinit var tvChipCan: TextView
    private lateinit var tvChipLock: TextView
    private lateinit var tvChipTemp: TextView
    private lateinit var tvChipCurrent: TextView

    private lateinit var tabButtons: Array<MaterialButton>
    private lateinit var carouselContainer: FrameLayout

    private lateinit var graphView: GraphView
    private lateinit var pageWheels: View
    private lateinit var pageTelemetry: View
    private lateinit var pageDiagnostic: View
    private lateinit var pageAwdSetup: View
    private lateinit var pageSniffer: View
    private lateinit var pageSettings: View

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

    private lateinit var tvSnifferCount: TextView
    private lateinit var tvSnifferList: TextView
    private lateinit var btnSnifferAuto: MaterialButton
    private lateinit var snifferScroll: ScrollView

    private lateinit var settingsScroll: ScrollView
    private lateinit var paramsContainer: LinearLayout
    private lateinit var btnParamsApply: MaterialButton

    private lateinit var btnEco: MaterialButton
    private lateinit var btnAuto: MaterialButton
    private lateinit var btnAwd: MaterialButton
    private lateinit var btnMinus: MaterialButton
    private lateinit var btnPlus: MaterialButton
    private lateinit var btnPump: MaterialButton
    private lateinit var btnBench: MaterialButton
    private lateinit var btnReadOnly: MaterialButton
    private lateinit var btnKill: MaterialButton
    private lateinit var btnReset: MaterialButton

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        bluetoothAdapter = getSystemService(BluetoothManager::class.java)?.adapter

        statusDot = findViewById(R.id.statusDot)
        tvStatus = findViewById(R.id.tvStatus)
        tvChipCan = findViewById(R.id.tvChipCan)
        tvChipLock = findViewById(R.id.tvChipLock)
        tvChipTemp = findViewById(R.id.tvChipTemp)
        tvChipCurrent = findViewById(R.id.tvChipCurrent)

        tabButtons = arrayOf(
            findViewById(R.id.tabGraph),
            findViewById(R.id.tabWheels),
            findViewById(R.id.tabTelemetry),
            findViewById(R.id.tabDiag),
            findViewById(R.id.tabAwd),
            findViewById(R.id.tabSniffer),
            findViewById(R.id.tabSettings)
        )
        tabButtons.forEachIndexed { idx, btn -> btn.setOnClickListener { switchScreen(idx) } }

        carouselContainer = findViewById(R.id.carouselContainer)
        graphView = findViewById(R.id.graphView)
        pageWheels = findViewById(R.id.pageWheels)
        pageTelemetry = findViewById(R.id.pageTelemetry)
        pageDiagnostic = findViewById(R.id.pageDiagnostic)
        pageAwdSetup = findViewById(R.id.pageAwdSetup)
        pageSniffer = findViewById(R.id.pageSniffer)
        pageSettings = findViewById(R.id.pageSettings)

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

        tvSnifferCount = findViewById(R.id.tvSnifferCount)
        tvSnifferList = findViewById(R.id.tvSnifferList)
        btnSnifferAuto = findViewById(R.id.btnSnifferAuto)
        snifferScroll = findViewById(R.id.snifferScroll)
        snifferScroll.setOnTouchListener { v, _ ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            false
        }

        settingsScroll = findViewById(R.id.settingsScroll)
        paramsContainer = findViewById(R.id.paramsContainer)
        btnParamsApply = findViewById(R.id.btnParamsApply)
        settingsScroll.setOnTouchListener { v, _ ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            false
        }

        buildSettingsRows()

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
            Toast.makeText(this, "Параметры сохранены в контроллер!", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnParamsDefault).setOnClickListener {
            sendCommand("\$DEF*\n")
            paramsDirty = false
            updateApplyButtonState()
            Toast.makeText(this, "Сброс параметров на стандартные", Toast.LENGTH_SHORT).show()
        }

        btnEco = findViewById(R.id.btnEco)
        btnAuto = findViewById(R.id.btnAuto)
        btnAwd = findViewById(R.id.btnAwd)
        btnMinus = findViewById(R.id.btnMinus)
        btnPlus = findViewById(R.id.btnPlus)
        btnPump = findViewById(R.id.btnPump)
        btnBench = findViewById(R.id.btnBench)
        btnReadOnly = findViewById(R.id.btnReadOnly)
        btnKill = findViewById(R.id.btnKill)
        btnReset = findViewById(R.id.btnReset)

        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            manualDisconnect = false
            cancelAutoReconnect()
            checkPermissionsAndShowDevicePicker()
        }

        findViewById<Button>(R.id.btnSnifferRefresh).setOnClickListener { sendCommand("S") }
        btnSnifferAuto.setOnClickListener {
            snifferAutoRefresh = !snifferAutoRefresh
            updateSnifferAutoButton()
            mainHandler.removeCallbacks(snifferAutoRunnable)
            if (snifferAutoRefresh) mainHandler.post(snifferAutoRunnable)
        }
        findViewById<Button>(R.id.btnSnifferClear).setOnClickListener {
            canMap.clear()
            renderSnifferList()
        }

        setupSwipeDetector()
        switchScreen(0)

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
        btnReadOnly.setOnClickListener { sendCommand("C") }
        btnReset.setOnClickListener { sendCommand("R") }

        btnKill.setOnClickListener {
            Toast.makeText(this, "Удерживайте кнопку для EMERGENCY KILL!", Toast.LENGTH_SHORT).show()
        }
        btnKill.setOnLongClickListener {
            sendCommand("K")
            Toast.makeText(this, "EMERGENCY KILL активирован!", Toast.LENGTH_SHORT).show()
            true
        }
    }

    // =============================================================
    // ГЕНЕРАТОР СТРОК ВЛАДКИ "НАСТР."
    // =============================================================
    private fun buildSettingsRows() {
        paramsContainer.removeAllViews()
        paramValueViews.clear()

        addStepperRow("Старт букса (AUTO/AWD)", "Разница осей начала зажима",
            valueProvider = { String.format(Locale.US, "%.1f км/ч", pSlipStart) },
            onStep = { dir ->
                pSlipStart = (((pSlipStart + dir * 0.1f) * 10f).roundToInt() / 10f).coerceIn(0.3f, 3.0f)
                if (pSlipFull < pSlipStart + 0.5f) pSlipFull = (pSlipStart + 0.5f).coerceAtMost(6.0f)
            }
        )
        addStepperRow("Полный букс (100%)", "Разница осей на 100% зажима",
            valueProvider = { String.format(Locale.US, "%.1f км/ч", pSlipFull) },
            onStep = { dir ->
                pSlipFull = (((pSlipFull + dir * 0.2f) * 10f).roundToInt() / 10f).coerceIn(pSlipStart + 0.5f, 6.0f)
            }
        )
        addStepperRow("Порог газа (на ходу)", "Преднатяг при скорости ≥ 20 км/ч",
            valueProvider = { "$pGasStart%" },
            onStep = { dir -> pGasStart = (pGasStart + dir * 5).coerceIn(15, 85) }
        )
        addStepperRow("Порог газа (старт)", "Преднатяг при скорости < 20 км/ч",
            valueProvider = { "$pGasLaunch%" },
            onStep = { dir -> pGasLaunch = (pGasLaunch + dir * 5).coerceIn(10, 60) }
        )
        addStepperRow("Удержание обгона", "Таймер резкого нажатия (0 = выкл)",
            valueProvider = { "$pOvertakeMs мс" },
            onStep = { dir -> pOvertakeMs = (pOvertakeMs + dir * 100).coerceIn(0, 3000) }
        )
        addStepperRow("Мин. ток (точка касания)", "Начальный ток соленоида N373",
            valueProvider = { String.format(Locale.US, "%.2f А", pMinCurrentA) },
            onStep = { dir ->
                pMinCurrentA = (((pMinCurrentA + dir * 0.05f) * 100f).roundToInt() / 100f).coerceIn(0.15f, 0.65f)
                if (pMaxCurrentA < pMinCurrentA + 0.20f) pMaxCurrentA = (pMinCurrentA + 0.20f).coerceAtMost(1.60f)
            }
        )
        addStepperRow("Макс. ток (100%)", "Предельный ток соленоида N373",
            valueProvider = { String.format(Locale.US, "%.2f А", pMaxCurrentA) },
            onStep = { dir ->
                pMaxCurrentA = (((pMaxCurrentA + dir * 0.05f) * 100f).roundToInt() / 100f).coerceIn(pMinCurrentA + 0.20f, 1.60f)
            }
        )
        addStepperRow("Отсечка перегрева", "Макс. температура масла Haldex",
            valueProvider = { "$pMaxTempC °C" },
            onStep = { dir -> pMaxTempC = (pMaxTempC + dir * 5).coerceIn(85, 125) }
        )
        addStepperRow("Сдвиг G437 от насоса", "Компенсация общей массы T8c Пин 2",
            valueProvider = { "$pPumpTempMvOff мВ" },
            onStep = { dir -> pPumpTempMvOff = (pPumpTempMvOff + dir * 10).coerceIn(-300, 400) }
        )
    }

    private fun addStepperRow(
        title: String,
        subtitle: String,
        valueProvider: () -> String,
        onStep: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1B2230"))
            setPadding(16, 10, 12, 10)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, 8)
            layoutParams = lp
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
        }
        val tvSub = TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#7D889E"))
            textSize = 10.5f
        }
        textCol.addView(tvTitle)
        textCol.addView(tvSub)

        val tvVal = TextView(this).apply {
            text = valueProvider()
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = 135
        }

        fun makeStepBtn(label: String, dir: Int): MaterialButton {
            return MaterialButton(this).apply {
                text = label
                setTextColor(Color.parseColor("#F1F5F9"))
                backgroundTintList = ColorStateList.valueOf(Color.parseColor("#232B3B"))
                cornerRadius = 12
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                textSize = 14f
                setPadding(22, 0, 22, 0)
                layoutParams = LinearLayout.LayoutParams(82, 74)
                setOnClickListener {
                    onStep(dir)
                    refreshAllParamViews()
                    paramsDirty = true
                    updateApplyButtonState()
                }
            }
        }

        val btnDec = makeStepBtn("−", -1)
        val btnInc = makeStepBtn("+", +1)

        row.addView(textCol)
        row.addView(btnDec)
        row.addView(tvVal)
        row.addView(btnInc)
        paramsContainer.addView(row)

        paramValueViews.add { tvVal.text = valueProvider() }
    }

    private fun refreshAllParamViews() {
        paramValueViews.forEach { it.invoke() }
    }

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
        if (!isConnected && !isConnecting && !manualDisconnect) {
            scheduleAutoReconnect(300L)
        }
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
                Color.parseColor(if (active) "#38BDF8" else "#1B2230")
            )
            btn.setTextColor(Color.parseColor(if (active) "#0B0E14" else "#94A3B8"))
        }

        graphView.visibility = if (index == 0) View.VISIBLE else View.GONE
        pageWheels.visibility = if (index == 1) View.VISIBLE else View.GONE
        pageTelemetry.visibility = if (index == 2) View.VISIBLE else View.GONE
        pageDiagnostic.visibility = if (index == 3) View.VISIBLE else View.GONE
        pageAwdSetup.visibility = if (index == 4) View.VISIBLE else View.GONE
        pageSniffer.visibility = if (index == 5) View.VISIBLE else View.GONE
        pageSettings.visibility = if (index == 6) View.VISIBLE else View.GONE

        mainHandler.removeCallbacks(snifferAutoRunnable)
        if (index == 5 && isConnected) {
            sendCommand("S", silent = true)
            if (snifferAutoRefresh) {
                mainHandler.postDelayed(snifferAutoRunnable, 1500L)
            }
        }
        if (index == 6 && isConnected && !paramsDirty) {
            sendCommand("?", silent = true)
        }
    }

    private fun updateSnifferAutoButton() {
        btnSnifferAuto.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (snifferAutoRefresh) "#22C55E" else "#1B2230")
        )
        btnSnifferAuto.setTextColor(Color.parseColor(if (snifferAutoRefresh) "#0B0E14" else "#F1F5F9"))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeDetector() {
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val diffX = e2.x - e1.x
                if (abs(diffX) > 90 && abs(velocityX) > 120) {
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
                setStatusUi("Поиск $lastName...", "#F59E0B")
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
        runOnUiThread {
            if (!isConnected && !isConnecting) {
                setStatusUi("Автопоиск $lastName...", "#F59E0B")
            }
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        bleScanner?.startScan(null, settings, scanCb)

        mainHandler.postDelayed({
            if (isScanning && activeScanCallback === scanCb) {
                stopBleScan()
                if (!isConnected && !isConnecting && !manualDisconnect && isUiVisible) {
                    scheduleAutoReconnect(1500L)
                }
            }
        }, 3500L)
    }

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
            .setTitle("Выбор контроллера BLE")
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

    private fun setStatusUi(text: String, hexColor: String) {
        tvStatus.text = text
        statusDot.setBackgroundColor(Color.parseColor(hexColor))
    }

    @SuppressLint("MissingPermission")
    private fun connectToBleDevice(device: BluetoothDevice) {
        disconnect(userInitiated = false)

        manualDisconnect = false
        isConnecting = true
        synchronized(rxLock) { rxBuffer.setLength(0) }
        mainHandler.post { graphView.clear() }

        val devName = device.name ?: device.address
        setStatusUi("Подключение к $devName...", "#F59E0B")

        mainHandler.removeCallbacks(connectTimeoutRunnable)
        mainHandler.postDelayed(connectTimeoutRunnable, 8000L)

        bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread { setStatusUi("Запрос MTU...", "#F59E0B") }
                if (!gatt.requestMtu(256)) {
                    gatt.discoverServices()
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mainHandler.removeCallbacks(connectTimeoutRunnable)
                val wasManual = manualDisconnect
                disconnect(userInitiated = wasManual)
                runOnUiThread {
                    setStatusUi(if (wasManual) "Отключено" else "Связь потеряна", "#EF4444")
                }
                if (!wasManual) {
                    scheduleAutoReconnect(2000L)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            runOnUiThread { setStatusUi("Поиск каналов (MTU $mtu)...", "#F59E0B") }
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
                runOnUiThread { setStatusUi("Не найден UART канал", "#EF4444") }
                disconnect(userInitiated = false)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                markReady(gatt)
            }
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

        runOnUiThread { setStatusUi("Подключено: $devName", "#22C55E") }
        sendCommand("T", silent = true)
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val str = String(bytes, Charsets.UTF_8)
        val readyLines = mutableListOf<String>()

        synchronized(rxLock) {
            rxBuffer.append(str)
            if (rxBuffer.length > 2048) {
                rxBuffer.setLength(0)
                return
            }
            while (true) {
                val nlIdx = rxBuffer.indexOf("\n")
                if (nlIdx == -1) break
                val line = rxBuffer.substring(0, nlIdx).trim()
                rxBuffer.delete(0, nlIdx + 1)
                if (line.isNotEmpty()) readyLines.add(line)
            }
        }

        for (line in readyLines) {
            parseTelemetry(line)
        }
    }

    private fun parseTelemetry(line: String) {
        // 0. Синхронизация параметров алгоритма ($PAR,...)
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

        // 1. Настройки контроллера ($CFG,...)
        if (line.startsWith("\$CFG,") && line.endsWith("*")) {
            val d = line.removePrefix("\$CFG,").removeSuffix("*").split(",")
            if (d.size >= 3) {
                runOnUiThread {
                    try {
                        val canRo = d[0].toInt() == 1
                        val bench = d[1].toInt() == 1
                        val customLock = d[2].toInt()

                        if (canRo) {
                            btnReadOnly.text = "CAN: ЧТЕНИЕ"
                            btnReadOnly.setTextColor(Color.parseColor("#38BDF8"))
                            btnReadOnly.strokeColor = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
                            btnReadOnly.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#141923"))
                        } else {
                            btnReadOnly.text = "CAN: TX 0x2C0"
                            btnReadOnly.setTextColor(Color.parseColor("#0B0E14"))
                            btnReadOnly.strokeColor = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                            btnReadOnly.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                        }

                        if (bench) {
                            btnBench.text = "Стенд: ВКЛ"
                            btnBench.setTextColor(Color.parseColor("#0B0E14"))
                            btnBench.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                        } else {
                            btnBench.text = "Стенд"
                            btnBench.setTextColor(Color.parseColor("#94A3B8"))
                            btnBench.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#141923"))
                        }

                        btnAwd.text = if (currentMode == 2) "AWD $customLock%" else "AWD"
                    } catch (_: Exception) {}
                }
            }
            return
        }

        // 2. Пакет CAN-сниффера ($CAN,...)
        if (line == "\$CAN_EMPTY*") {
            runOnUiThread {
                canMap.clear()
                renderSnifferList()
            }
            return
        }
        if (line.startsWith("\$CAN,") && line.endsWith("*")) {
            val d = line.removePrefix("\$CAN,").removeSuffix("*").split(",")
            if (d.size >= 4) {
                runOnUiThread {
                    try {
                        val idHex = d[0]
                        val dlc = d[1].toInt()
                        val dataHex = d[2].chunked(2).joinToString(" ")
                        val cnt = d[3].toLong()
                        canMap[idHex] = CanEntry(idHex, dlc, dataHex, cnt, System.currentTimeMillis())
                        while (canMap.size > 50) {
                            val firstKey = canMap.keys.firstOrNull() ?: break
                            canMap.remove(firstKey)
                        }
                        renderSnifferList()
                    } catch (_: Exception) {}
                }
            }
            return
        }

        // 3. График
        if (line.startsWith("Tgt_A:")) {
            try {
                val parts = line.split(",")
                val tgt = parts[0].removePrefix("Tgt_A:").toFloat()
                val act = parts[1].removePrefix("Act_A:").toFloat()
                runOnUiThread { graphView.addPoints(tgt, act) }
            } catch (_: Exception) {}
            return
        }

        // 4. Основная телеметрия ($HDX,...)
        if (!line.startsWith("\$HDX,") || !line.endsWith("*")) return
        val d = line.removePrefix("\$HDX,").removeSuffix("*").split(",")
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
                val engineTempC = d[10].toFloat()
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

                // Верхние 4 чипа
                tvChipCan.text = if (canOnline) "CAN: OK" else "CAN: OFF"
                tvChipCan.setTextColor(Color.parseColor(if (canOnline) "#22C55E" else "#EF4444"))

                tvChipLock.text = "Сжат: $targetLock%"
                tvChipLock.setTextColor(
                    Color.parseColor(
                        when {
                            targetLock > 60 -> "#F59E0B"
                            targetLock > 0 -> "#38BDF8"
                            else -> "#94A3B8"
                        }
                    )
                )

                tvChipTemp.text = "Масло: ${currentTempC}°"
                tvChipTemp.setTextColor(Color.parseColor(if (currentTempC > pMaxTempC - 10) "#EF4444" else "#CBD5E1"))

                tvChipCurrent.text = String.format(Locale.US, "Ток: %.2fА", measuredCurrentA)

                graphView.addPoints(targetCurrentA, measuredCurrentA)

                tvFl.text = String.format(Locale.US, "%.1f км/ч", flSpeed)
                tvFr.text = String.format(Locale.US, "%.1f км/ч", frSpeed)
                tvRl.text = String.format(Locale.US, "%.1f км/ч", rlSpeed)
                tvRr.text = String.format(Locale.US, "%.1f км/ч", rrSpeed)
                tvWheelSlip.text = String.format(Locale.US, "РАЗНИЦА ОСЕЙ: %+.1f км/ч", slipDiff)
                tvWheelSlip.setTextColor(Color.parseColor(if (abs(slipDiff) > pSlipStart) "#F59E0B" else "#22C55E"))

                tvCanSpeed.text = "$vehicleSpeed км/ч"
                tvCanRpm.text = "$engineRPM RPM"
                tvCanGas.text = "$pedalPercent%"
                tvCanSteer.text = String.format(Locale.US, "%.0f °C", engineTempC)
                tvCanBrake.text = if (isBraking) "НАЖАТ" else "ОТПУЩЕН"
                tvCanBrake.setTextColor(Color.parseColor(if (isBraking) "#EF4444" else "#22C55E"))
                tvCanPwm.text = "$currentPWM / 255"

                tvDiagHydr.text = if (hydrFault) "Гидравлика: АВАРИЯ ДАВЛЕНИЯ" else "Гидравлика: OK"
                tvDiagHydr.setTextColor(Color.parseColor(if (hydrFault) "#EF4444" else "#22C55E"))

                tvDiagCan.text = if (canOnline) "CAN-шина: ONLINE" else "CAN-шина: НЕТ ДАННЫХ"
                tvDiagCan.setTextColor(Color.parseColor(if (canOnline) "#22C55E" else "#EF4444"))

                tvDiagOil.text = "Масло Haldex: $currentTempC °C ($tempMv мВ)"
                tvDiagPump.text = if (isPumpActive) "Насос V181: ВКЛ" else "Насос V181: ВЫКЛ"
                tvDiagCut.text = if (emergencyCut) "Отсечки: EMERGENCY CUT" else "Отсечки: НЕТ"
                tvDiagCurrent.text = String.format(Locale.US, "Ток: %.2f А (Цель: %.2f А)", measuredCurrentA, targetCurrentA)

                tvAwdLockValue.text = "$targetLock%"
                tvAwdPressure.text = String.format(Locale.US, "Давление ~%.1f bar", (targetLock / 100.0) * 35.0)
                tvAwdAmps.text = String.format(Locale.US, "Цель: %.2f А", targetCurrentA)

                btnEco.backgroundTintList = ColorStateList.valueOf(
                    Color.parseColor(if (currentMode == 0) "#22C55E" else "#1B2230")
                )
                btnEco.setTextColor(Color.parseColor(if (currentMode == 0) "#0B0E14" else "#94A3B8"))

                if (isFaultBlocked) {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#11151E"))
                    btnAuto.setTextColor(Color.parseColor("#475569"))
                } else {
                    btnAuto.backgroundTintList = ColorStateList.valueOf(
                        Color.parseColor(if (currentMode == 1) "#38BDF8" else "#1B2230")
                    )
                    btnAuto.setTextColor(Color.parseColor(if (currentMode == 1) "#0B0E14" else "#94A3B8"))
                }

                btnAwd.backgroundTintList = ColorStateList.valueOf(
                    Color.parseColor(if (currentMode == 2) "#F59E0B" else "#1B2230")
                )
                btnAwd.setTextColor(Color.parseColor(if (currentMode == 2) "#0B0E14" else "#94A3B8"))

                if (isPumpActive) {
                    btnPump.text = "Насос: ВКЛ"
                    btnPump.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
                    btnPump.strokeColor = ColorStateList.valueOf(Color.parseColor("#22C55E"))
                    btnPump.setTextColor(Color.parseColor("#0B0E14"))
                } else {
                    btnPump.text = "Насос: ВЫКЛ"
                    btnPump.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#141923"))
                    btnPump.strokeColor = ColorStateList.valueOf(Color.parseColor("#232B3B"))
                    btnPump.setTextColor(Color.parseColor("#94A3B8"))
                }
            } catch (_: Exception) {}
        }
    }

    private fun renderSnifferList() {
        tvSnifferCount.text = "Уникальных ID: ${canMap.size} / 50"
        if (canMap.isEmpty()) {
            tvSnifferList.text = "Буфер пуст. Нажмите «Обновить» при включённом зажигании."
            return
        }
        val sorted = canMap.values.sortedBy { it.id }
        val sb = StringBuilder()
        for (e in sorted) {
            sb.append(String.format(Locale.US, "0x%-4s [%d]  %-23s  #%d\n", e.id, e.dlc, e.hexData, e.count))
        }
        tvSnifferList.text = sb.toString().trimEnd()
    }

    private fun sendCommand(cmd: String, silent: Boolean = false) {
        if (!isConnected || writeCharacteristic == null || bluetoothGatt == null) {
            if (!silent) Toast.makeText(this, "Нет связи с модулем!", Toast.LENGTH_SHORT).show()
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
        mainHandler.removeCallbacks(snifferAutoRunnable)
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
            runOnUiThread { setStatusUi("Отключено", "#94A3B8") }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        disconnect(userInitiated = true)
    }
}