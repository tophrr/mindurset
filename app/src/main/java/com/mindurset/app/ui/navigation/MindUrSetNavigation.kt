package com.mindurset.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mindurset.app.R
import com.mindurset.app.domain.model.ConsentPolicy
import com.mindurset.app.domain.model.Emotion
import com.mindurset.app.domain.model.RiskLevel
import com.mindurset.app.domain.model.UserProfile
import com.mindurset.app.domain.repository.AuthRepository
import com.mindurset.app.domain.repository.ConsentRepository
import com.mindurset.app.domain.repository.PreferencesStore
import com.mindurset.app.domain.repository.ProfileRepository
import com.mindurset.app.domain.repository.ReminderScheduler
import com.mindurset.app.domain.repository.SessionStore
import com.mindurset.app.domain.usecase.EntryDestination
import com.mindurset.app.domain.usecase.ResolveEntryDestination
import com.mindurset.app.ui.action.ActionScreen
import com.mindurset.app.ui.auth.LoginScreen
import com.mindurset.app.ui.auth.RegisterScreen
import com.mindurset.app.ui.common.LogoutConfirmDialog
import com.mindurset.app.ui.companion.CompanionScreen
import com.mindurset.app.ui.consent.ConsentRoute
import com.mindurset.app.ui.dashboard.DashboardScreen
import com.mindurset.app.ui.home.checkin.CheckInScreen
import com.mindurset.app.ui.info.AboutScreen
import com.mindurset.app.ui.info.DataConsentScreen
import com.mindurset.app.ui.memory.MemoryManagerRoute
import com.mindurset.app.ui.menu.AppDrawer
import com.mindurset.app.ui.onboarding.OnboardingScreen
import com.mindurset.app.ui.profile.CounsellorSummaryRoute
import com.mindurset.app.ui.profile.EncryptedBackupRoute
import com.mindurset.app.ui.profile.LicencesScreen
import com.mindurset.app.ui.profile.ProfileEditScreen
import com.mindurset.app.ui.profile.ProfileScreen
import com.mindurset.app.ui.profile.SettingsScreen
import com.mindurset.app.ui.reflection.ReflectionDetailScreen
import com.mindurset.app.ui.reflection.ReflectionFormScreen
import com.mindurset.app.ui.reflection.ReflectionListScreen
import com.mindurset.app.ui.safety.CrisisRoute
import com.mindurset.app.ui.theme.AppIcons
import com.mindurset.app.ui.theme.CardShadow
import com.mindurset.app.ui.theme.SurfaceWhite
import com.mindurset.app.ui.therapy.ReframeScreen
import com.mindurset.app.ui.therapy.TherapyScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@Composable
fun MindUrSetNavigation(
    startDestination: String,
    sessionStore: SessionStore,
    profileRepository: ProfileRepository,
    consentRepository: ConsentRepository,
    preferencesStore: PreferencesStore,
    authRepository: AuthRepository,
    reminderScheduler: ReminderScheduler,
    showOfflineFallbackNotice: Boolean = false,
    initialAuthErrorKey: String? = null,
    initialAuthErrorDetail: String? = null,
    openCheckIn: Boolean = false,
    onOpenCheckInConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showShell = Routes.isTopLevel(currentRoute)

    var offlineNoticeVisible by rememberSaveable(showOfflineFallbackNotice) {
        mutableStateOf(showOfflineFallbackNotice)
    }

    LaunchedEffect(openCheckIn, startDestination, currentRoute) {
        if (openCheckIn &&
            startDestination == Routes.DASHBOARD &&
            currentRoute != null &&
            currentRoute !in setOf(Routes.LOGIN, Routes.CONSENT, Routes.ONBOARDING)
        ) {
            onOpenCheckInConsumed()
            navController.navigate(Routes.checkIn()) { launchSingleTop = true }
        }
    }

    val session by sessionStore.session.collectAsState(initial = null)
    val userProfile by remember(session?.userId) {
        session?.userId?.let { profileRepository.observe(it) } ?: flowOf<UserProfile?>(null)
    }.collectAsState(initial = null)
    val drawerName = userProfile?.displayName?.takeIf { it.isNotBlank() }
        ?: session?.email?.substringBefore('@')?.takeIf { it.isNotBlank() }
        ?: "Guest"
    val drawerEmail = session?.email.orEmpty()

    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    // A top-level destination that is already on the back stack is reached by popping to it,
    // which keeps its state and always returns the user to Home from a pushed screen.
    val goToDestination: (String) -> Unit = { route ->
        val popped = navController.popBackStack(route, inclusive = false)
        if (!popped) {
            navController.navigate(route) { launchSingleTop = true }
        }
    }
    val navigate: (String) -> Unit = { route ->
        closeDrawer()
        if (route == "logout") {
            navController.navigate(Routes.LOGIN) {
                popUpTo(0) { inclusive = true }
            }
        } else if (route != currentRoute) {
            goToDestination(route)
        }
    }

    var logoutDialogVisible by remember { mutableStateOf(false) }

    // After sign-in or a guest start, the person lands on consent, then onboarding once, before Home.
    val authScope = rememberCoroutineScope()
    val afterAuth: () -> Unit = {
        authScope.launch {
            val userId = sessionStore.current()?.userId
            val granted =
                userId != null &&
                    consentRepository
                        .find(userId, ConsentPolicy.KIND)
                        ?.let { it.revokedAt == null } == true
            val onboarded = if (granted) preferencesStore.onboardingCompleted.first() else false
            when (
                ResolveEntryDestination.resolve(
                    hasSession = userId != null,
                    hasConsent = granted,
                    onboardingCompleted = onboarded,
                )
            ) {
                EntryDestination.LOGIN -> navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }

                EntryDestination.CONSENT -> navController.navigate(Routes.CONSENT) { popUpTo(0) { inclusive = true } }

                EntryDestination.ONBOARDING ->
                    navController.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } }

                EntryDestination.DASHBOARD -> navController.toDashboard()
            }
        }
    }
    val performLogout: (Boolean) -> Unit = { deleteLocalData ->
        scope.launch {
            val session = sessionStore.current()
            if (deleteLocalData && session != null) {
                reminderScheduler.cancel()
                preferencesStore.setReminderEnabled(false)
                authRepository.deleteAccount(session.userId)
                preferencesStore.setMemoryNote(session.userId, "")
            } else if (session != null && !session.isAnonymous) {
                authRepository.signOutRemote()
            }
            preferencesStore.setExplicitSignOut(true)
            sessionStore.signOut()
            logoutDialogVisible = false
            navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = showShell,
        drawerContent = {
            AppDrawer(
                currentRoute = currentRoute,
                userName = drawerName,
                userEmail = drawerEmail,
                onNavigate = navigate,
                onLogout = {
                    closeDrawer()
                    logoutDialogVisible = true
                },
            )
        },
    ) {
        Scaffold(
            bottomBar = {
                if (showShell) {
                    FloatingPillNav(currentRoute = currentRoute, onNavigate = navigate)
                }
            },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = startDestination,
                // Bottom inset is owned by each screen (FloatingNavSpace); taking it here as
                // well double-counted the pill height and lifted bottom-pinned content.
                modifier = Modifier.padding(PaddingValues(top = innerPadding.calculateTopPadding())),
            ) {
                composable(Routes.LOGIN) {
                    LoginScreen(
                        onSignedIn = afterAuth,
                        onRegister = { navController.navigate(Routes.REGISTER) },
                        onSkip = afterAuth,
                        initialErrorKey = initialAuthErrorKey,
                        initialErrorDetail = initialAuthErrorDetail,
                    )
                }
                composable(Routes.REGISTER) {
                    RegisterScreen(
                        onRegistered = afterAuth,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Routes.DASHBOARD) {
                    DashboardScreen(
                        onOpenCheckIn = { emotion ->
                            navController.navigate(Routes.checkIn(emotion.name))
                        },
                        onOpenReflection = { navController.navigate(Routes.REFLECTION_LIST) },
                        onOpenCompanion = { navController.navigate(Routes.COMPANION) },
                        onOpenTherapy = { navController.navigate(Routes.THERAPY) },
                        onOpenActions = { navController.navigate(Routes.ACTION) },
                        onOpenDrawer = openDrawer,
                    )
                }
                composable(Routes.ACTION) {
                    ActionScreen(onBack = { goToDestination(Routes.DASHBOARD) })
                }
                composable(
                    route = Routes.CHECK_IN_ROUTE,
                    arguments = listOf(
                        navArgument(Routes.ARG_EMOTION) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) {
                    CheckInScreen(
                        onDone = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                        onStartReframe = {
                            navController.navigate(Routes.THERAPY) {
                                popUpTo(Routes.DASHBOARD) { inclusive = false }
                            }
                        },
                        onOpenConsent = { navController.navigate(Routes.CONSENT) { launchSingleTop = true } },
                        onCrisis = { level, thirdParty ->
                            navController.navigate(Routes.crisis(level.name, thirdParty)) {
                                popUpTo(Routes.DASHBOARD) { inclusive = false }
                            }
                        },
                    )
                }
                composable(Routes.CONSENT) {
                    ConsentRoute(
                        onAgreed = {
                            authScope.launch {
                                if (preferencesStore.onboardingCompleted.first()) {
                                    goToDestination(Routes.DASHBOARD)
                                } else {
                                    navController.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } }
                                }
                            }
                        },
                        onLater = { goToDestination(Routes.DASHBOARD) },
                    )
                }
                composable(Routes.ONBOARDING) {
                    OnboardingScreen(
                        onFinished = { navController.toDashboard() },
                    )
                }
                composable(
                    route = Routes.CRISIS_ROUTE,
                    arguments = listOf(
                        navArgument(Routes.ARG_LEVEL) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument(Routes.ARG_FRIEND) {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                    ),
                ) { entry ->
                    val level = entry.arguments?.getString(Routes.ARG_LEVEL)
                        ?.let { name -> RiskLevel.entries.firstOrNull { it.name == name } }
                        ?: RiskLevel.L3
                    CrisisRoute(
                        level = level,
                        thirdParty = entry.arguments?.getBoolean(Routes.ARG_FRIEND) == true,
                        onAcknowledge = { goToDestination(Routes.DASHBOARD) },
                    )
                }
                composable(Routes.REFLECTION_LIST) {
                    ReflectionListScreen(
                        onNew = { navController.navigate(Routes.reflectionForm()) },
                        onOpen = { id -> navController.navigate(Routes.reflectionDetail(id)) },
                        onBack = { navController.popBackStack() },
                        onOpenDrawer = openDrawer,
                    )
                }
                composable(
                    route = Routes.REFLECTION_FORM_ROUTE,
                    arguments = listOf(
                        navArgument(Routes.ARG_ENTRY_ID) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) {
                    ReflectionFormScreen(
                        onSaved = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                        onCrisis = { level, thirdParty ->
                            navController.navigate(Routes.crisis(level.name, thirdParty)) {
                                popUpTo(Routes.DASHBOARD) { inclusive = false }
                            }
                        },
                    )
                }
                composable(
                    route = Routes.REFLECTION_DETAIL_ROUTE,
                    arguments = listOf(navArgument(Routes.ARG_ENTRY_ID) { type = NavType.StringType }),
                ) { entry ->
                    val id = entry.arguments?.getString(Routes.ARG_ENTRY_ID).orEmpty()
                    ReflectionDetailScreen(
                        onEdit = { navController.navigate(Routes.reflectionForm(id)) },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Routes.THERAPY) {
                    TherapyScreen(
                        onOpenDrawer = openDrawer,
                        onStartReframe = { navController.navigate(Routes.REFRAME) { launchSingleTop = true } },
                    )
                }
                composable(Routes.REFRAME) {
                    ReframeScreen(
                        onBack = { navController.popBackStack() },
                        onFinished = { goToDestination(Routes.DASHBOARD) },
                        onCrisis = { level, thirdParty ->
                            navController.navigate(Routes.crisis(level.name, thirdParty)) {
                                popUpTo(Routes.DASHBOARD) { inclusive = false }
                            }
                        },
                    )
                }
                composable(Routes.COMPANION) {
                    CompanionScreen(
                        onOpenDrawer = openDrawer,
                        onCrisis = { level, thirdParty ->
                            navController.navigate(Routes.crisis(level.name, thirdParty)) {
                                popUpTo(Routes.DASHBOARD) { inclusive = false }
                            }
                        },
                    )
                }
                composable(Routes.PROFILE) {
                    ProfileScreen(
                        onEditProfile = { navController.navigate(Routes.PROFILE_EDIT) },
                        onSettings = { navController.navigate(Routes.SETTINGS) },
                        onDataConsent = { navController.navigate(Routes.DATA_CONSENT) },
                        onCounsellorSummary = { navController.navigate(Routes.COUNSELLOR_SUMMARY) },
                        onEncryptedBackup = { navController.navigate(Routes.ENCRYPTED_BACKUP) },
                        onLicences = { navController.navigate(Routes.LICENCES) },
                        onLogout = {
                            navController.navigate(Routes.LOGIN) { popUpTo(0) { inclusive = true } }
                        },
                        onOpenDrawer = openDrawer,
                    )
                }
                composable(Routes.COUNSELLOR_SUMMARY) {
                    CounsellorSummaryRoute(onBack = { navController.popBackStack() })
                }
                composable(Routes.ENCRYPTED_BACKUP) {
                    EncryptedBackupRoute(
                        onBack = { navController.popBackStack() },
                        onOpenJsonExport = {
                            if (!navController.popBackStack(Routes.DATA_CONSENT, inclusive = false)) {
                                navController.navigate(Routes.DATA_CONSENT) { launchSingleTop = true }
                            }
                        },
                    )
                }
                composable(Routes.PROFILE_EDIT) {
                    ProfileEditScreen(
                        onSaved = { navController.popBackStack() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        onBack = { navController.popBackStack() },
                        onDataConsent = { navController.navigate(Routes.DATA_CONSENT) },
                        onOpenMemory = { navController.navigate(Routes.MEMORY) },
                    )
                }
                composable(Routes.DATA_CONSENT) {
                    DataConsentScreen(
                        onBack = { navController.popBackStack() },
                        onWithdrawn = {
                            navController.navigate(Routes.CONSENT) { popUpTo(0) { inclusive = true } }
                        },
                        onOpenMemory = { navController.navigate(Routes.MEMORY) },
                        onOpenEncryptedBackup = { navController.navigate(Routes.ENCRYPTED_BACKUP) },
                    )
                }
                composable(Routes.MEMORY) {
                    MemoryManagerRoute(onBack = { navController.popBackStack() })
                }
                composable(Routes.ABOUT) { AboutScreen(onBack = { navController.popBackStack() }) }
                composable(Routes.LICENCES) { LicencesScreen(onBack = { navController.popBackStack() }) }
            }

            if (logoutDialogVisible) {
                LogoutConfirmDialog(
                    title = stringResource(R.string.profile_logout_title),
                    message = stringResource(R.string.profile_logout_message),
                    keepLabel = stringResource(R.string.profile_logout_keep),
                    cancelLabel = stringResource(R.string.profile_logout_cancel),
                    deleteLabel = stringResource(R.string.profile_logout_delete),
                    onKeepData = { performLogout(false) },
                    onCancel = { logoutDialogVisible = false },
                    onDeleteData = { performLogout(true) },
                )
            }

            if (offlineNoticeVisible) {
                AlertDialog(
                    onDismissRequest = { offlineNoticeVisible = false },
                    title = { Text(stringResource(R.string.auth_offline_first_run_title)) },
                    text = { Text(stringResource(R.string.auth_offline_first_run_message)) },
                    confirmButton = {
                        TextButton(onClick = { offlineNoticeVisible = false }) {
                            Text(stringResource(R.string.auth_offline_first_run_ok))
                        }
                    },
                )
            }
        }
    }
}

private fun NavHostController.toDashboard() {
    navigate(Routes.DASHBOARD) {
        popUpTo(0) { inclusive = true }
        launchSingleTop = true
    }
}

/** Floating pill navigation, as in the project mockups: white rounded bar with the
 *  selected destination expanded into a navy pill carrying its label. */
@Composable
private fun FloatingPillNav(currentRoute: String?, onNavigate: (String) -> Unit) {
    val items = listOf(
        Triple(R.string.nav_home, Routes.DASHBOARD, AppIcons.Home),
        Triple(R.string.nav_therapy, Routes.THERAPY, AppIcons.Therapy),
        Triple(R.string.nav_companion, Routes.COMPANION, AppIcons.Companion),
        Triple(R.string.nav_profile, Routes.PROFILE, AppIcons.Profile),
    )
    val pillShape = RoundedCornerShape(34.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = pillShape,
            color = SurfaceWhite,
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
                .shadow(12.dp, pillShape, ambientColor = CardShadow, spotColor = CardShadow),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                items.forEach { (labelRes, route, icon) ->
                    val label = stringResource(labelRes)
                    val selected = currentRoute == route
                    Box(
                        modifier = Modifier.weight(1f).padding(horizontal = 3.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else SurfaceWhite,
                            onClick = { onNavigate(route) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    modifier = Modifier.size(24.dp),
                                    tint = if (selected) SurfaceWhite else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (selected) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = SurfaceWhite,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
