package com.nuvio.app.features.calendar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.isAnonymous
import com.nuvio.app.core.auth.userId
import com.nuvio.app.core.format.formatDateSkeleton
import com.nuvio.app.core.time.EpisodeReleaseDatePlatform
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioEmptyBlock
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioSegment
import com.nuvio.app.core.ui.NuvioSegmentedControl
import com.nuvio.app.core.ui.NuvioSegmentedSize
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CalendarScreen(onBack: () -> Unit, onOpenEpisode: (CalendarEntry) -> Unit) {
    val auth by AuthRepository.state.collectAsStateWithLifecycle()
    val profile by ProfileRepository.state.collectAsStateWithLifecycle()
    val kidsFilter = profile.activeProfile?.kidsContentFilterEnabled == true
    // A profile/account transition disposes both the state and the structured fetch job.
    key(auth.userId, auth.isAnonymous, profile.activeProfile?.profileIndex, kidsFilter) {
        ProfileCalendar(kidsFilter, onBack, onOpenEpisode)
    }
}

@Composable
private fun ProfileCalendar(
    kidsFilter: Boolean,
    onBack: () -> Unit,
    onOpenEpisode: (CalendarEntry) -> Unit,
) {
    val library by remember {
        LibraryRepository.ensureLoaded()
        LibraryRepository.uiState
    }.collectAsStateWithLifecycle()
    val progress by remember {
        WatchProgressRepository.ensureLoaded()
        WatchProgressRepository.uiState
    }.collectAsStateWithLifecycle()
    val screenActive = LocalScreenActive.current
    val tick by produceState(EpisodeReleaseDatePlatform.nowEpochMs(), screenActive) {
        while (screenActive) {
            value = EpisodeReleaseDatePlatform.nowEpochMs()
            delay(30_000L)
        }
    }
    val today = calendarReleaseDay(CurrentDateProvider.todayIsoDate()) ?: tick.floorDiv(CalendarDayMs)
    val selection = remember(library.items, progress.entries, progress.hiddenContentIds, today, kidsFilter) {
        selectCalendarTargets(library.items, progress.entries, progress.hiddenContentIds, tick, kidsFilter)
    }
    var refresh by remember { mutableIntStateOf(0) }
    val sourceReady = library.isLoaded || library.errorMessage != null
    var load by remember(selection, refresh, sourceReady, library.sourceMode, today) { mutableStateOf(CalendarLoadState()) }
    LaunchedEffect(selection, refresh, sourceReady, library.sourceMode, today, screenActive) {
        if (screenActive && sourceReady && load.isLoading) {
            loadCalendar(selection, kidsFilter, today, forceRefresh = refresh > 0) { load = it }
        }
    }
    val days = remember(load.entries, tick, today) {
        buildCalendarDays(load.entries, CalendarMonth.of(today).plus(-1).firstDay, today + CalendarFutureDays)
    }
    val onRefresh: () -> Unit = {
        LibraryRepository.ensureLoaded()
        refresh++
    }
    CalendarContent(
        days = days,
        today = today,
        loading = load.isLoading,
        hasErrors = load.failedCount > 0 || library.errorMessage != null,
        hasTargets = selection.targets.isNotEmpty(),
        limited = selection.limited,
        onRefresh = onRefresh,
        onBack = onBack,
        onOpenEpisode = onOpenEpisode,
    )
}

@Composable
private fun CalendarContent(
    days: List<CalendarDay>,
    today: Long,
    loading: Boolean,
    hasErrors: Boolean,
    hasTargets: Boolean,
    limited: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onOpenEpisode: (CalendarEntry) -> Unit,
) {
    var agenda by rememberSaveable { mutableStateOf(false) }
    var selectedDay by rememberSaveable { mutableLongStateOf(today) }
    var monthIndex by rememberSaveable { mutableIntStateOf(CalendarMonth.of(today).index) }
    val firstMonth = CalendarMonth.of(today).plus(-1).index
    val lastMonth = CalendarMonth.of(today + CalendarFutureDays).index
    val visibleMonth = CalendarMonth.fromIndex(monthIndex.coerceIn(firstMonth, lastMonth))
    val byDate = remember(days) { days.associateBy { it.epochDay } }
    val visibleDays = if (agenda) days.filter { it.epochDay >= today - CalendarPastDays }
        else listOfNotNull(byDate[selectedDay])
    val onToday = {
        selectedDay = today
        monthIndex = CalendarMonth.of(today).index
    }
    NuvioScreen {
        item(key = "header") {
            NuvioScreenHeader(
                title = stringResource(Res.string.calendar_title),
                includeStatusBarPadding = false,
                onBack = onBack,
                actions = {
                    IconButton(onClick = onRefresh, enabled = !loading) {
                        Icon(Icons.Rounded.Refresh, stringResource(Res.string.action_refresh))
                    }
                },
            )
        }
        item(key = "mode") {
            NuvioSegmentedControl(
                segments = listOf(
                    NuvioSegment(false, stringResource(Res.string.calendar_view_month)),
                    NuvioSegment(true, stringResource(Res.string.calendar_view_agenda)),
                ),
                selected = agenda,
                onSelect = { agenda = it },
                size = NuvioSegmentedSize.Touch,
                fillWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!agenda) item(key = "month") {
            CalendarMonthPanel(
                month = visibleMonth,
                selectedDay = selectedDay,
                today = today,
                days = byDate,
                canGoBack = visibleMonth.index > firstMonth,
                canGoForward = visibleMonth.index < lastMonth,
                onMonthChange = { next ->
                    monthIndex = next.index
                    selectedDay = if (next.index == CalendarMonth.of(today).index) today else next.firstDay
                },
                onSelectDay = { selectedDay = it },
                onToday = onToday,
            )
        }
        if (loading || hasErrors || limited) item(key = "status") {
            CalendarStatus(loading, hasErrors, limited, onRefresh)
        }
        if (visibleDays.isEmpty() && !loading && (!hasErrors || days.isNotEmpty())) item(key = "empty") {
            NuvioEmptyBlock(
                icon = Icons.Rounded.CalendarMonth,
                title = stringResource(if (hasTargets) Res.string.calendar_no_releases else Res.string.calendar_no_shows),
                modifier = Modifier.padding(vertical = 24.dp),
            )
        }
        visibleDays.forEach { day ->
            item(key = "day-${day.epochDay}") {
                Text(
                    text = formatDateSkeleton(calendarIsoDate(day.epochDay), Locale.current.toLanguageTag(), "EEEEdMMMM"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(day.entries, key = { "episode-${it.key}" }) { entry ->
                CalendarEpisodeRow(entry, onClick = { onOpenEpisode(entry) })
            }
        }
    }
}

@Composable
private fun CalendarStatus(loading: Boolean, hasErrors: Boolean, limited: Boolean, onRefresh: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (loading) {
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                NuvioLoadingIndicator(modifier = Modifier.size(28.dp))
            }
        }
        if (hasErrors) {
            Text(stringResource(Res.string.calendar_load_error), color = MaterialTheme.colorScheme.error)
            if (!loading) TextButton(onClick = onRefresh) { Text(stringResource(Res.string.action_retry)) }
        }
        if (limited) {
            Text(
                stringResource(Res.string.calendar_limited, CalendarMaxTargets),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.nuvio.colors.textSecondary,
            )
        }
    }
}
