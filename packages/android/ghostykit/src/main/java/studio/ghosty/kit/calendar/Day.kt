package studio.ghosty.kit.calendar

import java.util.Calendar
import java.util.TimeZone

/**
 * Un día del calendario, sin hora ni zona: cuántos días pasaron desde el 1 de enero de 1970. Hace las cuentas solo porque `java.time` pide
 * Android 8 y aquí se llega hasta Android 7 sin que la app tenga que prender nada.
 */
@JvmInline
value class Day(val epoch: Long) : Comparable<Day> {
    val year: Int get() = civil().first
    /** 1–12. */
    val month: Int get() = civil().second
    val dayOfMonth: Int get() = civil().third
    /** 1 = lunes … 7 = domingo. */
    val weekday: Int get() = Math.floorMod(epoch + 3, 7L).toInt() + 1

    /** El lunes de su semana. */
    fun weekStart(): Day = Day(epoch - (weekday - 1))
    fun monthStart(): Day = Day(epoch - (dayOfMonth - 1))
    /** Los siete días de su semana, de lunes a domingo. */
    fun week(): List<Day> = weekStart().let { first -> List(7) { first + it } }

    operator fun plus(days: Int): Day = Day(epoch + days)
    operator fun minus(days: Int): Day = Day(epoch - days)
    /** Cuántos días hay de [other] a este. */
    operator fun minus(other: Day): Int = (epoch - other.epoch).toInt()
    override fun compareTo(other: Day): Int = epoch.compareTo(other.epoch)

    /** `2026-12-30`. */
    override fun toString(): String = civil().let { (y, m, d) -> "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}" }

    /** Las cero horas (o la hora que se pida) de este día en [zone], en milisegundos. */
    fun millis(hour: Int = 0, minute: Int = 0, zone: TimeZone = TimeZone.getDefault()): Long {
        val (y, m, d) = civil()
        return Calendar.getInstance(zone).apply { clear(); set(y, m - 1, d, hour, minute) }.timeInMillis
    }

    // http://howardhinnant.github.io/date_algorithms.html
    private fun civil(): Triple<Int, Int, Int> {
        val z = epoch + 719_468
        val era = Math.floorDiv(z, 146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val month = if (mp < 10) mp + 3 else mp - 9
        return Triple((yoe + era * 400 + if (month <= 2) 1 else 0).toInt(), month.toInt(), (doy - (153 * mp + 2) / 5 + 1).toInt())
    }

    companion object {
        fun of(year: Int, month: Int, day: Int): Day {
            val y = (if (month <= 2) year - 1 else year).toLong()
            val era = Math.floorDiv(y, 400L)
            val yoe = y - era * 400
            val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
            return Day(era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468)
        }

        fun of(millis: Long, zone: TimeZone = TimeZone.getDefault()): Day =
            Calendar.getInstance(zone).apply { timeInMillis = millis }.let { of(it[Calendar.YEAR], it[Calendar.MONTH] + 1, it[Calendar.DAY_OF_MONTH]) }

        fun today(zone: TimeZone = TimeZone.getDefault()): Day = of(System.currentTimeMillis(), zone)

        /** De `2026-12-30`; `null` si no es una fecha que exista. */
        fun parse(raw: String?): Day? {
            val m = raw?.let { Regex("(\\d{4})-(\\d{2})-(\\d{2})").matchEntire(it) } ?: return null
            val (y, mo, d) = m.destructured
            return of(y.toInt(), mo.toInt(), d.toInt()).takeIf { it.toString() == raw }
        }
    }
}
