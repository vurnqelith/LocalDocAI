package com.localdoc.ai.presentation.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.localdoc.ai.domain.model.ChatMode
import com.localdoc.ai.presentation.library.LibraryScreen
import com.localdoc.ai.presentation.models.ModelManagerScreen
import com.localdoc.ai.presentation.organizer.FolderOrganizerScreen
import com.localdoc.ai.presentation.reader.ReaderChatScreen
import com.localdoc.ai.presentation.settings.SettingsScreen

sealed class Route(val route: String) {
    data object Library : Route("library")
    data object Models : Route("models")
    data object Settings : Route("settings")
    data object FolderOrganizer : Route("organizer")
    data object ReaderChat : Route("reader_chat?mode={mode}&docIds={docIds}") {
        fun general(): String = "reader_chat?mode=${ChatMode.GENERAL.name}&docIds="
        fun forDocuments(docIds: List<Long>): String =
            "reader_chat?mode=${ChatMode.DOCUMENT_RAG.name}&docIds=${docIds.joinToString(",")}"
    }
}

private data class BottomNavTab(
    val route: Route,
    val label: String,
    val icon: ImageVector
)

private val bottomTabs = listOf(
    BottomNavTab(Route.Library, "Library", Icons.Rounded.AutoStories),
    BottomNavTab(Route.Models, "Models", Icons.Rounded.Memory),
    BottomNavTab(Route.Settings, "Settings", Icons.Rounded.Settings)
)

@Composable
fun LocalDocNavHost() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    val showBottomBar = bottomTabs.any { tab ->
        currentDest?.hierarchy?.any { it.route == tab.route.route } == true
    }

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        val selected = currentDest?.hierarchy?.any { it.route == tab.route.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding())) {
            NavHost(
                navController = navController,
                startDestination = Route.Library.route
            ) {
                composable(Route.Library.route) {
                    LibraryScreen(
                        onOpenGeneralChat = {
                            navController.navigate(Route.ReaderChat.general())
                        },
                        onOpenDocumentsChat = { docIds ->
                            if (docIds.isNotEmpty()) {
                                navController.navigate(Route.ReaderChat.forDocuments(docIds))
                            }
                        },
                        onNavigateToModels = {
                            navController.navigate(Route.Models.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onOpenFolderOrganizer = {
                            navController.navigate(Route.FolderOrganizer.route) {
                                launchSingleTop = true
                            }
                        }
                    )
                }

                composable(Route.Models.route) {
                    ModelManagerScreen()
                }

                composable(Route.Settings.route) {
                    SettingsScreen(
                        onOpenFolderOrganizer = {
                            navController.navigate(Route.FolderOrganizer.route) {
                                launchSingleTop = true
                            }
                        }
                    )
                }

                composable(Route.FolderOrganizer.route) {
                    FolderOrganizerScreen(
                        onBack = { navController.popBackStack() }
                    )
                }

                composable(
                    route = Route.ReaderChat.route,
                    arguments = listOf(
                        navArgument("mode") {
                            type = NavType.StringType
                            defaultValue = ChatMode.GENERAL.name
                        },
                        navArgument("docIds") {
                            type = NavType.StringType
                            defaultValue = ""
                        }
                    )
                ) {
                    ReaderChatScreen(
                        onBack = { navController.popBackStack() },
                        onNavigateToModels = {
                            navController.navigate(Route.Models.route) {
                                launchSingleTop = true
                            }
                        }
                    )
                }
            }
        }
    }
}
