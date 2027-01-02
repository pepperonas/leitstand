package io.celox.leitstand.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.celox.leitstand.container
import io.celox.leitstand.ui.backup.BackupScreen
import io.celox.leitstand.ui.changes.ChangesScreen
import io.celox.leitstand.ui.changes.ChangesViewModel
import io.celox.leitstand.ui.files.FilesScreen
import io.celox.leitstand.ui.files.FilesViewModel
import io.celox.leitstand.ui.hosts.HostListScreen
import io.celox.leitstand.ui.hosts.HostsViewModel
import io.celox.leitstand.ui.iterm.MirrorScreen
import io.celox.leitstand.ui.iterm.MirrorViewModel
import io.celox.leitstand.ui.keys.KeysScreen
import io.celox.leitstand.ui.keys.KeysViewModel
import io.celox.leitstand.ui.ledger.LedgerScreen
import io.celox.leitstand.ui.netlog.ConnectionLogScreen
import io.celox.leitstand.ui.settings.SettingsScreen
import io.celox.leitstand.ui.terminal.TerminalScreen
import io.celox.leitstand.ui.terminal.TerminalViewModel

object Routes {
    const val HOSTS = "hosts"
    const val KEYS = "keys"
    const val SETTINGS = "settings"
    const val LOG = "log"
    const val LEDGER = "ledger"
    const val BACKUP = "backup"
    const val TERMINAL = "terminal/{sessionId}"
    fun terminal(sessionId: String) = "terminal/$sessionId"
    const val MIRROR = "iterm/{${MirrorViewModel.ARG_HOST}}/{${MirrorViewModel.ARG_TAB}}"
    /** iTerm2 session ids contain ':' — encoded into the path, Navigation decodes the argument. */
    fun mirror(hostId: Long, tabId: String) = "iterm/$hostId/${Uri.encode(tabId)}"
    const val FILES = "files/{${FilesViewModel.ARG_HOST}}?${FilesViewModel.ARG_OPEN}={${FilesViewModel.ARG_OPEN}}"
    /** The file browser at the first of [paths] that exists. */
    fun files(hostId: Long, paths: List<String>) = "files/$hostId?${FilesViewModel.ARG_OPEN}=${Uri.encode(paths.joinToString("\n"))}"
    fun files(hostId: Long) = "files/$hostId"
    const val CHANGES = "changes/{${ChangesViewModel.ARG_HOST}}?${ChangesViewModel.ARG_CWD}={${ChangesViewModel.ARG_CWD}}"
    fun changes(hostId: Long, cwd: String) = "changes/$hostId?${ChangesViewModel.ARG_CWD}=${Uri.encode(cwd)}"
}

/**
 * [initialSessionId]: open this session's terminal once (e.g. from an intent); survives recreation.
 * [shareSignal]: each increase (images were shared in) leaves the keys or settings screen for the host list, where they wait.
 */
