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
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

enum class Page { Referrals, Leaderboard, Friends, Challenges, PrivateRoom, Notifications, Login, Loading, Home, GameSelection, Queue, Online, Practice, Coins, History, Profile, Settings, Privacy, About, Checkin, Streak, Missions, Season, Medals, Calendar, MissionReward }

class TurnixViewModel(app: Application): AndroidViewModel(app) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val repository = TurnixRepository(db)
    private val progression = ProgressionRepository(db)
    private val socialRepository = SocialRepository(db)
    var selectedGame by mutableStateOf(GameKind.TicTacToe); private set
    var arenaPractice by mutableStateOf(Arena.initial(GameKind.NumberDuel)); private set
    var onlineFleetCells by mutableStateOf<Set<Int>>(emptySet()); private set
    var fleetPractice by mutableStateOf(FleetPractice()); private set
    var checkin by mutableStateOf(Checkin()); private set
    var today by mutableStateOf(TurnixCalendar.date(System.currentTimeMillis())); private set
    var checkinBusy by mutableStateOf(false); private set
    var checkinError by mutableStateOf(false); private set
    var checkinMessage by mutableStateOf<String?>(null); private set
    var progressionBusy by mutableStateOf(false); private set
    var progressionError by mutableStateOf(false); private set
    var progressionMessage by mutableStateOf<String?>(null); private set
    var streakDays by mutableStateOf<Set<Long>>(emptySet()); private set
    var seasons by mutableStateOf<List<SeasonXp>>(emptyList()); private set
    var currentSeason by mutableStateOf<SeasonXp?>(null); private set
    var missionScope by mutableStateOf(MissionScope.Daily); private set
    var missionBoard by mutableStateOf<MissionBoard?>(null); private set
    var missionGrant by mutableStateOf<MissionGrant?>(null); private set
    private val missionCache = mutableMapOf<String, MissionBoard>()
    var missionReward by mutableStateOf<Mission?>(null); private set
    private var checkinJob: Job? = null
    private val checkinAutomaticBackoff = BoundedBackoff()
    private var progressionJob: Job? = null
    private val bootCount = android.provider.Settings.Global.getInt(
        app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    var checkinReady by mutableStateOf(false); private set
    var checkinUiState by mutableStateOf<DailyCheckInUiState>(DailyCheckInUiState.Loading); private set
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
    private var historyTimeoutJob: Job? = null
    private var historyServerSynced = false
    var historyLoading by mutableStateOf(false); private set
    var historyUiState by mutableStateOf<HistoryUiState>(HistoryUiState.Loading); private set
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
    private var socialUnreadListener: ListenerRegistration? = null
    private var challengeInboxListener: ListenerRegistration? = null
    private var privateRoomListener: ListenerRegistration? = null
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
    private var socialJob: Job? = null
    private var socialGeneration = 0
    private var profileInitializationFinished = false
    private var authResolutionJob: Job? = null
    var publicPlayerId by mutableStateOf<String?>(null); private set
    var friendRows by mutableStateOf<List<SocialCard>>(emptyList()); private set
    var friendHasMore by mutableStateOf(false); private set
    private var friendCursorMillis:Long?=null
    private var friendCursorId:String?=null
    var friendRequests by mutableStateOf<List<FriendRequestRow>>(emptyList()); private set
    var friendSearch by mutableStateOf(""); private set
    var friendSearchResult by mutableStateOf<SocialCard?>(null); private set
    var socialLoading by mutableStateOf(false); private set
    var socialError by mutableStateOf(false); private set
    var socialMessage by mutableStateOf<String?>(null); private set
    var roomCode by mutableStateOf(""); private set
    var roomInput by mutableStateOf(""); private set
    var roomState by mutableStateOf<RoomSnapshot?>(null); private set
    var roomError by mutableStateOf(false); private set
    var challengeInvites by mutableStateOf<List<ChallengeInvite>>(emptyList()); private set
    var sentChallengeInvites by mutableStateOf<List<ChallengeInvite>>(emptyList()); private set
    var notifications by mutableStateOf<List<SocialNotification>>(emptyList()); private set
    var notificationsHasMore by mutableStateOf(false); private set
    private var notificationsCursorMillis:Long?=null
    private var notificationsCursorId:String?=null
    var announcements by mutableStateOf<List<Announcement>>(emptyList()); private set
    var notificationUnread by mutableIntStateOf(0); private set
    var notificationPushEnabled by mutableStateOf(prefs.getBoolean("notificationPush",false)); private set
    var rematchWaitingForRival by mutableStateOf(false); private set
    private var netJob: Job? = null
    private var generation = 0
    private val startupAuth = StartupAuthenticationReducer()
    private var startupStartedAt = android.os.SystemClock.elapsedRealtime()
    internal var startupState by mutableStateOf(AccountStartupState.ResolvingAuthentication)
        private set
    private val authListener = FirebaseAuth.AuthStateListener { a ->
        val newUid = a.currentUser?.uid
        authResolutionJob?.cancel()
        val changed = startupAuth.resolve(newUid)
        startupState = startupAuth.state
        if (changed) {
            TurnixStartupLog.phase("authentication", android.os.SystemClock.elapsedRealtime() - startupStartedAt,
                if (newUid == null) "signed_out" else "resolved")
            initAccount(newUid)
        }
    }
    init {
        auth.addAuthStateListener(authListener)
        if (startupState == AccountStartupState.ResolvingAuthentication) startAuthenticationDeadline()
    }
    private fun startAuthenticationDeadline() {
        authResolutionJob?.cancel()
        authResolutionJob = viewModelScope.launch {
            delay(18_000)
            if (startupState == AccountStartupState.ResolvingAuthentication) {
                startupAuth.recoverableError()
                startupState = startupAuth.state
                accountError = true
                message = "Turnix could not resolve your sign-in state. Retry or sign out."
                TurnixStartupLog.phase("authentication", android.os.SystemClock.elapsedRealtime() - startupStartedAt,
                    "error", "TIMEOUT")
            }
        }
    }
    fun showMessage(s: String) { message=s }
    fun clearMessage() { message=null }
    fun setVibration(value: Boolean) { haptics=value; prefs.edit { putBoolean("haptics",value) } }
    fun setAnimations(value: Boolean) { animationsEnabled=value; prefs.edit { putBoolean("animations",value) } }
    private fun stopListeners() {
        profileListener?.remove();sessionListener?.remove();matchListener?.remove();historyListener?.remove()
        socialUnreadListener?.remove();challengeInboxListener?.remove();privateRoomListener?.remove()
        profileListener=null;sessionListener=null;matchListener=null;historyListener=null
        socialUnreadListener=null;challengeInboxListener=null;privateRoomListener=null
        botJob?.cancel(); historyJob?.cancel(); fleetReadJob?.cancel(); matchId=null
    }

    private fun watchSocialUnread(user:String,gen:Int) {
        if(socialUnreadListener!=null||uid!=user)return
        viewModelScope.launch {
            runCatching { socialRepository.publicPlayer() }.onSuccess { card ->
                if(gen==generation&&uid==user)publicPlayerId=card?.playerId
            }
        }
        socialUnreadListener=socialRepository.listenUnread(user) { count ->
            if(gen==generation&&uid==user)notificationUnread=count
        }
        if(notificationPushEnabled) syncFcmToken(user,gen)
    }

    private fun syncFcmToken(user:String,gen:Int) {
        viewModelScope.launch {
            try {
                val token=withOperationDeadline(8_000, "FCM token") { FirebaseMessaging.getInstance().token.await() }
                if(gen==generation&&uid==user&&token.isNotBlank())socialRepository.registerToken(token)
            } catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){FirebaseDiagnostics.log("FCM","registerToken","notificationTokens/{authenticatedUid}",error,
                authReady=auth.currentUser!=null,region="asia-southeast1")}
        }
    }

    fun refreshSocial() {
        val user=uid?:return;val gen=generation
        socialJob?.cancel();socialLoading=true;socialError=false;socialMessage=null
        socialJob=viewModelScope.launch {
            try {
                val card=socialRepository.publicPlayer()
                val friends=socialRepository.friends()
                val requests=socialRepository.requests()
                if(gen==generation&&uid==user){publicPlayerId=card?.playerId;friendRows=friends.cards;friendHasMore=friends.hasMore
                    friendCursorMillis=friends.cursorMillis;friendCursorId=friends.cursorId;friendRequests=requests}
            } catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Friends could not be loaded. Retry when connected.")
                FirebaseDiagnostics.log("Functions","loadFriends","social",error,authReady=auth.currentUser!=null,region="asia-southeast1")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }

    fun onFriendSearchChanged(value:String){friendSearch=value.uppercase().filter{it.uppercaseChar() in '0'..'9' || it.uppercaseChar() in 'A'..'F'}.take(10);friendSearchResult=null}
    fun searchFriend() {
        val user=uid?:return;val gen=generation;val query=friendSearch
        if(query.length!=10){socialMessage="Enter the complete 10-character player ID.";return}
        socialLoading=true;socialError=false;socialMessage=null
        viewModelScope.launch {
            try { val result=socialRepository.search(query);if(gen==generation&&uid==user){friendSearchResult=result
                if(result==null)socialMessage="Player ID not found."} }
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Player search failed. Retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }

    private fun runSocial(messageOnSuccess:String?=null,refreshFriends:Boolean=true,block:suspend()->Unit) {
        val user=uid?:return;val gen=generation
        socialJob?.cancel();socialLoading=true;socialError=false;socialMessage=null
        socialJob=viewModelScope.launch {
            try {
                block()
                if(gen==generation&&uid==user){
                    socialMessage=messageOnSuccess
                    if(refreshFriends) {
                        val card=socialRepository.publicPlayer()
                        val friends=socialRepository.friends()
                        val requests=socialRepository.requests()
                        if(gen==generation&&uid==user){publicPlayerId=card?.playerId;friendRows=friends.cards;friendHasMore=friends.hasMore
                            friendCursorMillis=friends.cursorMillis;friendCursorId=friends.cursorId;friendRequests=requests}
                    }
                }
            }
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Turnix could not complete that request. Retry.")
                FirebaseDiagnostics.log("Functions","socialAction","social",error,authReady=auth.currentUser!=null,region="asia-southeast1")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    fun loadMoreFriends(){
        val before=friendCursorMillis?:return;val beforeId=friendCursorId?:return
        if(!friendHasMore||socialLoading)return
        val user=uid?:return;val gen=generation;socialLoading=true;socialError=false
        viewModelScope.launch {
            try {
                val next=socialRepository.friends(before,beforeId)
                if(gen==generation&&uid==user){friendRows=friendRows+next.cards;friendHasMore=next.hasMore
                    friendCursorMillis=next.cursorMillis;friendCursorId=next.cursorId}
            } catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"More friends could not be loaded. Retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    fun sendFriendRequest(card:SocialCard)=runSocial("Friend request sent."){socialRepository.sendFriend(card.playerId)}
    fun respondFriendRequest(request:FriendRequestRow,accept:Boolean)=runSocial(if(accept)"Friend request accepted." else "Friend request rejected."){
        if(request.outgoing){socialRepository.cancelFriend(request.id)}else socialRepository.respondFriend(request.id,accept)
    }
    fun removeFriend(card:SocialCard)=runSocial("Friend removed."){socialRepository.removeFriend(card.playerId)}
    fun blockPlayer(card:SocialCard)=runSocial("Player blocked."){socialRepository.block(card.playerId)}
    fun challengeFriend(card:SocialCard,game:GameKind)=runSocial("Challenge sent."){socialRepository.challenge(card.playerId,game)}

    fun onRoomInputChanged(value:String){roomInput=value.uppercase().filter{it.isLetterOrDigit()}.take(6)}
    fun createRoom(game:GameKind) {
        val user=uid?:return;val gen=generation
        socialLoading=true;roomError=false;socialMessage=null
        viewModelScope.launch {
            try {val code=socialRepository.createRoom(game);if(gen==generation&&uid==user){selectedGame=game;roomCode=code;roomInput=code;watchPrivateRoom(code);page=Page.PrivateRoom}}
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){roomError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Room could not be created. Retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    fun joinRoom() {
        val user=uid?:return;val gen=generation;val code=roomInput
        if(code.length!=6){socialMessage="Enter a six-character room code.";return}
        socialLoading=true;roomError=false;socialMessage=null
        viewModelScope.launch {
            try {socialRepository.joinRoom(code);if(gen==generation&&uid==user){roomCode=code;watchPrivateRoom(code);page=Page.PrivateRoom}}
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){roomError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Room could not be joined. Check the code and retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    private fun watchPrivateRoom(code:String) {
        privateRoomListener?.remove();roomState=null;roomError=false
        val gen=generation;val user=uid?:return
        privateRoomListener=socialRepository.listenRoom(code){room,error->
            if(gen!=generation||uid!=user||roomCode!=code)return@listenRoom
            if(error!=null){roomError=true;FirebaseDiagnostics.log("Firestore","listenPrivateRoom","privateRooms/{roomCode}",error,
                authReady=auth.currentUser!=null);socialMessage=FirebaseDiagnostics.userMessage(error,"Room connection was interrupted. Retry.");return@listenRoom}
            if(room==null){roomError=true;socialMessage="This room has expired or is no longer available.";return@listenRoom}
            roomState=room
            if(room.status=="active"&&room.matchId!=null)watchMatch(room.matchId)
        }
    }
    fun setRoomReady(){val code=roomCode;if(code.isBlank())return
        runSocial(refreshFriends=false,block={val result=socialRepository.readyRoom(code);if(result["matchId"] is String)watchMatch(result["matchId"] as String)})}

    private fun watchChallengeInbox(user:String) {
        challengeInboxListener?.remove();val gen=generation
        challengeInboxListener=socialRepository.listenChallenges(user){items,error->
            if(gen!=generation||uid!=user)return@listenChallenges
            challengeInvites=items
            if(error!=null){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Challenges could not be loaded. Retry.")}
        }
    }
    fun refreshChallengeInvites(){
        val user=uid?:return;val gen=generation
        socialLoading=true;socialError=false
        watchChallengeInbox(user)
        viewModelScope.launch { runCatching { socialRepository.sentChallenges() }.onSuccess { rows ->
            if(gen==generation&&uid==user)sentChallengeInvites=rows
        }.onFailure { error ->
            if(gen==generation&&uid==user){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Sent challenges could not be loaded.")}
        };if(gen==generation)socialLoading=false }
    }
    fun openSocialMatch(id:String){watchMatch(id)}
    fun respondChallenge(invite:ChallengeInvite,accept:Boolean) {
        val user=uid?:return;val gen=generation
        runSocial(if(accept)"Challenge accepted." else "Challenge declined.",refreshFriends=false) {
            val result=socialRepository.respondChallenge(invite.id,accept)
            if(accept&&gen==generation&&uid==user)(result["matchId"] as? String)?.let(::watchMatch)
        }
    }
    fun cancelChallenge(invite:ChallengeInvite)=runSocial("Challenge cancelled.",refreshFriends=false) {
        socialRepository.cancelChallenge(invite.id)
        sentChallengeInvites=sentChallengeInvites.filterNot{it.id==invite.id}
    }

    fun refreshNotifications() {
        val user=uid?:return;val gen=generation
        socialLoading=true;socialError=false;socialMessage=null
        viewModelScope.launch {
            try {val result=socialRepository.notifications();val news=socialRepository.announcements()
                if(gen==generation&&uid==user){notifications=result.items;notificationUnread=result.unreadCount;announcements=news
                    notificationsHasMore=result.hasMore;notificationsCursorMillis=result.cursorMillis;notificationsCursorId=result.cursorId
                    val seen=prefs.getStringSet("seen_notification_ids",emptySet()).orEmpty()
                    val fresh=result.items.filterNot{it.id in seen}.map{it.id}
                    if(fresh.isNotEmpty()){socialRepository.markRead(fresh);prefs.edit{putStringSet("seen_notification_ids",seen+fresh)}}}}
            catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"Notifications could not be loaded. Retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    fun loadMoreNotifications(){
        val before=notificationsCursorMillis?:return;val beforeId=notificationsCursorId?:return
        if(!notificationsHasMore||socialLoading)return
        val user=uid?:return;val gen=generation;socialLoading=true;socialError=false
        viewModelScope.launch {
            try {
                val next=socialRepository.notifications(before,beforeId)
                if(gen==generation&&uid==user){notifications=notifications+next.items;notificationsHasMore=next.hasMore
                    notificationsCursorMillis=next.cursorMillis;notificationsCursorId=next.cursorId
                    val seen=prefs.getStringSet("seen_notification_ids",emptySet()).orEmpty()
                    val fresh=next.items.filterNot{it.id in seen}.map{it.id}
                    if(fresh.isNotEmpty()){socialRepository.markRead(fresh);prefs.edit{putStringSet("seen_notification_ids",seen+fresh)}}}
            } catch(cancelled:CancellationException){throw cancelled}
            catch(error:Exception){if(gen==generation){socialError=true;socialMessage=FirebaseDiagnostics.userMessage(error,"More notifications could not be loaded. Retry.")}}
            finally{if(gen==generation)socialLoading=false}
        }
    }
    fun setPushNotifications(enabled:Boolean) {
        notificationPushEnabled=enabled;prefs.edit{putBoolean("notificationPush",enabled)}
        runSocial(if(enabled)"Push notifications enabled." else "Push notifications disabled.",refreshFriends=false) {
            socialRepository.setPush(enabled)
            if(enabled)uid?.let{syncFcmToken(it,generation)}
        }
    }
    fun requestRematch() {
        val id=match?.id?:return;val user=uid?:return;val gen=generation
        runSocial("Rematch invitation sent. Waiting for your rival.",refreshFriends=false) {
            val result=socialRepository.requestRematch(id)
            if(gen==generation&&uid==user&&result["status"]=="accepted")
                (result["matchId"] as? String)?.let(::watchMatch)
            else if(gen==generation)rematchWaitingForRival=true
        }
    }
    fun respondRematch(sourceMatchId:String,accept:Boolean) {
        val user=uid?:return;val gen=generation
        runSocial(if(accept)"Rematch accepted." else "Rematch declined.",refreshFriends=false) {
            val result=socialRepository.respondRematch(sourceMatchId,accept)
            if(accept&&gen==generation&&uid==user)(result["matchId"] as? String)?.let(::watchMatch)
        }
    }
    private fun initAccount(user: String?) {
        startupAuth.retry(user)
        startupState = startupAuth.state
        startupStartedAt = android.os.SystemClock.elapsedRealtime()
        val accountStartedAt = startupStartedAt
        generation++
        val gen=generation
        initJob?.cancel(); identityJob?.cancel(); netJob?.cancel(); checkinJob?.cancel(); progressionJob?.cancel()
        stopListeners(); uid=user; busy=false
        referralOnboarding=false; referralMessage=null
        checkin=Checkin(); checkinBusy=false; checkinError=false; checkinMessage=null
        checkinAutomaticBackoff.succeeded()
        progressionBusy=false; progressionError=false; progressionMessage=null
        checkinReady=false; checkinUiState=DailyCheckInUiState.Loading; rewardedCheckinDay=-1; loginStreak=0; longestLoginStreak=0
        lastClockTime=0; seasons=emptyList(); missionBoard=null; missionReward=null; missionGrant=null; missionCache.clear()
        streakDays=emptySet(); currentSeason=null; selectedGame=GameKind.TicTacToe
        profile=Profile(); profileInitializationFinished=false
        history=emptyList(); historyHead=emptyList(); historyOlder=emptyList(); historyTail=null; historyMore=false
        historyLoading=false; historyError=false; historyServerSynced=false; historyUiState=HistoryUiState.Loading
        historyTimeoutJob?.cancel(); historyTimeoutJob=null
        match=null; waitingUntil=null; message=null
        socialJob?.cancel();socialGeneration++;publicPlayerId=null;friendRows=emptyList();friendRequests=emptyList()
        friendSearchResult=null;socialLoading=false;socialError=false;socialMessage=null;roomCode="";roomInput=""
        roomState=null;roomError=false;challengeInvites=emptyList();sentChallengeInvites=emptyList();notifications=emptyList();announcements=emptyList()
        friendHasMore=false;friendCursorMillis=null;friendCursorId=null;notificationsHasMore=false
        notificationsCursorMillis=null;notificationsCursorId=null
        notificationUnread=0;rematchWaitingForRival=false
        accountError=false; historyError=false; matchError=false; profileCached=false
        page=if(user==null) Page.Login else Page.Loading
        if (user == null) {
            TurnixStartupLog.phase("account", 0, "signed_out")
            return
        }
        var latestProfileSnapshot: DocumentSnapshot? = null
        profileListener = db.collection("users").document(user)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
                if (gen != generation || uid != user) return@addSnapshotListener
                if (error != null) {
                    FirebaseDiagnostics.log("Firestore", "listenProfile", "users/{authenticatedUid}", error,
                        authReady = auth.currentUser != null)
                    accountError = true
                    message = FirebaseDiagnostics.userMessage(
                        error, "Profile and wallet are temporarily unavailable. Retry when connected.")
                    if (startupState != AccountStartupState.Ready && profile.coins == null) {
                        startupAuth.recoverableError()
                        startupState = startupAuth.state
                        TurnixStartupLog.phase("profile_listener", android.os.SystemClock.elapsedRealtime() - accountStartedAt,
                            "error", (error as? FirebaseFirestoreException)?.code?.name ?: "FIRESTORE")
                    }
                    return@addSnapshotListener
                }
                if (snap != null) latestProfileSnapshot = snap
                if (snap == null || !snap.exists()) {
                    if (snap?.metadata?.isFromCache == true || !profileInitializationFinished) return@addSnapshotListener
                    accountError = true
                    message = "Your profile could not be loaded. Retry when connected."
                    if (startupState != AccountStartupState.Ready) {
                        startupAuth.recoverableError()
                        startupState = startupAuth.state
                        TurnixStartupLog.phase("profile_listener", android.os.SystemClock.elapsedRealtime() - accountStartedAt,
                            "error", "PROFILE_MISSING")
                    }
                    return@addSnapshotListener
                }
                if (snap.metadata.hasPendingWrites()) return@addSnapshotListener
                applyStartupProfile(snap, user, gen, accountStartedAt)
            }

        initJob=viewModelScope.launch {
            try {
                val account = auth.currentUser?.takeIf { it.uid == user }
                    ?: throw FirebaseGateException(FirebaseGate.SIGN_IN_REQUIRED, "Firebase sign-in is required.")
                if (startupState != AccountStartupState.Ready) {
                    startupState = AccountStartupState.LoadingProfile
                    TurnixStartupLog.phase("profile_loading", android.os.SystemClock.elapsedRealtime() - accountStartedAt, "started")
                }
                val snapshot = withOperationDeadline(18_000, "Account startup") {
                    repository.ensureProfile(account) {
                        if (gen == generation && uid == user) {
                            startupAuth.creating()
                            startupState = startupAuth.state
                            TurnixStartupLog.phase("profile_creation", android.os.SystemClock.elapsedRealtime() - accountStartedAt, "started")
                        }
                    }
                }
                if (gen != generation || auth.currentUser?.uid != user) return@launch
                profileInitializationFinished = true
                // Reconcile the profile returned by ensureProfile directly. A missing listener event can
                // no longer leave the account on Loading after successful creation.
                val current = latestProfileSnapshot
                if (current == null || !current.exists() || current.metadata.hasPendingWrites()) {
                    latestProfileSnapshot = snapshot
                    applyStartupProfile(snapshot, user, gen, accountStartedAt)
                } else if (profile.coins == null) {
                    applyStartupProfile(current, user, gen, accountStartedAt)
                }
                if (startupState == AccountStartupState.Ready) {
                    TurnixStartupLog.phase("profile_ready", android.os.SystemClock.elapsedRealtime() - accountStartedAt, "success")
                }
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
                        startupAuth.recoverableError()
                        startupState = startupAuth.state
                        TurnixStartupLog.phase("profile_prepare", android.os.SystemClock.elapsedRealtime() - accountStartedAt,
                            "error", when (e) {
                                is FirebaseOperationTimeoutException -> "TIMEOUT"
                                is FirebaseFirestoreException -> e.code.name
                                is FirebaseGateException -> if (e.cause is FirebaseOperationTimeoutException) "TIMEOUT" else e.gate.name
                                else -> e.javaClass.simpleName
                            })
                    }
                }
            }
        }
    }

    private fun applyStartupProfile(
        snap: DocumentSnapshot,
        user: String,
        gen: Int,
        accountStartedAt: Long,
    ) {
        if (gen != generation || uid != user || !snap.exists() || snap.metadata.hasPendingWrites()) return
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
        startupAuth.ready()
        startupState = startupAuth.state
        if (page == Page.Loading) {
            page = Page.Home
            watchSession(user, gen)
            watchSocialUnread(user, gen)
        }
        if (reconnected || (lastClockTime == 0L && !checkinError)) onForeground()
        TurnixStartupLog.phase("profile_reconciled", android.os.SystemClock.elapsedRealtime() - accountStartedAt, "success")
    }

    fun pauseOnlineListeners() {
        onlineVisible = false
        sessionListener?.remove()
        sessionListener = null
        matchListener?.remove()
        matchListener = null
        socialUnreadListener?.remove();socialUnreadListener=null
        challengeInboxListener?.remove();challengeInboxListener=null
        privateRoomListener?.remove();privateRoomListener=null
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
        uid?.let { user -> watchSocialUnread(user,generation)
            if(page==Page.Challenges)watchChallengeInbox(user)
            if(page==Page.PrivateRoom&&roomCode.isNotBlank())watchPrivateRoom(roomCode)
        }
        if (page !in listOf(Page.Loading, Page.Login) && !checkinReady && !checkinBusy) {
            onForeground()
        }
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
                referralCall("attachReferral", mapOf("code" to code), expectedUid = account)
                if (auth.currentUser?.uid == account) dismissReferralOnboarding()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                FirebaseDiagnostics.log("Functions", "attachReferral", "callable", error,
                    authReady = auth.currentUser != null, region = "asia-southeast1")
                if (auth.currentUser?.uid == account) referralMessage = referralError(error)
            } finally { referralBusy = false }
        }
    }

    fun retryAccount(){
        if (!startupAuth.hasResolvedAuthentication) {
            accountError = false
            message = null
            startupState = AccountStartupState.ResolvingAuthentication
            page = Page.Loading
            startAuthenticationDeadline()
            auth.removeAuthStateListener(authListener)
            auth.addAuthStateListener(authListener)
        } else initAccount(auth.currentUser?.uid)
    }
    fun signOut(): Boolean {
        if (busy || page == Page.Queue || (page == Page.Online && (match == null || match?.status == "active"))) {
            return false
        }
        startupState = AccountStartupState.ResolvingAuthentication
        page = Page.Loading
        startAuthenticationDeadline()
        auth.signOut()
        return true
    }
    private var pendingNavSyncJob: Job? = null

    fun go(target: Page){
        if(busy || page==Page.Queue || (page==Page.Online && match?.status=="active"))return
        val previous = match
        if(target!=Page.History){historyListener?.remove();historyListener=null;historyJob?.cancel();historyTimeoutJob?.cancel();historyTimeoutJob=null}
        if(target!=Page.Practice)botJob?.cancel()
        if(target!=Page.Online){
            matchListener?.remove();matchListener=null;matchId=null;match=null
        }
        if(target!=Page.PrivateRoom){privateRoomListener?.remove();privateRoomListener=null}
        if(target!=Page.Challenges){challengeInboxListener?.remove();challengeInboxListener=null}
        if(target==Page.Practice) resetBot()
        // Update page state immediately so the destination shell renders on the next frame.
        page = target
        val navGen = generation
        pendingNavSyncJob?.cancel()
        pendingNavSyncJob = viewModelScope.launch {
            kotlinx.coroutines.yield()
            if (navGen != generation || page != target) return@launch
            if (target != Page.Online && previous != null && previous.status != "active") {
                uid?.let { prefs.edit { putString("dismissed_match_$it", previous.id) } }
            }
            when (target) {
                Page.Friends -> refreshSocial()
                Page.Challenges -> refreshChallengeInvites()
                Page.Notifications -> refreshNotifications()
                Page.History -> listenHistory()
                Page.Streak -> {
                    refreshProgression()
                    onForeground()
                }
                Page.Season, Page.Medals, Page.Missions -> refreshProgression()
                Page.Checkin -> syncCheckin(claim = false, explicitRetry = true)
                else -> Unit
            }
        }
    }
    private fun historyQuery(user: String) = db.collection("users").document(user)
        .collection("coinTransactions").orderBy("createdAt", Query.Direction.DESCENDING)

    private fun ledgerEntry(doc: DocumentSnapshot): CoinEntry {
        val rawDate = doc.get("createdAt")
        val millis = when (rawDate) {
            is com.google.firebase.Timestamp -> rawDate.toDate().time
            is java.util.Date -> rawDate.time
            is Number -> rawDate.toLong()
            else -> null
        }
        return parseCoinEntry(doc.id, doc.data.orEmpty(), millis)
    }

    private fun startHistoryTimeout(user: String, gen: Int) {
        historyTimeoutJob?.cancel()
        historyTimeoutJob = viewModelScope.launch {
            delay(12_000L)
            if (uid != user || gen != generation || page != Page.History || historyServerSynced) return@launch
            historyLoading = false
            val hasNetwork = FirebaseAccess.hasNetworkConnection(getApplication())
            if (!hasNetwork) {
                historyError = history.isEmpty()
                historyUiState = HistoryUiState.Offline(history)
            } else {
                historyError = true
                historyUiState = HistoryUiState.Error(
                    message = "The server took too long to load transactions. Tap Retry to try again.",
                    errorCode = "DEADLINE_EXCEEDED",
                    cachedEntries = history,
                )
            }
        }
    }

    fun listenHistory() {
        val user = uid ?: return
        val gen = generation
        historyServerSynced = false
        historyLoading = true
        historyError = false
        historyOlder = emptyList()
        historyHead = emptyList()
        historyTail = null
        historyMore = false
        history = emptyList()
        historyUiState = HistoryUiState.Loading
        historyJob?.cancel()
        historyListener?.remove()
        startHistoryTimeout(user, gen)
        historyListener = historyQuery(user).limit(50).addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
            if (uid != user || gen != generation || page != Page.History || snap?.metadata?.hasPendingWrites() == true) return@addSnapshotListener
            if (error != null) {
                historyTimeoutJob?.cancel()
                historyLoading = false
                historyError = true
                FirebaseDiagnostics.log("Firestore", "listenCoinTransactions", "users/{authenticatedUid}/coinTransactions", error, authReady = auth.currentUser != null)
                val code = FirebaseDiagnostics.errorCode(error)
                val hasNetwork = FirebaseAccess.hasNetworkConnection(getApplication())
                historyUiState = if (!hasNetwork && code == "UNAVAILABLE") {
                    HistoryUiState.Offline(history)
                } else {
                    HistoryUiState.Error(
                        message = FirebaseDiagnostics.userMessage(error, "Transaction history could not be loaded. Tap Retry to try again."),
                        errorCode = code,
                        cachedEntries = history,
                    )
                }
                return@addSnapshotListener
            }
            if (snap == null) return@addSnapshotListener
            val isFromCache = snap.metadata.isFromCache
            val next = snap.documents.map(::ledgerEntry)
            if (historyOlder.isNotEmpty() || historyJob?.isActive == true) {
                historyOlder = mergeCoinEntries(historyHead, historyOlder)
            }
            historyHead = next
            history = mergeCoinEntries(historyHead, historyOlder)
            if (historyOlder.isEmpty()) {
                historyTail = snap.documents.lastOrNull()
                historyMore = snap.size() == 50
            }
            if (!isFromCache) {
                historyServerSynced = true
                historyTimeoutJob?.cancel()
                historyLoading = false
                historyError = false
            }
            val hasNetwork = FirebaseAccess.hasNetworkConnection(getApplication())
            historyUiState = resolveHistorySnapshotState(history, isFromCache, hasNetwork)
            if (!hasNetwork && isFromCache) {
                historyLoading = false
            }
        }
    }

    fun refreshHistory() {
        val user = uid ?: return
        val gen = generation
        val previous = history
        historyError = false
        historyLoading = true
        historyUiState = HistoryUiState.Refreshing(previous)
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            try {
                val snap = withOperationDeadline(12_000L, "Transaction history refresh") {
                    historyQuery(user).limit(50).get(com.google.firebase.firestore.Source.SERVER).await()
                }
                if (uid != user || gen != generation || page != Page.History) return@launch
                historyServerSynced = true
                historyTimeoutJob?.cancel()
                val next = snap.documents.map(::ledgerEntry)
                historyHead = next
                historyOlder = emptyList()
                history = mergeCoinEntries(next, emptyList())
                historyTail = snap.documents.lastOrNull()
                historyMore = snap.size() == 50
                historyError = false
                historyUiState = resolveHistorySnapshotState(history, isFromCache = false, hasNetwork = true)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (uid != user || gen != generation || page != Page.History) return@launch
                FirebaseDiagnostics.log("Firestore", "refreshCoinTransactions", "users/{authenticatedUid}/coinTransactions", error, authReady = auth.currentUser != null)
                val hasNetwork = FirebaseAccess.hasNetworkConnection(getApplication())
                val code = FirebaseDiagnostics.errorCode(error)
                historyError = true
                historyUiState = if (!hasNetwork && code == "UNAVAILABLE") {
                    HistoryUiState.Offline(history)
                } else {
                    HistoryUiState.Error(
                        message = FirebaseDiagnostics.userMessage(error, "Could not refresh transaction history. Tap Retry to try again."),
                        errorCode = code,
                        cachedEntries = history,
                    )
                }
            } finally {
                if (uid == user && gen == generation) historyLoading = false
            }
        }
    }

    fun loadOlderHistory() {
        val user = uid ?: return
        val gen = generation
        val cursor = historyTail ?: return
        if (historyLoading || !historyMore) return
        historyLoading = true
        historyUiState = HistoryUiState.LoadingMore(history)
        historyJob = viewModelScope.launch {
            try {
                val pageSnap = withOperationDeadline(12_000L, "Load older transactions") {
                    historyQuery(user).startAfter(cursor).limit(50)
                        .get(com.google.firebase.firestore.Source.SERVER).await()
                }
                if (uid == user && gen == generation && this@TurnixViewModel.page == Page.History) {
                    historyOlder = mergeCoinEntries(historyOlder, pageSnap.documents.map(::ledgerEntry))
                    history = mergeCoinEntries(historyHead, historyOlder)
                    historyTail = pageSnap.documents.lastOrNull() ?: cursor
                    historyMore = pageSnap.size() == 50
                    historyUiState = resolveHistorySnapshotState(history, isFromCache = false, hasNetwork = true)
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (uid == user && gen == generation && this@TurnixViewModel.page == Page.History) {
                    FirebaseDiagnostics.log("Firestore", "loadOlderCoinTransactions", "users/{authenticatedUid}/coinTransactions", error, authReady = auth.currentUser != null)
                    val code = FirebaseDiagnostics.errorCode(error)
                    historyUiState = HistoryUiState.Error(
                        message = FirebaseDiagnostics.userMessage(error, "Could not load more transactions. Try again."),
                        errorCode = code,
                        cachedEntries = history,
                    )
                }
            }
            finally { if (uid == user && gen == generation) historyLoading = false }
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
        privateRoomListener?.remove();privateRoomListener=null
        rematchWaitingForRival=false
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

    fun claimDailyCheckIn() = syncCheckin(claim = true, explicitRetry = true)
    fun retryDailyStatus() = syncCheckin(claim = false, explicitRetry = true)
    fun onForeground() {
        if (checkinReady && TurnixCalendar.date(estimatedServerTime()) == today) return
        if (checkinAutomaticBackoff.blocked(android.os.SystemClock.elapsedRealtime())) return
        syncCheckin(claim = false)
    }

    private fun syncCheckin(claim: Boolean, explicitRetry: Boolean = false) {
        val user = uid ?: return
        val gen = generation
        if (checkinBusy || page == Page.Loading) return
        if (!explicitRetry && !onlineVisible && page != Page.Checkin && page != Page.Streak) return
        if (!explicitRetry && checkinAutomaticBackoff.blocked(android.os.SystemClock.elapsedRealtime())) return
        checkinBusy = true
        checkinError = false
        checkinMessage = null
        checkinUiState = if (claim) DailyCheckInUiState.Claiming else DailyCheckInUiState.Loading
        checkinJob = viewModelScope.launch {
            try {
                val result = progression.dailyCheckIn(user, claim)
                if (gen != generation) return@launch
                checkinAutomaticBackoff.succeeded()
                lastClockTime = result.serverTime
                lastClockElapsed = android.os.SystemClock.elapsedRealtime()
                today = java.time.LocalDate.ofEpochDay(result.today)
                checkin = Checkin(result.day, result.streak, result.longest)
                loginStreak = result.loginStreak
                longestLoginStreak = result.longestLoginStreak
                checkinReady = true
                checkinUiState = when {
                    result.awarded -> {
                        rewardedCheckinDay = today.toEpochDay()
                        DailyCheckInUiState.ClaimedSuccess(result.amount, result.cycle)
                    }
                    result.credited -> DailyCheckInUiState.AlreadyClaimed
                    else -> DailyCheckInUiState.ReadyToClaim
                }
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
                    val fnName = if (claim) "claimDailyCheckIn" else "getDailyCheckIn"
                    FirebaseDiagnostics.log("Functions", fnName, "callable", error, authReady = auth.currentUser != null, region = "asia-southeast1")
                    val code = FirebaseDiagnostics.errorCode(error)
                    val isOffline = !FirebaseAccess.hasNetworkConnection(getApplication())
                    val fallback = if (isOffline) {
                        "No internet connection detected. Connect and tap Retry."
                    } else {
                        "Daily check-in could not be loaded ($code). Tap Retry to try again."
                    }
                    val message = if (isOffline) {
                        "No internet connection detected. Connect and tap Retry."
                    } else {
                        FirebaseDiagnostics.userMessage(error, fallback)
                    }
                    checkinError = true
                    checkinAutomaticBackoff.failed(android.os.SystemClock.elapsedRealtime())
                    checkinMessage = message
                    checkinUiState = DailyCheckInUiState.Error(
                        message = message,
                        errorCode = code,
                        isOffline = isOffline,
                        canRetryClaim = claim && checkinReady && checkin.day != today.toEpochDay(),
                    )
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
        progressionMessage = null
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
                progressionMessage = FirebaseDiagnostics.userMessage(error,
                    "Progression data could not be loaded. Check your connection and retry.")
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
        progressionMessage = null
        progressionJob = viewModelScope.launch {
            try {
                val result = progression.claim(user, board.window, mission)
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
                progressionMessage = FirebaseDiagnostics.userMessage(error,
                    "Mission reward could not be confirmed. Retry in a moment.")
            }
            finally { progressionBusy = false }
        }
    }

    override fun onCleared() {
        auth.removeAuthStateListener(authListener)
        authResolutionJob?.cancel()
        stopListeners()
    }
}
