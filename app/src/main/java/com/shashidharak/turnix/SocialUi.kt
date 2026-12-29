package com.shashidharak.turnix

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import com.shashidharak.turnix.ui.designsystem.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.content.ClipData
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FriendsScreen(vm: TurnixViewModel) {
    val colors = MaterialTheme.colorScheme
    vm.publicPlayerId?.let { id ->
        CardBox(color = colors.primaryContainer, shape = FeatureShape) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GameIllustration(R.drawable.float_shield, Modifier.size(44.dp))
                Column {
                    Text("Your player ID", color = Muted)
                    Text(id, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    SoftField(vm.friendSearch, vm::onFriendSearchChanged, Modifier.fillMaxWidth(),
        label = { Text("Search exact player ID") })
    Action("Find player", vm::searchFriend, vm.friendSearch.length == 10 && !vm.socialLoading)
    vm.socialMessage?.let { if (vm.socialError) SoftError(it, vm::refreshSocial) else Info("Friends", it) }
    if (vm.socialLoading && vm.friendRows.isEmpty() && vm.friendRequests.isEmpty()) {
        SkeletonScreen("friends")
    }
    vm.friendSearchResult?.let { card ->
        SocialPlayerCard(card) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Send request", { vm.sendFriendRequest(card) }, Modifier.weight(1.5f), !vm.socialLoading)
                Action("Block", { vm.blockPlayer(card) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
            }
        }
    }
    Text("Friend requests", style = MaterialTheme.typography.titleLarge)
    if (!vm.socialLoading && !vm.socialError && vm.friendRequests.isEmpty()) {
        SoftEmpty("No pending requests", "New friend requests will appear here.")
    }
    vm.friendRequests.forEach { request ->
        key(request.id) {
            SocialPlayerCard(request.card) {
                Text(if (request.outgoing) "Request sent" else "Incoming request", color = Violet)
                if (request.outgoing) {
                    Action("Cancel request", { vm.respondFriendRequest(request, false) }, !vm.socialLoading, ButtonKind.Secondary)
                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Accept", { vm.respondFriendRequest(request, true) }, Modifier.weight(1f), !vm.socialLoading)
                    Action("Reject", { vm.respondFriendRequest(request, false) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
                }
            }
        }
    }
    Text("Friends · ${vm.friendRows.size}", style = MaterialTheme.typography.titleLarge)
    if (!vm.socialLoading && !vm.socialError && vm.friendRows.isEmpty()) {
        SoftEmpty("Find a friend", "Search using a player ID to add friends.")
    }
    vm.friendRows.forEach { card ->
        key(card.playerId) {
            SocialPlayerCard(card) {
                Action("Challenge", { vm.challengeFriend(card, vm.selectedGame) }, !vm.socialLoading)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Remove", { vm.removeFriend(card) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
                    Action("Block", { vm.blockPlayer(card) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
                }
            }
        }
    }
    if (vm.friendHasMore) Action(if (vm.socialLoading) "Loading…" else "Load more friends",
        vm::loadMoreFriends, !vm.socialLoading, ButtonKind.Secondary)
}

@Composable
private fun SocialPlayerCard(card: SocialCard, content: @Composable () -> Unit) {
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AccountAvatar(Profile(name = card.username, photoUrl = card.avatarUrl), 48)
            Column(Modifier.weight(1f)) {
                Text(card.username, fontWeight = FontWeight.Bold)
                Text("${card.rank} rank · ID ${card.playerId}", color = Muted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
internal fun PrivateRoomScreen(vm: TurnixViewModel) {
    val colors = MaterialTheme.colorScheme
    vm.roomCode.takeIf(String::isNotBlank)?.let { code ->
        val clipboard = LocalClipboard.current
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        CardBox(color = colors.primaryContainer, shape = FeatureShape) {
            Column(Modifier.fillMaxWidth().recessed().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Room code", color = Muted)
                Text(code, fontSize = 30.sp, fontWeight = FontWeight.Black, color = Violet)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Copy code", {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Room code", code))) }
                }, kind = ButtonKind.Secondary, modifier = Modifier.weight(1f))
                Action("Share", {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Join my Turnix battle with room code $code")
                    }, "Share room code"))
                }, modifier = Modifier.weight(1f))
            }
            vm.roomState?.let { room ->
                Text(room.game.title, style = MaterialTheme.typography.titleLarge)
                RoomParticipant(room.hostName, "Host", room.hostReady)
                RoomParticipant(room.guestName, "Guest", room.guestReady)
                if (room.status == "waiting") Action("Ready", vm::setRoomReady, !vm.socialLoading)
                if (room.status == "active") Text("Battle starting", color = Mint)
            } ?: run {
                if (!vm.roomError) SkeletonScreen("room")
            }
        }
    }
    vm.socialMessage?.let { Info(if (vm.roomError) "Room issue" else "Room", it) }
    CardBox(color = colors.primaryContainer, shape = FeatureShape) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            GameIllustration(R.drawable.float_tic, Modifier.size(50.dp, 32.dp))
            Text("Join a room", style = MaterialTheme.typography.titleLarge)
        }
        SoftField(vm.roomInput, vm::onRoomInputChanged, Modifier.fillMaxWidth(), label = { Text("Six-character room code") })
        Action("Join room", vm::joinRoom, vm.roomInput.length == 6 && !vm.socialLoading)
    }
    Text("Create a room", style = MaterialTheme.typography.titleLarge)
    Text("Choose a game, then both players mark Ready.", color = Muted)
    GameKind.entries.forEach { game ->
        SoftButton("Create ${game.title} room", { vm.createRoom(game) }, Modifier.fillMaxWidth(),
            !vm.socialLoading, color = Panel, foreground = White)
    }
}

