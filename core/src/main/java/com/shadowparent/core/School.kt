package com.shadowparent.core

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId

enum class SchoolStage { NONE, PRESCHOOL, PRIMARY, SECONDARY, DONE }

data class SchoolLevel(val stage: SchoolStage, val n: Int)

/**
 * Malaysian school year from the date of birth.
 * The school year starts in January and goes by the calendar year, so a child who turns 7 at any time
 * in a year (even in December) is in Darjah 1 from January of that year.
 *   turns 4-6  -> Prasekolah, 7-12 -> Darjah 1-6, 13-17 -> Tingkatan 1-5
 */
object School {
    fun today(): LocalDate = Instant.ofEpochMilli(TrustedClock.now()).atZone(ZoneId.systemDefault()).toLocalDate()

    fun parse(s: String?): LocalDate? = try {
        if (s.isNullOrBlank()) null else LocalDate.parse(s.trim())
    } catch (e: Exception) {
        null
    }

    fun levelFor(birth: LocalDate, year: Int): SchoolLevel {
        val turns = year - birth.year
        return when {
            turns < 4 -> SchoolLevel(SchoolStage.NONE, 0)
            turns <= 6 -> SchoolLevel(SchoolStage.PRESCHOOL, turns)
            turns <= 12 -> SchoolLevel(SchoolStage.PRIMARY, turns - 6)
            turns <= 17 -> SchoolLevel(SchoolStage.SECONDARY, turns - 12)
            else -> SchoolLevel(SchoolStage.DONE, 0)
        }
    }

    fun label(ctx: Context, lv: SchoolLevel): String = when (lv.stage) {
        SchoolStage.NONE -> ctx.getString(R.string.school_none)
        SchoolStage.PRESCHOOL -> ctx.getString(R.string.school_pre)
        SchoolStage.PRIMARY -> ctx.getString(R.string.school_primary, lv.n)
        SchoolStage.SECONDARY -> ctx.getString(R.string.school_secondary, lv.n)
        SchoolStage.DONE -> ctx.getString(R.string.school_done)
    }

    fun ageText(ctx: Context, birth: LocalDate, today: LocalDate): String {
        val p = Period.between(birth, today)
        val y = p.years
        val m = p.months
        return when {
            y < 0 -> ""
            y == 0 -> ctx.getString(R.string.age_months, m)
            y < 3 && m > 0 -> ctx.getString(R.string.age_years_months, y, m)
            else -> ctx.getString(R.string.age_years, y)
        }
    }

    /** "9 years old · Year 3", or null when no birth date is set. */
    fun summary(ctx: Context, birthDate: String?): String? {
        val b = parse(birthDate) ?: return null
        val t = today()
        return ageText(ctx, b, t) + " · " + label(ctx, levelFor(b, t.year))
    }
}
