package com.gatherlens.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.gatherlens.app.AppContainer
import com.gatherlens.app.data.local.ROLE_HOST
import com.gatherlens.app.ui.screens.AccountCard
import com.gatherlens.app.ui.screens.AdminScreen
import com.gatherlens.app.ui.screens.ApprovalsSection
import com.gatherlens.app.ui.screens.AuthScreen
import com.gatherlens.app.ui.screens.AdminViewModel
import com.gatherlens.app.ui.screens.CameraScreen
import com.gatherlens.app.ui.screens.CameraViewModel
import com.gatherlens.app.ui.screens.CreateEventScreen
import com.gatherlens.app.ui.screens.CreateEventViewModel
import com.gatherlens.app.ui.screens.EventDetailScreen
import com.gatherlens.app.ui.screens.EventDetailViewModel
import com.gatherlens.app.ui.screens.GalleryScreen
import com.gatherlens.app.ui.screens.GalleryViewModel
import com.gatherlens.app.ui.screens.HomeScreen
import com.gatherlens.app.ui.screens.HomeViewModel
import com.gatherlens.app.ui.screens.JoinScreen
import com.gatherlens.app.ui.screens.JoinViewModel
import com.gatherlens.app.ui.screens.SettingsScreen
import com.gatherlens.app.ui.screens.SettingsViewModel

private const val ROUTE_HOME = "home"
private const val ROUTE_CREATE = "create"
private const val ROUTE_JOIN = "join"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_EVENT = "event/{eventId}"
private const val ROUTE_CAMERA = "camera/{eventId}"
private const val ROUTE_GALLERY = "gallery/{eventId}"
private const val ROUTE_ADMIN = "admin/{eventId}"

private fun NavBackStackEntry.eventId(): String = arguments?.getString("eventId").orEmpty()

private val eventArg = listOf(navArgument("eventId") { type = NavType.StringType })

@Composable
fun GatherLensNavHost(container: AppContainer, initialInvite: String? = null) {
    val signedIn by container.session.signedIn.collectAsStateWithLifecycle()
    val accountType by container.session.accountType.collectAsStateWithLifecycle()
    if (!signedIn) {
        AuthScreen(container)
        return
    }
    val canHost = accountType == ROLE_HOST
    val nav = rememberNavController()
    val startDestination = if (initialInvite.isNullOrBlank()) ROUTE_HOME else ROUTE_JOIN

    NavHost(navController = nav, startDestination = startDestination) {
        composable(ROUTE_HOME) {
            val vm: HomeViewModel = viewModel(
                factory = viewModelFactory { initializer<HomeViewModel> { HomeViewModel(container) } }
            )
            val events by vm.events.collectAsStateWithLifecycle()
            HomeScreen(
                events = events,
                canHost = canHost,
                onCreate = { nav.navigate(ROUTE_CREATE) },
                onJoin = { nav.navigate(ROUTE_JOIN) },
                onOpenEvent = { id -> nav.navigate("event/$id") },
                onSettings = { nav.navigate(ROUTE_SETTINGS) }
            )
        }

        composable(ROUTE_CREATE) {
            val vm: CreateEventViewModel = viewModel(
                factory = viewModelFactory { initializer<CreateEventViewModel> { CreateEventViewModel(container) } }
            )
            CreateEventScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onCreated = { id ->
                    nav.navigate("event/$id") {
                        popUpTo(ROUTE_CREATE) { inclusive = true }
                    }
                }
            )
        }

        composable(ROUTE_JOIN) {
            val vm: JoinViewModel = viewModel(
                factory = viewModelFactory { initializer<JoinViewModel> { JoinViewModel(container, initialInvite) } }
            )
            JoinScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onJoined = { id ->
                    nav.navigate("event/$id") {
                        popUpTo(ROUTE_JOIN) { inclusive = true }
                    }
                }
            )
        }

        composable(ROUTE_SETTINGS) {
            val vm: SettingsViewModel = viewModel(
                factory = viewModelFactory { initializer<SettingsViewModel> { SettingsViewModel(container) } }
            )
            SettingsScreen(vm = vm, onBack = { nav.popBackStack() }, account = { AccountCard(container) })
        }

        composable(ROUTE_EVENT, arguments = eventArg) { entry ->
            val eventId = entry.eventId()
            val vm: EventDetailViewModel = viewModel(
                key = "event-$eventId",
                factory = viewModelFactory {
                    initializer<EventDetailViewModel> { EventDetailViewModel(container, eventId) }
                }
            )
            EventDetailScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onOpenCamera = { nav.navigate("camera/$eventId") },
                onOpenGallery = { nav.navigate("gallery/$eventId") },
                onOpenAdmin = { nav.navigate("admin/$eventId") },
                onOpenSettings = { nav.navigate(ROUTE_SETTINGS) }
            )
        }

        composable(ROUTE_CAMERA, arguments = eventArg) { entry ->
            val eventId = entry.eventId()
            val vm: CameraViewModel = viewModel(
                key = "camera-$eventId",
                factory = viewModelFactory {
                    initializer<CameraViewModel> { CameraViewModel(container, eventId) }
                }
            )
            CameraScreen(vm = vm, eventId = eventId, onBack = { nav.popBackStack() })
        }

        composable(ROUTE_GALLERY, arguments = eventArg) { entry ->
            val eventId = entry.eventId()
            val vm: GalleryViewModel = viewModel(
                key = "gallery-$eventId",
                factory = viewModelFactory {
                    initializer<GalleryViewModel> { GalleryViewModel(container, eventId) }
                }
            )
            GalleryScreen(vm = vm, onBack = { nav.popBackStack() })
        }

        composable(ROUTE_ADMIN, arguments = eventArg) { entry ->
            val eventId = entry.eventId()
            val vm: AdminViewModel = viewModel(
                key = "admin-$eventId",
                factory = viewModelFactory {
                    initializer<AdminViewModel> { AdminViewModel(container, eventId) }
                }
            )
            AdminScreen(vm = vm, onBack = { nav.popBackStack() }, approvals = { ev ->
                ApprovalsSection(
                    container = container,
                    eventId = eventId,
                    canDeleteCloud = ev.myRole == "host",
                    onDeleted = { nav.popBackStack(ROUTE_HOME, inclusive = false) }
                )
            })
        }
    }
}
