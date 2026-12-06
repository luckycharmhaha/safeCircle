package com.safecircle.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.safecircle.app.AppContainer
import com.safecircle.app.SafeCircleApp
import com.safecircle.app.ui.auth.AuthScreen
import com.safecircle.app.ui.contacts.ContactsScreen
import com.safecircle.app.ui.groups.GroupsScreen
import com.safecircle.app.ui.groups.JoinInviteDialog
import com.safecircle.app.ui.home.HomeScreen
import com.safecircle.app.ui.map.MapScreen

/** Gives any composable access to the shared repositories. */
@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as SafeCircleApp).container

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Safety", Icons.Filled.Shield),
    Tab("circles", "Circles", Icons.Filled.Groups),
    Tab("map", "Map", Icons.Filled.Map),
    Tab("contacts", "Contacts", Icons.Filled.Contacts),
)

/**
 * [inviteCode] comes from a circle invite link. It waits while the user is signed out and is
 * shown as a "Join?" dialog once they are in; [onInviteHandled] clears it.
 */
@Composable
fun AppRoot(inviteCode: String? = null, onInviteHandled: () -> Unit = {}) {
    val container = appContainer()
    val authFlow = remember { container.auth.authState() }
    val user by authFlow.collectAsState(initial = container.auth.currentUser)

    if (user == null) AuthScreen() else MainScreen(inviteCode, onInviteHandled)
}

@Composable
private fun MainScreen(inviteCode: String?, onInviteHandled: () -> Unit) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    if (inviteCode != null) {
        JoinInviteDialog(
            code = inviteCode,
            onDismiss = onInviteHandled,
            onJoined = {
                onInviteHandled()
                nav.navigate("circles") { popUpTo("home") { saveState = true }; launchSingleTop = true }
            },
        )
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute?.startsWith(tab.route) == true,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo("home") { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(padding)) {
            composable("home") {
                HomeScreen(onOpenContacts = {
                    nav.navigate("contacts") { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true }
                })
            }
            composable("circles") { GroupsScreen(onOpenMap = { id -> nav.navigate("map?groupId=$id") }) }
            composable(
                "map?groupId={groupId}",
                arguments = listOf(navArgument("groupId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry -> MapScreen(initialGroupId = entry.arguments?.getString("groupId")) }
            composable("contacts") { ContactsScreen() }
        }
    }
}
