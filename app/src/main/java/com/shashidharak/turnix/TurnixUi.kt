package com.shashidharak.turnix

import com.shashidharak.turnix.ui.designsystem.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.text.DateFormat
import java.util.Date
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

internal val Bg: Color @Composable get() = MaterialTheme.colorScheme.background
internal val Panel: Color @Composable get() = MaterialTheme.colorScheme.surface
internal val Tile: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
internal val Line: Color @Composable get() = MaterialTheme.colorScheme.outline
internal val Mint: Color @Composable get() = MaterialTheme.colorScheme.secondary
internal val Violet: Color @Composable get() = MaterialTheme.colorScheme.primary
internal val Gold: Color @Composable get() = MaterialTheme.colorScheme.tertiary
internal val White: Color @Composable get() = MaterialTheme.colorScheme.onSurface
internal val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
internal val Active: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer
internal val Danger: Color @Composable get() = MaterialTheme.colorScheme.errorContainer
internal val Pink: Color @Composable get() = MaterialTheme.colorScheme.error
internal val CardShape = RoundedCornerShape(20.dp)
internal val FeatureShape = RoundedCornerShape(26.dp)

@Composable
fun TurnixApp(vm: TurnixViewModel, signIn: suspend () -> Unit, signOut: suspend () -> Unit) {
    val context = LocalContext.current
    val appearancePrefs = remember(context) { context.getSharedPreferences("turnix_appearance", android.content.Context.MODE_PRIVATE) }
    var appearance by remember(appearancePrefs) {
        val saved = appearancePrefs.getString("theme", null)
        mutableStateOf(TurnixAppearance.entries.firstOrNull { it.name == saved } ?: TurnixAppearance.System)
    }
    val useDarkTheme = when (appearance) {
        TurnixAppearance.System -> isSystemInDarkTheme()
        TurnixAppearance.Light -> false
        TurnixAppearance.Dark -> true
    }
    val view = LocalView.current
    if (!view.isInEditMode && context is android.app.Activity) {
        SideEffect {
            WindowCompat.getInsetsController(context.window, view).apply {
                isAppearanceLightStatusBars = !useDarkTheme
                isAppearanceLightNavigationBars = !useDarkTheme
            }
        }
    }
    val scope = rememberCoroutineScope()
    val sidebar = rememberSaveable(saver = SidebarController.Saver) { SidebarController() }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var loginBusy by remember { mutableStateOf(false) }
    var returnPage by rememberSaveable { mutableStateOf(Page.Home) }
    val page = vm.page
    val referralCache = remember(vm.uid) { ReferralCache() }
    val rankingsCache = remember(vm.uid) { mutableMapOf<String, RankingPage>() }
    val battle = vm.match
    val systemAnimatorEnabled = rememberSystemAnimatorEnabled()
    val appResumed = rememberIsAppResumed()
    LaunchedEffect(appResumed, vm.today, vm.checkinReady, vm.uid) {
        if (appResumed && vm.checkinReady) {
            val midnight = TurnixCalendar.instant(vm.today.plusDays(1))
            delay((midnight - vm.estimatedServerTime()).coerceAtLeast(0) + 250)
            vm.onForeground()
        }
    }
    val motionEnabled = vm.animationsEnabled && systemAnimatorEnabled
    val pageVisit = remember(page) { vm.motionSession.onPageChanged(page) }
    val activeBattle = page == Page.Online && battle?.status == "active"
    val accountNavigation = !vm.busy && page != Page.Queue && !activeBattle &&
        !(page == Page.Online && battle == null)

    fun navigate(target: Page) {
        returnPage = when (page) {
            Page.Settings, Page.Coins, Page.Checkin, Page.Season, Page.Missions -> page
            else -> Page.Home
        }
        vm.go(target)
    }

    fun back() {
        when {
            sidebar.isOpen -> sidebar.close()
            vm.busy -> Unit
            page == Page.Queue -> vm.cancelSearch()
            activeBattle -> confirmLeave = true
            page == Page.Practice || page == Page.Online -> vm.go(Page.GameSelection)
            page == Page.MissionReward -> vm.go(Page.Missions)
            page == Page.Home || page == Page.Login || page == Page.Loading -> Unit
            else -> {
                vm.go(if (returnPage == page) Page.Home else returnPage)
                returnPage = Page.Home
            }
        }
    }

    LaunchedEffect(page) {
        if (page == Page.Login || page == Page.Loading) sidebar.close()
        if (page != Page.Online) confirmLeave = false
    }
    SidebarBackHandler(sidebar, page, ::back)

    CompositionLocalProvider(
        LocalMotionEnabled provides motionEnabled,
        LocalAppResumed provides appResumed,
        LocalMotionSession provides vm.motionSession
    ) {
    TurnixTheme(useDarkTheme) {
        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = Bg,
                topBar = {
                    if (page != Page.Login && page != Page.Loading) {
                        Header(page, battle, vm.selectedGame, vm.profile, ::back, sidebar::open, vm.notificationUnread,
                            { navigate(Page.Notifications) }) {
                            if (!vm.busy) navigate(Page.Coins)
                        }
                    }
                },
                bottomBar = {
                    if (page in listOf(Page.Home, Page.Coins, Page.Profile)) {
                        BottomTabs(page, !vm.busy) {
                            returnPage = Page.Home
                            vm.go(it)
                        }
                    }
                }
            ) { padding ->
                val scroll = key(page) { rememberScrollState() }
                val enter = remember(page) { Animatable(1f) }
                var enterPlayed by remember(page) { mutableStateOf(false) }
                LaunchedEffect(page, motionEnabled, appResumed) {
                    if (!enterPlayed && page != Page.Loading && motionEnabled && appResumed) {
                        enterPlayed = true
                        enter.snapTo(.94f)
                        enter.animateTo(1f, tween(125))
                    } else enter.snapTo(1f)
                }
                Box(Modifier.fillMaxSize().padding(padding).graphicsLayer { alpha = enter.value }, contentAlignment = Alignment.TopCenter) {
                    if (page == Page.Leaderboard) {
                        vm.uid?.let { LeaderboardScreen(it, vm::estimatedServerTime, rankingsCache) }
                    } else Column(
                        Modifier.widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight()
                            .verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        vm.message?.let { message ->
                            CardBox(color = Danger) {
                                Text(message)
                                if (vm.accountError) {
                                    Action("Retry account", vm::retryAccount)
                                    Action("Sign out", { scope.launch { signOut() } }, kind = ButtonKind.Danger)
                                } else TextButton(onClick = vm::clearMessage) { Text("Dismiss") }
                            }
                        }
                        if (page == Page.Online && vm.match != null && vm.matchError) {
                            Action("Retry match connection", vm::retryMatch, !vm.busy, ButtonKind.Secondary)
                        }
                        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        when (page) {
                            Page.Login -> Login(loginBusy, pageVisit) {
                                scope.launch {
                                    loginBusy = true
                                    try {
                                        signIn()
                                    } catch (_: GetCredentialCancellationException) {
                                        vm.showMessage("Google sign-in canceled.")
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        FirebaseDiagnostics.log("FirebaseAuth", "googleSignIn", "GoogleCredential/FirebaseAuth", error,
                                            authReady = vm.uid != null)
                                        vm.showMessage("Google sign-in failed. Try again.")
                                    } finally {
                                        loginBusy = false
                                    }
                                }
                            }
                            Page.Loading -> {
                                Spacer(Modifier.height(36.dp))
                                CardBox(shape = FeatureShape, padding = 24) {
                                    Brand(100, logoMode = PlaybackMode.ON_EVENT, isColdLaunch = true)
                                }
                                when (vm.startupState) {
                                    AccountStartupState.ResolvingAuthentication -> Loading("Checking your sign-in…")
                                    AccountStartupState.SignedOut -> Loading("Opening sign-in…")
                                    AccountStartupState.LoadingProfile -> Loading("Loading your profile…")
                                    AccountStartupState.CreatingProfile -> Loading("Creating your profile…")
                                    AccountStartupState.Ready -> Loading("Opening Turnix…")
                                    AccountStartupState.RecoverableError -> {
                                        Text("Turnix could not prepare your account.", color = White)
                                        Text(vm.message ?: "Check your connection and try again.", color = Muted)
                                    }
                                }
                            }
                            Page.Referrals -> vm.uid?.let { ReferralScreen(referralCache, it) }
                            Page.Leaderboard -> Unit
                            Page.Friends -> FriendsScreen(vm)
                            Page.PrivateRoom -> PrivateRoomScreen(vm)
                            Page.Challenges -> ChallengesScreen(vm)
                            Page.Notifications -> NotificationCenterScreen(vm)
                            Page.Home -> Home(vm, ::navigate)
                            Page.GameSelection -> GameSelection(vm.selectedGame, vm.busy, { vm.findMatch() }) { vm.go(Page.Practice) }
                            Page.Queue -> Queue(vm)
                            Page.Online -> when {
                                vm.match?.fleet != null -> OnlineFleet(vm) { confirmLeave = true }
                                vm.match?.arena != null -> ArenaOnline(vm) { confirmLeave = true }
                                else -> Online(vm) { confirmLeave = true }
                            }
                            Page.Practice -> when (vm.selectedGame) {
                                GameKind.TicTacToe -> Practice(vm)
                                GameKind.Battleship -> FleetScreen(vm)
                                else -> ArenaPractice(vm)
                            }
                            Page.Coins -> Wallet(vm.profile.coins, vm.profileCached, vm.busy, pageVisit,
                                { vm.findMatch(GameKind.TicTacToe) }, { navigate(Page.History) }, { navigate(Page.Checkin) })
                            Page.History -> History(vm)
                            Page.Profile -> ProfileScreen(vm.profile, vm.loginStreak, vm.currentSeason, ::navigate)
                            Page.Settings -> Settings(vm.haptics, vm::setVibration, vm.animationsEnabled, vm::setAnimations,
                                vm.notificationPushEnabled, vm::setPushNotifications, appearance, { selected ->
                                    appearance = selected
                                    appearancePrefs.edit { putString("theme", selected.name) }
                                }, ::navigate) {
                                scope.launch { signOut() }
                            }
                            Page.Privacy -> Privacy()
                            Page.About -> About()
                            Page.Checkin -> CheckinScreen(vm, pageVisit) { navigate(Page.Streak) }
                            Page.Streak -> StreakScreen(vm) { navigate(Page.Checkin) }
                            Page.Missions -> MissionsScreen(vm)
                            Page.Season -> SeasonScreen(vm, pageVisit, ::navigate)
                            Page.Medals -> MedalArchive(vm)
                            Page.Calendar -> SeasonCalendar(vm.today)
                            Page.MissionReward -> MissionReward(vm.missionReward, vm.missionGrant) { vm.go(Page.Missions) }
                        }
                    }
                }
            }
            if (page != Page.Login && page != Page.Loading) {
                AccountDrawerOverlay(
                    sidebar = sidebar,
                    motionEnabled = motionEnabled,
                    profile = vm.profile,
                    currentPage = page,
                    enabled = accountNavigation,
                    navigate = { target ->
                        sidebar.close()
                        navigate(target)
                    },
                    signOut = {
                        sidebar.close()
                        scope.launch { signOut() }
                    }
                )
            }
        }
        if (vm.referralOnboarding && vm.uid != null) {
            ReferralOnboarding(vm.referralBusy, vm.referralMessage, vm::applyReferral, vm::dismissReferralOnboarding)
        }
        if (confirmLeave && activeBattle) {
            SoftDialog(
                onDismissRequest = { confirmLeave = false },
                title = { Text("Leave battle?") },
                text = { Text("The match will end without a coin reward for either player.") },
                confirmButton = {
                    TextButton(onClick = { confirmLeave = false; vm.leave() }) { Text("Leave") }
                },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Keep playing") } }
            )
        }
    }
    }
}

