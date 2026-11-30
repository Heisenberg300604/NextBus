package com.ncs.nextbus.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ncs.nextbus.core.model.UserRole
import com.ncs.nextbus.navigation.NextBusNavHost
import com.ncs.nextbus.navigation.TopLevelDestination
import com.ncs.nextbus.navigation.navigateToTopLevel

@Composable
fun NextBusApp(
    role: UserRole,
    onLocationPermissionChanged: () -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    val destinations = TopLevelDestination.visibleFor(role)
    val backStackForRole by navController.currentBackStackEntryAsState()
    // Signing out (or a session expiring) while on a staff tab returns to Home.
    LaunchedEffect(role, backStackForRole?.destination) {
        val destination = backStackForRole?.destination
        val onHiddenStaffTab = TopLevelDestination.entries.any { it.requiredRole != null && it !in destinations && destination.isOn(it) }
        if (onHiddenStaffTab) navController.navigateToTopLevel(TopLevelDestination.HOME)
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    // The bottom bar belongs to the four top-level tabs only; detail screens get the full height.
    val showBottomBar = currentDestination == null || destinations.any { currentDestination.isOn(it) }

    Scaffold(
        // Screens draw their own top bars; only the bottom bar's space is reserved here.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(visible = showBottomBar, enter = expandVertically(), exit = shrinkVertically()) {
                NavigationBar {
                    destinations.forEach { destination ->
                        val selected = currentDestination.isOn(destination)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navController.navigateToTopLevel(destination) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                    contentDescription = null,
                                )
                            },
                            label = { Text(stringResource(destination.label)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NextBusNavHost(
            navController = navController,
            onLocationPermissionChanged = onLocationPermissionChanged,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        )
    }
}

private fun NavDestination?.isOn(destination: TopLevelDestination): Boolean =
    this?.hierarchy?.any { it.hasRoute(destination.routeClass) } == true
