package id.ohmymonev.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import id.ohmymonev.android.data.ActionLog
import id.ohmymonev.android.data.ThemeMode
import id.ohmymonev.android.data.ThemeStore

private data class TabSpec(val label: String, val icon: ImageVector)

private val tabs = listOf(
    TabSpec("Beranda", Icons.Filled.Home),
    TabSpec("Automasi", Icons.Filled.DateRange),
    TabSpec("Log", Icons.AutoMirrored.Filled.List),
    TabSpec("Sesi", Icons.Filled.Person),
)

private const val TAB_SETTINGS = -1
private const val TAB_HOME = 0
private const val TAB_SCHEDULE = 1
private const val TAB_LOG = 2
internal const val TAB_SESSION = 3

@Composable
fun AppRoot(
    requestedTab: Int? = null,
    onConsumeRequestedTab: () -> Unit = {},
    initialThemeMode: ThemeMode? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var themeMode by remember(initialThemeMode) {
        mutableStateOf(initialThemeMode ?: ThemeStore.read(context))
    }
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    OhMyMonevTheme(darkTheme = darkTheme) {
        var selectedTab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
        var settingsOpen by rememberSaveable { mutableStateOf(false) }
        var scheduleFullScreen by remember { mutableStateOf(false) }
        androidx.compose.runtime.LaunchedEffect(requestedTab) {
            if (requestedTab != null) {
                settingsOpen = false
                selectedTab = requestedTab
                onConsumeRequestedTab()
            }
        }
        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                AnimatedVisibility(
                    visible = !settingsOpen && !scheduleFullScreen && !(selectedTab == TAB_SESSION && imeVisible),
                    enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                    exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
                    label = "bottom-nav",
                ) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = loggedClick("AppRoot:61") {
                                    ActionLog.record(context, "ui.tab", index.toString())
                                    selectedTab = index
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            AnimatedContent(
                targetState = if (settingsOpen) TAB_SETTINGS else selectedTab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                modifier = Modifier.padding(padding),
                label = "tabs",
            ) { index ->
                when (index) {
                    TAB_SETTINGS -> SettingsScreen(
                        themeMode = themeMode,
                        onSelectTheme = { mode ->
                            themeMode = mode
                            ThemeStore.save(context, mode)
                            ActionLog.record(context, "ui.theme", mode.name.lowercase())
                        },
                        onBack = { settingsOpen = false },
                    )
                    TAB_HOME -> HomeTab(
                        onOpenSession = {
                            ActionLog.record(context, "ui.open_session")
                            selectedTab = TAB_SESSION
                        },
                        onOpenSettings = {
                            ActionLog.record(context, "ui.open_settings")
                            settingsOpen = true
                        },
                    )
                    TAB_SCHEDULE -> ScheduleTab(
                        onOpenSession = {
                            ActionLog.record(context, "ui.open_session")
                            selectedTab = TAB_SESSION
                        },
                        onFullScreenChanged = { scheduleFullScreen = it },
                    )
                    TAB_LOG -> LogTab()
                    else -> SessionTab()
                }
            }
        }
    }
}