@Composable
private fun Header(page: Page, battle: Battle?, game: GameKind, profile: Profile, back: () -> Unit,
                   account: () -> Unit, unread: Int, notifications: () -> Unit, wallet: () -> Unit) {
    val title = when (page) {
        Page.Referrals -> "Refer & Earn"
        Page.Leaderboard -> "Leaderboard"
        Page.Friends -> "Friends"
        Page.PrivateRoom -> "Private battle room"
        Page.Challenges -> "Challenges"
        Page.Notifications -> "Notifications"
        Page.Home -> "Turnix"
        Page.GameSelection -> game.title
        Page.Queue -> "Online battle"
        Page.Online -> if (battle != null && battle.status != "active") "Battle result" else game.title
        Page.Practice -> if (game == GameKind.TicTacToe) "Practice battle" else game.title
        Page.Coins -> "Coin wallet"
        Page.History -> "Transaction history"
        Page.Profile -> "My profile"
        Page.Settings -> "Settings"
        Page.Privacy -> "Privacy policy"
        Page.About -> "About Turnix"
        Page.Checkin -> "Daily check-in"
        Page.Streak -> "Login streak"
        Page.Missions -> "Missions"
        Page.Season -> "Season rank"
        Page.Medals -> "Medal archive"
        Page.Calendar -> "Season calendar"
        Page.MissionReward -> "Mission reward"
        else -> ""
    }
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (page == Page.Home) Art(R.drawable.turnix_logo, Modifier.size(42.dp))
        else IconButton(onClick = back, modifier = Modifier.size(48.dp)) {
            Box(Modifier.size(38.dp).raised(radius = 12.dp),
                contentAlignment = Alignment.Center) {
                Art(R.drawable.turnix_back, Modifier.size(23.dp), "Back", tint = White)
            }
        }
        Text(title, Modifier.weight(1f), fontSize = (if (page == Page.Home) 25 else 21).sp,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (page == Page.Home) {
            Surface(onClick = wallet, shape = CircleShape, color = Panel,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Coin(22)
                    Text(profile.coins?.toString() ?: "—", color = Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1)
                }
            }
            Box {
                IconButton(onClick = notifications, modifier = Modifier.size(48.dp)) {
                    Box(Modifier.size(38.dp).raised(radius = 12.dp), contentAlignment = Alignment.Center) {
                        Art(R.drawable.turnix_bell, Modifier.size(22.dp), "Notifications", tint = Violet)
                    }
                }
                if (unread > 0) Surface(color = Pink, shape = CircleShape,
                    modifier = Modifier.align(Alignment.TopEnd).size(18.dp), contentColor = Bg) {
                    Box(contentAlignment = Alignment.Center) { Text(if (unread > 99) "99+" else unread.toString(), fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
        IconButton(onClick = account, modifier = Modifier.size(48.dp)) {
            AccountAvatar(profile, 44, "Account menu")
        }
    }
}

@Composable
private fun BottomTabs(page: Page, enabled: Boolean, onSelect: (Page) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val activeBg = colors.primaryContainer
    val activeFg = colors.onPrimaryContainer
    val inactiveFg = colors.onSurfaceVariant
    val coinColor = colors.tertiary

    Column(Modifier.fillMaxWidth().background(Bg).navigationBarsPadding()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()
            .raised(radius = 22.dp).padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            BottomTabItem(
                label = "Play",
                selected = page == Page.Home,
                enabled = enabled,
                activeBg = activeBg,
                color = if (page == Page.Home) activeFg else inactiveFg,
                onClick = { onSelect(Page.Home) },
                icon = { color -> Art(R.drawable.turnix_play_tab, Modifier.size(28.dp), tint = color) }
            )
            BottomTabItem(
                label = "Coins",
                selected = page == Page.Coins,
                enabled = enabled,
                activeBg = activeBg,
                color = coinColor,
                onClick = { onSelect(Page.Coins) },
                icon = { _ -> Art(R.drawable.turnix_coin, Modifier.size(31.dp)) }
            )
            BottomTabItem(
                label = "Profile",
                selected = page == Page.Profile,
                enabled = enabled,
                activeBg = activeBg,
                color = if (page == Page.Profile) activeFg else inactiveFg,
                onClick = { onSelect(Page.Profile) },
                icon = { color -> SidebarGlyphIcon(SidebarGlyph.Profile, color, Modifier.size(26.dp)) }
            )
        }
    }
}

@Composable
private fun RowScope.BottomTabItem(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    activeBg: Color,
    color: Color,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    Column(
        Modifier.weight(1f).then(if (selected) Modifier.recessed(activeBg, 15.dp) else Modifier.clip(CardShape))
            .selectable(selected, enabled = enabled, role = Role.Tab, onClick = onClick)
            .heightIn(min = 53.dp).padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        icon(color)
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Login(busy: Boolean, visitKey: Int, signIn: () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Brand(108, logoMode = PlaybackMode.ONCE_PER_VISIT, visitKey = visitKey, logoDurationMs = 750)
    CardBox(shape = FeatureShape, padding = 22) {
        CenteredTitle("Your next rival awaits")
        CenteredText("Sign in to play online and save your progress.")
        Spacer(Modifier.height(12.dp))
        SoftButton(if (busy) "Signing in…" else "Continue with Google", signIn,
            Modifier.fillMaxWidth(), !busy, color = Panel, foreground = White,
            icon = { Text("G", color = Violet, fontSize = 20.sp, fontWeight = FontWeight.Black) })
    }
}

@Composable
private fun Home(vm: TurnixViewModel, navigate: (Page) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clay(colors.primaryContainer).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.brand_slogan), color = colors.onPrimaryContainer,
                fontSize = 27.sp, lineHeight = 31.sp, fontWeight = FontWeight.Black)
            Text("Six games · Online and practice", color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.bodyMedium)
        }
        Art(GameKind.TicTacToe.art, Modifier.size(94.dp, 62.dp))
    }
    Text("Daily goals", style = MaterialTheme.typography.titleLarge)
    val shortcuts = listOf(
        Triple("Check-in", if (vm.checkin.day == vm.today.toEpochDay()) "Checked in" else "Today’s reward", Page.Checkin),
        Triple("Missions", "Earn XP", Page.Missions),
        Triple("Season", vm.currentSeason?.let { Medal.from(it.xp).title } ?: TurnixCalendar.season(vm.today), Page.Season)
    )
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        shortcuts.forEach { (label, detail, target) ->
            val (art, face) = when (target) {
                Page.Checkin -> R.drawable.turnix_coin to colors.tertiaryContainer
                Page.Missions -> R.drawable.turnix_history_tab to colors.secondaryContainer
                else -> R.drawable.turnix_medal_gold to colors.primaryContainer
            }
            Column(Modifier.weight(1f).fillMaxHeight().clay(face, 24.dp)
                .clickable(role = Role.Button) { navigate(target) }.padding(9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Art(art, Modifier.size(28.dp), tint = if (target == Page.Missions) Mint else null)
                Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center)
                Text(detail, color = Muted, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
        }
    }
    Text("Game library", style = MaterialTheme.typography.titleLarge)
    GameKind.entries.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { game ->
                GameCard(game, !vm.busy, Modifier.weight(1f).fillMaxHeight()) { vm.selectGame(game) }
            }
        }
    }
    Text("Play together", style = MaterialTheme.typography.titleLarge)
    CardBox(padding = 8) {
        MenuRow("Friends") { navigate(Page.Friends) }
        MenuRow("Private room") { navigate(Page.PrivateRoom) }
        MenuRow("Challenges") { navigate(Page.Challenges) }
    }
    Text("Community", style = MaterialTheme.typography.titleLarge)
    MenuRow("Leaderboard", enabled = !vm.busy) { navigate(Page.Leaderboard) }
    MenuRow("Refer & Earn", enabled = !vm.busy) { navigate(Page.Referrals) }
    MenuRow("Notifications${if (vm.notificationUnread > 0) " · ${vm.notificationUnread} unread" else ""}") { navigate(Page.Notifications) }
}

