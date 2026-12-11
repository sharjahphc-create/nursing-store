package com.nursestore.inventory.smartscan

import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

data class RawDateCandidate(
    val rawText: String,
    val lineText: String,
    val startIndex: Int,
    val endIndex: Int,
    val normalizedIsoDate: String,
    val displayText: String,
    val requiresConfirmation: Boolean,
    val ambiguousReason: String = "",
    val candidateOptions: List<DateCandidateOption> = emptyList(),
    val confidence: ConfidenceLevel,
    val box: OcrBox? = null,
)

/**
 * Pure-Kotlin offline date extraction engine.
 * Supports medical & retail date formats without inventing missing days or silently guessing ambiguous numeric dates.
 */
object DateExtractionEngine {

    private val MONTH_MAP = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12,
    )

    private val MONTH_REGEX_PART =
        "(?:JAN(?:UARY)?|FEB(?:RUARY)?|MAR(?:CH)?|APR(?:IL)?|MAY|JUN(?:E)?|JUL(?:Y)?|AUG(?:UST)?|SEP(?:T|TEMBER)?|OCT(?:OBER)?|NOV(?:EMBER)?|DEC(?:EMBER)?)"

    private val YEAR_FIRST_REGEX = Regex(
        """(?<![A-Z0-9])(\d{4})\s*[/.\-]\s*(\d{1,2})\s*[/.\-]\s*(\d{1,2})(?![A-Z0-9])"""
    )
    private val DAY_FIRST_OR_MONTH_FIRST_REGEX = Regex(
        """(?<![A-Z0-9])(\d{1,2})\s*[/.\-]\s*(\d{1,2})\s*[/.\-]\s*(\d{2,4})(?![A-Z0-9])"""
    )
    private val NAMED_MONTH_DAY_REGEX = Regex(
        """(?i)(?<![A-Z0-9])(\d{1,2})\s*[\s/.\-]\s*($MONTH_REGEX_PART)\s*[,\s/.\-]\s*(\d{2,4})(?![A-Z0-9])"""
    )
    private val NAMED_MONTH_FIRST_DAY_REGEX = Regex(
        """(?i)(?<![A-Z0-9])($MONTH_REGEX_PART)\s*[\s/.\-]\s*(\d{1,2})\s*[,\s/.\-]+\s*(\d{2,4})(?![A-Z0-9])"""
    )
    private val MONTH_YEAR_NAMED_REGEX = Regex(
        """(?i)(?<![A-Z0-9])($MONTH_REGEX_PART)\s*[\s/.\-]\s*(\d{2,4})(?![A-Z0-9])"""
    )
    private val MONTH_YEAR_NUMERIC_REGEX = Regex(
        """(?<![A-Z0-9])(\d{1,2})\s*[/.\-]\s*(\d{2,4})(?![A-Z0-9])"""
    )
    private val YEAR_MONTH_NUMERIC_REGEX = Regex(
        """(?<![A-Z0-9])(\d{4})\s*[/.\-]\s*(\d{1,2})(?![A-Z0-9])"""
    )

    private val DISPLAY_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun extractCandidates(doc: OcrDocument): List<RawDateCandidate> {
        val out = mutableListOf<RawDateCandidate>()
        doc.allLines.forEach { line ->
            out += extractFromLine(line.text, line.box)
        }
        return out
    }

    fun extractFromLine(rawLine: String, box: OcrBox? = null): List<RawDateCandidate> {
        val line = normalizeLineSpacing(rawLine)
        if (line.isBlank()) return emptyList()

        val occupied = mutableListOf<IntRange>()
        val results = mutableListOf<RawDateCandidate>()

        fun overlaps(start: Int, end: Int): Boolean =
            occupied.any { start < it.last && end > it.first }

        fun claim(candidate: RawDateCandidate) {
            occupied += candidate.startIndex until candidate.endIndex
            results += candidate
        }

        // 1. Named month with day (e.g. 12-OCT-2028, 12 Oct 2028, Oct 12 2028)
        NAMED_MONTH_DAY_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val day = parseOcrDigits(m.groupValues[1]) ?: return@forEach
                val month = MONTH_MAP[m.groupValues[2].lowercase(Locale.ENGLISH)] ?: return@forEach
                val year = expandYear(m.groupValues[3]) ?: return@forEach
                val date = safeDate(year, month, day) ?: return@forEach
                claim(
                    RawDateCandidate(
                        rawText = m.value.trim(),
                        lineText = line,
                        startIndex = m.range.first,
                        endIndex = m.range.last + 1,
                        normalizedIsoDate = date.toString(),
                        displayText = date.format(DISPLAY_FMT),
                        requiresConfirmation = false,
                        confidence = ConfidenceLevel.HIGH,
                        box = box,
                    )
                )
            }
        }

        NAMED_MONTH_FIRST_DAY_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ENGLISH)] ?: return@forEach
                val day = parseOcrDigits(m.groupValues[2]) ?: return@forEach
                val year = expandYear(m.groupValues[3]) ?: return@forEach
                val date = safeDate(year, month, day) ?: return@forEach
                claim(
                    RawDateCandidate(
                        rawText = m.value.trim(),
                        lineText = line,
                        startIndex = m.range.first,
                        endIndex = m.range.last + 1,
                        normalizedIsoDate = date.toString(),
                        displayText = date.format(DISPLAY_FMT),
                        requiresConfirmation = false,
                        confidence = ConfidenceLevel.HIGH,
                        box = box,
                    )
                )
            }
        }

        // 2. YYYY-MM-DD / YYYY/MM/DD
        YEAR_FIRST_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val year = parseOcrDigits(m.groupValues[1]) ?: return@forEach
                val a = parseOcrDigits(m.groupValues[2]) ?: return@forEach
                val b = parseOcrDigits(m.groupValues[3]) ?: return@forEach
                if (year !in 1990..2150) return@forEach
                resolveYearFirst(m.value.trim(), line, m.range.first, m.range.last + 1, year, a, b, box)?.let(::claim)
            }
        }

        // 3. DD/MM/YYYY, MM/DD/YYYY, DD-MM-YYYY, DD.MM.YYYY, DD/MM/YY, MM/DD/YY
        DAY_FIRST_OR_MONTH_FIRST_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val a = parseOcrDigits(m.groupValues[1]) ?: return@forEach
                val b = parseOcrDigits(m.groupValues[2]) ?: return@forEach
                val yearToken = m.groupValues[3]
                val year = expandYear(yearToken) ?: return@forEach
                resolveThreePartNumeric(
                    rawText = m.value.trim(),
                    lineText = line,
                    startIndex = m.range.first,
                    endIndex = m.range.last + 1,
                    first = a,
                    second = b,
                    year = year,
                    hadTwoDigitYear = yearToken.length == 2,
                    box = box,
                )?.let(::claim)
            }
        }

        // 4. MMM YYYY / MMM-YYYY (missing day -> requires confirmation)
        MONTH_YEAR_NAMED_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val month = MONTH_MAP[m.groupValues[1].lowercase(Locale.ENGLISH)] ?: return@forEach
                val year = expandYear(m.groupValues[2]) ?: return@forEach
                val ym = safeYearMonth(year, month) ?: return@forEach
                claim(buildMonthYearCandidate(m.value.trim(), line, m.range.first, m.range.last + 1, ym, box))
            }
        }

        // 5. YYYY-MM / YYYY/MM (missing day -> requires confirmation)
        YEAR_MONTH_NUMERIC_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val year = parseOcrDigits(m.groupValues[1]) ?: return@forEach
                val month = parseOcrDigits(m.groupValues[2]) ?: return@forEach
                if (year !in 1990..2150 || month !in 1..12) return@forEach
                val ym = safeYearMonth(year, month) ?: return@forEach
                claim(buildMonthYearCandidate(m.value.trim(), line, m.range.first, m.range.last + 1, ym, box))
            }
        }

        // 6. MM.YYYY / MM/YY (missing day -> requires confirmation)
        MONTH_YEAR_NUMERIC_REGEX.findAll(line).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val month = parseOcrDigits(m.groupValues[1]) ?: return@forEach
                val yearToken = m.groupValues[2]
                val year = expandYear(yearToken) ?: return@forEach
                if (month !in 1..12) return@forEach
                // Avoid matching decimal/lot numbers like 10.20 when no date context exists unless 4-digit year or slash/dot month-year
                val hasSeparator = m.value.contains('/') || m.value.contains('.') || m.value.contains('-')
                if (!hasSeparator) return@forEach
                val ym = safeYearMonth(year, month) ?: return@forEach
                claim(buildMonthYearCandidate(m.value.trim(), line, m.range.first, m.range.last + 1, ym, box))
            }
        }

        return results.sortedBy { it.startIndex }
    }

    private fun resolveYearFirst(
        rawText: String,
        lineText: String,
        start: Int,
        end: Int,
        year: Int,
        second: Int,
        third: Int,
        box: OcrBox?,
    ): RawDateCandidate? {
        if (second in 1..12 && third in 1..31 && second == third) {
            val d = safeDate(year, second, third) ?: return null
            return RawDateCandidate(
                rawText = rawText, lineText = lineText, startIndex = start, endIndex = end,
                normalizedIsoDate = d.toString(), displayText = d.format(DISPLAY_FMT),
                requiresConfirmation = false, confidence = ConfidenceLevel.HIGH, box = box,
            )
        }
        val standard = if (second in 1..12 && third in 1..31) safeDate(year, second, third) else null
        val swapped = if (third in 1..12 && second in 13..31) safeDate(year, third, second) else null
        val chosen = standard ?: swapped ?: return null
        return RawDateCandidate(
            rawText = rawText,
            lineText = lineText,
            startIndex = start,
            endIndex = end,
            normalizedIsoDate = chosen.toString(),
            displayText = chosen.format(DISPLAY_FMT),
            requiresConfirmation = swapped != null,
            ambiguousReason = if (swapped != null) "Unusual YYYY-DD-MM order detected — please confirm." else "",
            confidence = if (standard != null) ConfidenceLevel.HIGH else ConfidenceLevel.MEDIUM,
            box = box,
        )
    }

    private fun resolveThreePartNumeric(
        rawText: String,
        lineText: String,
        startIndex: Int,
        endIndex: Int,
        first: Int,
        second: Int,
        year: Int,
        hadTwoDigitYear: Boolean,
        box: OcrBox?,
    ): RawDateCandidate? {
        if (year !in 1990..2150) return null

        val asDmy = if (second in 1..12 && first in 1..31) safeDate(year, second, first) else null
        val asMdy = if (first in 1..12 && second in 1..31) safeDate(year, first, second) else null

        if (asDmy == null && asMdy == null) return null

        // If first == second (e.g. 10/10/2028 or 12/12/2026) or only one calendar date is valid:
        if (asDmy != null && asMdy != null && asDmy == asMdy) {
            return RawDateCandidate(
                rawText = rawText,
                lineText = lineText,
                startIndex = startIndex,
                endIndex = endIndex,
                normalizedIsoDate = asDmy.toString(),
                displayText = asDmy.format(DISPLAY_FMT),
                requiresConfirmation = false,
                confidence = if (hadTwoDigitYear) ConfidenceLevel.MEDIUM else ConfidenceLevel.HIGH,
                box = box,
            )
        }

        if (asDmy != null && asMdy == null) {
            return RawDateCandidate(
                rawText = rawText,
                lineText = lineText,
                startIndex = startIndex,
                endIndex = endIndex,
                normalizedIsoDate = asDmy.toString(),
                displayText = asDmy.format(DISPLAY_FMT),
                requiresConfirmation = false,
                confidence = if (hadTwoDigitYear) ConfidenceLevel.MEDIUM else ConfidenceLevel.HIGH,
                box = box,
            )
        }

        if (asMdy != null && asDmy == null) {
            return RawDateCandidate(
                rawText = rawText,
                lineText = lineText,
                startIndex = startIndex,
                endIndex = endIndex,
                normalizedIsoDate = asMdy.toString(),
                displayText = asMdy.format(DISPLAY_FMT),
                requiresConfirmation = false,
                confidence = if (hadTwoDigitYear) ConfidenceLevel.MEDIUM else ConfidenceLevel.HIGH,
                box = box,
            )
        }

        // Both DD/MM and MM/DD are valid and different (e.g. 04/06/2028) -> NEVER silently guess!
        val options = listOfNotNull(
            asDmy?.let { DateCandidateOption(it.toString(), "${it.format(DISPLAY_FMT)} (DD/MM)") },
            asMdy?.let { DateCandidateOption(it.toString(), "${it.format(DISPLAY_FMT)} (MM/DD)") },
        )
        return RawDateCandidate(
            rawText = rawText,
            lineText = lineText,
            startIndex = startIndex,
            endIndex = endIndex,
            normalizedIsoDate = "",
            displayText = "$rawText (Confirm DD/MM or MM/DD)",
            requiresConfirmation = true,
            ambiguousReason = "Date \"$rawText\" can be DD/MM or MM/DD. Select the intended date.",
            candidateOptions = options,
            confidence = ConfidenceLevel.LOW,
            box = box,
        )
    }

    private fun buildMonthYearCandidate(
        rawText: String,
        lineText: String,
        start: Int,
        end: Int,
        ym: YearMonth,
        box: OcrBox?,
    ): RawDateCandidate {
        val startOfMonth = ym.atDay(1)
        val endOfMonth = ym.atEndOfMonth()
        val monthLabel = startOfMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH))
        return RawDateCandidate(
            rawText = rawText,
            lineText = lineText,
            startIndex = start,
            endIndex = end,
            normalizedIsoDate = "",
            displayText = "$monthLabel (Day not printed — confirm)",
            requiresConfirmation = true,
            ambiguousReason = "Only month and year printed (\"$rawText\"). Confirm whether to record end of month (${endOfMonth}) or first day (${startOfMonth}).",
            candidateOptions = listOf(
                DateCandidateOption(endOfMonth.toString(), "End of month (${endOfMonth.format(DISPLAY_FMT)})"),
                DateCandidateOption(startOfMonth.toString(), "First day (${startOfMonth.format(DISPLAY_FMT)})"),
            ),
            confidence = ConfidenceLevel.MEDIUM,
            box = box,
        )
    }

    /** Repairs common OCR digit confusion only inside numeric date tokens (e.g. `2O28-12-3l` -> `2028-12-31`). */
    private fun normalizeLineSpacing(raw: String): String {
        val collapsed = raw.trim().replace(Regex("\\s+"), " ")
        return collapsed.replace(Regex("(?<=\\d)[Oo]|(?<=[/\\-.])[Oo](?=\\d)|(?<=\\d)[Il](?=[/\\-.\\d])")) { m ->
            when (m.value) {
                "O", "o" -> "0"
                "I", "l" -> "1"
                else -> m.value
            }
        }
    }

    private fun parseOcrDigits(token: String): Int? = token.trim().toIntOrNull()

    private fun expandYear(token: String): Int? {
        val clean = token.trim()
        val num = clean.toIntOrNull() ?: return null
        return when (clean.length) {
            4 -> if (num in 1990..2150) num else null
            2 -> 2000 + num
            else -> null
        }
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        try {
            if (year !in 1990..2150) null else LocalDate.of(year, month, day)
        } catch (_: DateTimeException) {
            null
        }

    private fun safeYearMonth(year: Int, month: Int): YearMonth? =
        try {
            if (year !in 1990..2150) null else YearMonth.of(year, month)
        } catch (_: DateTimeException) {
            null
        }
}
