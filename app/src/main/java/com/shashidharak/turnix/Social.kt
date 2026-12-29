package com.shashidharak.turnix

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.tasks.await

data class SocialCard(val playerId:String,val username:String,val avatarUrl:String,val rank:String)
data class FriendRequestRow(val id:String,val card:SocialCard,val createdAt:Long,val outgoing:Boolean)
data class SocialFriendsPage(val cards:List<SocialCard>,val cursorMillis:Long?,val cursorId:String?,val hasMore:Boolean)
data class RoomSnapshot(
    val code:String,val game:GameKind,val hostName:String,val guestName:String,
    val hostReady:Boolean,val guestReady:Boolean,val status:String,val matchId:String?
)
data class ChallengeInvite(val id:String,val game:GameKind,val fromName:String="Friend",val expiresAt:Long=0L,val outgoing:Boolean=false)
data class SocialNotification(
    val id:String,val type:String,val createdAt:Long,val matchId:String?,val challengeId:String?,val sourceMatchId:String?,val read:Boolean = true
)
data class SocialNotificationPage(val items:List<SocialNotification>,val unreadCount:Int,val hasMore:Boolean,val cursorMillis:Long?,val cursorId:String?)
data class Announcement(val id:String,val title:String,val body:String,val createdAt:Long)

internal class SocialRepository(private val db:FirebaseFirestore) {
    suspend fun call(name:String,data:Map<String,Any> = emptyMap()):Map<*,*> =
        FirebaseAccess.callable(name,data) as? Map<*,*> ?: error("Invalid social service response.")

    private fun card(raw:Any?):SocialCard? {
        val map=raw as? Map<*,*> ?: return null
        return SocialCard(map["playerId"] as? String ?: return null,
            map["username"] as? String ?: "Player",map["avatarUrl"] as? String ?: "",
            map["rank"] as? String ?: "Bronze")
    }
    suspend fun publicPlayer()=call("getPublicPlayer").let { card(it["card"]) }
    suspend fun search(id:String)=card(call("findPublicPlayer",mapOf("playerId" to id))["card"])
    suspend fun friends(before:Long?=null,beforeId:String?=null):SocialFriendsPage {
        val args=mutableMapOf<String,Any>("limit" to 20)
        before?.let { args["beforeMillis"]=it }
        beforeId?.let { args["beforeId"]=it }
        val result=call("listFriends",args)
        val cursor=result["nextCursor"] as? Map<*,*>
        return SocialFriendsPage((result["friends"] as? List<*>).orEmpty().mapNotNull(::card),
            (cursor?.get("createdAt") as? Number)?.toLong(),cursor?.get("id") as? String,result["hasMore"]==true)
    }
    suspend fun requests():List<FriendRequestRow> {
        val result=call("listFriendRequests")
        fun decode(key:String,outgoing:Boolean)= (result[key] as? List<*>).orEmpty().mapNotNull { raw ->
            val map=raw as? Map<*,*> ?: return@mapNotNull null
            val profile=card(map["card"]) ?: return@mapNotNull null
            FriendRequestRow(map["id"] as? String ?: return@mapNotNull null,profile,
                (map["createdAt"] as? Number)?.toLong() ?: 0L,outgoing)
        }
        return decode("incoming",false)+decode("outgoing",true)
    }
    suspend fun createRoom(game:GameKind)=call("createPrivateRoom",mapOf("game" to game.id))["code"] as String
    suspend fun joinRoom(code:String)=call("joinPrivateRoom",mapOf("code" to code))
    suspend fun readyRoom(code:String,ready:Boolean=true)=call("setPrivateRoomReady",mapOf("code" to code,"ready" to ready))
    suspend fun challenge(playerId:String,game:GameKind)=call("createFriendChallenge",mapOf("playerId" to playerId,"game" to game.id))
    suspend fun respondChallenge(id:String,accept:Boolean)=call("respondFriendChallenge",mapOf("challengeId" to id,"accept" to accept))
    suspend fun cancelChallenge(id:String)=call("cancelFriendChallenge",mapOf("challengeId" to id))
    suspend fun sentChallenges():List<ChallengeInvite> = (call("listSentChallenges")["items"] as? List<*>).orEmpty().mapNotNull { raw ->
        val map=raw as? Map<*,*> ?: return@mapNotNull null
        ChallengeInvite(map["id"] as? String ?: return@mapNotNull null,GameKind.fromId(map["game"] as? String),
            "Friend",(map["expiresAt"] as? Number)?.toLong() ?: 0L,true)
    }
    suspend fun respondFriend(id:String,accept:Boolean)=call("respondFriendRequest",mapOf("requestId" to id,"accept" to accept))
    suspend fun cancelFriend(id:String)=call("cancelFriendRequest",mapOf("requestId" to id))
    suspend fun removeFriend(id:String)=call("removeFriend",mapOf("playerId" to id))
    suspend fun block(id:String)=call("blockPlayer",mapOf("playerId" to id))
    suspend fun sendFriend(id:String)=call("sendFriendRequest",mapOf("playerId" to id))
    suspend fun requestRematch(id:String)=call("requestRematch",mapOf("matchId" to id))
    suspend fun respondRematch(id:String,accept:Boolean)=call("respondRematch",mapOf("matchId" to id,"accept" to accept))
    suspend fun notifications(before:Long?=null,beforeId:String?=null):SocialNotificationPage {
        val args=mutableMapOf<String,Any>("limit" to 30)
        before?.let{args["beforeMillis"]=it};beforeId?.let{args["beforeId"]=it}
        val result=call("listNotifications",args)
        val items=(result["items"] as? List<*>).orEmpty().mapNotNull { raw ->
            val map=raw as? Map<*,*> ?: return@mapNotNull null
            SocialNotification(map["id"] as? String ?: return@mapNotNull null,
                map["type"] as? String ?: "announcement",(map["createdAt"] as? Number)?.toLong() ?: 0,
                map["matchId"] as? String,map["challengeId"] as? String,map["sourceMatchId"] as? String, map["read"] as? Boolean ?: true)
        }
        val cursor=result["nextCursor"] as? Map<*,*>
        return SocialNotificationPage(items,(result["unreadCount"] as? Number)?.toInt()?:0,result["hasMore"]==true,
            (cursor?.get("createdAt") as? Number)?.toLong(),cursor?.get("id") as? String)
    }
    suspend fun announcements():List<Announcement> = db.collection("announcements").whereEqualTo("published",true)
        .orderBy("createdAt",Query.Direction.DESCENDING).limit(20).get().await().documents.map {
            Announcement(it.id,it.getString("title").orEmpty(),it.getString("body").orEmpty(),it.getTimestamp("createdAt")?.toDate()?.time ?: 0)
        }
    suspend fun markRead(ids:List<String>) { call("markNotificationsRead",mapOf("ids" to ids)) }
    suspend fun setPush(enabled:Boolean)=call("setNotificationPreferences",mapOf("pushEnabled" to enabled))
    suspend fun registerToken(token:String)=call("registerNotificationToken",mapOf("token" to token))