@Composable
private fun GameCard(game: GameKind, enabled: Boolean, modifier: Modifier, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = when (game) {
        GameKind.TicTacToe -> colors.primary
        GameKind.ConnectFour -> colors.tertiary
        GameKind.HeroDuel -> colors.error
        GameKind.NumberDuel -> colors.secondary
        GameKind.Dots -> if (colors.isDark) Color(0xFFB0BFFF) else Color(0xFF4459A0)
        GameKind.Battleship -> if (colors.isDark) Color(0xFF84CDEC) else Color(0xFF1B6480)
    }
    Column(modifier.clay(lerp(Tile, accent, .13f)).clickable(enabled = enabled, role = Role.Button, onClick = select)
        .padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Art(game.art, Modifier.fillMaxWidth().aspectRatio(2.35f), contentScale = ContentScale.Fit)
        Text(game.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 19.sp)
        Text(if (game.online) "Online · Computer" else "Computer", color = accent, fontSize = 11.sp)
    }
}

@Composable
private fun GameSelection(game: GameKind, busy: Boolean, online: () -> Unit, practice: () -> Unit) {
    CardBox(shape = FeatureShape) {
        if (game == GameKind.TicTacToe) {
            CenteredText("Three in a row")
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(158.dp)) {
                    Board(listOf("X", "", "O", "", "X", "", "", "O", ""), decorative = true)
                }
            }
        } else {
            Art(game.art, Modifier.fillMaxWidth().height(126.dp))
            CenteredTitle(game.title)
        }
    }
    if (game != GameKind.TicTacToe) Info("How to play", game.instructions)
    Mode("X", "Play online", if (game.online) "Real opponents" else "Online play is unavailable", Mint, game.online && !busy, online)
    Mode("O", "Play computer", "Practice · Medium difficulty", Violet, !busy, practice)
}

@Composable
private fun Mode(mark: String, title: String, detail: String, accent: Color,
                 enabled: Boolean, action: () -> Unit) {
    Surface(onClick = action, enabled = enabled, color = Color.Transparent, shape = CardShape,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (mark == "X") Mint.copy(alpha = .58f) else Line),
        modifier = Modifier.fillMaxWidth().depthSurface(radius = 16.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(43.dp).clip(CircleShape).background(Tile), contentAlignment = Alignment.Center) {
                Mark(mark, Modifier.size(27.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(detail, color = accent, fontSize = 12.sp)
            }
            Text("›", color = accent, fontSize = 24.sp)
        }
    }
}

@Composable
internal fun secondsUntil(deadline: Long?, clock: () -> Long): Long {
    var now by remember(deadline) { mutableLongStateOf(clock()) }
    LaunchedEffect(deadline) {
        if (deadline != null) {
            while (now < deadline) {
                delay(250)
                now = clock()
            }
        }
    }
    return (((deadline ?: now) - now).coerceAtLeast(0) + 999) / 1000
}

