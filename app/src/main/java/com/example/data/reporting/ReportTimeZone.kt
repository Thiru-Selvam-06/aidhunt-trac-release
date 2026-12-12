package com.example.data.reporting

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

/** Canonical IST timezone and date-range resolver for all read-only reporting projections and exports. */
object ReportTimeZone {
    val IST_ZONE: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    private val EN_IN_LOCALE: Locale = Locale.forLanguageTag("en-IN")
    private val TA_IN_LOCALE: Locale = Locale.forLanguageTag("ta-IN")

    fun calendar(timeMillis: Long = System.currentTimeMillis()): Calendar =
        GregorianCalendar(IST_ZONE, EN_IN_LOCALE).apply { timeInMillis = timeMillis }

    fun floorToDay(timeMillis: Long): Calendar = calendar(timeMillis).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    /** Creates midnight 00:00:00.000 IST for the given calendar date (`monthOneBased` is 1..12). */
    fun istDayStart(year: Int, monthOneBased: Int, dayOfMonth: Int): Long {
        require(monthOneBased in 1..12) { "Month must be 1..12, got $monthOneBased" }
        return GregorianCalendar(IST_ZONE, EN_IN_LOCALE).apply {
            isLenient = false
            clear()
            set(year, monthOneBased - 1, dayOfMonth, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Creates midnight 00:00:00.000 IST for the 1st of the given month (`monthOneBased` is 1..12). */
    fun istMonthStart(year: Int, monthOneBased: Int): Long = istDayStart(year, monthOneBased, 1)

    /** Returns `(year, month 1..12)` in IST regardless of device/JVM timezone. */
    fun currentYearMonth(nowMillis: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val cal = calendar(nowMillis)
        return cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }

    /** Returns `(year, month 1..12, dayOfMonth)` in IST regardless of device/JVM timezone. */
    fun currentDate(nowMillis: Long = System.currentTimeMillis()): Triple<Int, Int, Int> {
        val cal = calendar(nowMillis)
        return Triple(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
    }

    fun formatDate(timeMillis: Long, isTamil: Boolean = false, pattern: String = "dd MMM yyyy"): String {
        if (timeMillis <= 0L) return if (isTamil) "தேதி பதிவு செய்யப்படவில்லை" else "Date not recorded"
        val locale = if (isTamil) TA_IN_LOCALE else Locale.ENGLISH
        return SimpleDateFormat(pattern, locale).apply { timeZone = IST_ZONE }.format(Date(timeMillis))
    }

    fun formatDateTime(timeMillis: Long, isTamil: Boolean = false): String =
        formatDate(timeMillis, isTamil, "dd MMM yyyy, hh:mm a")
}

enum class ReportPeriodMode(val labelEn: String, val labelTa: String) {
    OVERALL("All Time", "மொத்தம்"),
    TODAY("Today", "இன்று"),
    YESTERDAY("Yesterday", "நேற்று"),
    THIS_WEEK("This Week", "இந்த வாரம்"),
    THIS_MONTH("This Month", "இந்த மாதம்"),
    LAST_MONTH("Last Month", "கடந்த மாதம்"),
    MONTH_YEAR("Month & Year", "மாதம் & ஆண்டு"),
    YEARLY("Year", "ஆண்டு"),
    SPECIFIC_DATE("Specific Date", "குறிப்பிட்ட தேதி"),
    CUSTOM_RANGE("Custom Date Range", "தேதி வரம்பு");

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn
}

data class ReportPeriodSpec(
    val mode: ReportPeriodMode = ReportPeriodMode.OVERALL,
    val year: Int = 0,
    val month: Int = 0, // 1..12
    val dayOfMonth: Int = 0, // 1..31
    val anchorMillis: Long = 0L,
    val customStartMillis: Long = 0L,
    val customEndMillis: Long = 0L
) {
    companion object {
        fun overall(): ReportPeriodSpec = ReportPeriodSpec(mode = ReportPeriodMode.OVERALL)

        fun defaultCurrentIstMonth(nowMillis: Long = System.currentTimeMillis()): ReportPeriodSpec {
            val (y, m, d) = ReportTimeZone.currentDate(nowMillis)
            return ReportPeriodSpec(
                mode = ReportPeriodMode.MONTH_YEAR,
                year = y,
                month = m,
                dayOfMonth = d,
                anchorMillis = ReportTimeZone.istDayStart(y, m, d)
            )
        }

        fun defaultCurrentIstDay(nowMillis: Long = System.currentTimeMillis()): ReportPeriodSpec {
            val (y, m, d) = ReportTimeZone.currentDate(nowMillis)
            val start = ReportTimeZone.istDayStart(y, m, d)
            return ReportPeriodSpec(
                mode = ReportPeriodMode.SPECIFIC_DATE,
                year = y,
                month = m,
                dayOfMonth = d,
                anchorMillis = start
            )
        }

        fun today(nowMillis: Long = System.currentTimeMillis()): ReportPeriodSpec {
            val (y, m, d) = ReportTimeZone.currentDate(nowMillis)
            return ReportPeriodSpec(ReportPeriodMode.TODAY, y, m, d, ReportTimeZone.istDayStart(y, m, d))
        }

        fun forMonth(year: Int, monthOneBased: Int): ReportPeriodSpec =
            ReportPeriodSpec(
                mode = ReportPeriodMode.MONTH_YEAR,
                year = year,
                month = monthOneBased,
                dayOfMonth = 1,
                anchorMillis = ReportTimeZone.istMonthStart(year, monthOneBased)
            )

        fun forYear(year: Int): ReportPeriodSpec =
            ReportPeriodSpec(
                mode = ReportPeriodMode.YEARLY,
                year = year,
                month = 1,
                dayOfMonth = 1,
                anchorMillis = ReportTimeZone.istDayStart(year, 1, 1)
            )

        fun forDay(year: Int, monthOneBased: Int, dayOfMonth: Int): ReportPeriodSpec =
            ReportPeriodSpec(
                mode = ReportPeriodMode.SPECIFIC_DATE,
                year = year,
                month = monthOneBased,
                dayOfMonth = dayOfMonth,
                anchorMillis = ReportTimeZone.istDayStart(year, monthOneBased, dayOfMonth)
            )

        fun forCustomRange(startMillis: Long, endMillis: Long): ReportPeriodSpec =
            ReportPeriodSpec(
                mode = ReportPeriodMode.CUSTOM_RANGE,
                customStartMillis = startMillis,
                customEndMillis = endMillis
            )
    }

    fun resolve(nowMillis: Long = System.currentTimeMillis()): ReportPeriodRange {
        if (mode == ReportPeriodMode.OVERALL) {
            return ReportPeriodRange(
                spec = this,
                startMillis = null,
                endExclusiveMillis = null,
                labelEn = ReportPeriodMode.OVERALL.labelEn,
                labelTa = ReportPeriodMode.OVERALL.labelTa,
                isValid = true
            )
        }

        val effectiveAnchor = if (anchorMillis > 0L) anchorMillis else nowMillis
        val startCal = ReportTimeZone.floorToDay(nowMillis)
        val endCal = startCal.clone() as Calendar

        when (mode) {
            ReportPeriodMode.OVERALL -> error("Handled above")
            ReportPeriodMode.TODAY -> {
                endCal.add(Calendar.DAY_OF_MONTH, 1)
            }
            ReportPeriodMode.YESTERDAY -> {
                startCal.add(Calendar.DAY_OF_MONTH, -1)
            }
            ReportPeriodMode.THIS_WEEK -> {
                val dow = startCal.get(Calendar.DAY_OF_WEEK)
                val daysFromMonday = (dow - Calendar.MONDAY + 7) % 7
                startCal.add(Calendar.DAY_OF_MONTH, -daysFromMonday)
                endCal.timeInMillis = startCal.timeInMillis
                endCal.add(Calendar.DAY_OF_MONTH, 7)
            }
            ReportPeriodMode.THIS_MONTH -> {
                startCal.set(Calendar.DAY_OF_MONTH, 1)
                endCal.timeInMillis = startCal.timeInMillis
                endCal.add(Calendar.MONTH, 1)
            }
            ReportPeriodMode.LAST_MONTH -> {
                startCal.set(Calendar.DAY_OF_MONTH, 1)
                startCal.add(Calendar.MONTH, -1)
                endCal.timeInMillis = startCal.timeInMillis
                endCal.add(Calendar.MONTH, 1)
            }
            ReportPeriodMode.MONTH_YEAR -> {
                val (curY, curM) = ReportTimeZone.currentYearMonth(nowMillis)
                val targetY = if (year > 0) year else ReportTimeZone.calendar(effectiveAnchor).get(Calendar.YEAR)
                val targetM = if (month in 1..12) month else (ReportTimeZone.calendar(effectiveAnchor).get(Calendar.MONTH) + 1)
                val safeY = if (targetY > 0) targetY else curY
                val safeM = if (targetM in 1..12) targetM else curM
                startCal.clear()
                startCal.set(safeY, safeM - 1, 1, 0, 0, 0)
                startCal.set(Calendar.MILLISECOND, 0)
                endCal.timeInMillis = startCal.timeInMillis
                endCal.add(Calendar.MONTH, 1)
            }
            ReportPeriodMode.YEARLY -> {
                val targetY = if (year > 0) year else ReportTimeZone.calendar(effectiveAnchor).get(Calendar.YEAR)
                startCal.clear()
                startCal.set(targetY, Calendar.JANUARY, 1, 0, 0, 0)
                startCal.set(Calendar.MILLISECOND, 0)
                endCal.timeInMillis = startCal.timeInMillis
                endCal.add(Calendar.YEAR, 1)
            }
            ReportPeriodMode.SPECIFIC_DATE -> {
                val baseStart = if (year > 0 && month in 1..12 && dayOfMonth in 1..31) {
                    val cal = runCatching { ReportTimeZone.istDayStart(year, month, dayOfMonth) }.getOrNull()
                    if (cal == null) return invalidRange() else cal
                } else {
                    if (effectiveAnchor <= 0L) return invalidRange()
                    ReportTimeZone.floorToDay(effectiveAnchor).timeInMillis
                }
                startCal.timeInMillis = baseStart
                endCal.timeInMillis = baseStart
                endCal.add(Calendar.DAY_OF_MONTH, 1)
            }
            ReportPeriodMode.CUSTOM_RANGE -> {
                if (customStartMillis <= 0L || customEndMillis <= 0L) return invalidRange()
                val startDay = ReportTimeZone.floorToDay(customStartMillis).timeInMillis
                val endDay = ReportTimeZone.floorToDay(customEndMillis).timeInMillis
                if (startDay > endDay) return invalidRange()
                startCal.timeInMillis = startDay
                endCal.timeInMillis = endDay
                endCal.add(Calendar.DAY_OF_MONTH, 1)
            }
        }

        val startMillis = startCal.timeInMillis
        val endExclusive = endCal.timeInMillis
        val inclusiveEnd = endExclusive - 1L

        val labelEn = when (mode) {
            ReportPeriodMode.MONTH_YEAR -> ReportTimeZone.formatDate(startMillis, false, "MMMM yyyy")
            ReportPeriodMode.YEARLY -> ReportTimeZone.formatDate(startMillis, false, "yyyy")
            ReportPeriodMode.SPECIFIC_DATE -> ReportTimeZone.formatDate(startMillis, false)
            ReportPeriodMode.CUSTOM_RANGE -> "${ReportTimeZone.formatDate(startMillis, false)} – ${ReportTimeZone.formatDate(inclusiveEnd, false)}"
            else -> mode.labelEn
        }
        val labelTa = when (mode) {
            ReportPeriodMode.MONTH_YEAR -> ReportTimeZone.formatDate(startMillis, true, "MMMM yyyy")
            ReportPeriodMode.YEARLY -> ReportTimeZone.formatDate(startMillis, true, "yyyy")
            ReportPeriodMode.SPECIFIC_DATE -> ReportTimeZone.formatDate(startMillis, true)
            ReportPeriodMode.CUSTOM_RANGE -> "${ReportTimeZone.formatDate(startMillis, true)} – ${ReportTimeZone.formatDate(inclusiveEnd, true)}"
            else -> mode.labelTa
        }

        return ReportPeriodRange(
            spec = this,
            startMillis = startMillis,
            endExclusiveMillis = endExclusive,
            labelEn = labelEn,
            labelTa = labelTa,
            isValid = startMillis < endExclusive
        )
    }

    private fun invalidRange(): ReportPeriodRange = ReportPeriodRange(
        spec = this,
        startMillis = 0L,
        endExclusiveMillis = 0L,
        labelEn = "Invalid date range",
        labelTa = "தவறான தேதி வரம்பு",
        isValid = false
    )
}

data class ReportPeriodRange(
    val spec: ReportPeriodSpec,
    val startMillis: Long?,
    val endExclusiveMillis: Long?,
    val labelEn: String,
    val labelTa: String,
    val isValid: Boolean = true
) {
    val isOverall: Boolean get() = startMillis == null || endExclusiveMillis == null

    fun label(isTamil: Boolean): String = if (isTamil) labelTa else labelEn

    /** Matches timestamp inside `[startMillis, endExclusiveMillis)`. Undated timestamps (`<= 0L`) only match OVERALL. */
    fun contains(timestamp: Long): Boolean {
        if (!isValid) return false
        if (isOverall) return true
        return timestamp > 0L && timestamp >= startMillis!! && timestamp < endExclusiveMillis!!
    }

    /** Matches ONLY dated timestamps inside the resolved window (strictly excludes `<= 0L` even in OVERALL). */
    fun containsDated(timestamp: Long): Boolean {
        if (!isValid || timestamp <= 0L) return false
        if (isOverall) return true
        return timestamp >= startMillis!! && timestamp < endExclusiveMillis!!
    }

    /** Strictly prior to this bounded period (`timestamp > 0L && timestamp < startMillis`). Returns false for OVERALL. */
    fun isStrictlyBefore(timestamp: Long): Boolean {
        if (!isValid || isOverall || timestamp <= 0L) return false
        return timestamp < startMillis!!
    }
}