@Composable
fun AppNav(
    initialSessionId: String? = null,
    initialMirror: Pair<Long, String>? = null,
    navSignal: Int = 0,
    shareSignal: Int = 0,
) {
    val container = LocalContext.current.container
    val nav = rememberNavController()
    var initialHandled by rememberSaveable { mutableStateOf(false) }
    var seenNavSignal by rememberSaveable { mutableIntStateOf(0) }
    var addHostSignal by rememberSaveable { mutableIntStateOf(0) }

    NavHost(nav, startDestination = Routes.HOSTS) {
        composable(Routes.HOSTS) {
            HostListScreen(
                vm = viewModel(factory = HostsViewModel.factory(container)),
                onOpenKeys = { nav.navigate(Routes.KEYS) { launchSingleTop = true } },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onOpenTerminal = { id -> nav.navigate(Routes.terminal(id)) { launchSingleTop = true } },
                onOpenMirror = { hostId, tabId -> nav.navigate(Routes.mirror(hostId, tabId)) { launchSingleTop = true } },
                onOpenFiles = { hostId -> nav.navigate(Routes.files(hostId)) { launchSingleTop = true } },
                onOpenLedger = { nav.navigate(Routes.LEDGER) { launchSingleTop = true } },
                addHostSignal = addHostSignal,
            )
        }
        composable(Routes.KEYS) {
            KeysScreen(vm = viewModel(factory = KeysViewModel.factory(container)), onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onAddHost = {
                    addHostSignal++
                    if (!nav.popBackStack(Routes.HOSTS, inclusive = false)) nav.navigate(Routes.HOSTS)
                },
                onOpenKeys = {
                    nav.navigate(Routes.KEYS) {
                        popUpTo(Routes.HOSTS) { inclusive = false }
                        launchSingleTop = true
                    }
                },
                onOpenLog = { nav.navigate(Routes.LOG) { launchSingleTop = true } },
                onOpenBackup = { nav.navigate(Routes.BACKUP) { launchSingleTop = true } },
            )
        }
        composable(Routes.BACKUP) {
            val hosts by container.hosts.hosts.collectAsStateWithLifecycle(emptyList())
            BackupScreen(container.backups, hosts, onBack = { nav.popBackStack() })
        }
        composable(Routes.LEDGER) {
            val hosts by container.hosts.hosts.collectAsStateWithLifecycle(emptyList())
            LedgerScreen(container.ledger, container.ledgerSync, container.priceSync, hosts.associate { it.id to it.label.ifBlank { it.hostname } }, onBack = { nav.popBackStack() })
        }
        composable(Routes.LOG) {
            ConnectionLogScreen(container.connectionLog, onBack = { nav.popBackStack() })
        }
        composable(Routes.TERMINAL, arguments = listOf(navArgument("sessionId") { type = NavType.StringType })) {
            TerminalScreen(
                vm = viewModel(factory = TerminalViewModel.factory(container)),
                // Back always lands on the host list, whatever opened the terminal.
                onBack = { if (!nav.popBackStack(Routes.HOSTS, inclusive = false)) nav.navigate(Routes.HOSTS) },
            )
        }
        composable(
            Routes.FILES,
            arguments = listOf(
                navArgument(FilesViewModel.ARG_HOST) { type = NavType.LongType },
                navArgument(FilesViewModel.ARG_OPEN) { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) {
            FilesScreen(vm = viewModel(factory = FilesViewModel.factory(container)), onBack = { nav.popBackStack() })
        }
        composable(
            Routes.CHANGES,
            arguments = listOf(
                navArgument(ChangesViewModel.ARG_HOST) { type = NavType.LongType },
                navArgument(ChangesViewModel.ARG_CWD) { type = NavType.StringType },
            ),
        ) {
            ChangesScreen(vm = viewModel(factory = ChangesViewModel.factory(container)), onBack = { nav.popBackStack() })
        }
        composable(
            Routes.MIRROR,
            arguments = listOf(
                navArgument(MirrorViewModel.ARG_HOST) { type = NavType.LongType },
                navArgument(MirrorViewModel.ARG_TAB) { type = NavType.StringType },
            ),
        ) {
            val mirrorVm: MirrorViewModel = viewModel(factory = MirrorViewModel.factory(container))
            MirrorScreen(
                vm = mirrorVm,
                onBack = { nav.popBackStack() },
                onOpenPath = { paths -> nav.navigate(Routes.files(mirrorVm.hostId, paths)) { launchSingleTop = true } },
                onOpenChanges = { cwd -> nav.navigate(Routes.changes(mirrorVm.hostId, cwd)) { launchSingleTop = true } },
                onSwitchTab = { newTabId ->
                    nav.navigate(Routes.mirror(mirrorVm.hostId, newTabId)) {
                        popUpTo(Routes.HOSTS) { inclusive = false }
                        launchSingleTop = true
                    }
                },
            )
        }
    }

    LaunchedEffect(shareSignal) {
        // Only the keys and settings screens give way: popping a session screen would cancel its
        // upload or drop its draft. Those screens offer „attach here“ themselves; the banner waits
        // on the host list.
        if (shareSignal > 0 && nav.currentDestination?.route in setOf(Routes.KEYS, Routes.SETTINGS, Routes.LOG)) {
            nav.popBackStack(Routes.HOSTS, inclusive = false)
        }
    }

    LaunchedEffect(initialSessionId, initialMirror, navSignal) {
        val freshIntent = navSignal > seenNavSignal
        if (!initialHandled || freshIntent) {
            initialHandled = true
            seenNavSignal = navSignal
            when {
                initialMirror != null -> nav.navigate(Routes.mirror(initialMirror.first, initialMirror.second)) {
                    popUpTo(Routes.HOSTS) { inclusive = false }
                    launchSingleTop = true
                }
                initialSessionId != null -> nav.navigate(Routes.terminal(initialSessionId)) {
                    popUpTo(Routes.HOSTS) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }
}
