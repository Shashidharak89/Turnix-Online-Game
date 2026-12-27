package com.shashidharak.turnix

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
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

enum class Page { Login, Loading, Home, GameSelection, Queue, Online, Practice, Coins, History, Profile, Settings, Privacy, About }

class TurnixViewModel(app: Application): AndroidViewModel(app) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val repository = TurnixRepository(db)
    private val prefs = app.getSharedPreferences("turnix_preferences", Context.MODE_PRIVATE)
    var page by mutableStateOf(Page.Loading); private set
    var profile by mutableStateOf(Profile()); private set
    var match by mutableStateOf<Battle?>(null); private set
    var history by mutableStateOf<List<CoinEntry>>(emptyList()); private set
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
    private fun stopListeners() {
        profileListener?.remove();sessionListener?.remove();matchListener?.remove();historyListener?.remove()
        profileListener=null;sessionListener=null;matchListener=null;historyListener=null
        botJob?.cancel(); matchId=null
    }
    private fun initAccount(user: String?) {
        generation++
        val gen=generation
        initJob?.cancel(); netJob?.cancel(); stopListeners(); uid=user; busy=false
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
                            snap.getLong("coins") ?: 0
                        )
                        profileCached = snap.metadata.isFromCache
                        if (page == Page.Loading) {
                            page = Page.Home
                            watchSession(user, gen)
                        }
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
                                val expiry = repository.searchExpiry(user)
                                if (gen == generation && expiry != null &&
                                    expiry > System.currentTimeMillis() && page == Page.Home && !busy) startWaiting(expiry)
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
        if(target!=Page.History){historyListener?.remove();historyListener=null}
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
    }
    fun listenHistory(){
        val user=uid?:return
        historyLoading=true; historyError=false; history=emptyList()
        historyListener?.remove()
        historyListener=db.collection("users").document(user).collection("coinTransactions")
            .orderBy("createdAt",Query.Direction.DESCENDING).limit(50).addSnapshotListener(MetadataChanges.INCLUDE) { snap,e ->
                if (uid != user || page != Page.History || snap?.metadata?.hasPendingWrites() == true) return@addSnapshotListener
                historyLoading=false
                if(e!=null || (snap?.metadata?.isFromCache == true && snap.isEmpty)){historyError=true;return@addSnapshotListener}
                historyError=false
                history=snap?.documents?.map { CoinEntry(it.id,it.getLong("amount")?:0,it.getTimestamp("createdAt")?.toDate()?.time) }.orEmpty()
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

    private fun startWaiting(expiry: Long) {
        val previous = match
        if (previous != null && previous.status != "active") {
            uid?.let { prefs.edit().putString("dismissed_match_$it", previous.id).apply() }
        }
        botJob?.cancel()
        historyListener?.remove(); historyListener=null
        matchListener?.remove(); matchListener=null; matchId=null; match=null
        waitingUntil=expiry
        page=Page.Queue
    }

    fun findMatch() = action { user ->
        when (val result = repository.join(user)) {
            is SearchResult.Matched -> watchMatch(result.id)
            is SearchResult.Waiting -> if (page != Page.Online || match?.status?.let { it != "active" } == true) {
                startWaiting(result.expiresAt)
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
            val board=TurnixRepository.readBoard(snap.get("board"))
            if(board.size!=9)return@addSnapshotListener
            match=Battle(id,board,snap.getString("xUid")?:"",snap.getString("oUid")?:"",
                (snap.get("names") as? Map<String,String>).orEmpty(),snap.getString("turnUid"),snap.getString("status")?:"active",
                snap.getString("winnerUid"),TicTacToe.winningLine(board),
                (snap.getLong("revision")?:0).toInt(),snap.getTimestamp("updatedAt")?.toDate()?.time?.plus(10_000),snap.metadata.isFromCache)
        }
    }
    fun move(index:Int){
        val m=match?:return
        if(m.cached||m.status!="active"||m.turnUid!=uid||m.board.getOrNull(index)!="")return
        action { repository.move(it, m.id, index, m.revision) }
    }
    fun leave(timeout:Boolean=false) {
        val id=matchId?:return
        action { repository.leave(id, timeout) }
    }
    fun resetBot(){botJob?.cancel();botBoard=List(9){""};botThinking=false}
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
    override fun onCleared() {
        auth.removeAuthStateListener(authListener)
        stopListeners()
    }
}