@Composable
private fun Queue(vm: TurnixViewModel) {
    val seconds = secondsUntil(vm.waitingUntil, vm::estimatedServerTime)
    Row(Modifier.fillMaxWidth().raised().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PlayerTile("X", "You", true, Modifier.weight(1f))
        PlayerTile("O", "Searching", false, Modifier.weight(1f))
    }
    Box(Modifier.fillMaxWidth().recessed(radius = 22.dp).padding(10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(158.dp), contentAlignment = Alignment.Center) {
            Art(R.drawable.turnix_search_disc, Modifier.size(152.dp))
            if (seconds > 0 && LocalMotionEnabled.current && LocalAppResumed.current) {
                val transition = rememberInfiniteTransition(label = "Queue")
                val angle by transition.animateFloat(0f, 360f,
                    infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "Search arc")
                Art(R.drawable.turnix_search_arc, Modifier.fillMaxSize().rotate(angle))
            } else if (seconds > 0) {
                Art(R.drawable.turnix_search_arc, Modifier.fillMaxSize())
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    CenteredTitle(if (seconds > 0) "Finding a rival…" else "Search expired")
    if (seconds > 0) CenteredText("Searching for a ${vm.selectedGame.title} player")
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Victory reward", color = Muted, fontSize = 12.sp)
                Text("+10 coins", color = Gold, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            }
            Text(clockLabel(seconds), color = Mint, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
    }
    if (seconds == 0L) Action("Search again", { vm.findMatch() }, !vm.busy)
    Action("Cancel search", vm::cancelSearch, !vm.busy, ButtonKind.Secondary)
}

private fun clockLabel(seconds: Long): String =
    "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"

@Composable
private fun Online(vm: TurnixViewModel, confirm: () -> Unit) {
    val battle = vm.match
    if (battle == null) {
        if (vm.matchError) Action("Retry connection", vm::retryMatch)
        else Loading("Connecting to match…")
        Action("Back to home", { vm.go(Page.Home) }, !vm.busy, ButtonKind.Secondary)
        return
    }
    if (battle.status != "active") {
        val won = battle.winnerUid == vm.uid && battle.status == "won"
        val title = when (battle.status) {
            "won" -> if (won) "Victory!" else "Defeat"
            "draw" -> "Draw"
            "expired" -> "Turn expired"
            else -> "Match ended"
        }
        Result(if (battle.cached) "Reconnecting…" else title, battle.board, battle.line,
            won && battle.confirmedReward(vm.uid), !battle.cached && !vm.busy, { vm.findMatch() },
            { vm.go(Page.Home) }, if (battle.cached) "Waiting for the server to confirm the result." else null,
            eventKey = if (won && !battle.cached) "ttt_win_${battle.id}" else null,
            rewardKey = "ttt_coin_${battle.id}")
        if (!battle.cached) Action(if (vm.rematchWaitingForRival) "Rematch request sent" else "Request rematch",
            vm::requestRematch, !vm.busy && !vm.rematchWaitingForRival, ButtonKind.Secondary)
        return
    }

    val isX = battle.xUid == vm.uid
    val myTurn = battle.turnUid == vm.uid
    val seconds = secondsUntil(battle.deadlineMs, vm::estimatedServerTime)
    Players(if (isX) "X" else "O",
        battle.names[if (isX) battle.oUid else battle.xUid] ?: "Opponent", myTurn)
    TurnBanner(when {
        battle.cached -> "Reconnecting…"
        seconds == 0L -> "Turn expired"
        myTurn -> stringResource(R.string.brand_slogan)
        else -> "Opponent’s turn"
    }, "${seconds.toString().padStart(2, '0')}s")
    Board(battle.board, enabled = myTurn && !vm.busy && !battle.cached && seconds > 0,
        haptics = vm.haptics, boardKey = "online_${battle.id}", onTap = vm::move)
    CenteredText("Take turns placing one mark.")
    if (seconds == 0L) Action("End expired match", { vm.leave(true) }, !vm.busy && !battle.cached)
    Action("Leave battle", confirm, !vm.busy, ButtonKind.Secondary)
}

@Composable
private fun Practice(vm: TurnixViewModel) {
    val board = vm.botBoard
    if (TicTacToe.done(board)) {
        val winner = TicTacToe.winner(board)
        Result(when (winner) { "X" -> "Victory!"; "O" -> "Computer wins"; else -> "Draw" },
            board, TicTacToe.winningLine(board), false, true, vm::resetBot, { vm.go(Page.Home) },
            eventKey = if (winner == "X") "ttt_practice_win_${board.joinToString("")}" else null)
        return
    }
    Players("X", "Computer", !vm.botThinking)
    TurnBanner(if (vm.botThinking) "Computer is thinking…" else stringResource(R.string.brand_slogan), null)
    Board(board, enabled = !vm.botThinking, haptics = vm.haptics, boardKey = "practice_ttt", onTap = vm::botMove)
    CenteredText("Medium difficulty · Practice mode")
    Action("Restart practice", vm::resetBot, kind = ButtonKind.Secondary)
}

@Composable
internal fun Players(mark: String, opponent: String, myTurn: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlayerTile(mark, "You", myTurn, Modifier.weight(1f))
        PlayerTile(if (mark == "X") "O" else "X", opponent, !myTurn, Modifier.weight(1f))
    }
}

@Composable
private fun PlayerTile(mark: String, name: String, selected: Boolean, modifier: Modifier) {
    Column(modifier.depthSurface(radius = 16.dp)
        .border(1.dp, if (selected) Mint.copy(alpha = .65f) else Line, CardShape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Mark(mark, Modifier.size(24.dp))
            Text(name, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selected) {
                MotionIcon(
                    TurnixIcon.TurnActive,
                    modifier = Modifier.size(12.dp),
                    mode = PlaybackMode.CONTINUOUS_WHILE_ACTIVE,
                    isActive = true,
                    contentDescription = "Active turn"
                )
            }
            Text(if (selected) "Your turn" else "Waiting", fontSize = 12.sp, color = if (selected) Mint else Muted)
        }
    }
}

@Composable
internal fun TurnBanner(title: String, time: String?) {
    CardBox(color = Active, padding = 12) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Mint, fontWeight = FontWeight.Bold)
            if (time != null) Text(time, color = Mint, fontWeight = FontWeight.Bold, fontSize = 19.sp)
        }
    }
}

