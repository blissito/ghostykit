package studio.ghosty.kit.calendar

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Qué cabe en una página. */
enum class CalendarSpan { Day, Week, Month }

/** Página «ancla»: permite ir muy atrás y muy adelante. */
const val PAGER_ANCHOR = 5_000
const val PAGER_COUNT = 10_000

private fun Day.months() = year * 12 + month - 1

fun pageForDay(span: CalendarSpan, anchor: Day, day: Day): Int = PAGER_ANCHOR + when (span) {
    CalendarSpan.Day -> day - anchor
    CalendarSpan.Week -> (day.weekStart() - anchor.weekStart()) / 7
    CalendarSpan.Month -> day.months() - anchor.months()
}

/** El primer día de una página: ese día, el lunes de esa semana o el día 1 de ese mes. */
fun dayForPage(span: CalendarSpan, anchor: Day, page: Int): Day {
    val n = page - PAGER_ANCHOR
    return when (span) {
        CalendarSpan.Day -> anchor + n
        CalendarSpan.Week -> anchor.weekStart() + n * 7
        CalendarSpan.Month -> (anchor.months() + n).let { Day.of(Math.floorDiv(it, 12), Math.floorMod(it, 12) + 1, 1) }
    }
}

/**
 * Días, semanas o meses que se deslizan de lado, sin orillas. [day] manda: cambiarlo por fuera (una flecha, «Hoy») anima hasta su página; al
 * soltar el dedo en otra, [onPage] dice el primer día de la que quedó.
 */
@Composable
fun CalendarPager(
    span: CalendarSpan,
    day: Day,
    onPage: (Day) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pageSpacing: Dp = 0.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    page: @Composable (first: Day) -> Unit,
) {
    val anchor = remember(span) { day }
    val target = pageForDay(span, anchor, day)
    val state = rememberPagerState(target) { PAGER_COUNT }
    val current by rememberUpdatedState(target)
    val tell by rememberUpdatedState(onPage)
    LaunchedEffect(target) {
        if (state.settledPage == target && state.targetPage == target) return@LaunchedEffect
        // Un salto de meses no recorre todas las páginas de en medio
        if (abs(state.currentPage - target) > 3) state.scrollToPage(target) else state.animateScrollToPage(target)
    }
    LaunchedEffect(state, span) {
        snapshotFlow { state.settledPage to state.isScrollInProgress }.collect { (settled, moving) -> if (!moving && settled != current) tell(dayForPage(span, anchor, settled)) }
    }
    HorizontalPager(
        state, modifier, contentPadding = contentPadding, pageSpacing = pageSpacing, verticalAlignment = Alignment.Top,
        userScrollEnabled = enabled, key = { it },
    ) { page(dayForPage(span, anchor, it)) }
}
