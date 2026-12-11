package com.nursestore.inventory.smartscan

import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Validates extracted and user-edited product dates (MFG, EXP, Best Before).
 */
object DateValidationEngine {

    fun validate(
        mfgIso: String,
        expIso: String,
        bestBeforeIso: String = "",
        mfgNeedsConfirmation: Boolean = false,
        expNeedsConfirmation: Boolean = false,
        bbNeedsConfirmation: Boolean = false,
        today: LocalDate = LocalDate.now(),
        soonDays: Long = 30,
    ): DateValidationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val mfg = parseIsoOrReport(mfgIso, "Manufacturing date", errors)
        val exp = parseIsoOrReport(expIso, "Expiry date", errors)
        val bb = parseIsoOrReport(bestBeforeIso, "Best Before date", errors)

        if (mfgNeedsConfirmation && mfgIso.isBlank()) {
            warnings += "Manufacturing date requires confirmation before saving."
        }
        if (expNeedsConfirmation && expIso.isBlank()) {
            warnings += "Expiry date format or missing day requires confirmation."
        }
        if (bbNeedsConfirmation && bestBeforeIso.isBlank()) {
            warnings += "Best Before date requires confirmation."
        }

        if (mfg != null && exp != null && exp.isBefore(mfg)) {
            errors += "Expiry date ($expIso) cannot be earlier than manufacturing date ($mfgIso)."
        }
        if (mfg != null && bb != null && bb.isBefore(mfg)) {
            errors += "Best Before date ($bestBeforeIso) cannot be earlier than manufacturing date ($mfgIso)."
        }

        val effectiveExpiry = exp ?: bb
        val effectiveLabel = if (exp != null) "Expiry date" else "Best Before date"
        if (effectiveExpiry != null) {
            when {
                effectiveExpiry.isBefore(today) ->
                    warnings += "$effectiveLabel (${effectiveExpiry}) is already expired."
                !effectiveExpiry.isAfter(today.plusDays(soonDays)) ->
                    warnings += "$effectiveLabel (${effectiveExpiry}) expires within $soonDays days."
            }
        }

        return DateValidationReport(
            isValid = errors.isEmpty(),
            errors = errors,
            warnings = warnings,
        )
    }

    fun isValidIsoDate(raw: String): Boolean {
        if (raw.isBlank()) return false
        return try {
            val parsed = LocalDate.parse(raw.trim())
            parsed.year in 1990..2150
        } catch (_: DateTimeParseException) {
            false
        }
    }

    private fun parseIsoOrReport(
        raw: String,
        fieldName: String,
        errors: MutableList<String>,
    ): LocalDate? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        return try {
            val d = LocalDate.parse(clean)
            if (d.year !in 1990..2150) {
                errors += "$fieldName ($clean) year is out of valid range."
                null
            } else {
                d
            }
        } catch (_: DateTimeParseException) {
            errors += "$fieldName \"$clean\" is not a valid calendar date (use YYYY-MM-DD)."
            null
        }
    }
}
