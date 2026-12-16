package com.mochigalbi.catchpopped.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mochigalbi.catchpopped.ui.detail.DetailScreen
import com.mochigalbi.catchpopped.ui.home.HomeScreen
import com.mochigalbi.catchpopped.ui.record.RecordScreen
import com.mochigalbi.catchpopped.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [recordRequests] goes up by one for every quick launch; each change opens the recorder. */
@Composable
fun AppNavHost(
    recordRequests: StateFlow<Int>,
    openIdeaId: StateFlow<Long> = MutableStateFlow(0L),
    navController: NavHostController = rememberNavController(),
) {
    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onRecord = { navController.navigate("record") },
                onOpen = { id -> navController.navigate("detail/$id") },
                onSettings = { navController.navigate("settings") },
            )
        }
        composable("record") {
            RecordScreen(onDone = { navController.popBackStack() })
        }
        composable(
            route = "detail/{id}",
            arguments = listOf(navArgument("id") { type = NavType.LongType }),
        ) { entry ->
            DetailScreen(
                id = entry.arguments?.getLong("id") ?: 0L,
                onBack = { navController.popBackStack() },
                onOpen = { id -> navController.navigate("detail/$id") },
            )
        }
        composable("settings") {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }

    // After NavHost, so the navigation graph is set before the first navigate call.
    val request by recordRequests.collectAsState()
    LaunchedEffect(request) {
        if (request > 0) navController.navigate("record") { launchSingleTop = true }
    }

    val ideaId by openIdeaId.collectAsState()
    LaunchedEffect(ideaId) {
        if (ideaId > 0) navController.navigate("detail/$ideaId") { launchSingleTop = true }
    }
}
