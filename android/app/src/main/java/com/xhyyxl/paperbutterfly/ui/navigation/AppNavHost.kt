package com.xhyyxl.paperbutterfly.ui.navigation

import com.xhyyxl.paperbutterfly.localization.appText

import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.dialog
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.ui.chat.ChatScreen
import com.xhyyxl.paperbutterfly.ui.chat.ConversationListScreen
import com.xhyyxl.paperbutterfly.ui.chat.ConversationSearchMatchesScreen
import com.xhyyxl.paperbutterfly.ui.chat.ConversationSearchViewModel
import com.xhyyxl.paperbutterfly.ui.settings.ModelEditScreen
import com.xhyyxl.paperbutterfly.ui.settings.ModelManagementScreen
import com.xhyyxl.paperbutterfly.ui.settings.ProviderEditScreen
import com.xhyyxl.paperbutterfly.ui.characters.CharacterChatsScreen
import com.xhyyxl.paperbutterfly.ui.settings.SettingsScreen
import com.xhyyxl.paperbutterfly.ui.settings.MediaModelScreen
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import java.util.UUID

internal val LocalTabBarPadding = staticCompositionLocalOf { 0.dp }

private enum class AppTab(
    val route: String,
    val startRoute: String,
    val label: String,
    val icon: ImageVector
) {
    Conversations(Routes.CONVERSATIONS_TAB, Routes.CONVERSATIONS, "对话", Icons.Filled.ChatBubble),
    Characters(Routes.CHARACTERS_TAB, Routes.CHARACTERS, "角色", Icons.Filled.AccountCircle),
    Settings(Routes.SETTINGS_TAB, Routes.SETTINGS, "设置", Icons.Filled.Settings)
}