    fun listenRoom(code:String,listener:(RoomSnapshot?,Throwable?)->Unit):ListenerRegistration =
        db.collection("privateRooms").document(code).addSnapshotListener { snapshot,error ->
            if(error!=null){listener(null,error);return@addSnapshotListener}
            if(snapshot?.exists()!=true){listener(null,null);return@addSnapshotListener}
            val ready=snapshot.get("ready") as? Map<*,*> ?: emptyMap<Any,Any>()
            val game=GameKind.fromId(snapshot.getString("game"))
            listener(RoomSnapshot(code,game,snapshot.getString("hostName")?:"Host",
                snapshot.getString("guestName")?:"Waiting for player",ready["host"] == true,
                ready["guest"] == true,snapshot.getString("status")?:"waiting",
                snapshot.getString("matchId")),null)
        }

    fun listenChallenges(uid:String,listener:(List<ChallengeInvite>,Throwable?)->Unit):ListenerRegistration =
        db.collection("challengeInbox/$uid/items").whereEqualTo("status","pending")
            .orderBy("createdAt",Query.Direction.DESCENDING).limit(30)
            .addSnapshotListener { snapshot,error ->
                if(error!=null){listener(emptyList(),error);return@addSnapshotListener}
                val values=snapshot?.documents.orEmpty().mapNotNull { doc ->
                    val exp=doc.getTimestamp("expiresAt")?.toDate()?.time ?: 0L
                    if(exp<=System.currentTimeMillis()) null else ChallengeInvite(doc.id,
                        GameKind.fromId(doc.getString("game")),doc.getString("fromName")?:"Friend",exp,false)
                }
                listener(values,null)
            }

    fun listenUnread(uid:String,listener:(Int)->Unit):ListenerRegistration =
        db.collection("notifications/$uid/items").whereEqualTo("read",false).limit(100)
            .addSnapshotListener { snapshot,_ -> listener(snapshot?.size() ?: 0) }
}
