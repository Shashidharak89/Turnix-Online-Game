package com.shashidharak.turnix

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

enum class Page { Referrals, Leaderboard, Login, Loading, Home, GameSelection, Queue, Online, Practice, Coins, History, Profile, Settings, Privacy, About, Checkin, Streak, Missions, Season, Medals, Calendar, MissionReward }

class TurnixViewModel(app: Application): AndroidViewModel(app) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val repository = TurnixRepository(db)
    private val progression = ProgressionRepository(db)
    var selectedGame by mutableStateOf(GameKind.TicTacToe); private set
    var arenaPractice by mutableStateOf(Arena.initial(GameKind.NumberDuel)); private set
    var onlineFleetCells by mutableStateOf<Set<Int>>(emptySet()); private set
    var fleetPractice by mutableStateOf(FleetPractice()); private set
    var checkin by mutableStateOf(Checkin()); private set
    var today by mutableStateOf(TurnixCalendar.date(System.currentTimeMillis())); private set
    var checkinBusy by mutableStateOf(false); private set
    var checkinError by mutableStateOf(false); private set
    var progressionBusy by mutableStateOf(false); private set
    var progressionError by mutableStateOf(false); private set
    var streakDays by mutableStateOf<Set<Long>>(emptySet()); private set
    var seasons by mutableStateOf<List<SeasonXp>>(emptyList()); private set
    var currentSeason by mutableStateOf<SeasonXp?>(null); private set
    var missionScope by mutableStateOf(MissionScope.Daily); private set
    var missionBoard by mutableStateOf<MissionBoard?>(null); private set
    var missionGrant by mutableStateOf<MissionGrant?>(null); private set
    private val missionCache = mutableMapOf<String, MissionBoard>()
    var missionReward by mutableStateOf<Mission?>(null); private set
    private var checkinJob: Job? = null
    private var progressionJob: Job? = null
    private val bootCount = android.provider.Settings.Global.getInt(
        app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    var checkinReady by mutableStateOf(false); private set
    var rewardedCheckinDay by mutableLongStateOf(-1L); private set
    var loginStreak by mutableIntStateOf(0); private set
    var longestLoginStreak by mutableIntStateOf(0); private set
    private var lastClockElapsed = 0L
    private var lastClockTime = 0L
    fun estimatedServerTime(): Long = if (lastClockTime == 0L) System.currentTimeMillis()
        else lastClockTime + android.os.SystemClock.elapsedRealtime() - lastClockElapsed
    private val prefs = app.getSharedPreferences("turnix_preferences", Context.MODE_PRIVATE)
    var page by mutableStateOf(Page.Loading); private set
    var profile by mutableStateOf(Profile()); private set
    var match by mutableStateOf<Battle?>(null); private set
    var history by mutableStateOf<List<CoinEntry>>(emptyList()); private set
    var historyMore by mutableStateOf(false); private set
    private var historyTail: DocumentSnapshot? = null
    private var historyOlder = emptyList<CoinEntry>()
    private var historyHead = emptyList<CoinEntry>()
    private var historyJob: Job? = null
    var historyLoading by mutableStateOf(false); private set
    var accountError by mutableStateOf(false); private set
    var historyError by mutableStateOf(false); private set
    var matchError by mutableStateOf(false); private set
    var profileCached by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var waitingUntil by mutableStateOf<Long?>(null); private set
    var botBoard by mutableStateOf(List(9){""}); private set
    var botThinking by mutableStateOf(false); private set
    var haptics by mutableStateOf(prefs.getBoolean("haptics",true)); private set
    var animationsEnabled by mutableStateOf(prefs.getBoolean("animations",true)); private set
    val motionSession = MotionSessionState()
    var uid by mutableStateOf<String?>(null); private set
    private var profileListener: ListenerRegistration? = null
    private var sessionListener: ListenerRegistration? = null
    private var onlineVisible = false
    private var fleetReadJob: Job? = null
    private var acceptedMatchVersion = -1L
    private var matchListener: ListenerRegistration? = null
    private var historyListener: ListenerRegistration? = null
    private var matchId: String? = null
    private var botJob: Job? = null
    private var initJob: Job? = null
    private var identityJob: Job? = null
    private var profileInitializationFinished = false
    private var netJob: Job? = null
    private var generation = 0
    private val authListener = FirebaseAuth.AuthStateListener { a ->
        val newUid = a.currentUser?.uid
        if (newUid != uid) initAccount(newUid)
    }
    init { auth.addAuthStateListener(authListener) }
    fun showMessage(s: String) { message=s }
    fun clearMessage() { message=null }
    fun setVibration(value: Boolean) { haptics=value; prefs.edit { putBoolean("haptics",value) } }
    fun setAnimations(value: Boolean) { animationsEnabled=value; prefs.edit { putBoolean("animations",value) } }
    private fun stopListeners() {
        profileListener?.remove();sessionListener?.remove();matchListener?.remove();historyListener?.remove()
        profileListener=null;sessionListener=null;matchListener=null;historyListener=null
        botJob?.cancel(); historyJob?.cancel(); fleetReadJob?.cancel(); matchId=null
    }
    private fun initAccount(user: String?) {
        generation++
        val gen=generation
        initJob?.cancel(); identityJob?.cancel(); netJob?.cancel(); checkinJob?.cancel(); progressionJob?.cancel()
        stopListeners(); uid=user; busy=false
        referralOnboarding=false; referralMessage=null
        checkin=Checkin(); checkinBusy=false; checkinError=false; progressionBusy=false; progressionError=false
        checkinReady=false; rewardedCheckinDay=-1; loginStreak=0; longestLoginStreak=0
        lastClockTime=0; seasons=emptyList(); missionBoard=null; missionReward=null; missionGrant=null; missionCache.clear()
        streakDays=emptySet(); currentSeason=null; selectedGame=GameKind.TicTacToe
        profile=Profile(); profileInitializationFinished=false; history=emptyList(); historyLoading=false; match=null; waitingUntil=null; message=null
        accountError=false; historyError=false; matchError=false; profileCached=false
        page=if(user==null) Page.Login else Page.Loading
        if(user==null)return
        profileListener = db.collection("users").document(user)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (gen != generation || uid != user) return@addSnapshotListener
                if (error != null) {
                    FirebaseDiagnostics.log("Firestore", "listenProfile", "users/{authenticatedUid}", error,
                        authReady = auth.currentUser != null)
                    accountError = true
                    if (profile.coins == null) message = FirebaseDiagnostics.userMessage(
                        error, "Profile and wallet are temporarily unavailable. Retry when connected.")
                    return@addSnapshotListener
                }
                if (snap == null || !snap.exists()) {
                    if (snap?.metadata?.isFromCache == true || !profileInitializationFinished) return@addSnapshotListener
                    accountError = true
                    message = "Your profile could not be loaded. Retry when connected."
                    return@addSnapshotListener
                }
                if (snap.metadata.hasPendingWrites()) return@addSnapshotListener
                profile = Profile(
                    snap.getString("displayName").orEmpty(), snap.getString("email").orEmpty(),
                    snap.getString("role").orEmpty(), snap.getLong("coins"), snap.getString("photoUrl").orEmpty()
                )
                val observedCheckin = Checkin.read(snap)
                if (observedCheckin.day >= checkin.day) checkin = observedCheckin
                loginStreak = snap.getLong("loginStreak")?.toInt() ?: checkin.effective(today.toEpochDay())
                longestLoginStreak = snap.getLong("longestLoginStreak")?.toInt() ?: checkin.longest
                if (lastClockTime == 0L && bootCount >= 0 && prefs.getInt("daily_boot_$user", -2) == bootCount) {
                    val anchor = prefs.getLong("daily_time_$user", 0)
                    val elapsed = prefs.getLong("daily_elapsed_$user", -1)
                    val current = android.os.SystemClock.elapsedRealtime()
                    if (anchor > 0 && elapsed in 0..current &&
                        TurnixCalendar.date(anchor) == TurnixCalendar.date(anchor + current - elapsed) &&
                        snap.getLong("lastEligibleLoginDay") == TurnixCalendar.date(anchor).toEpochDay()) {
                        lastClockTime = anchor
                        lastClockElapsed = elapsed
                        today = TurnixCalendar.date(anchor)
                        checkinReady = true
                    }
                }
                val reconnected = profileCached && !snap.metadata.isFromCache
                profileCached = snap.metadata.isFromCache
                accountError = false
                if (page == Page.Loading) {
                    page = Page.Home
                    watchSession(user, gen)
                }
                if (reconnected || (!profileCached && lastClockTime == 0L && !checkinError)) onForeground()
            }

        initJob=viewModelScope.launch {
            try {
                val account = auth.currentUser?.takeIf { it.uid == user }
                    ?: throw FirebaseGateException(FirebaseGate.SIGN_IN_REQUIRED, "Firebase sign-in is required.")
                repository.ensureProfile(account)
                if (gen != generation || auth.currentUser?.uid != user) return@launch
                profileInitializationFinished = true
                identityJob = viewModelScope.launch {
                    try { repository.syncProfileIdentity(account) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        FirebaseDiagnostics.log("Firestore", "syncProfileIdentity", "users/{authenticatedUid}", error,
                            authReady = auth.currentUser != null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    profileInitializationFinished = true
                    FirebaseDiagnostics.log("Firestore", "ensureProfile", "users/{authenticatedUid}", e, authReady = auth.currentUser != null)
                    if (profile.coins == null) {
                        accountError = true
                        message = FirebaseDiagnostics.userMessage(e, "Profile and wallet are temporarily unavailable. Retry when connected.")
                    }
                }
            }
        }
    }

    fun pauseOnlineListeners() {
        onlineVisible = false
        sessionListener?.remove()
        sessionListener = null
        matchListener?.remove()
        matchListener = null
        fleetReadJob?.cancel()
        fleetReadJob = null
        match = match?.copy(cached = true)
    }

    fun resumeOnlineListeners() {
        onlineVisible = true
        if (sessionListener == null && page !in listOf(Page.Loading, Page.Login)) {
            uid?.let { watchSession(it, generation) }
        }
        matchId?.takeIf { page == Page.Online }?.let(::watchMatch)
    }

    private fun watchSession(user: String, gen: Int) {
        if (!onlineVisible || sessionListener != null) return
        sessionListener = db.collection("onlineSessions").document(user)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (gen != generation || !onlineVisible) return@addSnapshotListener
                if (error != null) {
                    FirebaseDiagnostics.log("Firestore", "listenOnlineSession", "onlineSessions/{authenticatedUid}", error, authReady = auth.currentUser != null)
                    message = FirebaseDiagnostics.userMessage(error, "Could not restore online play. Tap Play online to reconnect.")
                    return@addSnapshotListener
                }
                if (snap == null || snap.metadata.isFromCache || snap.metadata.hasPendingWrites()) return@addSnapshotListener
                val id = snap.getString("matchId")
                when (snap.getString("state")) {
                    "matched" -> if (id != null && id != prefs.getString("dismissed_match_$user", null)) {
                        watchMatch(id)
                    }
                    "waiting" -> if (page == Page.Home || page == Page.Queue) {
                        viewModelScope.launch {
                            try {
                                val game = GameKind.fromId(snap.getString("game"))
                                val expiry = snap.getLong("expiresAt")
                                if (gen == generation && expiry != null &&
                                    expiry > estimatedServerTime() && page == Page.Home && !busy) startWaiting(expiry, game)
                            } catch (e: CancellationException) { throw e }
                            catch (error: Exception) {
                                FirebaseDiagnostics.log("Firestore", "restoreOnlineSearch", "onlineSessions/{authenticatedUid}", error, authReady = auth.currentUser != null)
                            }
                        }
                    }
                    else -> if (page == Page.Queue) {
                        waitingUntil = null
                        page = Page.Home
                    }
                }
            }
    }

    var referralOnboarding by mutableStateOf(false); private set
    var referralBusy by mutableStateOf(false); private set
    var referralMessage by mutableStateOf<String?>(null); private set

    fun offerReferralOnboarding() {
        val account = auth.currentUser ?: return
        val created = account.metadata?.creationTimestamp ?: return
        if (System.currentTimeMillis() - created in 0L until 86_400_000L &&
            !prefs.getBoolean("referral_onboarding_${account.uid}", false)) {
            referralMessage = null
            referralOnboarding = true
        }
    }

    fun dismissReferralOnboarding() {
        auth.currentUser?.uid?.let { prefs.edit { putBoolean("referral_onboarding_$it", true) } }
        referralOnboarding = false
    }

    fun applyReferral(code: String) {
        if (referralBusy) return
        val account = auth.currentUser?.uid ?: return
        referralBusy = true
        referralMessage = null
        viewModelScope.launch {
            try {
                referralCall("attachReferral", mapOf("code" to code))
                if (auth.currentUser?.uid == account) dismissReferralOnboarding()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                FirebaseDiagnostics.log("Functions", "attachReferral", "callable", error,
                    authReady = auth.currentUser != null, region = "asia-southeast1")
                if (auth.currentUser?.uid == account) referralMessage = referralError(error)
            } finally { referralBusy = false }
        }
    }

    fun retryAccount(){initAccount(auth.currentUser?.uid)}
    fun signOut(): Boolean {
        if (busy || page == Page.Queue || (page == Page.Online && (match == null || match?.status == "active"))) {
            return false
        }
        auth.signOut()
        initAccount(null)
        return true
    }
    fun go(target: Page){
        if(busy || page==Page.Queue || (page==Page.Online && match?.status=="active"))return
        if(target!=Page.History){historyListener?.remove();historyListener=null;historyJob?.cancel()}
        if(target!=Page.Practice)botJob?.cancel()
        if(target!=Page.Online){
            val previous = match
            if (previous != null && previous.status != "active") {
                uid?.let { prefs.edit { putString("dismissed_match_$it", previous.id) } }
            }
            matchListener?.remove();matchListener=null;matchId=null;match=null}
        if(target==Page.Practice) resetBot()
        page=target
        if(target==Page.History)listenHistory()
        if(target in listOf(Page.Streak, Page.Season, Page.Medals, Page.Missions)) refreshProgression()
        if(target==Page.Checkin || target==Page.Streak) onForeground()
    }
    private fun historyQuery(user: String) = db.collection("users").document(user)
        .collection("coinTransactions").orderBy("createdAt", Query.Direction.DESCENDING)

    private fun ledgerEntry(doc: DocumentSnapshot) = CoinEntry(
        doc.id, doc.getLong("amount") ?: 0, doc.getTimestamp("createdAt")?.toDate()?.time,
        doc.getString("type") ?: "online_win", GameKind.fromId(doc.getString("gameId")),
        doc.getLong("cycle")?.toInt()
    )

    fun listenHistory() {
        val user = uid ?: return
        historyLoading = true
        historyError = false
        history = emptyList()
        historyOlder = emptyList()
        historyHead = emptyList()
        historyTail = null
        historyMore = false
        historyListener?.remove()
        historyListener = historyQuery(user).limit(50).addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
            if (uid != user || page != Page.History || snap?.metadata?.hasPendingWrites() == true) return@addSnapshotListener
            historyLoading = false
            error?.let { FirebaseDiagnostics.log("Firestore", "listenCoinTransactions", "users/{authenticatedUid}/coinTransactions", it, authReady = auth.currentUser != null) }
            historyError = error != null || (snap?.metadata?.isFromCache == true && snap.isEmpty)
            if (historyError) {
                message = error?.let { FirebaseDiagnostics.userMessage(it, "Transaction history could not be loaded. Retry when connected.") }
                    ?: "No cached transaction history is available while offline."
                return@addSnapshotListener
            }
            if (snap == null) return@addSnapshotListener
            val next = snap.documents.map(::ledgerEntry)
            if (historyOlder.isNotEmpty() || historyJob?.isActive == true) historyOlder = (historyHead + historyOlder).distinctBy { it.id }
            historyHead = next
            history = (historyHead + historyOlder).distinctBy { it.id }
            if (historyOlder.isEmpty()) {
                historyTail = snap.documents.lastOrNull()
                historyMore = snap.size() == 50
            }
        }
    }

    fun loadOlderHistory() {
        val user = uid ?: return
        val cursor = historyTail ?: return
        if (historyLoading || !historyMore) return
        historyLoading = true
        historyJob = viewModelScope.launch {
            try {
                val page = historyQuery(user).startAfter(cursor).limit(50)
                    .get(com.google.firebase.firestore.Source.SERVER).await()
                if (uid == user && this@TurnixViewModel.page == Page.History) {
                    historyOlder = (historyOlder + page.documents.map(::ledgerEntry)).distinctBy { it.id }
                    history = (historyHead + historyOlder).distinctBy { it.id }
                    historyTail = page.documents.lastOrNull() ?: cursor
                    historyMore = page.size() == 50
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                FirebaseDiagnostics.log("Firestore", "loadOlderCoinTransactions", "users/{authenticatedUid}/coinTransactions", error, authReady = auth.currentUser != null)
                message = FirebaseDiagnostics.userMessage(error, "Could not load more transactions. Try again.")
            }
            finally { historyLoading = false }
        }
    }

    private fun action(block: suspend (String) -> Unit) {
        val user = uid ?: return
        if (busy) return
        val gen = generation
        busy = true
        message = null
        netJob = viewModelScope.launch {
            try {
                block(user)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (gen == generation) {
                    FirebaseDiagnostics.log("Firebase", "userAction", "authenticated-user-scope", e, authReady = auth.currentUser != null)
                    message = actionError(e)
                }
            }
            finally { if (gen == generation) busy = false }
        }
    }

    private fun actionError(error: Exception): String =
        when ((error as? FirebaseFirestoreException)?.code) {
            FirebaseFirestoreException.Code.UNAVAILABLE, FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Could not reach Turnix. Check your connection and try again."
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "The server rejected this action. The turn or search may have expired. Try again if the problem persists."
            FirebaseFirestoreException.Code.ABORTED ->
                "Another player updated the game. Try again."
            else -> FirebaseDiagnostics.userMessage(
                error,
                if (error is IllegalStateException) error.message ?: "The board has changed."
                else "Turnix could not complete the request. Try again."
            )
        }

    private fun startWaiting(expiry: Long, game: GameKind) {
        val previous = match
        if (previous != null && previous.status != "active") {
            uid?.let { prefs.edit { putString("dismissed_match_$it", previous.id) } }
        }
        botJob?.cancel()
        historyListener?.remove(); historyListener=null
        matchListener?.remove(); matchListener=null; matchId=null; match=null
        waitingUntil=expiry
        selectedGame=game
        page=Page.Queue
    }

    fun findMatch(game: GameKind = selectedGame) = action { user ->
        when (val result = repository.join(game)) {
            is SearchResult.Matched -> watchMatch(result.id)
            is SearchResult.Waiting -> if (page != Page.Online || match?.status?.let { it != "active" } == true) {
                startWaiting(result.expiresAt, result.game)
            }
            SearchResult.Idle -> Unit
        }
    }

    fun cancelSearch() = action { user ->
        when (val result = repository.cancel()) {
            is SearchResult.Matched -> watchMatch(result.id)
            else -> { waitingUntil=null; page=Page.Home }
        }
    }

    fun retryMatch() {
        val id = matchId ?: return
        matchListener?.remove()
        matchListener = null
        watchMatch(id)
    }

    private fun watchMatch(id: String) {
        if (matchId == id && matchListener != null) return
        botJob?.cancel()
        historyListener?.remove()
        historyListener = null
        val sameMatch = matchId == id
        matchListener?.remove()
        matchId = id
        if (!sameMatch) {
            acceptedMatchVersion = -1L
            match = null
            onlineFleetCells = emptySet()
            fleetPractice = FleetPractice()
        }
        page = Page.Online
        waitingUntil = null
        matchError = false
        if (!onlineVisible) return

        fun accept(data: Map<*, *>, cached: Boolean, service: String) {
            if (matchId != id || !onlineVisible) return
            val incoming = (data["version"] as? Number)?.toLong() ?: run {
                FirebaseDiagnostics.log(service, "decodeAuthoritativeMatch", "authoritativeMatches/{matchId}",
                    IllegalStateException("Match version is missing."), authReady = auth.currentUser != null)
                matchError = true
                message = "Match state could not be read. Reconnect and retry."
                return
            }
            if (incoming < acceptedMatchVersion || incoming == acceptedMatchVersion && match?.cached == cached) return
            val battle = readOnlineBattle(id, data, cached) ?: run {
                FirebaseDiagnostics.log(service, "decodeAuthoritativeMatch", "authoritativeMatches/{matchId}",
                    IllegalStateException("Match state schema is invalid."), authReady = auth.currentUser != null)
                matchError = true
                message = "Match state could not be read. Reconnect and retry."
                return
            }
            acceptedMatchVersion = incoming
            matchError = false
            match = battle
            selectedGame = battle.game
            val user = uid ?: return
            val side = if (user == battle.xUid) 0 else 1
            if (!cached && battle.fleet?.ready?.getOrNull(side) == true && onlineFleetCells.isEmpty() &&
                fleetReadJob?.isActive != true) {
                fleetReadJob = viewModelScope.launch {
                    try {
                        val cells = repository.fleetCells(id, user)
                        if (matchId == id && uid == user) onlineFleetCells = cells
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) {
                        FirebaseDiagnostics.log("Firestore", "readOwnFleet", "onlineFleets/{matchId}/players/{authenticatedUid}", error, authReady = auth.currentUser != null)
                        if (matchId == id && uid == user) {
                            matchError = true
                            message = FirebaseDiagnostics.userMessage(error, "Could not load your fleet. Reconnect to the match and retry.")
                        }
                    }
                }
            }
        }

        val firestore = db.collection("onlineMatches").document(id)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (matchId != id) return@addSnapshotListener
                if (error != null) {
                    FirebaseDiagnostics.log("Firestore", "listenOnlineMatch", "onlineMatches/{matchId}", error, authReady = auth.currentUser != null)
                    matchError = true
                    match = match?.copy(cached = true)
                    message = FirebaseDiagnostics.userMessage(error, "Match unavailable. Reconnect to continue.")
                } else if (snap != null) {
                    snap.data?.let { accept(it, snap.metadata.isFromCache, "Firestore") }
                }
            }
        val live = com.google.firebase.database.FirebaseDatabase.getInstance()
            .getReference("authoritativeMatches").child(id)
        val listener = object : com.google.firebase.database.ValueEventListener {
            override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                // RTDB does not identify cached snapshots. Firestore confirms connectivity.
                val cached = match?.cached != false
                (snapshot.value as? Map<*, *>)?.let { accept(it, cached, "RealtimeDatabase") }
            }
            override fun onCancelled(error: com.google.firebase.database.DatabaseError) {
                // Firestore remains subscribed if the mirror cannot be read.
                FirebaseDiagnostics.log("RealtimeDatabase", "listenAuthoritativeMatch", "authoritativeMatches/{matchId}", error, authReady = auth.currentUser != null)
            }
        }
        live.addValueEventListener(listener)
        matchListener = ListenerRegistration {
            firestore.remove()
            live.removeEventListener(listener)
        }
    }
    fun move(index:Int){
        val m=match?:return
        if(m.cached||m.status!="active"||m.turnUid!=uid||(m.game == GameKind.TicTacToe && m.board.getOrNull(index)!=""))return
        action { repository.move(m.id, index, m.revision) }
    }
    fun leave(timeout:Boolean=false) {
        val id=matchId?:return
        action { repository.leave(id, timeout) }
    }
    fun resetBot() {
        botJob?.cancel()
        botBoard=List(9){""}
        botThinking=false
        when (selectedGame) {
            GameKind.TicTacToe -> Unit
            GameKind.Battleship -> fleetPractice = FleetPractice()
            else -> arenaPractice = Arena.initial(selectedGame)
        }
    }
    fun botMove(index:Int){
        if(page!=Page.Practice||botThinking||TicTacToe.done(botBoard)||botBoard.getOrNull(index)!="")return
        botBoard=botBoard.toMutableList().apply { this[index]="X" }
        if(TicTacToe.done(botBoard))return
        botThinking=true
        botJob=viewModelScope.launch {
            delay(550)
            if(page==Page.Practice){
                TicTacToe.mediumMove(botBoard)?.let { i -> botBoard=botBoard.toMutableList().apply{this[i]="O"} }
                botThinking=false
            }
        }
    }
    fun selectGame(game: GameKind) {
        if (busy) return
        selectedGame = game
        go(Page.GameSelection)
    }

    fun arenaMove(action: Int) {
        val game = selectedGame
        if (page != Page.Practice || botThinking || action !in Arena.legal(game, arenaPractice)) return
        arenaPractice = Arena.play(game, arenaPractice, action)
        if (arenaPractice.ended) return
        botThinking = true
        botJob = viewModelScope.launch {
            delay(520)
            if (page == Page.Practice && selectedGame == game) {
                Arena.bot(game, arenaPractice)?.let { arenaPractice = Arena.play(game, arenaPractice, it) }
                botThinking = false
            }
        }
    }

    fun placeFleet(cell: Int) { fleetPractice = fleetPractice.place(cell) }
    fun clearFleet() { if (fleetPractice.enemy == null) fleetPractice = FleetPractice() }
    fun confirmFleet() { fleetPractice = fleetPractice.confirm() }
    fun fleetShot(cell: Int) {
        if (page != Page.Practice || botThinking || fleetPractice.enemy == null ||
            fleetPractice.winner != 0 || cell in fleetPractice.shots) return
        fleetPractice = fleetPractice.fire(cell)
        if (fleetPractice.winner != 0) return
        botThinking = true
        botJob = viewModelScope.launch {
            delay(650)
            if (page == Page.Practice && selectedGame == GameKind.Battleship) {
                fleetPractice = fleetPractice.computerFire()
                botThinking = false
            }
        }
    }

    fun confirmOnlineFleet() {
        val state = match ?: return
        action { user -> repository.placeFleet(state.id,fleetPractice.fleet) }
    }

    fun shootOnlineFleet(cell: Int) {
        val state = match ?: return
        if (state.cached || state.status != "active" || state.turnUid != uid) return
        action { repository.move(state.id, cell, state.revision) }
    }

    fun claimDailyCheckIn() = syncCheckin(claim = true)
    fun retryDailyStatus() = syncCheckin(claim = false)
    fun onForeground() {
        if (checkinReady && TurnixCalendar.date(estimatedServerTime()) == today) return
        checkinReady = false
        syncCheckin(claim = false)
    }

    private fun syncCheckin(claim: Boolean) {
        val user = uid ?: return
        val gen = generation
        if (checkinBusy || page == Page.Loading || !onlineVisible) return
        checkinBusy = true
        checkinError = false
        checkinJob = viewModelScope.launch {
            try {
                val result = progression.dailyCheckIn(claim)
                if (gen != generation) return@launch
                fun number(key: String) = (result[key] as Number).toLong()
                lastClockTime = number("serverTime")
                lastClockElapsed = android.os.SystemClock.elapsedRealtime()
                today = java.time.LocalDate.ofEpochDay(number("today"))
                checkin = Checkin(number("day"), number("streak").toInt(), number("longest").toInt())
                loginStreak = number("loginStreak").toInt()
                longestLoginStreak = number("longestLoginStreak").toInt()
                checkinReady = true
                if (result["awarded"] == true) rewardedCheckinDay = today.toEpochDay()
                prefs.edit {
                    putInt("daily_boot_$user", bootCount)
                    putLong("daily_time_$user", lastClockTime)
                    putLong("daily_elapsed_$user", lastClockElapsed)
                }
                if (currentSeason?.id != TurnixCalendar.season(today)) {
                    try { currentSeason = progression.currentSeason(user, today) }
                    catch (error: CancellationException) { throw error }
                    catch (error: Exception) {
                        FirebaseDiagnostics.log("Firestore", "readCurrentSeason", "users/{authenticatedUid}/seasons/{seasonId}", error, authReady = auth.currentUser != null)
                    }
                }
                if (page in listOf(Page.Missions, Page.Season, Page.Medals, Page.Streak)) refreshProgression()
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (gen == generation) {
                    FirebaseDiagnostics.log("Functions", if (claim) "claimDailyCheckIn" else "getDailyCheckIn", "callable", error, authReady = auth.currentUser != null, region = "asia-southeast1")
                    checkinError = true
                    message = FirebaseDiagnostics.userMessage(error, "Daily check-in data could not be loaded. Check your connection and retry.")
                }
            }
            finally { if (gen == generation) checkinBusy = false }
        }
    }

    fun selectMissionScope(scope: MissionScope) {
        missionScope = scope
        missionBoard = missionCache[TurnixCalendar.window(today,scope).id]
        refreshProgression()
    }

    fun refreshProgression() {
        val user = uid ?: return
        val target = page
        progressionJob?.cancel()
        progressionBusy = true
        progressionError = false
        progressionJob = viewModelScope.launch {
            try {
                if (lastClockTime == 0L) today = TurnixCalendar.date(progression.serverNow(user))
                when (target) {
                    Page.Streak -> streakDays = progression.streakDays(user,today.toEpochDay())
                    Page.Season, Page.Medals -> {
                        seasons = progression.seasons(user,today)
                        val id = TurnixCalendar.season(today)
                        currentSeason = seasons.firstOrNull { it.id == id } ?: SeasonXp(id,0)
                    }
                    Page.Missions -> {
                        val board = progression.missions(user,TurnixCalendar.window(today,missionScope),today)
                        missionCache[board.window.id] = board
                        missionBoard = board
                        currentSeason = board.season
                    }
                    else -> Unit
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                FirebaseDiagnostics.log("Firebase", "loadProgression:${target.name}", "users/{authenticatedUid}/progression", error, authReady = auth.currentUser != null)
                progressionError = true
                message = FirebaseDiagnostics.userMessage(error, "Progression data could not be loaded. Check your connection and retry.")
            }
            finally { progressionBusy = false }
        }
    }

    fun claimMission(mission: Mission) {
        val board = missionBoard ?: return
        if (progressionBusy || mission.claimed || mission.count < mission.target) return
        val user = uid ?: return
        progressionBusy = true
        progressionError = false
        progressionJob = viewModelScope.launch {
            try {
                val result = progression.claim(board.window, mission)
                if (result.awarded) {
                    missionReward = mission
                    missionGrant = result
                    result.season?.let { currentSeason = it }
                    val updated = board.copy(missions = board.missions.map {
                        if (it.index == mission.index) it.copy(claimed = true) else it
                    }, season = result.season ?: board.season)
                    missionCache[board.window.id] = updated
                    missionBoard = updated
                    if (page == Page.Missions) page = Page.MissionReward
                } else {
                    val updated = progression.missions(user, TurnixCalendar.window(today, board.window.scope),today)
                    missionBoard = updated
                    currentSeason = updated.season
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                FirebaseDiagnostics.log("Functions", "claimMissionReward", "callable", error, authReady = auth.currentUser != null, region = "asia-southeast1")
                progressionError = true
                message = FirebaseDiagnostics.userMessage(error, "Mission reward could not be confirmed. Retry in a moment.")
            }
            finally { progressionBusy = false }
        }
    }

    override fun onCleared() {
        auth.removeAuthStateListener(authListener)
        stopListeners()
    }
}
