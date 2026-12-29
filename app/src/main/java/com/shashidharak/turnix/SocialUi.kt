package com.shashidharak.turnix

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun FriendsScreen(vm: TurnixViewModel) {
    if(vm.socialLoading&&vm.publicPlayerId==null)SkeletonScreen("profile")
    SocialPageState(vm)
    vm.publicPlayerId?.let { Info("Your player ID", "Share $it so friends can find you.") }
    OutlinedTextField(vm.friendSearch, vm::onFriendSearchChanged, Modifier.fillMaxWidth(),
        label = { Text("Search exact player ID") }, singleLine = true)
    Action("Find player", vm::searchFriend, vm.friendSearch.length == 10 && !vm.socialLoading)
    vm.friendSearchResult?.let { card ->
        SocialPlayerCard(card) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Send request", { vm.sendFriendRequest(card) }, !vm.socialLoading)
                TextButton(onClick = { vm.blockPlayer(card) }, enabled = !vm.socialLoading) { Text("Block") }
            }
        }
    }
    Text("Friend requests", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (vm.friendRequests.isEmpty()) Info("No pending requests", "New friend requests will appear here.")
    vm.friendRequests.forEach { request ->
        SocialPlayerCard(request.card) {
            if (request.outgoing) {
                Text("Request sent", color = Muted)
                Action("Cancel request", { vm.respondFriendRequest(request, false) }, !vm.socialLoading, ButtonKind.Secondary)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Accept", { vm.respondFriendRequest(request, true) }, !vm.socialLoading)
                Action("Reject", { vm.respondFriendRequest(request, false) }, !vm.socialLoading, ButtonKind.Secondary)
            }
        }
    }
    Text("Friends · ${vm.friendRows.size}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    if (vm.friendRows.isEmpty()) Info("Your friends list is empty", "Search using a player ID to add friends.")
    vm.friendRows.forEach { card ->
        SocialPlayerCard(card) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Challenge", { vm.challengeFriend(card, vm.selectedGame) }, !vm.socialLoading)
                TextButton(onClick = { vm.removeFriend(card) }, enabled = !vm.socialLoading) { Text("Remove") }
                TextButton(onClick = { vm.blockPlayer(card) }, enabled = !vm.socialLoading) { Text("Block") }
            }
        }
    }
    if(vm.friendHasMore)Action(if(vm.socialLoading)"Loading…" else "Load more friends",vm::loadMoreFriends,!vm.socialLoading,ButtonKind.Secondary)
}

@Composable
private fun SocialPageState(vm: TurnixViewModel) {
    if (vm.socialLoading) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
    vm.socialMessage?.let { Info(if (vm.socialError) "Could not complete" else "Turnix", it) }
    if (vm.socialError) Action("Retry", vm::refreshSocial, !vm.socialLoading, ButtonKind.Secondary)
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
    Text("Private battle", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
    Text("Choose a game, create a six-character code, then both players mark Ready.", color = Muted)
    GameKind.entries.forEach { game ->
        OutlinedButton(onClick = { vm.createRoom(game) }, enabled = !vm.socialLoading,
            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Create ${game.title} room") }
    }
    OutlinedTextField(vm.roomInput, vm::onRoomInputChanged, Modifier.fillMaxWidth(),
        label = { Text("Room code") }, singleLine = true)
    Action("Join room", vm::joinRoom, vm.roomInput.length == 6 && !vm.socialLoading)
    vm.roomCode.takeIf(String::isNotBlank)?.let { code ->
        val clipboard = LocalClipboardManager.current
        val context = LocalContext.current
        CardBox(shape = RoundedCornerShape(22.dp)) {
            Text("Room code", color = Muted)
            Text(code, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = Mint)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text("Copy code") }
                OutlinedButton(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "Join my Turnix battle with room code $code")
                    }, "Share room code"))
                }) { Text("Share") }
            }
            vm.roomState?.let { room ->
                Text(room.game.title, fontWeight = FontWeight.Bold)
                Text("${room.hostName} · ${if (room.hostReady) "Ready" else "Not ready"}")
                Text("${room.guestName} · ${if (room.guestReady) "Ready" else "Not ready"}")
                if (room.status == "waiting") Action("Ready", vm::setRoomReady, !vm.socialLoading)
                if (room.status == "active") Info("Battle starting", "The server has opened your private match.")
            }
        }
    }
    vm.socialMessage?.let { Info(if (vm.roomError) "Room issue" else "Room", it) }
}

@Composable
internal fun ChallengesScreen(vm: TurnixViewModel) {
    Text("Friend challenges", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
    Text("Choose a friend from Friends to send a challenge. Invitations expire automatically.", color = Muted)
    if (vm.socialLoading&&vm.challengeInvites.isEmpty())SkeletonScreen("matches")
    else if (vm.challengeInvites.isEmpty()) Info("No incoming challenges", "Accepted invitations open in the game screen.")
    vm.challengeInvites.forEach { invite ->
        CardBox {
            Text("${invite.fromName} challenged you", fontWeight = FontWeight.Bold)
            Text("${invite.game.title} · Expires ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(invite.expiresAt))}", color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("Accept", { vm.respondChallenge(invite, true) }, !vm.socialLoading)
                Action("Decline", { vm.respondChallenge(invite, false) }, !vm.socialLoading, ButtonKind.Secondary)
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
    Text("Notifications", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
    if (vm.socialLoading && vm.notifications.isEmpty()) repeat(3) { CardBox { Text("Loading notifications…", color = Muted) } }
    if (!vm.socialLoading && vm.notifications.isEmpty() && vm.announcements.isEmpty())
        Info("You’re all caught up", "Friend requests, invitations and announcements will appear here.")
    vm.notifications.forEach { item ->
        CardBox {
            Text(notificationTitle(item.type), fontWeight = FontWeight.Bold)
            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.createdAt)), color = Muted, fontSize = 12.sp)
            when (item.type) {
                "friend_request", "friend_accepted" -> Action("Open friends", { vm.go(Page.Friends) })
                "battle_invitation" -> item.challengeId?.let { id ->
                    Action("Open challenge", { vm.go(Page.Challenges) })
                }
                "rematch_invitation" -> item.sourceMatchId?.let { source ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action("Accept rematch", { vm.respondRematch(source, true) }, !vm.socialLoading)
                        Action("Decline", { vm.respondRematch(source, false) }, !vm.socialLoading, ButtonKind.Secondary)
                    }
                }
                "challenge_accepted", "rematch_accepted" -> item.matchId?.let { Action("Open battle", { vm.openSocialMatch(it) }) }
            }
        }
    }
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
