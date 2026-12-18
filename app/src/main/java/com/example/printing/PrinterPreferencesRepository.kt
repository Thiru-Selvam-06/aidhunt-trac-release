package com.example.printing

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local-only persistence for Bluetooth thermal printer profiles and workspace receipt preferences.
 *
 * Isolation rules:
 * - Hardware profiles & Bluetooth addresses remain strictly device-local (never synced to Firestore).
 * - Receipt preferences are scoped per workspaceId so workspaces never leak settings into each other.
 * - Does not touch Room v24 financial tables or pending sync queues.
 */
class PrinterPreferencesRepository(context: Context) {

    private val devicePrefs = context.applicationContext
        .getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
    private val workspacePrefs = context.applicationContext
        .getSharedPreferences(WORKSPACE_PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSavedProfiles(): List<ThermalPrinterProfile> {
        val raw = devicePrefs.getString(KEY_PROFILES_JSON, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val address = obj.optString("address").trim()
                    if (address.isBlank()) continue
                    val paper = PaperWidthMm.fromMm(obj.optInt("paperWidthMm", 58))
                    val dots = obj.optInt("printableDotsWidth", paper.defaultPrintableDots)
                        .coerceIn(paper.minCalibratedDots, paper.maxCalibratedDots)
                    val protocol = runCatching {
                        PrinterProtocol.valueOf(obj.optString("protocol", PrinterProtocol.ESC_POS_RASTER_GS_V0.name))
                    }.getOrDefault(PrinterProtocol.ESC_POS_RASTER_GS_V0)
                    val compat = runCatching {
                        CompatibilityStatus.valueOf(obj.optString("compatibilityStatus", CompatibilityStatus.UNVERIFIED.name))
                    }.getOrDefault(CompatibilityStatus.UNVERIFIED)
                    add(
                        ThermalPrinterProfile(
                            address = address,
                            deviceName = obj.optString("deviceName").ifBlank { address },
                            nickname = obj.optString("nickname"),
                            paperWidth = paper,
                            printableDotsWidth = dots,
                            dpi = obj.optInt("dpi", paper.typicalDpi),
                            protocol = protocol,
                            feedLinesAfterPrint = obj.optInt("feedLinesAfterPrint", 2).coerceIn(1, 6),
                            compatibilityStatus = compat,
                            verifiedConfigFingerprint = obj.optString("verifiedConfigFingerprint", ""),
                            lastVerifiedAtMillis = obj.optLong("lastVerifiedAtMillis", 0L),
                            lastConnectedAtMillis = obj.optLong("lastConnectedAtMillis", 0L),
                            savedAtMillis = obj.optLong("savedAtMillis", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun getDefaultPrinterAddress(): String? =
        devicePrefs.getString(KEY_DEFAULT_ADDRESS, null)?.trim()?.ifBlank { null }

    fun getDefaultProfile(): ThermalPrinterProfile? {
        val profiles = loadSavedProfiles()
        val defaultAddr = getDefaultPrinterAddress()
        return profiles.firstOrNull { it.address.equals(defaultAddr, ignoreCase = true) }
            ?: profiles.firstOrNull()
    }

    fun saveOrUpdateProfile(profile: ThermalPrinterProfile, setAsDefaultIfFirst: Boolean = true): List<ThermalPrinterProfile> {
        val normalizedAddr = profile.address.trim().uppercase()
        require(normalizedAddr.isNotBlank()) { "Printer Bluetooth address is required" }
        val normalized = profile.copy(
            address = normalizedAddr,
            printableDotsWidth = profile.clampedPrintableDots(),
            feedLinesAfterPrint = profile.feedLinesAfterPrint.coerceIn(1, 6)
        )
        val existing = loadSavedProfiles().toMutableList()
        val idx = existing.indexOfFirst { it.address.equals(normalizedAddr, ignoreCase = true) }
        if (idx >= 0) {
            existing[idx] = normalized
        } else {
            existing.add(normalized)
        }
        persistProfiles(existing)
        if (setAsDefaultIfFirst && getDefaultPrinterAddress().isNullOrBlank()) {
            setDefaultPrinter(normalizedAddr)
        }
        return existing
    }

    fun setDefaultPrinter(address: String?) {
        val normalized = address?.trim()?.uppercase()?.ifBlank { null }
        devicePrefs.edit().putString(KEY_DEFAULT_ADDRESS, normalized).apply()
    }

    fun renameProfile(address: String, newNickname: String): List<ThermalPrinterProfile> {
        val updated = loadSavedProfiles().map { profile ->
            if (profile.address.equals(address, ignoreCase = true)) {
                profile.copy(nickname = newNickname.trim())
            } else {
                profile
            }
        }
        persistProfiles(updated)
        return updated
    }

    fun updateProfileConfiguration(
        address: String,
        paperWidth: PaperWidthMm,
        printableDotsWidth: Int,
        protocol: PrinterProtocol,
        feedLinesAfterPrint: Int
    ): List<ThermalPrinterProfile> {
        val updated = loadSavedProfiles().map { profile ->
            if (profile.address.equals(address, ignoreCase = true)) {
                val clampedDots = printableDotsWidth.coerceIn(paperWidth.minCalibratedDots, paperWidth.maxCalibratedDots)
                val configChanged = profile.paperWidth != paperWidth ||
                    profile.clampedPrintableDots() != clampedDots ||
                    profile.protocol != protocol
                profile.copy(
                    paperWidth = paperWidth,
                    printableDotsWidth = clampedDots,
                    dpi = paperWidth.typicalDpi,
                    protocol = protocol,
                    feedLinesAfterPrint = feedLinesAfterPrint.coerceIn(1, 6),
                    compatibilityStatus = if (configChanged) CompatibilityStatus.UNVERIFIED else profile.compatibilityStatus,
                    verifiedConfigFingerprint = if (configChanged) "" else profile.verifiedConfigFingerprint
                )
            } else {
                profile
            }
        }
        persistProfiles(updated)
        return updated
    }

    fun recordCompatibilityStatus(
        address: String,
        status: CompatibilityStatus,
        verifiedAtMillis: Long = System.currentTimeMillis()
    ): List<ThermalPrinterProfile> {
        val updated = loadSavedProfiles().map { profile ->
            if (profile.address.equals(address, ignoreCase = true)) {
                profile.copy(
                    compatibilityStatus = status,
                    verifiedConfigFingerprint = if (status == CompatibilityStatus.USER_CONFIRMED) {
                        profile.configFingerprint()
                    } else {
                        ""
                    },
                    lastVerifiedAtMillis = if (status == CompatibilityStatus.USER_CONFIRMED) verifiedAtMillis else profile.lastVerifiedAtMillis
                )
            } else {
                profile
            }
        }
        persistProfiles(updated)
        return updated
    }

    fun markConnected(address: String, connectedAtMillis: Long = System.currentTimeMillis()): List<ThermalPrinterProfile> {
        val updated = loadSavedProfiles().map { profile ->
            if (profile.address.equals(address, ignoreCase = true)) {
                profile.copy(lastConnectedAtMillis = connectedAtMillis)
            } else {
                profile
            }
        }
        persistProfiles(updated)
        return updated
    }

    /**
     * Removes a saved profile from TRAC local storage only.
     * Never silently unpairs Android Bluetooth system pairings.
     */
    fun removeProfile(address: String): List<ThermalPrinterProfile> {
        val remaining = loadSavedProfiles().filterNot { it.address.equals(address, ignoreCase = true) }
        persistProfiles(remaining)
        if (getDefaultPrinterAddress().equals(address, ignoreCase = true)) {
            setDefaultPrinter(remaining.firstOrNull()?.address)
        }
        return remaining
    }

    fun loadPreferences(workspaceId: String?): PrinterPreferences {
        val wsKey = workspaceKey(workspaceId)
        val raw = workspacePrefs.getString(wsKey, null).orEmpty()
        val defaultAddr = getDefaultPrinterAddress()
        if (raw.isBlank()) {
            return PrinterPreferences(defaultPrinterAddress = defaultAddr)
        }
        return runCatching {
            val obj = JSONObject(raw)
            val contentObj = obj.optJSONObject("content") ?: JSONObject()
            val lang = runCatching {
                ReceiptLanguagePreference.valueOf(obj.optString("receiptLanguage", ReceiptLanguagePreference.FOLLOW_APP.name))
            }.getOrDefault(ReceiptLanguagePreference.FOLLOW_APP)
            val renderMode = runCatching {
                RenderingMode.valueOf(obj.optString("renderingMode", RenderingMode.UNICODE_RASTER.name))
            }.getOrDefault(RenderingMode.UNICODE_RASTER)
            PrinterPreferences(
                printingEnabled = obj.optBoolean("printingEnabled", true),
                autoPrintWorkBill = obj.optBoolean("autoPrintWorkBill", true),
                autoPrintCollectionReceipt = obj.optBoolean("autoPrintCollectionReceipt", true),
                showPreviewBeforeManualPrint = obj.optBoolean("showPreviewBeforeManualPrint", true),
                copies = obj.optInt("copies", 1).coerceIn(1, 3),
                copyPauseSeconds = obj.optInt("copyPauseSeconds", PrinterPreferences.DEFAULT_COPY_PAUSE_SECONDS)
                    .let { if (it in PrinterPreferences.VALID_COPY_PAUSE_SECONDS) it else PrinterPreferences.DEFAULT_COPY_PAUSE_SECONDS },
                receiptLanguage = lang,
                autoReconnect = obj.optBoolean("autoReconnect", true),
                renderingMode = renderMode,
                defaultPrinterAddress = defaultAddr,
                contentPreferences = ReceiptContentPreferences(
                    showBusinessPhone = contentObj.optBoolean("showBusinessPhone", true),
                    showBusinessAddress = contentObj.optBoolean("showBusinessAddress", false),
                    showOwnerOrRecordedBy = contentObj.optBoolean("showOwnerOrRecordedBy", false),
                    showCustomerPhone = contentObj.optBoolean("showCustomerPhone", false),
                    showBusinessLogo = contentObj.optBoolean("showBusinessLogo", false),
                    showFooterNote = contentObj.optBoolean("showFooterNote", false),
                    footerNoteText = contentObj.optString("footerNoteText", "")
                )
            )
        }.getOrDefault(PrinterPreferences(defaultPrinterAddress = defaultAddr))
    }

    fun savePreferences(workspaceId: String?, preferences: PrinterPreferences) {
        val contentObj = JSONObject().apply {
            put("showBusinessPhone", preferences.contentPreferences.showBusinessPhone)
            put("showBusinessAddress", preferences.contentPreferences.showBusinessAddress)
            put("showOwnerOrRecordedBy", preferences.contentPreferences.showOwnerOrRecordedBy)
            put("showCustomerPhone", preferences.contentPreferences.showCustomerPhone)
            put("showBusinessLogo", preferences.contentPreferences.showBusinessLogo)
            put("showFooterNote", preferences.contentPreferences.showFooterNote)
            put("footerNoteText", preferences.contentPreferences.footerNoteText.trim())
        }
        val root = JSONObject().apply {
            put("printingEnabled", preferences.printingEnabled)
            put("autoPrintWorkBill", preferences.autoPrintWorkBill)
            put("autoPrintCollectionReceipt", preferences.autoPrintCollectionReceipt)
            put("showPreviewBeforeManualPrint", preferences.showPreviewBeforeManualPrint)
            put("copies", preferences.copies.coerceIn(1, 3))
            put("copyPauseSeconds", preferences.sanitizedCopyPauseSeconds())
            put("receiptLanguage", preferences.receiptLanguage.name)
            put("autoReconnect", preferences.autoReconnect)
            put("renderingMode", preferences.renderingMode.name)
            put("content", contentObj)
        }
        workspacePrefs.edit().putString(workspaceKey(workspaceId), root.toString()).apply()
        if (preferences.defaultPrinterAddress != null) {
            setDefaultPrinter(preferences.defaultPrinterAddress)
        }
    }

    private fun persistProfiles(profiles: List<ThermalPrinterProfile>) {
        val array = JSONArray()
        profiles.forEach { p ->
            array.put(
                JSONObject().apply {
                    put("address", p.address)
                    put("deviceName", p.deviceName)
                    put("nickname", p.nickname)
                    put("paperWidthMm", p.paperWidth.widthMm)
                    put("printableDotsWidth", p.clampedPrintableDots())
                    put("dpi", p.dpi)
                    put("protocol", p.protocol.name)
                    put("feedLinesAfterPrint", p.feedLinesAfterPrint)
                    put("compatibilityStatus", p.compatibilityStatus.name)
                    put("verifiedConfigFingerprint", p.verifiedConfigFingerprint)
                    put("lastVerifiedAtMillis", p.lastVerifiedAtMillis)
                    put("lastConnectedAtMillis", p.lastConnectedAtMillis)
                    put("savedAtMillis", p.savedAtMillis)
                }
            )
        }
        devicePrefs.edit().putString(KEY_PROFILES_JSON, array.toString()).apply()
    }

    private fun workspaceKey(workspaceId: String?): String {
        val sanitized = workspaceId?.trim()?.ifBlank { "default" } ?: "default"
        return "ws_prefs_$sanitized"
    }

    companion object {
        private const val DEVICE_PREFS_NAME = "trac_thermal_printer_device_v1"
        private const val WORKSPACE_PREFS_NAME = "trac_thermal_printer_ws_v1"
        private const val KEY_PROFILES_JSON = "saved_profiles_json"
        private const val KEY_DEFAULT_ADDRESS = "default_printer_address"
    }
}
