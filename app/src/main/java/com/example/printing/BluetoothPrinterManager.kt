package com.example.printing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates Android Bluetooth discovery, pairing, connection lifecycle, saved printer profiles,
 * and sequential thermal printing operations.
 *
 * Design guarantees:
 * - Never requests Bluetooth permissions at application startup.
 * - Never automatically pairs with arbitrary nearby devices or injects PINs silently.
 * - Never invents battery level, signal strength, paper width, or physical print confirmation.
 * - Safely unregisters BroadcastReceivers and closes RFCOMM sockets on cancel/cleanup/logout.
 */
class BluetoothPrinterManager(
    private val context: Context,
    private val repository: PrinterPreferencesRepository = PrinterPreferencesRepository(context),
    private val transportFactory: (() -> BluetoothAdapter?) -> PrinterTransport = { EscPosPrinterTransport(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
) {
    private val appContext = context.applicationContext
    private val operationMutex = Mutex()
    private val transport: PrinterTransport = transportFactory(::resolveBluetoothAdapter)

    private var discoveryReceiver: BroadcastReceiver? = null
    private var bondReceiver: BroadcastReceiver? = null
    private var activeConnectJob: Job? = null
    private var currentWorkspaceId: String? = null

    private val _savedProfiles = MutableStateFlow<List<ThermalPrinterProfile>>(repository.loadSavedProfiles())
    val savedProfiles: StateFlow<List<ThermalPrinterProfile>> = _savedProfiles.asStateFlow()

    private val _preferences = MutableStateFlow<PrinterPreferences>(repository.loadPreferences(null))
    val preferences: StateFlow<PrinterPreferences> = _preferences.asStateFlow()

    private val _connectionState = MutableStateFlow<PrinterConnectionState>(PrinterConnectionState.Idle)
    val connectionState: StateFlow<PrinterConnectionState> = _connectionState.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<DiscoveredBluetoothDevice>>(emptyList())
    val pairedDevices: StateFlow<List<DiscoveredBluetoothDevice>> = _pairedDevices.asStateFlow()

    private val _nearbyDevices = MutableStateFlow<List<DiscoveredBluetoothDevice>>(emptyList())
    val nearbyDevices: StateFlow<List<DiscoveredBluetoothDevice>> = _nearbyDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _lastTransmissionOutcome = MutableStateFlow<PrintTransmissionOutcome?>(null)
    val lastTransmissionOutcome: StateFlow<PrintTransmissionOutcome?> = _lastTransmissionOutcome.asStateFlow()

    fun bindWorkspace(workspaceId: String?) {
        currentWorkspaceId = workspaceId
        _savedProfiles.value = repository.loadSavedProfiles()
        _preferences.value = repository.loadPreferences(workspaceId)
        refreshBluetoothAvailability()
    }

    /**
     * Cancels active scan/connect jobs and drops active connection on logout or workspace switch
     * so sensitive print state never leaks across sessions.
     */
    fun onSessionCleared() {
        stopDiscovery()
        activeConnectJob?.cancel()
        activeConnectJob = null
        scope.launch {
            operationMutex.withLock {
                transport.disconnect()
            }
            _connectionState.value = PrinterConnectionState.Idle
            _lastTransmissionOutcome.value = null
        }
    }

    fun resolveBluetoothAdapter(): BluetoothAdapter? {
        val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    fun isBluetoothHardwareAvailable(): Boolean = resolveBluetoothAdapter() != null

    fun isBluetoothEnabled(): Boolean = resolveBluetoothAdapter()?.isEnabled == true

    fun refreshBluetoothAvailability() {
        val adapter = resolveBluetoothAdapter()
        if (adapter == null) {
            _connectionState.value = PrinterConnectionState.BluetoothUnavailable
            return
        }
        if (!adapter.isEnabled) {
            if (_connectionState.value !is PrinterConnectionState.Connecting) {
                _connectionState.value = PrinterConnectionState.BluetoothDisabled
            }
            return
        }
        val activeAddr = transport.connectedAddress
        if (transport.isConnected && activeAddr != null) {
            val profile = _savedProfiles.value.firstOrNull { it.address.equals(activeAddr, ignoreCase = true) }
                ?: ThermalPrinterProfile(address = activeAddr, deviceName = activeAddr)
            _connectionState.value = PrinterConnectionState.Connected(
                profile = profile,
                batteryPercent = transport.readBatteryPercentOrNull()
            )
            return
        }
        val defaultProfile = repository.getDefaultProfile()
        _connectionState.value = if (defaultProfile != null) {
            PrinterConnectionState.Disconnected(defaultProfile)
        } else {
            PrinterConnectionState.Idle
        }
    }

    /**
     * Produces the concise status badge displayed under Account -> Preferences -> Printer Settings.
     * Never invokes Bluetooth permission prompts.
     */
    fun accountSummaryBadge(isTamil: Boolean): String {
        val state = _connectionState.value
        val defaultProfile = repository.getDefaultProfile()
        return when {
            state is PrinterConnectionState.Connected ->
                if (isTamil) "இணைக்கப்பட்டது · ${state.profile.displayName}"
                else "Connected · ${state.profile.displayName}"
            !isBluetoothHardwareAvailable() ->
                if (isTamil) "புளூடூத் இல்லை" else "No Bluetooth"
            defaultProfile == null ->
                if (isTamil) "அமைக்கப்படவில்லை" else "Not configured"
            !isBluetoothEnabled() ->
                if (isTamil) "புளூடூத் அணைப்பு" else "Bluetooth OFF"
            state is PrinterConnectionState.Connecting ->
                if (isTamil) "இணைக்கிறது…" else "Connecting…"
            else ->
                if (isTamil) "${defaultProfile.displayName} · துண்டிக்கப்பட்டது"
                else "${defaultProfile.displayName} · Disconnected"
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshPairedDevices(): Boolean {
        val adapter = resolveBluetoothAdapter()
        if (adapter == null) {
            _connectionState.value = PrinterConnectionState.BluetoothUnavailable
            return false
        }
        if (!adapter.isEnabled) {
            _connectionState.value = PrinterConnectionState.BluetoothDisabled
            return false
        }
        val missing = BluetoothPermissionHelper.missingPermissions(
            appContext,
            BluetoothPermissionHelper.requiredConnectPermissions()
        )
        if (missing.isNotEmpty()) {
            _connectionState.value = PrinterConnectionState.PermissionRequired(missing)
            return false
        }
        val savedAddrs = _savedProfiles.value.map { it.address.uppercase() }.toSet()
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        _pairedDevices.value = bonded
            .mapNotNull { device ->
                val addr = device.address?.trim()?.uppercase() ?: return@mapNotNull null
                DiscoveredBluetoothDevice(
                    address = addr,
                    name = device.name?.trim().orEmpty().ifBlank { addr },
                    isPaired = true,
                    isSaved = addr in savedAddrs,
                    deviceClassLabel = describeDeviceClass(device.bluetoothClass)
                )
            }
            .distinctBy { it.address }
            .sortedBy { it.displayName.lowercase() }
        return true
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery(): Boolean {
        val adapter = resolveBluetoothAdapter()
        if (adapter == null) {
            _connectionState.value = PrinterConnectionState.BluetoothUnavailable
            return false
        }
        if (!adapter.isEnabled) {
            _connectionState.value = PrinterConnectionState.BluetoothDisabled
            return false
        }
        val missing = BluetoothPermissionHelper.missingPermissions(
            appContext,
            BluetoothPermissionHelper.requiredDiscoveryPermissions()
        )
        if (missing.isNotEmpty()) {
            _connectionState.value = PrinterConnectionState.PermissionRequired(missing)
            return false
        }
        refreshPairedDevices()
        stopDiscovery()
        _nearbyDevices.value = emptyList()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        val addr = device?.address?.trim()?.uppercase() ?: return
                        val rawName = runCatching { device.name }.getOrNull()?.trim().orEmpty()
                        val isBonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                        val savedAddrs = _savedProfiles.value.map { it.address.uppercase() }.toSet()
                        val entry = DiscoveredBluetoothDevice(
                            address = addr,
                            name = rawName.ifBlank { addr },
                            isPaired = isBonded,
                            isSaved = addr in savedAddrs,
                            deviceClassLabel = describeDeviceClass(runCatching { device.bluetoothClass }.getOrNull())
                        )
                        val existing = _nearbyDevices.value.toMutableList()
                        val idx = existing.indexOfFirst { it.address == addr }
                        if (idx >= 0) {
                            // Prefer non-empty friendly name if a subsequent broadcast supplies it
                            if (existing[idx].name == addr && rawName.isNotBlank()) {
                                existing[idx] = entry
                            }
                        } else {
                            existing.add(entry)
                        }
                        _nearbyDevices.value = existing
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        _isScanning.value = false
                        if (_connectionState.value is PrinterConnectionState.Scanning) {
                            refreshBluetoothAvailability()
                        }
                        unregisterDiscoveryReceiver()
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        registerSafeReceiver(receiver, filter)
        discoveryReceiver = receiver

        val started = runCatching {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            adapter.startDiscovery()
        }.getOrDefault(false)
        _isScanning.value = started
        if (started) {
            _connectionState.value = PrinterConnectionState.Scanning
        } else {
            unregisterDiscoveryReceiver()
            refreshBluetoothAvailability()
        }
        return started
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery() {
        runCatching {
            val adapter = resolveBluetoothAdapter()
            if (adapter != null && BluetoothPermissionHelper.hasDiscoveryPermissions(appContext) && adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        }
        _isScanning.value = false
        unregisterDiscoveryReceiver()
        if (_connectionState.value is PrinterConnectionState.Scanning) {
            refreshBluetoothAvailability()
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(address: String, deviceName: String) {
        val adapter = resolveBluetoothAdapter()
        if (adapter == null) {
            _connectionState.value = PrinterConnectionState.BluetoothUnavailable
            return
        }
        if (!adapter.isEnabled) {
            _connectionState.value = PrinterConnectionState.BluetoothDisabled
            return
        }
        val missing = BluetoothPermissionHelper.missingPermissions(
            appContext,
            BluetoothPermissionHelper.requiredConnectPermissions()
        )
        if (missing.isNotEmpty()) {
            _connectionState.value = PrinterConnectionState.PermissionRequired(missing)
            return
        }

        val normalized = address.trim().uppercase()
        val label = deviceName.trim().ifBlank { normalized }
        stopDiscovery()
        unregisterBondReceiver()
        activeConnectJob?.cancel()

        val remote = runCatching { adapter.getRemoteDevice(normalized) }.getOrNull()
        if (remote == null) {
            _connectionState.value = PrinterConnectionState.Failed(
                deviceName = label,
                address = normalized,
                reason = PrinterErrorReason.PRINTER_UNREACHABLE,
                detail = "Invalid Bluetooth address"
            )
            return
        }

        // If device is not yet paired, use Android's native system pairing dialog (never auto-inject PIN)
        if (remote.bondState != BluetoothDevice.BOND_BONDED) {
            _connectionState.value = PrinterConnectionState.Connecting(
                deviceName = label,
                address = normalized,
                stage = ConnectionStage.PAIRING
            )
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                    val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (dev?.address?.equals(normalized, ignoreCase = true) != true) return
                    val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val prev = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                    when (state) {
                        BluetoothDevice.BOND_BONDED -> {
                            unregisterBondReceiver()
                            refreshPairedDevices()
                            openSocketConnection(normalized, label)
                        }
                        BluetoothDevice.BOND_NONE -> if (prev == BluetoothDevice.BOND_BONDING) {
                            unregisterBondReceiver()
                            _connectionState.value = PrinterConnectionState.Failed(
                                deviceName = label,
                                address = normalized,
                                reason = PrinterErrorReason.PAIRING_REJECTED
                            )
                        }
                    }
                }
            }
            registerSafeReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
            bondReceiver = receiver
            val bondStarted = runCatching { remote.createBond() }.getOrDefault(false)
            if (!bondStarted) {
                unregisterBondReceiver()
                _connectionState.value = PrinterConnectionState.Failed(
                    deviceName = label,
                    address = normalized,
                    reason = PrinterErrorReason.PAIRING_REJECTED
                )
            }
            return
        }

        openSocketConnection(normalized, label)
    }

    private fun openSocketConnection(normalizedAddress: String, displayLabel: String) {
        activeConnectJob?.cancel()
        activeConnectJob = scope.launch {
            _connectionState.value = PrinterConnectionState.Connecting(
                deviceName = displayLabel,
                address = normalizedAddress,
                stage = ConnectionStage.CONNECTING
            )
            val result = operationMutex.withLock {
                transport.connect(normalizedAddress)
            }
            result.onSuccess {
                val existing = _savedProfiles.value.firstOrNull { it.address.equals(normalizedAddress, ignoreCase = true) }
                val profile = (existing ?: ThermalPrinterProfile(
                    address = normalizedAddress,
                    deviceName = displayLabel,
                    paperWidth = PaperWidthMm.MM_58,
                    printableDotsWidth = PaperWidthMm.MM_58.defaultPrintableDots
                )).copy(lastConnectedAtMillis = System.currentTimeMillis())
                _savedProfiles.value = repository.saveOrUpdateProfile(profile, setAsDefaultIfFirst = true)
                _preferences.value = repository.loadPreferences(currentWorkspaceId)
                _connectionState.value = PrinterConnectionState.Connected(
                    profile = profile,
                    batteryPercent = transport.readBatteryPercentOrNull()
                )
            }.onFailure { err ->
                val reason = when {
                    err.message?.contains("CONNECTION_TIMEOUT", ignoreCase = true) == true -> PrinterErrorReason.CONNECTION_TIMEOUT
                    err.message?.contains("BLUETOOTH_DISABLED", ignoreCase = true) == true -> PrinterErrorReason.BLUETOOTH_DISABLED
                    err.message?.contains("BLUETOOTH_UNAVAILABLE", ignoreCase = true) == true -> PrinterErrorReason.BLUETOOTH_UNAVAILABLE
                    else -> PrinterErrorReason.PRINTER_UNREACHABLE
                }
                _connectionState.value = PrinterConnectionState.Failed(
                    deviceName = displayLabel,
                    address = normalizedAddress,
                    reason = reason,
                    detail = err.message.orEmpty()
                )
            }
        }
    }

    fun cancelConnecting() {
        unregisterBondReceiver()
        activeConnectJob?.cancel()
        activeConnectJob = null
        scope.launch {
            operationMutex.withLock {
                transport.disconnect()
            }
            refreshBluetoothAvailability()
        }
    }

    fun disconnect() {
        activeConnectJob?.cancel()
        activeConnectJob = null
        scope.launch {
            operationMutex.withLock {
                transport.disconnect()
            }
            _connectionState.value = PrinterConnectionState.Disconnected(repository.getDefaultProfile())
        }
    }

    /**
     * Sends the synthetic Unicode compatibility test page to the currently connected printer
     * (or connects to the default saved printer first when auto-reconnect is enabled).
     * Never writes any job, customer, payment, or financial record.
     */
    fun sendCompatibilityTest(
        targetProfile: ThermalPrinterProfile? = null,
        onResult: (PrintTransmissionOutcome) -> Unit = {}
    ) {
        scope.launch {
            val profile = targetProfile
                ?: (_connectionState.value as? PrinterConnectionState.Connected)?.profile
                ?: repository.getDefaultProfile()
            if (profile == null) {
                val fail = PrintTransmissionOutcome.Failed(PrinterErrorReason.NO_PRINTER_SELECTED)
                _lastTransmissionOutcome.value = fail
                onResult(fail)
                return@launch
            }
            if (!transport.isConnected || !transport.connectedAddress.equals(profile.address, ignoreCase = true)) {
                val conn = operationMutex.withLock { transport.connect(profile.address) }
                if (conn.isFailure) {
                    val fail = PrintTransmissionOutcome.Failed(
                        reason = PrinterErrorReason.PRINTER_UNREACHABLE,
                        detail = conn.exceptionOrNull()?.message.orEmpty()
                    )
                    _lastTransmissionOutcome.value = fail
                    onResult(fail)
                    return@launch
                }
                _savedProfiles.value = repository.markConnected(profile.address)
                _connectionState.value = PrinterConnectionState.Connected(
                    profile = profile,
                    batteryPercent = transport.readBatteryPercentOrNull()
                )
            }

            val bitmap = UnicodeRasterRenderer.renderCompatibilityTestBitmap(
                paperWidth = profile.paperWidth,
                printableDotsWidth = profile.clampedPrintableDots()
            )
            val payload = UnicodeRasterRenderer.encodeEscPos(
                bitmap = bitmap,
                protocol = profile.protocol,
                feedLinesAfterPrint = profile.feedLinesAfterPrint
            )
            bitmap.recycle()

            val outcome = operationMutex.withLock {
                transport.writeChunked(payload = payload, isCompatibilityTest = true)
            }
            if (outcome is PrintTransmissionOutcome.SentToPrinter) {
                _savedProfiles.value = repository.recordCompatibilityStatus(
                    address = profile.address,
                    status = CompatibilityStatus.TEST_SENT_AWAITING_CONFIRMATION
                )
            }
            _lastTransmissionOutcome.value = outcome
            onResult(outcome)
        }
    }

    /**
     * Transmits an already-built customer receipt raster element list to the target/default printer.
     * - Blocks printing when the selected profile is marked INCOMPATIBLE or outside safe paper dot bounds.
     * - Performs bitmap rendering and ESC/POS encoding off the main UI thread (Dispatchers.Default).
     * - Never creates or mutates any Room financial record.
     */
    suspend fun printRasterDocument(
        elements: List<UnicodeRasterRenderer.RasterElement>,
        targetProfile: ThermalPrinterProfile? = null,
        copies: Int = 1
    ): PrintTransmissionOutcome {
        val profile = targetProfile
            ?: (_connectionState.value as? PrinterConnectionState.Connected)?.profile
            ?: repository.getDefaultProfile()
            ?: return PrintTransmissionOutcome.Failed(PrinterErrorReason.NO_PRINTER_SELECTED)

        if (profile.isBlockedForFinancialReceipt()) {
            val detailMsg = if (profile.requiresPhysicalVerificationBeforeFinancialPrint()) {
                "Profile ${profile.displayName} (80mm / ${profile.printableDotsWidth}px) requires separate physical Compatibility Test verification before printing customer financial receipts."
            } else {
                "Profile ${profile.displayName} (${profile.paperWidth.widthMm}mm / ${profile.printableDotsWidth}px) is marked incompatible or exceeds safe width."
            }
            return PrintTransmissionOutcome.Failed(
                reason = PrinterErrorReason.INCOMPATIBLE_CONFIGURATION,
                detail = detailMsg
            )
        }

        if (!transport.isConnected || !transport.connectedAddress.equals(profile.address, ignoreCase = true)) {
            val conn = operationMutex.withLock { transport.connect(profile.address) }
            if (conn.isFailure) {
                return PrintTransmissionOutcome.Failed(
                    reason = PrinterErrorReason.PRINTER_UNREACHABLE,
                    detail = conn.exceptionOrNull()?.message.orEmpty()
                )
            }
            _savedProfiles.value = repository.markConnected(profile.address)
            _connectionState.value = PrinterConnectionState.Connected(
                profile = profile,
                batteryPercent = transport.readBatteryPercentOrNull()
            )
        }

        val payload = kotlinx.coroutines.withContext(Dispatchers.Default) {
            val dots = profile.clampedPrintableDots()
            val bmp = UnicodeRasterRenderer.renderMonochromeBitmap(elements, dots)
            try {
                require(bmp.width == (dots / 8) * 8) {
                    "Rendered bitmap width ${bmp.width} does not match expected printable width ${(dots / 8) * 8}"
                }
                UnicodeRasterRenderer.encodeEscPos(
                    bitmap = bmp,
                    protocol = profile.protocol,
                    feedLinesAfterPrint = profile.feedLinesAfterPrint
                )
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

        val safeCopies = copies.coerceIn(1, 3)
        var totalSent = 0
        var lastTimestamp = System.currentTimeMillis()
        for (copyIdx in 0 until safeCopies) {
            val outcome = operationMutex.withLock {
                transport.writeChunked(payload = payload, isCompatibilityTest = false)
            }
            when (outcome) {
                is PrintTransmissionOutcome.SentToPrinter -> {
                    totalSent += outcome.bytesSent
                    lastTimestamp = outcome.sentAtMillis
                }
                is PrintTransmissionOutcome.UncertainPartialTransmission -> {
                    _lastTransmissionOutcome.value = outcome
                    return outcome
                }
                is PrintTransmissionOutcome.Failed -> {
                    _lastTransmissionOutcome.value = outcome
                    return outcome
                }
            }
        }
        val finalOutcome = PrintTransmissionOutcome.SentToPrinter(
            bytesSent = totalSent,
            sentAtMillis = lastTimestamp,
            isCompatibilityTest = false
        )
        _lastTransmissionOutcome.value = finalOutcome
        return finalOutcome
    }

    fun confirmCompatibilityTestResult(address: String, printedClearly: Boolean) {
        val status = if (printedClearly) {
            CompatibilityStatus.USER_CONFIRMED
        } else {
            CompatibilityStatus.INCOMPATIBLE
        }
        _savedProfiles.value = repository.recordCompatibilityStatus(address, status)
        val current = _connectionState.value
        if (current is PrinterConnectionState.Connected && current.profile.address.equals(address, ignoreCase = true)) {
            _connectionState.value = current.copy(
                profile = current.profile.copy(
                    compatibilityStatus = status,
                    lastVerifiedAtMillis = if (printedClearly) System.currentTimeMillis() else current.profile.lastVerifiedAtMillis
                )
            )
        }
    }

    fun clearLastTransmissionOutcome() {
        _lastTransmissionOutcome.value = null
    }

    fun setDefaultPrinter(address: String) {
        repository.setDefaultPrinter(address)
        _preferences.value = repository.loadPreferences(currentWorkspaceId)
    }

    fun renameSavedPrinter(address: String, nickname: String) {
        _savedProfiles.value = repository.renameProfile(address, nickname)
        val current = _connectionState.value
        if (current is PrinterConnectionState.Connected && current.profile.address.equals(address, ignoreCase = true)) {
            val updated = _savedProfiles.value.firstOrNull { it.address.equals(address, ignoreCase = true) }
            if (updated != null) {
                _connectionState.value = current.copy(profile = updated)
            }
        }
    }

    fun updateProfileConfiguration(
        address: String,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        protocol: PrinterProtocol,
        feedLinesAfterPrint: Int
    ) {
        _savedProfiles.value = repository.updateProfileConfiguration(
            address = address,
            paperWidth = paperWidth,
            printableDotsWidth = printableDotsWidth,
            protocol = protocol,
            feedLinesAfterPrint = feedLinesAfterPrint
        )
        val current = _connectionState.value
        if (current is PrinterConnectionState.Connected && current.profile.address.equals(address, ignoreCase = true)) {
            val updated = _savedProfiles.value.firstOrNull { it.address.equals(address, ignoreCase = true) }
            if (updated != null) {
                _connectionState.value = current.copy(profile = updated)
            }
        }
    }

    fun removeSavedPrinter(address: String) {
        if (transport.connectedAddress.equals(address, ignoreCase = true)) {
            disconnect()
        }
        _savedProfiles.value = repository.removeProfile(address)
        _preferences.value = repository.loadPreferences(currentWorkspaceId)
        refreshBluetoothAvailability()
    }

    fun savePreferences(preferences: PrinterPreferences) {
        repository.savePreferences(currentWorkspaceId, preferences)
        _preferences.value = repository.loadPreferences(currentWorkspaceId)
    }

    private fun registerSafeReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
    }

    private fun unregisterDiscoveryReceiver() {
        discoveryReceiver?.let {
            runCatching { appContext.unregisterReceiver(it) }
        }
        discoveryReceiver = null
    }

    private fun unregisterBondReceiver() {
        bondReceiver?.let {
            runCatching { appContext.unregisterReceiver(it) }
        }
        bondReceiver = null
    }

    private fun describeDeviceClass(btClass: BluetoothClass?): String {
        if (btClass == null) return ""
        return when (btClass.majorDeviceClass) {
            BluetoothClass.Device.Major.IMAGING -> "Imaging / Printer"
            BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
            BluetoothClass.Device.Major.MISC -> "Bluetooth Device"
            else -> ""
        }
    }
}
