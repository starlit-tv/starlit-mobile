package com.nuvio.app.features.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.format.firstDayOfWeek
import com.nuvio.app.core.format.formatDateSkeleton
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CalendarMonthPanel(
    month: CalendarMonth,
    selectedDay: Long,
    today: Long,
    days: Map<Long, CalendarDay>,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onMonthChange: (CalendarMonth) -> Unit,
    onSelectDay: (Long) -> Unit,
    onToday: () -> Unit,
) {
    val locale = Locale.current.toLanguageTag()
    val firstWeekday = firstDayOfWeek()
    val grid = remember(month, firstWeekday) { calendarMonthGrid(month, firstWeekday) }
    val weekdayLabels = remember(grid.first(), locale) {
        grid.take(7).map { formatDateSkeleton(calendarIsoDate(it), locale, "EEE") }
    }
    NuvioSurfaceCard(contentPadding = 8.dp, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMonthChange(month.plus(-1)) }, enabled = canGoBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Res.string.action_previous))
            }
            Text(
                text = formatDateSkeleton(calendarIsoDate(month.firstDay), locale, "yMMMM"),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(onClick = { onMonthChange(month.plus(1)) }, enabled = canGoForward) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, stringResource(Res.string.action_next))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            weekdayLabels.forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            grid.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    week.forEach { day ->
                        val inMonth = day in month.firstDay until month.firstDay + month.length
                        CalendarDateCell(
                            day = day,
                            count = days[day]?.entries?.size ?: 0,
                            selected = day == selectedDay,
                            today = day == today,
                            enabled = inMonth && day <= today + CalendarFutureDays,
                            onClick = { onSelectDay(day) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        TextButton(onClick = onToday, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(Res.string.cw_airs_today_short))
        }
    }
}

@Composable
private fun CalendarDateCell(
    day: Long,
    count: Int,
    selected: Boolean,
    today: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iso = calendarIsoDate(day)
    val locale = Locale.current.toLanguageTag()
    val dateLabel = remember(iso, locale) { formatDateSkeleton(iso, locale, "EEEEyMMMMd") }
    val episodeLabel = stringResource(Res.string.shuffle_pool_episode_count, count)
    val colors = MaterialTheme.nuvio.colors
    Surface(
        modifier = modifier.height(48.dp)
            .selectable(selected = selected && enabled, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "$dateLabel, $episodeLabel" },
        color = if (selected && enabled) MaterialTheme.colorScheme.primaryContainer else colors.surface,
        shape = MaterialTheme.shapes.small,
        border = if (today && enabled) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = 2.dp),
        ) {
            Text(
                iso.takeLast(2).toInt().toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (today || selected) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    !enabled -> colors.textMuted
                    selected -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> colors.textPrimary
                },
            )
            if (count > 0 && enabled) {
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else colors.accent,
                )
            }
        }
    }
}