@Composable
internal fun AppNavHost(updates: UpdateViewModel, navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route
    val tabDestination = if (route == Routes.PROVIDER_EDIT) navController.previousBackStackEntry?.destination
        else backStackEntry?.destination
    val selectedTab = AppTab.entries.firstOrNull { tab ->
        tabDestination?.hierarchy?.any { destination -> destination.route == tab.route } == true
    } ?: AppTab.Conversations
    val density = LocalDensity.current
    val showTabs = WindowInsets.ime.getBottom(density) == 0 &&
        route != Routes.CONVERSATION_MATCHES && route != Routes.CHARACTER_MATCHES
    val bottomSystemInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom)
    var tabBarHeight by remember { mutableIntStateOf(0) }
    val tabPadding = if (showTabs) with(density) {
        val barHeight = if (tabBarHeight == 0) 68.dp else tabBarHeight.toDp()
        barHeight + bottomSystemInsets.getBottom(this).toDp()
    } else 0.dp
    val windowBackground = if (selectedTab == AppTab.Settings) {
        MaterialTheme.colorScheme.background
    } else {
        MaterialTheme.colorScheme.surface
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(windowBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    ) {
        CompositionLocalProvider(LocalTabBarPadding provides tabPadding) {
            AppDestinations(navController, updates)
        }
        if (showTabs) {
            AppTabBar(
                selectedTab = selectedTab,
                onSelectTab = { tab ->
                    if (tab == selectedTab) {
                        navController.popBackStack(tab.startRoute, inclusive = false)
                    } else {
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(bottomSystemInsets)
                    .onSizeChanged { tabBarHeight = it.height }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun AppTabBar(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.widthIn(max = 258.dp).fillMaxWidth(),
        shape = CircleShape,
        color = colors.surfaceContainerLow.copy(alpha = 0.96f),
        shadowElevation = 5.dp
    ) {
        Row(Modifier.padding(4.dp).selectableGroup()) {
            AppTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val foreground = if (selected) colors.primary else colors.onSurface
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .clip(CircleShape)
                        .background(if (selected) colors.secondaryContainer else Color.Transparent)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) }
                        )
                        .padding(horizontal = 4.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        tint = foreground,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(appText(tab.label), style = MaterialTheme.typography.labelSmall, color = foreground)
                }
            }
        }
    }
}

private fun NavGraphBuilder.conversationMatchDestination(navController: NavHostController, characters: Boolean) {
    composable(
        route = if (characters) Routes.CHARACTER_MATCHES else Routes.CONVERSATION_MATCHES,
        arguments = listOf(Routes.ARG_SEARCH_TARGET_ID, Routes.ARG_SEARCH_TITLE, Routes.ARG_SEARCH_QUERY).map { key ->
            navArgument(key) { type = NavType.StringType }
        }
    ) { entry ->
        val arguments = requireNotNull(entry.arguments)
        val source = remember(entry) {
            navController.getBackStackEntry(if (characters) Routes.CHARACTERS else Routes.CONVERSATIONS)
        }
        val search: ConversationSearchViewModel = viewModel(viewModelStoreOwner = source)
        ConversationSearchMatchesScreen(
            targetId = requireNotNull(arguments.getString(Routes.ARG_SEARCH_TARGET_ID)),
            title = requireNotNull(arguments.getString(Routes.ARG_SEARCH_TITLE)),
            query = requireNotNull(arguments.getString(Routes.ARG_SEARCH_QUERY)),
            characters = characters,
            onBack = { navController.popBackStack() },
            onCancel = {
                search.updateText("")
                navController.popBackStack()
            },
            onOpen = { conversationId, messageId ->
                if (navController.currentBackStackEntry == entry) {
                    val route = if (characters) Routes.characterChat(conversationId, messageId)
                    else Routes.chat(conversationId, messageId)
                    navController.navigate(route)
                }
            }
        )
    }
}

@Composable
private fun AppDestinations(navController: NavHostController, updates: UpdateViewModel) {
    fun configureTool(kind: CreatedMedia.Kind?) {
        navController.navigate(when (kind) {
            CreatedMedia.Kind.IMAGE -> Routes.IMAGE_MODEL_SETTINGS
            CreatedMedia.Kind.VIDEO -> Routes.VIDEO_MODEL_SETTINGS
            null -> Routes.SETTINGS_TAB
        }) { launchSingleTop = true }
    }
    val editorDialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

    NavHost(
        navController = navController,
        startDestination = Routes.CONVERSATIONS_TAB,
        modifier = Modifier.fillMaxSize(),
        enterTransition = {
            if (initialState.destination.parent == targetState.destination.parent) {
                slideIntoContainer(SlideDirection.Left, tween(250))
            } else {
                EnterTransition.None
            }
        },
        exitTransition = {
            if (initialState.destination.parent == targetState.destination.parent) {
                slideOutOfContainer(SlideDirection.Left, tween(250)) { it / 4 }
            } else {
                ExitTransition.None
            }
        },
        popEnterTransition = {
            if (initialState.destination.parent == targetState.destination.parent) {
                slideIntoContainer(SlideDirection.Right, tween(250)) { it / 4 }
            } else {
                EnterTransition.None
            }
        },
        popExitTransition = {
            if (initialState.destination.parent == targetState.destination.parent) {
                slideOutOfContainer(SlideDirection.Right, tween(250))
            } else {
                ExitTransition.None
            }
        }
    ) {
        navigation(startDestination = Routes.CONVERSATIONS, route = Routes.CONVERSATIONS_TAB) {
            composable(Routes.CONVERSATIONS) {
                ConversationListScreen(
                    onOpenConversation = { id, messageId -> navController.navigate(Routes.chat(id, messageId)) },
                    onOpenMatches = { result, query ->
                        navController.navigate(Routes.conversationMatches(result.targetId, result.title, query, characters = false)) {
                            launchSingleTop = true
                        }
                    },
                    onNewConversation = { modelId ->
                        if (navController.currentDestination?.route == Routes.CONVERSATIONS) {
                            navController.navigate(Routes.draftChat(UUID.randomUUID().toString(), modelId))
                        }
                    },
                    onConfigureModel = { navController.navigate(Routes.providerEdit()) { launchSingleTop = true } }
                )
            }
            conversationMatchDestination(navController, characters = false)

            composable(
                route = Routes.CHAT,
                arguments = listOf(
                    navArgument(Routes.ARG_CONVERSATION_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_INITIAL_MESSAGE_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(Routes.ARG_DRAFT_MODEL_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { backStackEntry ->
                val conversationId = requireNotNull(backStackEntry.arguments?.getString(Routes.ARG_CONVERSATION_ID))
                val draftModelId = backStackEntry.arguments?.getString(Routes.ARG_DRAFT_MODEL_ID)
                ChatScreen(
                    conversationId = conversationId,
                    onBack = { navController.popBackStack() },
                    draftModelId = draftModelId,
                    initialScrollToMessageId = backStackEntry.arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID),
                    onConfigureTool = ::configureTool
                )
            }
        }

        navigation(startDestination = Routes.CHARACTERS, route = Routes.CHARACTERS_TAB) {
            composable(Routes.CHARACTERS) { source ->
                CharacterChatsScreen(
                    onOpenConversation = { id, messageId ->
                        if (navController.currentBackStackEntry == source) {
                            navController.navigate(Routes.characterChat(id, messageId))
                        }
                    },
                    onOpenMatches = { result, query ->
                        if (navController.currentBackStackEntry == source) {
                            navController.navigate(Routes.conversationMatches(result.targetId, result.title, query, characters = true))
                        }
                    }
                )
            }
            conversationMatchDestination(navController, characters = true)
            composable(
                route = Routes.CHARACTER_CHAT,
                arguments = listOf(
                    navArgument(Routes.ARG_CONVERSATION_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_INITIAL_MESSAGE_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { entry ->
                val conversationId = requireNotNull(entry.arguments?.getString(Routes.ARG_CONVERSATION_ID))
                ChatScreen(
                    conversationId = conversationId,
                    onBack = { navController.popBackStack() },
                    isCharacterRoute = true,
                    onConfigureTool = ::configureTool,
                    initialScrollToMessageId = entry.arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID)
                )
            }
        }

        navigation(startDestination = Routes.SETTINGS, route = Routes.SETTINGS_TAB) {
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onAddProvider = { navController.navigate(Routes.providerEdit()) },
                    onEditProvider = { providerId -> navController.navigate(Routes.providerEdit(providerId)) },
                    onOpenModels = { navController.navigate(Routes.MODEL_MANAGEMENT) },
                    onOpenMedia = { kind ->
                        navController.navigate(
                            if (kind == CreatedMedia.Kind.IMAGE) Routes.IMAGE_MODEL_SETTINGS else Routes.VIDEO_MODEL_SETTINGS
                        )
                    },
                    updates = updates
                )
            }

            composable(Routes.MODEL_MANAGEMENT) {
                ModelManagementScreen(
                    onBack = { navController.popBackStack() },
                    onAddModel = { providerId -> navController.navigate(Routes.modelEdit(providerId)) },
                    onEditModel = { providerId, modelId -> navController.navigate(Routes.modelEdit(providerId, modelId)) }
                )
            }

            composable(Routes.IMAGE_MODEL_SETTINGS) {
                MediaModelScreen(CreatedMedia.Kind.IMAGE) { navController.popBackStack() }
            }

            composable(Routes.VIDEO_MODEL_SETTINGS) {
                MediaModelScreen(CreatedMedia.Kind.VIDEO) { navController.popBackStack() }
            }

            dialog(
                route = Routes.PROVIDER_EDIT,
                arguments = listOf(
                    navArgument(Routes.ARG_PROVIDER_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                ),
                dialogProperties = editorDialogProperties
            ) { backStackEntry ->
                EditorSheet(onDismiss = { navController.popBackStack() }) {
                    ProviderEditScreen(
                        providerId = backStackEntry.arguments?.getString(Routes.ARG_PROVIDER_ID),
                        onBack = { navController.popBackStack() }
                    )
                }
            }

            dialog(
                route = Routes.MODEL_EDIT,
                arguments = listOf(
                    navArgument(Routes.ARG_PROVIDER_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_MODEL_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                ),
                dialogProperties = editorDialogProperties
            ) { backStackEntry ->
                EditorSheet(onDismiss = { navController.popBackStack() }) {
                    ModelEditScreen(
                        providerId = backStackEntry.arguments?.getString(Routes.ARG_PROVIDER_ID).orEmpty(),
                        modelId = backStackEntry.arguments?.getString(Routes.ARG_MODEL_ID),
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val view = LocalView.current
    val useDarkSystemIcons = !isSystemInDarkTheme()
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(0.20f)
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = useDarkSystemIcons
            isAppearanceLightNavigationBars = useDarkSystemIcons
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(onDismiss) { detectTapGestures(onTap = { onDismiss() }) }
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.98f),
            shape = RoundedCornerShape(36.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) { content() }
        }
    }
}