@Composable
private fun RoomParticipant(name: String, role: String, ready: Boolean) {
    Row(Modifier.fillMaxWidth().recessed(Panel, 12.dp).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(role, color = Muted, style = MaterialTheme.typography.labelMedium)
            Text(name, fontWeight = FontWeight.Bold)
        }
        Text(if (ready) "Ready" else "Waiting", color = if (ready) Mint else Muted)
    }
}

@Composable
internal fun ChallengesScreen(vm: TurnixViewModel) {
    Text("Incoming invitations", style = MaterialTheme.typography.titleLarge)
    Text("Choose a friend from Friends to send a challenge. Invitations expire automatically.", color = Muted)
    if (vm.socialLoading&&vm.challengeInvites.isEmpty())SkeletonScreen("matches")
    else if (vm.challengeInvites.isEmpty()) Info("No incoming challenges", "Accepted invitations open in the game screen.")
    vm.challengeInvites.forEach { invite ->
        CardBox(color = Active, shape = FeatureShape) {
            Text("${invite.fromName} challenged you", fontWeight = FontWeight.Bold)
            Text("${invite.game.title} · Expires ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(invite.expiresAt))}", color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("Accept", { vm.respondChallenge(invite, true) }, Modifier.weight(1f), !vm.socialLoading)
                Action("Decline", { vm.respondChallenge(invite, false) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
            }
        }
    }
    Text("Sent invitations", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if(vm.sentChallengeInvites.isEmpty()) Info("No active sent invitations", "Challenges you send appear here until accepted or expired.")
    vm.sentChallengeInvites.forEach { invite ->
        CardBox {
            Text("${invite.game.title} invitation", fontWeight = FontWeight.Bold)
            Text("Expires ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(invite.expiresAt))}", color = Muted)
            Action("Cancel invitation", { vm.cancelChallenge(invite) }, !vm.socialLoading, ButtonKind.Secondary)
        }
    }
    vm.socialMessage?.let { Info(if (vm.socialError) "Challenge issue" else "Challenge", it) }
}

@Composable
internal fun NotificationCenterScreen(vm: TurnixViewModel) {
    Text("Activity", style = MaterialTheme.typography.titleLarge)
    if (vm.socialLoading && vm.notifications.isEmpty()) SkeletonScreen("notifications")
    if (!vm.socialLoading && !vm.socialError && vm.notifications.isEmpty() && vm.announcements.isEmpty())
        SoftEmpty("You’re all caught up", "Friend requests, invitations and announcements will appear here.")
    vm.notifications.forEach { item ->
        CardBox(color = if (item.read) Panel else MaterialTheme.colorScheme.primaryContainer) {
            if (!item.read) Text("New", color = Violet, style = MaterialTheme.typography.labelMedium)
            Text(notificationTitle(item.type), fontWeight = FontWeight.Bold)
            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.createdAt)), color = Muted, fontSize = 12.sp)
            when (item.type) {
                "friend_request", "friend_accepted" -> Action("Open friends", { vm.go(Page.Friends) })
                "battle_invitation" -> item.challengeId?.let { id ->
                    Action("Open challenge", { vm.go(Page.Challenges) })
                }
                "rematch_invitation" -> item.sourceMatchId?.let { source ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action("Accept rematch", { vm.respondRematch(source, true) }, Modifier.weight(1.35f), !vm.socialLoading)
                        Action("Decline", { vm.respondRematch(source, false) }, Modifier.weight(1f), !vm.socialLoading, ButtonKind.Secondary)
                    }
                }
                "challenge_accepted", "rematch_accepted" -> item.matchId?.let { Action("Open battle", { vm.openSocialMatch(it) }) }
            }
        }
    }
    if (vm.announcements.isNotEmpty()) Text("Announcements", style = MaterialTheme.typography.titleLarge)
    vm.announcements.forEach { news -> CardBox { Text(news.title, fontWeight = FontWeight.Bold); Text(news.body) } }
    if(vm.notificationsHasMore)Action(if(vm.socialLoading)"Loading…" else "Load older notifications",vm::loadMoreNotifications,!vm.socialLoading,ButtonKind.Secondary)
    vm.socialMessage?.let { Info(if (vm.socialError) "Could not load" else "Notifications", it) }
    if (vm.socialError) Action("Retry", vm::refreshNotifications, !vm.socialLoading, ButtonKind.Secondary)
}

private fun notificationTitle(type: String) = when (type) {
    "friend_request" -> "New friend request"
    "friend_accepted" -> "Friend request accepted"
    "battle_invitation" -> "Battle invitation"
    "challenge_accepted" -> "Challenge accepted"
    "challenge_declined" -> "Challenge declined"
    "rematch_invitation" -> "Rematch invitation"
    else -> "Turnix update"
}
