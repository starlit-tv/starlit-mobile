package com.nuvio.app

import androidx.compose.runtime.Composable
import com.nuvio.app.features.calendar.CalendarScreen
import com.nuvio.app.navigation.CalendarRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.NuvioNavigator

@Composable
internal fun CalendarDestination(route: CalendarRoute, navController: NuvioNavigator) {
    CalendarScreen(
        onBack = rememberGuardedPopBackStack(navController, route),
        onOpenEpisode = { entry ->
            navController.navigate(
                DetailRoute(
                    type = entry.target.type,
                    id = entry.target.id,
                    title = entry.showName,
                    initialEpisodeSeason = entry.season,
                    initialEpisodeNumber = entry.episode,
                ),
            )
        },
    )
}
