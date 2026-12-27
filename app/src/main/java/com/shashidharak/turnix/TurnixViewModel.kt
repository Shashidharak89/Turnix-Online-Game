package com.shashidharak.turnix

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

enum class Page { Login, Loading, Home, GameSelection, Queue, Online, Practice, Coins, History, Profile, Settings, Privacy, About, Checkin, Streak, Missions, Season, Medals, Calendar, MissionReward }

class TurnixViewModel(app: Application): AndroidViewModel(app) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val repository = TurnixRepository(db, ::estimatedServerTime)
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
    var missionReward by mutableStateOf<Mission?>(null); private set
    var battleClaimed by mutableStateOf(false); private set
    private var checkinJob: Job? = null
    private var progressionJob: Job? = null
    private var lastClockDeviceDay: java.time.LocalDate? = null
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
    private var matchListener: ListenerRegistration? = null
    private var historyListener: ListenerRegistration? = null
    private var matchId: String? = null
    private var botJob: Job? = null
    private var initJob: Job? = null
    private var netJob: Job? = null
    private var generation = 0
    private val authListener = FirebaseAuth.AuthStateListener { a ->
        val newUid = a.currentUser?.uid
        if (newUid != uid || page == Page.Loading) initAccount(newUid)
    }
    init { auth.addAuthStateListener(authListener) }
    fun showMessage(s: String) { message=s }
    fun clearMessage() { message=null }
    fun setVibration(value: Boolean) { haptics=value; prefs.edit().putBoolean("haptics",value).apply() }
    fun setAnimations(value: Boolean) { animationsEnabled=value; prefs.edit().putBoolean("animations",value).apply() }
    private fun stopListeners() {
        profileListener?.remove();sessionListener?.remove();matchListener?.remove();historyListener?.remove()
        profileListener=null;sessionListener=null;matchListener=null;historyListener=null
        botJob?.cancel(); historyJob?.cancel(); matchId=null
    }
    private fun initAccount(user: String?) {
        generation++
        val gen=generation
        initJob?.cancel(); netJob?.cancel(); checkinJob?.cancel(); progressionJob?.cancel()
        stopListeners(); uid=user; busy=false
        checkin=Checkin(); checkinBusy=false; checkinError=false; progressionBusy=false; progressionError=false
        lastClockDeviceDay=null; lastClockTime=0; seasons=emptyList(); missionBoard=null; missionReward=null
        streakDays=emptySet(); battleClaimed=false; currentSeason=null; selectedGame=GameKind.TicTacToe
        profile=Profile(); history=emptyList(); historyLoading=false; match=null; waitingUntil=null; message=null
        accountError=false; historyError=false; matchError=false; profileCached=false
        page=if(user==null) Page.Login else Page.Loading
        if(user==null)return
        initJob=viewModelScope.launch {
            try {
                val account = auth.currentUser ?: return@launch
                try {
                    repository.ensureProfile(account)
                } catch (error: FirebaseFirestoreException) {
                    if (error.code != FirebaseFirestoreException.Code.UNAVAILABLE) throw error
                    val cached = db.collection("users").document(user)
                        .get(com.google.firebase.firestore.Source.CACHE).await()
                    if (!cached.exists()) throw error
                }
                if(gen!=generation)return@launch
                profileListener = db.collection("users").document(user)
                    .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                        if (gen != generation) return@addSnapshotListener
                        if (error != null || snap?.exists() != true) {
                            if (snap?.metadata?.isFromCache == true) return@addSnapshotListener
                            accountError = true
                            profileCached = true
                            message = "Profile unavailable. Check your connection and retry."
                            return@addSnapshotListener
                        }
                        if (snap.metadata.hasPendingWrites()) return@addSnapshotListener
                        profile = Profile(
                            snap.getString("displayName").orEmpty(),
                            snap.getString("email").orEmpty(),
                            snap.getString("role").orEmpty(),
                            snap.getLong("coins") ?: 0, snap.getString("photoUrl").orEmpty()
                        )
                        checkin = Checkin.read(snap)
                        val reconnected = profileCached && !snap.metadata.isFromCache
                        profileCached = snap.metadata.isFromCache
                        if (page == Page.Loading) {
                            page = Page.Home
                            watchSession(user, gen)
                        }
                        if (reconnected || (!profileCached && lastClockTime == 0L && !checkinError)) onForeground()
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    accountError = true
                    message = actionError(e)
                }
            }
        }
    }

    private fun watchSession(user: String, gen: Int) {
        sessionListener = db.collection("sessions").document(user)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (gen != generation) return@addSnapshotListener
                if (error != null) {
                    message = "Could not restore online play. Tap Play online to reconnect."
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
                                val game = GameKind.fromId(snap.getString("gameId"))
                                val expiry = repository.searchExpiry(user, game)
                                if (gen == generation && expiry != null &&
                                    expiry > estimatedServerTime() && page == Page.Home && !busy) startWaiting(expiry, game)
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { /* Joining again rechecks the server queue. */ }
                        }
                    }
                    else -> if (page == Page.Queue) {
                        waitingUntil = null
                        page = Page.Home
                    }
                }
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
                uid?.let { prefs.edit().putString("dismissed_match_$it", previous.id).apply() }
            }
            matchListener?.remove();matchListener=null;matchId=null;match=null}
        if(target==Page.Practice) resetBot()
        page=target
        if(target==Page.History)listenHistory()
        if(target in listOf(Page.Streak, Page.Season, Page.Medals, Page.Missions)) refreshProgression()
        if(target==Page.Checkin) onForeground()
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
            historyError = error != null || (snap?.metadata?.isFromCache == true && snap.isEmpty)
            if (historyError || snap == null) return@addSnapshotListener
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
            catch (_: Exception) { message = "Could not load more transactions. Try again." }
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
            catch (e: Exception) { if (gen == generation) message = actionError(e) }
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
            else -> if (error is IllegalStateException) error.message ?: "The board has changed."
                else "Turnix could not complete the request. Try again."
        }

    private fun startWaiting(expiry: Long, game: GameKind) {
        val previous = match
        if (previous != null && previous.status != "active") {
            uid?.let { prefs.edit().putString("dismissed_match_$it", previous.id).apply() }
        }
        botJob?.cancel()
        historyListener?.remove(); historyListener=null
        matchListener?.remove(); matchListener=null; matchId=null; match=null
        waitingUntil=expiry
        selectedGame=game
        page=Page.Queue
    }

    fun findMatch(game: GameKind = selectedGame) = action { user ->
        when (val result = repository.join(user, game)) {
            is SearchResult.Matched -> watchMatch(result.id)
            is SearchResult.Waiting -> if (page != Page.Online || match?.status?.let { it != "active" } == true) {
                startWaiting(result.expiresAt, result.game)
            }
            SearchResult.Idle -> Unit
        }
    }

    fun cancelSearch() = action { user ->
        when (val result = repository.cancel(user)) {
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

    @Suppress("UNCHECKED_CAST")
    private fun watchMatch(id:String){
        if(matchId==id && matchListener!=null)return
        botJob?.cancel(); historyListener?.remove();historyListener=null
        matchListener?.remove();matchId=id;match=null;page=Page.Online;waitingUntil=null;matchError=false
        battleClaimed=false
        onlineFleetCells=emptySet()
        fleetPractice=FleetPractice()
        matchListener=db.collection("matches").document(id).addSnapshotListener(MetadataChanges.INCLUDE) { snap,e ->
            if(matchId!=id)return@addSnapshotListener
            if (snap?.metadata?.hasPendingWrites() == true) return@addSnapshotListener
            if (snap?.metadata?.isFromCache == true && match == null) return@addSnapshotListener
            if(e!=null||snap?.exists()!=true){
                matchError=true;match=null
                message="Match unavailable. Reconnect or return home."
                return@addSnapshotListener
            }
            matchError=false
            val game = GameKind.fromId(snap.getString("gameId"))
            val board = if (game == GameKind.TicTacToe) TurnixRepository.readBoard(snap.get("board")) else emptyList()
            if (game == GameKind.TicTacToe && board.size != 9) return@addSnapshotListener
            val fleet = if (game == GameKind.Battleship) TurnixRepository.readFleet(snap) else null
            val arena = if (game == GameKind.TicTacToe || fleet != null) null else TurnixRepository.readArena(snap)
            val deadline = if (fleet?.phase == "setup")
                snap.getTimestamp("setupAt")?.toDate()?.time?.plus(60_000)
                else snap.getTimestamp("updatedAt")?.toDate()?.time?.plus(10_000)
            val user = uid
            if (fleet != null && user != null && onlineFleetCells.isEmpty()
                && fleet.ready.getOrNull(if (user == snap.getString("xUid")) 0 else 1) == true) {
                viewModelScope.launch {
                    try {
                        val cells = repository.fleetCells(id,user)
                        if (matchId == id && uid == user) onlineFleetCells = cells
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* The shared board can still be played. */ }
                }
            }
            selectedGame = game
            val revision = snap.getLong("revision") ?: 0
            val winner = snap.getString("winnerUid")
            val lastActor = snap.getString(if (revision % 2 == 1L) "xUid" else "oUid")
            if (user != null && winner == user && game != GameKind.TicTacToe &&
                (game == GameKind.Battleship || lastActor != user) && !snap.metadata.isFromCache) {
                viewModelScope.launch {
                    try {
                        val paid = repository.battleClaimed(user,id)
                        if (matchId == id && uid == user && paid) battleClaimed = true
                    } catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* Claim is safe to retry. */ }
                }
            }
            match=Battle(id,board,snap.getString("xUid")?:"",snap.getString("oUid")?:"",
                (snap.get("names") as? Map<String,String>).orEmpty(),snap.getString("turnUid"),snap.getString("status")?:"active",
                snap.getString("winnerUid"),if (arena == null) TicTacToe.winningLine(board) else arena.line,
                (snap.getLong("revision")?:0).toInt(),deadline,snap.metadata.isFromCache, game, arena, fleet)
        }
    }
    fun move(index:Int){
        val m=match?:return
        if(m.cached||m.status!="active"||m.turnUid!=uid||(m.game == GameKind.TicTacToe && m.board.getOrNull(index)!=""))return
        action { repository.move(it, m.id, index, m.revision) }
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
        action { user -> repository.placeFleet(state.id,user,fleetPractice.fleet) }
    }

    fun shootOnlineFleet(cell: Int) {
        val state = match ?: return
        action { user -> repository.fleetShot(state.id,user,cell,state.revision) }
    }

    fun resolveOnlineFleet() {
        val state = match ?: return
        action { user -> repository.resolveFleet(state.id,user,state.revision) }
    }

    fun claimBattle() {
        val current = match ?: return
        action { user ->
            repository.claimBattle(user,current.id,current.game)
            battleClaimed = true
        }
    }

    fun onForeground(force: Boolean = false) {
        val user = uid ?: return
        val deviceDay = TurnixCalendar.date(System.currentTimeMillis())
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val estimated = TurnixCalendar.date(if (lastClockTime == 0L) System.currentTimeMillis()
            else lastClockTime + elapsed - lastClockElapsed)
        if (checkinBusy || page == Page.Loading ||
            (!force && lastClockDeviceDay == deviceDay && estimated == today &&
                checkin.day == today.toEpochDay())) return
        checkinBusy = true
        checkinError = false
        checkinJob = viewModelScope.launch {
            try {
                val now = progression.serverNow(user)
                lastClockTime = now
                lastClockElapsed = android.os.SystemClock.elapsedRealtime()
                lastClockDeviceDay = deviceDay
                today = TurnixCalendar.date(now)
                progression.checkIn(user,today.toEpochDay())
                if (currentSeason?.id != TurnixCalendar.season(today)) {
                    try { currentSeason = progression.currentSeason(user,today) }
                    catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* Season pages retry their own load. */ }
                }
                if (page in listOf(Page.Missions, Page.Season, Page.Medals, Page.Streak)) refreshProgression()
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { checkinError = true }
            finally { checkinBusy = false }
        }
    }

    fun selectMissionScope(scope: MissionScope) {
        missionScope = scope
        missionBoard = null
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
                        seasons = progression.seasons(user)
                        val id = TurnixCalendar.season(today)
                        currentSeason = seasons.firstOrNull { it.id == id } ?: SeasonXp(id,0)
                    }
                    Page.Missions -> {
                        val board = progression.missions(user,TurnixCalendar.window(today,missionScope))
                        missionBoard = board
                        currentSeason = board.season
                    }
                    else -> Unit
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { progressionError = true }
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
                if (progression.claim(user, board.window, mission)) {
                    missionReward = mission
                    if (page == Page.Missions) page = Page.MissionReward
                    try { currentSeason = progression.currentSeason(user,today) }
                    catch (error: CancellationException) { throw error }
                    catch (_: Exception) { /* The verified reward can still be shown. */ }
                } else {
                    val updated = progression.missions(user, board.window)
                    missionBoard = updated
                    currentSeason = updated.season
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { progressionError = true }
            finally { progressionBusy = false }
        }
    }

    override fun onCleared() {
        auth.removeAuthStateListener(authListener)
        stopListeners()
    }
}
