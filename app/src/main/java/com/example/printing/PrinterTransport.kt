package com.example.printing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID

/**
 * Hardware-agnostic thermal printer transport contract.
 * Keeps Bluetooth RFCOMM communication decoupled from UI, receipt rendering, and financial data.
 */
interface PrinterTransport {
    val isConnected: Boolean
    val connectedAddress: String?
    suspend fun connect(address: String, timeoutMillis: Long = 12_000L): Result<Unit>
    suspend fun writeChunked(
        payload: ByteArray,
        chunkSize: Int = 512,
        interChunkDelayMillis: Long = 18L,
        isCompatibilityTest: Boolean = false
    ): PrintTransmissionOutcome
    suspend fun disconnect()
    fun readBatteryPercentOrNull(): Int? = null
}

/**
 * Native Android Bluetooth Classic SPP (RFCOMM) transport for ESC/POS thermal printers (e.g., SRS588).
 *
 * - Cancels active discovery before opening a socket.
 * - Tries standard secure SPP first, falling back to insecure RFCOMM when portable printers
 *   require legacy SSP/PIN pairing compatibility.
 * - Reports partial transmissions as UncertainPartialTransmission rather than retrying blindly.
 */
class EscPosPrinterTransport(
    private val adapterProvider: () -> BluetoothAdapter?
) : PrinterTransport {

    private var socket: BluetoothSocket? = null
    private var activeAddress: String? = null

    override val isConnected: Boolean
        get() = socket?.isConnected == true

    override val connectedAddress: String?
        get() = if (isConnected) activeAddress else null

    @SuppressLint("MissingPermission")
    override suspend fun connect(address: String, timeoutMillis: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            val adapter = adapterProvider()
                ?: return@withContext Result.failure(IllegalStateException(PrinterErrorReason.BLUETOOTH_UNAVAILABLE.name))
            if (!adapter.isEnabled) {
                return@withContext Result.failure(IllegalStateException(PrinterErrorReason.BLUETOOTH_DISABLED.name))
            }
            disconnectInternal()
            val normalized = address.trim().uppercase()
            val device = try {
                adapter.getRemoteDevice(normalized)
            } catch (e: IllegalArgumentException) {
                return@withContext Result.failure(e)
            }

            runCatching {
                adapter.cancelDiscovery()
            }

            try {
                withTimeout(timeoutMillis) {
                    val connectedSocket = openRfcommSocket(device)
                    socket = connectedSocket
                    activeAddress = normalized
                }
                Result.success(Unit)
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                disconnectInternal()
                Result.failure(IOException("CONNECTION_TIMEOUT", e))
            } catch (e: Exception) {
                disconnectInternal()
                Result.failure(e)
            }
        }

    @SuppressLint("MissingPermission")
    private fun openRfcommSocket(device: android.bluetooth.BluetoothDevice): BluetoothSocket {
        // Attempt 1: Standard SPP RFCOMM
        val secureAttempt = runCatching {
            device.createRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        }
        if (secureAttempt.isSuccess) return secureAttempt.getOrThrow()

        // Attempt 2: Insecure RFCOMM fallback (widely required by 58mm SRS588 / POS58 printers)
        val insecureAttempt = runCatching {
            device.createInsecureRfcommSocketToServiceRecord(SPP_UUID).also { it.connect() }
        }
        if (insecureAttempt.isSuccess) return insecureAttempt.getOrThrow()

        throw insecureAttempt.exceptionOrNull()
            ?: secureAttempt.exceptionOrNull()
            ?: IOException("Unable to open Bluetooth SPP socket")
    }

    override suspend fun writeChunked(
        payload: ByteArray,
        chunkSize: Int,
        interChunkDelayMillis: Long,
        isCompatibilityTest: Boolean
    ): PrintTransmissionOutcome = withContext(Dispatchers.IO) {
        val currentSocket = socket
        if (currentSocket == null || !currentSocket.isConnected) {
            return@withContext PrintTransmissionOutcome.Failed(
                reason = PrinterErrorReason.PRINTER_UNREACHABLE,
                detail = "Printer is not connected"
            )
        }
        val chunks = UnicodeRasterRenderer.chunkPayload(payload, chunkSize)
        var bytesSent = 0
        try {
            val output = currentSocket.outputStream
            for (chunk in chunks) {
                output.write(chunk)
                output.flush()
                bytesSent += chunk.size
                if (interChunkDelayMillis > 0L) {
                    delay(interChunkDelayMillis)
                }
            }
            PrintTransmissionOutcome.SentToPrinter(
                bytesSent = bytesSent,
                sentAtMillis = System.currentTimeMillis(),
                isCompatibilityTest = isCompatibilityTest
            )
        } catch (e: Exception) {
            disconnectInternal()
            if (bytesSent > 0) {
                PrintTransmissionOutcome.UncertainPartialTransmission(
                    bytesSent = bytesSent,
                    totalBytes = payload.size,
                    detail = e.message.orEmpty()
                )
            } else {
                PrintTransmissionOutcome.Failed(
                    reason = PrinterErrorReason.PRINTER_UNREACHABLE,
                    detail = e.message.orEmpty()
                )
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        disconnectInternal()
    }

    private fun disconnectInternal() {
        runCatching { socket?.close() }
        socket = null
        activeAddress = null
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