@Composable
internal fun Result(title: String, board: List<String>, line: List<Int>, reward: Boolean,
                   playEnabled: Boolean, play: () -> Unit, home: () -> Unit, notice: String? = null,
                   eventKey: String? = null, rewardKey: String? = null) {
    val resultColor = when (title) {
        "Victory!" -> MaterialTheme.colorScheme.tertiaryContainer
        "Draw" -> Tile
        else -> Danger
    }
    Column(Modifier.fillMaxWidth().clay(resultColor).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        StatusBadge(reward || title == "Victory!", 92,
            mode = if (eventKey != null) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
            eventKey = eventKey, victory = true)
        Text(title, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        if (reward) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MotionIcon(TurnixIcon.Coin, Modifier.size(27.dp),
                    mode = if (rewardKey != null) PlaybackMode.ON_EVENT else PlaybackMode.STATIC,
                    eventKey = rewardKey)
                Text("+10 coins", color = Gold, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        } else Text(notice ?: "No coins awarded", color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(2.dp))
    Board(board, line)
    Action("Play again", play, playEnabled)
    TextButton(onClick = home, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("Back to home", color = Muted, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Wallet(coins: Long?, cached: Boolean, busy: Boolean, visitKey: Int, find: () -> Unit, history: () -> Unit, checkin: () -> Unit) {
    Column(Modifier.fillMaxWidth().clay(MaterialTheme.colorScheme.tertiaryContainer)
        .padding(vertical = 19.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        MotionIcon(TurnixIcon.Coin, Modifier.size(66.dp), mode = PlaybackMode.ONCE_PER_VISIT, visitKey = visitKey)
        Text(if (cached) "Last synced balance" else "Available balance", color = Muted, fontSize = 13.sp)
        Text(coins?.toString() ?: "—", color = Gold, fontSize = 48.sp, fontWeight = FontWeight.Black)
        Text("Virtual coins", color = Muted, fontSize = 12.sp)
    }
    Action("View transactions", history, !busy)
    Text("Earn coins", fontSize = 21.sp, fontWeight = FontWeight.Bold)
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Win online battles", fontWeight = FontWeight.Bold)
                Text("Practice games don’t earn coins.", color = Muted, fontSize = 12.sp)
            }
            Text("+10", color = Gold, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
    }
    Info("Daily check-in", "Earn 1–10 coins on your seven-day reward cycle.")
    Action("Daily check-in", checkin, kind = ButtonKind.Secondary)
    Action("Find a battle", find, !busy)
}

@Composable
private fun History(vm: TurnixViewModel) {
    val state = vm.historyUiState
    CardBox {
        Text(if (vm.profileCached) "Last synced balance" else "Coin balance", color = Muted, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Coin(32)
            Text(vm.profile.coins?.toString() ?: "—", color = Gold, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Recent transactions", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        TextButton(
            onClick = vm::refreshHistory,
            enabled = state !is HistoryUiState.Loading && state !is HistoryUiState.Refreshing,
        ) {
            Text(if (state is HistoryUiState.Refreshing) "Refreshing…" else "Refresh", color = Mint)
        }
    }
    if (state is HistoryUiState.Refreshing || state is HistoryUiState.CachedSyncing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    val displayedEntries = when (state) {
        is HistoryUiState.CachedSyncing -> state.entries
        is HistoryUiState.Loaded -> state.entries
        is HistoryUiState.Offline -> state.entries
        is HistoryUiState.Error -> state.cachedEntries
        is HistoryUiState.Refreshing -> state.entries
        is HistoryUiState.LoadingMore -> state.entries
        HistoryUiState.Loading, HistoryUiState.Empty -> emptyList()
    }
    when (state) {
        HistoryUiState.Loading -> SkeletonScreen("history")
        HistoryUiState.Empty -> {
            SoftEmpty("No transactions yet", "Win an online battle or check in daily to earn coins.") {
                Art(R.drawable.turnix_empty_history, Modifier.size(62.dp))
            }
        }
        is HistoryUiState.Offline -> {
            if (state.entries.isEmpty()) {
                Info("Offline", "No cached transactions while offline.")
            } else {
                Info("Offline", "Showing last synced transactions while offline.")
            }
            Action("Retry transaction history", vm::refreshHistory, kind = ButtonKind.Secondary)
        }
        is HistoryUiState.Error -> {
            SoftError(state.message, vm::refreshHistory)
        }
        is HistoryUiState.CachedSyncing -> {
            CenteredText("Syncing latest transactions…")
        }
        is HistoryUiState.Loaded,
        is HistoryUiState.Refreshing,
        is HistoryUiState.LoadingMore -> Unit
    }
    displayedEntries.forEach { entry ->
        key(entry.id) {
            Column(Modifier.fillMaxWidth().recessed(Panel).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    when (entry.type) {
                        "daily_checkin" -> Coin(29)
                        "referral_reward" -> Art(R.drawable.turnix_referral_gift, Modifier.size(30.dp))
                        else -> StatusBadge(true, 29)
                    }
                    Column(Modifier.weight(1f)) {
                        val title = entry.description ?: when (entry.type) {
                            "daily_checkin" -> if (entry.cycle != null) "Daily check-in · Day ${entry.cycle}" else "Daily check-in"
                            "referral_reward" -> "Referral reward"
                            else -> "${entry.game.title} battle win"
                        }
                        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(entry.date?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
                            ?: "Verified transaction", color = Muted, fontSize = 11.sp)
                    }
                    Text("+${entry.amount}", color = Mint, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (vm.historyMore) {
        Action(
            if (state is HistoryUiState.LoadingMore || vm.historyLoading) "Loading…" else "Load more",
            vm::loadOlderHistory,
            state !is HistoryUiState.LoadingMore && !vm.historyLoading,
            ButtonKind.Secondary
        )
    }
}

@Composable
private fun ProfileScreen(profile: Profile, streak: Int, season: SeasonXp?, navigate: (Page) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clay(colors.primaryContainer).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        AccountAvatar(profile, 64)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(profile.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Google account", color = Muted)
        }
        season?.let {
            val medal = Medal.from(it.xp)
            Art(medal.art, Modifier.size(38.dp), "${medal.title} rank")
        }
    }
    Text("Player stats", style = MaterialTheme.typography.titleLarge)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Page.Coins to (profile.coins?.toString() ?: "—"), Page.Streak to "$streak days").forEach { (target, value) ->
            Column(Modifier.weight(1f).fillMaxHeight().clay(
                if (target == Page.Coins) colors.tertiaryContainer else colors.secondaryContainer, 24.dp)
                .clickable(role = Role.Button) { navigate(target) }.padding(12.dp)) {
                Text(if (target == Page.Coins) "Wallet" else "Login streak", color = Muted)
                Text(value, style = MaterialTheme.typography.titleLarge)
            }
        }
    }
    MenuRow("Season rank") { navigate(Page.Season) }
    Text("Account details", style = MaterialTheme.typography.titleLarge)
    CardBox {
        Text("Email", color = Muted, style = MaterialTheme.typography.labelLarge)
        Text(profile.email.ifBlank { "Email unavailable" })
        HorizontalDivider(Modifier.padding(vertical = 5.dp), color = Line)
        Text("Account role", color = Muted, style = MaterialTheme.typography.labelLarge)
        Text(profile.role.replaceFirstChar { it.titlecase() })
    }
}

@Composable
private fun Settings(vibration: Boolean, toggle: (Boolean) -> Unit,
                     animations: Boolean, toggleAnimations: (Boolean) -> Unit,
                     pushEnabled: Boolean, togglePush: (Boolean) -> Unit,
                     appearance: TurnixAppearance, setAppearance: (TurnixAppearance) -> Unit,
                     navigate: (Page) -> Unit, signOut: () -> Unit) {
    val context = LocalContext.current
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) togglePush(true)
    }
    Text("APPEARANCE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Muted)
    SoftSegments(TurnixAppearance.entries, appearance, { it.label }, setAppearance)
    Text("GAMEPLAY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Muted)
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Vibration", fontWeight = FontWeight.Bold)
                Text("Haptic feedback on moves", color = Muted, fontSize = 12.sp)
            }
            Switch(vibration, toggle, modifier = Modifier.semantics { contentDescription = "Move vibration" })
        }
        HorizontalDivider(color = Line, modifier = Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Enable animations", fontWeight = FontWeight.Bold)
                Text("Subtle icon and move effects", color = Muted, fontSize = 12.sp)
            }
            Switch(animations, toggleAnimations, modifier = Modifier.semantics { contentDescription = "Enable animations" })
        }
    }
    Text("NOTIFICATIONS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Muted)
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Push notifications", fontWeight = FontWeight.Bold)
                Text("Optional alerts for friends and battles", color = Muted, fontSize = 12.sp)
            }
            Switch(pushEnabled, { enabled ->
                if (!enabled) togglePush(false)
                else if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                else togglePush(true)
            })
        }
    }
    Text("ACCOUNT & SUPPORT", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Muted)
    MenuRow("My profile") { navigate(Page.Profile) }
    MenuRow("Privacy policy") { navigate(Page.Privacy) }
    MenuRow("About Turnix") { navigate(Page.About) }
    Action("Sign out", signOut, kind = ButtonKind.Danger)
}

@Composable
private fun Privacy() {
    CardBox(shape = FeatureShape) {
        Text("Your data in Turnix", style = MaterialTheme.typography.titleLarge)
        Text("How sign-in, online games and rewards use your account.", color = Muted)
    }
    Info("Google account", "Turnix uses your Google account to sign you in. Firebase stores your account ID, name, email and profile photo URL.")
    Info("Online play", "Your display name is visible during matchmaking and to your opponent. Your email, profile and coin history are private to your account.")
    Info("Game and device data", "Firestore stores online matches and verified coin rewards. The vibration preference is saved on this device.")
}

@Composable
private fun About() {
    Spacer(Modifier.height(20.dp))
    CardBox(shape = FeatureShape, padding = 18) { Brand(92, "Version ${BuildConfig.VERSION_NAME}") }
    Spacer(Modifier.height(12.dp))
    Info("Play your way", "A home for quick competitive games.")
    Info("Fair battles", "Compete online or practice with a bot.")
    Info("Virtual coins", "Earn coins from verified online wins.")
    Spacer(Modifier.height(25.dp))
    Text(stringResource(R.string.brand_slogan), Modifier.fillMaxWidth(), color = Mint,
        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
}

@Stable
internal class SidebarController(initialOpen: Boolean = false) {
    var isOpen by mutableStateOf(initialOpen)
        private set

    fun open() { isOpen = true }
    fun close() { isOpen = false }

    companion object {
        val Saver: Saver<SidebarController, Boolean> = Saver(
            save = { it.isOpen },
            restore = { SidebarController(it) }
        )
    }
}

@Composable
private fun SidebarBackHandler(sidebar: SidebarController, page: Page, onBack: () -> Unit) {
    BackHandler(enabled = sidebar.isOpen || page !in listOf(Page.Home, Page.Login, Page.Loading), onBack = onBack)
}

private enum class SidebarGlyph {
    Profile, History, Checkin, Missions, Settings,
    Season, Referrals, Leaderboard, Friends, PrivateRoom, Challenges, Notifications, About, SignOut
}

private data class AccountNavItem(val label: String, val glyph: SidebarGlyph, val target: Page)

private val PrimarySidebarItems = listOf(
    AccountNavItem("My profile", SidebarGlyph.Profile, Page.Profile),
    AccountNavItem("Transaction history", SidebarGlyph.History, Page.History),
    AccountNavItem("Daily check-in", SidebarGlyph.Checkin, Page.Checkin),
    AccountNavItem("Missions", SidebarGlyph.Missions, Page.Missions),
    AccountNavItem("Settings", SidebarGlyph.Settings, Page.Settings),
)

private val SecondarySidebarItems = listOf(
    AccountNavItem("Season & Medals", SidebarGlyph.Season, Page.Season),
    AccountNavItem("Refer & Earn", SidebarGlyph.Referrals, Page.Referrals),
    AccountNavItem("Leaderboard", SidebarGlyph.Leaderboard, Page.Leaderboard),
    AccountNavItem("Friends", SidebarGlyph.Friends, Page.Friends),
    AccountNavItem("Private battle room", SidebarGlyph.PrivateRoom, Page.PrivateRoom),
    AccountNavItem("Challenges", SidebarGlyph.Challenges, Page.Challenges),
    AccountNavItem("Notifications", SidebarGlyph.Notifications, Page.Notifications),
    AccountNavItem("About Turnix", SidebarGlyph.About, Page.About),
)

private data class SidebarPalette(
    val background: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val mutedText: Color,
    val iconTint: Color,
    val coinBalance: Color,
    val divider: Color,
    val walletCard: Color,
    val selectedSurface: Color,
    val dangerBg: Color,
    val dangerText: Color,
)

private val DarkSidebarPalette = SidebarPalette(
    background = Color(0xFF252039),
    primaryText = Color(0xFFF5F2FF),
    secondaryText = Color(0xFFBDB6D3),
    mutedText = Color(0xFFA69DBE),
    iconTint = Color(0xFFB69AFF),
    coinBalance = Color(0xFFFFD66B),
    divider = Color(0xFF39334E),
    walletCard = Color(0xFF302740),
    selectedSurface = Color(0xFF362C59),
    dangerBg = Color(0xFF432A38),
    dangerText = Color(0xFFFCA5A5),
)

private val LightSidebarPalette = SidebarPalette(
    background = Color(0xFFF8F5FF),
    primaryText = Color(0xFF1A1530),
    secondaryText = Color(0xFF4A4266),
    mutedText = Color(0xFF5E5578),
    iconTint = Color(0xFF5E3FD1),
    coinBalance = Color(0xFF8A5A00),
    divider = Color(0xFFDDD6EC),
    walletCard = Color(0xFFECE7F8),
    selectedSurface = Color(0xFFE1D9F5),
    dangerBg = Color(0xFFFCE8E6),
    dangerText = Color(0xFFB3261E),
)

private fun formatCoinBalance(coins: Long?): String = when (coins) {
    null -> "Balance unavailable"
    1L -> "1 coin"
    else -> "$coins coins"
}

private val SidebarShape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
private val SidebarRowShape = RoundedCornerShape(12.dp)
private val SidebarWalletShape = RoundedCornerShape(14.dp)
internal val AccountNavItemCountForTest: Int get() = PrimarySidebarItems.size + SecondarySidebarItems.size
private const val SIDEBAR_OPEN_MS = 130
private const val SIDEBAR_CLOSE_MS = 115
private const val SIDEBAR_EXPAND_MS = 125

@Composable
internal fun AccountDrawerOverlayForTest(
    sidebar: SidebarController,
    motionEnabled: Boolean,
    profile: Profile,
    enabled: Boolean,
    navigate: (Page) -> Unit,
    signOut: () -> Unit,
    currentPage: Page = Page.Home,
) = AccountDrawerOverlay(sidebar, motionEnabled, profile, currentPage, enabled, navigate, signOut)

@Composable
private fun AccountDrawerOverlay(
    sidebar: SidebarController,
    motionEnabled: Boolean,
    profile: Profile,
    currentPage: Page,
    enabled: Boolean,
    navigate: (Page) -> Unit,
    signOut: () -> Unit,
) {
    val isOpen = sidebar.isOpen
    val progress = remember { Animatable(if (isOpen) 1f else 0f) }
    var prepared by remember { mutableStateOf(isOpen) }
    val drawerScroll = rememberScrollState()
    val scrimActive by remember { derivedStateOf { sidebar.isOpen || progress.value > 0f } }

    // Prepare the lightweight sidebar composition once after the home screen settles idle,
    // so the very first tap requires zero composition, layout measurement, or icon decoding.
    LaunchedEffect(Unit) {
        if (!prepared) {
            withFrameNanos { }
            withFrameNanos { }
            prepared = true
        }
    }

    LaunchedEffect(isOpen, motionEnabled) {
        if (isOpen) {
            if (!prepared) prepared = true
            if (motionEnabled) {
                if (progress.value == 0f) progress.snapTo(0.08f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = SIDEBAR_OPEN_MS, easing = FastOutSlowInEasing)
                )
            } else {
                progress.snapTo(1f)
            }
        } else {
            if (motionEnabled && progress.value > 0f) {
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = SIDEBAR_CLOSE_MS, easing = FastOutLinearInEasing)
                )
            } else {
                progress.snapTo(0f)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (scrimActive) {
            Box(
                Modifier.fillMaxSize()
                    .drawBehind {
                        val alpha = 0.60f * progress.value
                        if (alpha > 0f) drawRect(Color.Black.copy(alpha = alpha))
                    }
                    .pointerInput(sidebar) {
                        detectTapGestures { sidebar.close() }
                    }
            )
        }
        if (prepared || isOpen) {
            Layout(
                content = {
                    AccountMenu(profile, currentPage, enabled, motionEnabled, drawerScroll, sidebar::close, navigate, signOut)
                },
                modifier = Modifier.fillMaxSize()
            ) { measurables, constraints ->
                val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                val placeable = measurables[0].measure(childConstraints)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val p = progress.value
                    if (p > 0f) {
                        val baseX = (constraints.maxWidth - placeable.width).coerceAtLeast(0)
                        val slideX = ((1f - p) * placeable.width).roundToInt()
                        placeable.placeWithLayer(baseX + slideX, 0)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountMenu(
    profile: Profile,
    currentPage: Page,
    enabled: Boolean,
    motionEnabled: Boolean,
    scrollState: androidx.compose.foundation.ScrollState,
    close: () -> Unit,
    navigate: (Page) -> Unit,
    signOut: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.isDark
    val colors = if (isDark) DarkSidebarPalette else LightSidebarPalette
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    val chevronAngle by animateFloatAsState(
        targetValue = if (moreExpanded) 180f else 0f,
        animationSpec = if (motionEnabled) tween(SIDEBAR_EXPAND_MS, easing = FastOutSlowInEasing) else tween(0),
        label = "MoreFeaturesChevron"
    )

    CompositionLocalProvider(LocalContentColor provides colors.primaryText) {
        Column(
            Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth(0.78f)
                .fillMaxHeight()
                .clip(SidebarShape)
                .background(colors.background)
                .border(1.dp, colors.divider.copy(alpha = 0.7f), SidebarShape)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End))
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Header row: "Account" + minimal X close icon (48dp touch target, no heavy circle)
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Account",
                    Modifier.weight(1f),
                    color = colors.primaryText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                IconButton(
                    onClick = close,
                    modifier = Modifier.size(48.dp)
                ) {
                    SidebarCloseIcon(
                        color = colors.secondaryText,
                        modifier = Modifier.size(20.dp).semantics { contentDescription = "Close account menu" }
                    )
                }
            }

            // Compact horizontal profile section
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AccountAvatar(profile, 52)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        profile.name.ifBlank { "Player" },
                        color = colors.primaryText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "Google account",
                        color = colors.secondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }

            // Highlighted compact wallet card (entire card opens My Coins; replaces duplicate row)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(SidebarWalletShape)
                    .clay(colors.walletCard, 24.dp)
                    .border(1.dp, colors.divider, SidebarWalletShape)
                    .clickable(enabled = enabled, role = Role.Button) { navigate(Page.Coins) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Coin(32)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("Your balance", color = colors.mutedText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        formatCoinBalance(profile.coins),
                        color = colors.coinBalance,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SidebarChevron(color = colors.secondaryText, modifier = Modifier.size(16.dp))
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = colors.divider, thickness = 1.dp)
            Spacer(Modifier.height(6.dp))

            // Scrollable navigation body
            Column(
                Modifier.weight(1f).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                PrimarySidebarItems.forEach { item ->
                    key(item.target) {
                        SidebarMenuRow(
                            label = item.label,
                            glyph = item.glyph,
                            selected = currentPage == item.target,
                            enabled = enabled,
                            colors = colors,
                        ) { navigate(item.target) }
                    }
                }

                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = colors.divider, thickness = 1.dp)
                Spacer(Modifier.height(4.dp))

                // Collapsible "More features" toggle row (collapsed by default)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(SidebarRowShape)
                        .clickable(role = Role.Button) { moreExpanded = !moreExpanded }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "More features",
                        Modifier.weight(1f),
                        color = colors.secondaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SidebarChevron(
                        color = colors.secondaryText,
                        modifier = Modifier.size(16.dp).rotate(90f + chevronAngle)
                    )
                }

                val expandEnter = if (motionEnabled) {
                    expandVertically(tween(SIDEBAR_EXPAND_MS, easing = FastOutSlowInEasing)) +
                        fadeIn(tween(SIDEBAR_EXPAND_MS))
                } else EnterTransition.None
                val expandExit = if (motionEnabled) {
                    shrinkVertically(tween(SIDEBAR_EXPAND_MS, easing = FastOutLinearInEasing)) +
                        fadeOut(tween(SIDEBAR_EXPAND_MS))
                } else ExitTransition.None

                AnimatedVisibility(visible = moreExpanded, enter = expandEnter, exit = expandExit) {
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        SecondarySidebarItems.forEach { item ->
                            key(item.target) {
                                SidebarMenuRow(
                                    label = item.label,
                                    glyph = item.glyph,
                                    selected = currentPage == item.target,
                                    enabled = enabled,
                                    colors = colors,
                                ) { navigate(item.target) }
                            }
                        }
                    }
                }
            }

            // Bottom Sign out action
            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = colors.divider, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(SidebarRowShape)
                    .background(colors.dangerBg)
                    .clickable(enabled = enabled, role = Role.Button, onClick = signOut)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                SidebarGlyphIcon(SidebarGlyph.SignOut, colors.dangerText, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Sign out",
                    color = colors.dangerText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SidebarMenuRow(
    label: String,
    glyph: SidebarGlyph,
    selected: Boolean,
    enabled: Boolean,
    colors: SidebarPalette,
    action: () -> Unit,
) {
    val labelColor = when {
        !enabled -> colors.mutedText
        else -> colors.primaryText
    }
    val iconColor = when {
        !enabled -> colors.mutedText
        else -> colors.iconTint
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (selected) Modifier.recessed(colors.selectedSurface, 12.dp) else Modifier.clip(SidebarRowShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SidebarGlyphIcon(glyph, iconColor, Modifier.size(22.dp))
        Text(
            label,
            Modifier.weight(1f),
            color = labelColor,
            fontSize = 14.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SidebarCloseIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 2.dp.toPx()
        val pad = size.minDimension * 0.14f
        drawLine(color, Offset(pad, pad), Offset(size.width - pad, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(pad, size.height - pad), stroke, StrokeCap.Round)
    }
}

@Composable
private fun SidebarChevron(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.22f)
            lineTo(size.width * 0.66f, size.height * 0.50f)
            lineTo(size.width * 0.34f, size.height * 0.78f)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun SidebarGlyphIcon(glyph: SidebarGlyph, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension
        val sw = (s * 0.085f).coerceAtLeast(1.4.dp.toPx())
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            SidebarGlyph.Profile -> {
                drawCircle(color, s * 0.18f, Offset(s * 0.5f, s * 0.31f), style = stroke)
                val body = Path().apply {
                    moveTo(s * 0.20f, s * 0.84f)
                    quadraticTo(s * 0.5f, s * 0.54f, s * 0.80f, s * 0.84f)
                }
                drawPath(body, color, style = stroke)
            }
            SidebarGlyph.History -> {
                drawArc(color, -45f, 270f, false, Offset(s * 0.16f, s * 0.16f), Size(s * 0.68f, s * 0.68f), style = stroke)
                drawLine(color, Offset(s * 0.5f, s * 0.32f), Offset(s * 0.5f, s * 0.52f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.5f, s * 0.52f), Offset(s * 0.65f, s * 0.60f), sw, StrokeCap.Round)
            }
            SidebarGlyph.Checkin -> {
                drawRoundRect(color, Offset(s * 0.16f, s * 0.24f), Size(s * 0.68f, s * 0.60f), CornerRadius(s * 0.12f), style = stroke)
                drawLine(color, Offset(s * 0.34f, s * 0.14f), Offset(s * 0.34f, s * 0.30f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.66f, s * 0.14f), Offset(s * 0.66f, s * 0.30f), sw, StrokeCap.Round)
                val check = Path().apply {
                    moveTo(s * 0.34f, s * 0.56f)
                    lineTo(s * 0.46f, s * 0.68f)
                    lineTo(s * 0.68f, s * 0.45f)
                }
                drawPath(check, color, style = stroke)
            }
            SidebarGlyph.Missions -> {
                drawCircle(color, s * 0.34f, Offset(s * 0.5f, s * 0.5f), style = stroke)
                drawCircle(color, s * 0.14f, Offset(s * 0.5f, s * 0.5f), style = stroke)
            }
            SidebarGlyph.Settings -> {
                drawCircle(color, s * 0.15f, Offset(s * 0.5f, s * 0.5f), style = stroke)
                drawCircle(color, s * 0.33f, Offset(s * 0.5f, s * 0.5f), style = stroke)
                repeat(4) { i ->
                    val dx = if (i == 0) 0f else if (i == 1) 0f else if (i == 2) -1f else 1f
                    val dy = if (i == 0) -1f else if (i == 1) 1f else 0f
                    drawLine(
                        color,
                        Offset(s * (0.5f + dx * 0.33f), s * (0.5f + dy * 0.33f)),
                        Offset(s * (0.5f + dx * 0.44f), s * (0.5f + dy * 0.44f)),
                        sw, StrokeCap.Round
                    )
                }
            }
            SidebarGlyph.Season -> {
                val p = Path().apply {
                    moveTo(s * 0.5f, s * 0.16f)
                    lineTo(s * 0.80f, s * 0.34f)
                    lineTo(s * 0.72f, s * 0.72f)
                    lineTo(s * 0.5f, s * 0.86f)
                    lineTo(s * 0.28f, s * 0.72f)
                    lineTo(s * 0.20f, s * 0.34f)
                    close()
                }
                drawPath(p, color, style = stroke)
            }
            SidebarGlyph.Referrals -> {
                drawRoundRect(color, Offset(s * 0.18f, s * 0.42f), Size(s * 0.64f, s * 0.42f), CornerRadius(s * 0.08f), style = stroke)
                drawLine(color, Offset(s * 0.14f, s * 0.42f), Offset(s * 0.86f, s * 0.42f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.5f, s * 0.22f), Offset(s * 0.5f, s * 0.84f), sw, StrokeCap.Round)
                drawCircle(color, s * 0.10f, Offset(s * 0.38f, s * 0.26f), style = stroke)
                drawCircle(color, s * 0.10f, Offset(s * 0.62f, s * 0.26f), style = stroke)
            }
            SidebarGlyph.Leaderboard -> {
                drawLine(color, Offset(s * 0.22f, s * 0.82f), Offset(s * 0.22f, s * 0.52f), sw * 1.4f, StrokeCap.Round)
                drawLine(color, Offset(s * 0.50f, s * 0.82f), Offset(s * 0.50f, s * 0.22f), sw * 1.4f, StrokeCap.Round)
                drawLine(color, Offset(s * 0.78f, s * 0.82f), Offset(s * 0.78f, s * 0.42f), sw * 1.4f, StrokeCap.Round)
            }
            SidebarGlyph.Friends -> {
                drawCircle(color, s * 0.14f, Offset(s * 0.38f, s * 0.34f), style = stroke)
                drawCircle(color, s * 0.11f, Offset(s * 0.68f, s * 0.38f), style = stroke)
                val p1 = Path().apply {
                    moveTo(s * 0.14f, s * 0.80f)
                    quadraticTo(s * 0.38f, s * 0.54f, s * 0.62f, s * 0.80f)
                }
                drawPath(p1, color, style = stroke)
                val p2 = Path().apply {
                    moveTo(s * 0.58f, s * 0.64f)
                    quadraticTo(s * 0.74f, s * 0.56f, s * 0.88f, s * 0.80f)
                }
                drawPath(p2, color, style = stroke)
            }
            SidebarGlyph.PrivateRoom -> {
                drawRoundRect(color, Offset(s * 0.22f, s * 0.46f), Size(s * 0.56f, s * 0.38f), CornerRadius(s * 0.08f), style = stroke)
                drawArc(color, 180f, 180f, false, Offset(s * 0.32f, s * 0.18f), Size(s * 0.36f, s * 0.44f), style = stroke)
            }
            SidebarGlyph.Challenges -> {
                drawLine(color, Offset(s * 0.22f, s * 0.78f), Offset(s * 0.76f, s * 0.22f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.78f, s * 0.78f), Offset(s * 0.24f, s * 0.22f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.18f, s * 0.58f), Offset(s * 0.40f, s * 0.80f), sw, StrokeCap.Round)
                drawLine(color, Offset(s * 0.82f, s * 0.58f), Offset(s * 0.60f, s * 0.80f), sw, StrokeCap.Round)
            }
            SidebarGlyph.Notifications -> {
                val bell = Path().apply {
                    moveTo(s * 0.26f, s * 0.68f)
                    lineTo(s * 0.26f, s * 0.44f)
                    quadraticTo(s * 0.5f, s * 0.10f, s * 0.74f, s * 0.44f)
                    lineTo(s * 0.74f, s * 0.68f)
                    close()
                }
                drawPath(bell, color, style = stroke)
                drawLine(color, Offset(s * 0.18f, s * 0.68f), Offset(s * 0.82f, s * 0.68f), sw, StrokeCap.Round)
                drawArc(color, 0f, 180f, false, Offset(s * 0.40f, s * 0.68f), Size(s * 0.20f, s * 0.16f), style = stroke)
            }
            SidebarGlyph.About -> {
                drawCircle(color, s * 0.34f, Offset(s * 0.5f, s * 0.5f), style = stroke)
                drawLine(color, Offset(s * 0.5f, s * 0.46f), Offset(s * 0.5f, s * 0.70f), sw, StrokeCap.Round)
                drawCircle(color, s * 0.045f, Offset(s * 0.5f, s * 0.32f))
            }
            SidebarGlyph.SignOut -> {
                val frame = Path().apply {
                    moveTo(s * 0.48f, s * 0.20f)
                    lineTo(s * 0.20f, s * 0.20f)
                    lineTo(s * 0.20f, s * 0.80f)
                    lineTo(s * 0.48f, s * 0.80f)
                }
                drawPath(frame, color, style = stroke)
                drawLine(color, Offset(s * 0.44f, s * 0.50f), Offset(s * 0.82f, s * 0.50f), sw, StrokeCap.Round)
                val arrow = Path().apply {
                    moveTo(s * 0.68f, s * 0.34f)
                    lineTo(s * 0.84f, s * 0.50f)
                    lineTo(s * 0.68f, s * 0.66f)
                }
                drawPath(arrow, color, style = stroke)
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: Int? = null, enabled: Boolean = true, action: () -> Unit) {
    Surface(onClick = action, enabled = enabled, color = Color.Transparent,
        shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp).depthSurface(if (icon == null) Panel else Tile, 16.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (icon != null) Art(icon, Modifier.size(24.dp))
            Text(label, Modifier.weight(1f), color = if (enabled) White else Muted,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("›", color = Muted, fontSize = 20.sp)
        }
    }
}

@Composable
private fun Board(board: List<String>, line: List<Int> = emptyList(), enabled: Boolean = false,
                  decorative: Boolean = false, haptics: Boolean = false, boardKey: String? = null,
                  onTap: (Int) -> Unit = {}) {
    val feedback = LocalHapticFeedback.current
    // Snapshot cells present when this board first mounted so reconnecting doesn't replay old moves.
    val initialMarks = remember(boardKey) { board.toList() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 350.dp).fillMaxWidth(if (decorative) 1f else .96f).aspectRatio(1f)
            .recessed(radius = 24.dp).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { row ->
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(3) { column ->
                        val index = row * 3 + column
                        val mark = board[index]
                        val highlight = index in line
                        val isNewMove = boardKey != null && mark.isNotEmpty() && initialMarks.getOrNull(index) != mark
                        val shape = RoundedCornerShape(13.dp)
                        val cell = Modifier.weight(1f).fillMaxHeight()
                            .then(if (mark.isEmpty()) Modifier.recessed(Panel, 12.dp)
                                else Modifier.raised(if (highlight) Active else Tile, 12.dp))
                            .then(if (highlight) Modifier.border(1.dp, Mint.copy(alpha = .65f), shape) else Modifier)
                        val label = "Row ${row + 1}, column ${column + 1}: ${mark.ifBlank { "empty" }}"
                        val accessible = if (decorative) cell else cell.semantics { contentDescription = label }
                            .then(if (enabled && mark.isEmpty()) Modifier.clickable(role = Role.Button) {
                                if (haptics) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                onTap(index)
                            } else Modifier)
                        Box(accessible, contentAlignment = Alignment.Center) {
                            if (mark.isNotEmpty()) {
                                if (isNewMove) {
                                    TicTacToeMarkAnimated(
                                        mark = mark,
                                        modifier = Modifier.fillMaxSize(.74f),
                                        mode = PlaybackMode.ON_EVENT,
                                        eventKey = "$boardKey:$index:$mark"
                                    )
                                } else {
                                    Mark(mark, Modifier.fillMaxSize(.74f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatusBadge(success: Boolean, size: Int,
                         mode: PlaybackMode = PlaybackMode.STATIC,
                         eventKey: String? = null,
                         victory: Boolean = false) {
    if (success && mode != PlaybackMode.STATIC) {
        CheckBadgeAnimated(
            modifier = Modifier.size(size.dp),
            victory = victory,
            mode = mode,
            eventKey = eventKey
        )
    } else {
        Box(Modifier.size(size.dp).clip(CircleShape)
            .background(if (success) Active else Tile)
            .border(1.dp, if (success) Mint.copy(alpha = .7f) else Line, CircleShape),
            contentAlignment = Alignment.Center) {
            if (success) Art(R.drawable.turnix_check, Modifier.fillMaxSize(.65f), tint = Mint)
            else Mark("O", Modifier.fillMaxSize(.55f))
        }
    }
}

@Composable
private fun Brand(size: Int, subtitle: String = stringResource(R.string.brand_slogan),
                  logoMode: PlaybackMode = PlaybackMode.STATIC,
                  visitKey: Any? = null,
                  logoDurationMs: Int = 950,
                  isColdLaunch: Boolean = false) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (logoMode != PlaybackMode.STATIC || isColdLaunch) {
            TurnixLogoAnimated(
                modifier = Modifier.size(size.dp),
                mode = logoMode,
                visitKey = visitKey,
                durationMs = logoDurationMs,
                isColdLaunch = isColdLaunch
            )
        } else {
            Art(R.drawable.turnix_logo, Modifier.size(size.dp))
        }
        Art(R.drawable.turnix_wordmark, Modifier.width(174.dp).aspectRatio(300f / 65f),
            stringResource(R.string.app_name), tint = if (MaterialTheme.colorScheme.isDark) null else White)
        Text(subtitle, color = if (subtitle.startsWith("Version")) Muted else Violet,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun Art(id: Int, modifier: Modifier, description: String? = null,
                tint: Color? = null, contentScale: ContentScale = ContentScale.Fit) {
    Image(painterResource(id), description, modifier, contentScale = contentScale,
        colorFilter = tint?.let { ColorFilter.tint(it) })
}

@Composable
internal fun Coin(size: Int) = Art(R.drawable.turnix_coin, Modifier.size(size.dp))

@Composable
private fun Mark(mark: String, modifier: Modifier) {
    if (mark.isNotEmpty()) {
        Art(if (mark == "X") R.drawable.turnix_x else R.drawable.turnix_o, modifier,
            tint = if (mark == "X") Mint else Violet)
    }
}

internal enum class ButtonKind { Primary, Secondary, Danger }

@Composable
internal fun Action(label: String, action: () -> Unit, enabled: Boolean = true,
                   kind: ButtonKind = ButtonKind.Primary) =
    Action(label, action, Modifier.fillMaxWidth(), enabled, kind)

@Composable
internal fun Action(label: String, action: () -> Unit, modifier: Modifier, enabled: Boolean = true,
                   kind: ButtonKind = ButtonKind.Primary) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (kind) {
        ButtonKind.Primary -> colors.primary to colors.onPrimary
        ButtonKind.Secondary -> colors.surfaceVariant to colors.onSurface
        ButtonKind.Danger -> colors.errorContainer to colors.onErrorContainer
    }
    SoftButton(label, action, modifier, enabled, background, foreground)
}

@Composable
internal fun CardBox(color: Color = Panel, shape: RoundedCornerShape = CardShape, padding: Int = 15,
                    content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().depthSurface(color, if (shape == FeatureShape) 26.dp else 20.dp).padding(padding.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

@Composable
internal fun Info(label: String, text: String) {
    CardBox {
        Text(label, fontWeight = FontWeight.Bold)
        Text(text, color = Muted, fontSize = 13.sp)
    }
}

@Composable
internal fun CenteredTitle(title: String) {
    Text(title, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 25.sp,
        fontWeight = FontWeight.ExtraBold)
}

@Composable
internal fun CenteredText(text: String) {
    Text(text, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontSize = 13.sp, color = Muted)
}

@Composable
internal fun Loading(text: String) {
    Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator()
        CenteredText(text)
    }
}
