package com.shashidharak.turnix

import androidx.activity.compose.BackHandler
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private val Bg=Color(0xFF101322)
private val Panel=Color(0xFF1D2235)
private val Line=Color(0xFF30374E)
private val Mint=Color(0xFF7BE8CC)
private val Violet=Color(0xFFA994FF)
private val Gold=Color(0xFFFFD47C)
private val White=Color(0xFFF4F6FF)
private val Muted=Color(0xFFA2A9C2)
private val Round=RoundedCornerShape(18.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnixApp(vm:TurnixViewModel,signIn:suspend()->Unit,signOut:suspend()->Unit){
    val drawer=rememberDrawerState(DrawerValue.Closed)
    val scope=rememberCoroutineScope()
    var loginBusy by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val battle=vm.match
    val pageScroll = key(vm.page) { rememberScrollState() }
    LaunchedEffect(vm.page,vm.waitingUntil,battle?.deadlineMs){
        while(vm.page==Page.Queue||vm.page==Page.Online){clock=System.currentTimeMillis();delay(250)}
    }
    val nav=vm.page in listOf(Page.Home,Page.Coins,Page.Profile)
    val main=nav
    fun back(){
        if(vm.busy)return
        when(vm.page){
            Page.Queue->vm.cancelSearch()
            Page.Online->if(vm.match?.status=="active")confirmLeave=true else vm.go(Page.Home)
            Page.Loading,Page.Login,Page.Home->Unit
            else->vm.go(Page.Home)
        }
    }
    BackHandler(vm.page!=Page.Home&&vm.page!=Page.Login&&vm.page!=Page.Loading || drawer.isOpen){
        if(drawer.isOpen)scope.launch{drawer.close()} else back()
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=Mint,onPrimary=Bg,secondary=Violet,background=Bg,surface=Panel,onSurface=White,onBackground=White,surfaceVariant=Line,onSurfaceVariant=Muted,outline=Line)){
        ModalNavigationDrawer(drawerState=drawer,gesturesEnabled=main,drawerContent={
            ModalDrawerSheet(drawerContainerColor=Panel){
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){Logo(48);Spacer(Modifier.width(12.dp));Wordmark(132)}
                    Spacer(Modifier.height(12.dp))
                    Text(vm.profile.name,fontSize=20.sp,fontWeight=FontWeight.SemiBold)
                    Balance(vm.profile.coins)
                    HorizontalDivider(color=Line)
                    listOf(Page.Home to "Play",Page.Coins to "My coins",Page.Profile to "My profile",Page.Settings to "Settings",Page.About to "About").forEach{(p,label)->
                        NavigationDrawerItem(label={Text(label)},selected=vm.page==p,onClick={scope.launch{drawer.close();vm.go(p)}})
                    }
                    OutlinedButton(onClick={scope.launch{drawer.close();signOut()}},enabled=!vm.busy,modifier=Modifier.fillMaxWidth()){Text("Sign out")}
                }
            }
        }){
            Scaffold(containerColor=Bg,topBar={
                if(vm.page!=Page.Login&&vm.page!=Page.Loading){
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick={if(main)scope.launch{drawer.open()}else back()},enabled=!vm.busy){Text(if(main)"Menu" else "Back")}
                        Text(when(vm.page){Page.Home->"Turnix";Page.Queue->"Online battle";Page.Online->if(battle?.status in listOf("won","draw","abandoned","expired")) "Battle result" else "Online duel";Page.Practice->"Practice duel";Page.Coins->"My coins";Page.Profile->"My profile";Page.Settings->"Settings";Page.About->"About";else->""},fontSize=22.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                        if(main)Balance(vm.profile.coins)
                    }
                }
            },bottomBar={
                if(nav) NavigationBar(containerColor=Panel){
                    listOf(Triple(Page.Home,"Play","✕"),Triple(Page.Coins,"Coins","◉"),Triple(Page.Profile,"Profile","○")).forEach{(p,label,icon)->
                        NavigationBarItem(selected=vm.page==p,onClick={vm.go(p)},icon={Text(icon,fontSize=23.sp)},label={Text(label)})
                    }
                }
            }) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).padding(horizontal=22.dp).verticalScroll(pageScroll),verticalArrangement=Arrangement.spacedBy(16.dp)){
                    Spacer(Modifier.height(6.dp))
                    vm.message?.let{ error ->
                        Card(colors=CardDefaults.cardColors(containerColor=Color(0xFF472B36))){
                            Column(Modifier.padding(14.dp)){Text(error,color=White);TextButton(onClick=vm::clearMessage){Text("Dismiss")}}
                        }
                    }
                    if(vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Mint)
                    when(vm.page){
                        Page.Login->{
                            Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.fillMaxWidth().padding(top=52.dp)){
                                BrandLockup(140)
                                Spacer(Modifier.height(54.dp))
                                Button(onClick={scope.launch{
                                    loginBusy=true
                                    try{signIn()}catch(_:GetCredentialCancellationException){vm.showMessage("Google sign-in canceled.")}catch(e:CancellationException){throw e}catch(e:Exception){vm.showMessage(e.localizedMessage?:"Google sign-in failed.")}finally{loginBusy=false}
                                }},enabled=!loginBusy,modifier=Modifier.fillMaxWidth().height(56.dp),colors=ButtonDefaults.buttonColors(containerColor=White,contentColor=Bg)){
                                    Text(if(loginBusy)"Signing in…" else "Continue with Google",fontWeight=FontWeight.Bold)
                                }
                                Text("Sign in to save your progress.",color=Muted,modifier=Modifier.padding(top=20.dp))
                            }
                        }
                        Page.Loading->{
                            Column(Modifier.fillMaxWidth().padding(top=100.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Logo(96);Spacer(Modifier.height(24.dp))
                                if(!vm.accountError){CircularProgressIndicator();Text("Preparing your account…",modifier=Modifier.padding(top=16.dp))}
                                else {Primary("Retry",vm::retryAccount);Secondary("Sign out",{scope.launch{signOut()}})}
                            }
                        }
                        Page.Home->{
                            Text("Ready to make\nyour move?",fontSize=34.sp,lineHeight=39.sp,fontWeight=FontWeight.Black)
                            Surface(color=Panel,shape=Round,modifier=Modifier.fillMaxWidth()){
                                Row(Modifier.padding(20.dp),verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){Text("TIC TAC TOE",color=Mint,fontWeight=FontWeight.Bold,fontSize=13.sp);Spacer(Modifier.height(12.dp));Text("Three in a row.",fontSize=23.sp,fontWeight=FontWeight.Bold);Text("One winning move.",color=Muted)}
                                    Logo(94)
                                }
                            }
                            ModeCard("X","Play online","Real opponent · +10 coins for a win",!vm.busy,vm::findMatch)
                            ModeCard("O","Play computer","Medium bot · no rewards",!vm.busy){vm.go(Page.Practice)}
                        }
                        Page.Queue->{
                            Column(Modifier.fillMaxWidth().padding(top=45.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Image(painterResource(R.drawable.turnix_matchmaking), null, Modifier.size(150.dp))
                                Spacer(Modifier.height(18.dp))
                                Spacer(Modifier.height(18.dp))
                                val remaining=((vm.waitingUntil?.minus(clock)?:0L).coerceAtLeast(0)+999)/1000
                                if (remaining > 0) {
                                    Text("Finding opponent…",fontSize=27.sp,fontWeight=FontWeight.Bold)
                                    Text("Waiting for another player to join.",color=Muted,textAlign=TextAlign.Center)
                                    CircularProgressIndicator(color=Mint, modifier=Modifier.padding(top=14.dp).size(24.dp))
                                }
                                Text(if(remaining>0)"Search expires in ${remaining}s" else "Search expired.",color=Muted,modifier=Modifier.padding(top=12.dp))
                                Spacer(Modifier.height(24.dp))
                                Info("Online reward", "10 coins for a verified win")
                                Spacer(Modifier.height(12.dp))
                                if (remaining == 0L) Primary("Search again", vm::findMatch, !vm.busy)
                                Secondary("Cancel search",vm::cancelSearch,!vm.busy)
                            }
                        }
                        Page.Online->{
                            if (battle == null) {
                                if (vm.matchError) Primary("Retry connection", vm::retryMatch)
                                else { CircularProgressIndicator(); Text("Connecting to match…", color=Muted) }
                                Secondary("Back to home", { vm.go(Page.Home) }, !vm.busy)
                            }
                            else{
                                val me=vm.uid;val mark=if(battle.xUid==me)"X" else "O"
                                val opponent=if(battle.xUid==me)battle.oUid else battle.xUid
                                val opponentMark=if(mark=="X")"O" else "X"
                                val active=battle.status=="active"
                                val waiting=battle.turnUid!=me
                                val remaining=((battle.deadlineMs?.minus(clock)?:0L).coerceAtLeast(0)+999)/1000
                                if (active) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                    PlayerTile("You",mark,active&&!waiting,Modifier.weight(1f))
                                    PlayerTile(battle.names[opponent]?:"Opponent",opponentMark,active&&waiting,Modifier.weight(1f))
                                }
                                val title=when {
                                    battle.cached->"Reconnecting…"
                                    battle.status=="won"&&battle.winnerUid==me->"Victory!"
                                    battle.status=="won"->"Defeat"
                                    battle.status=="draw"->"Draw"
                                    battle.status=="abandoned"->"Match ended"
                                    battle.status=="expired"->"Turn expired"
                                    waiting->"Opponent's turn"
                                    else->"Your turn"
                                }
                                if (!active && !battle.cached && battle.status == "won") {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Mark(if (battle.winnerUid == me) mark else opponentMark, 64)
                                    }
                                }
                                Banner(title,if(active) "Turn timer · ${remaining}s" else if(battle.cached)"Waiting for the server to confirm the result" else if(battle.winnerUid==me&&battle.status=="won")"+10 coins · verified online win" else "No coins awarded")
                                Board(battle.board,battle.line,active&&!waiting&&!vm.busy&&!battle.cached&&remaining>0,vm.haptics,vm::move)
                                if(active){
                                    if(remaining==0L)Primary("End expired match",{vm.leave(true)},!vm.busy&&!battle.cached)
                                    Secondary("Leave match",{confirmLeave=true},!vm.busy)
                                }else{
                                    Primary("Play again",vm::findMatch,!vm.busy&&!battle.cached)
                                    Secondary("Back to home",{vm.go(Page.Home)},!vm.busy)
                                }
                            }
                        }
                        Page.Practice->{
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                PlayerTile("You","X",!vm.botThinking,Modifier.weight(1f));PlayerTile("Computer","O",vm.botThinking,Modifier.weight(1f))
                            }
                            val win=TicTacToe.winner(vm.botBoard);val done=TicTacToe.done(vm.botBoard)
                            Banner(if(done)when(win){"X"->"You won!";"O"->"Computer wins";else->"Draw"} else if(vm.botThinking)"Computer is thinking…" else "Your turn","Medium difficulty · no coins")
                            Board(vm.botBoard,TicTacToe.winningLine(vm.botBoard),!done&&!vm.botThinking,vm.haptics,vm::botMove)
                            Primary(if(done)"Play again" else "Restart practice",vm::resetBot)
                            Secondary("Back to home",{vm.go(Page.Home)})
                        }
                        Page.Coins->{
                            Card(colors=CardDefaults.cardColors(containerColor=Panel),modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(20.dp)){Text("Available balance",color=Muted);Row(verticalAlignment=Alignment.CenterVertically){CoinArt(38);Spacer(Modifier.width(10.dp));Text(vm.profile.coins.toString(),fontSize=48.sp,fontWeight=FontWeight.Black)};Text(if(vm.profileCached) "Last synced balance · offline" else "Earn 10 per verified online win.",color=Muted)}
                            }
                            Text("Coin history",fontSize=22.sp,fontWeight=FontWeight.Bold)
                            if(vm.historyLoading)CircularProgressIndicator()
                            else if(vm.historyError)Secondary("Retry coin history", vm::listenHistory)
                            else if(vm.history.isEmpty()) {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment=Alignment.CenterHorizontally) {
                                    Image(painterResource(R.drawable.turnix_empty_history), null, Modifier.size(96.dp))
                                    Text("No transactions yet", fontWeight=FontWeight.Bold)
                                    Text("Win an online battle to earn your first coins.", color=Muted, textAlign=TextAlign.Center)
                                }
                            }
                            else vm.history.forEach{entry->
                                Surface(shape=Round,color=Panel,modifier=Modifier.fillMaxWidth()){
                                    Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                                        Mark("X",28);Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)){Text("Online victory",fontWeight=FontWeight.Bold);Text(entry.date?.let{DateFormat.getDateTimeInstance().format(Date(it))}?:"Verified match",fontSize=12.sp,color=Muted)}
                                        Text("+${entry.amount}",color=Mint,fontWeight=FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Page.Profile->{
                            Surface(color=Panel,shape=Round,modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(24.dp).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                                    Box(Modifier.size(90.dp).clip(CircleShape).background(Line),contentAlignment=Alignment.Center){Text(vm.profile.name.take(1).uppercase(),fontSize=38.sp,color=Mint,fontWeight=FontWeight.Bold)}
                                    Spacer(Modifier.height(12.dp));Text(vm.profile.name,fontSize=24.sp,fontWeight=FontWeight.Bold);Text("Google account",color=Muted)
                                }
                            }
                            Info("Email",vm.profile.email);Info("Role",vm.profile.role);Info("Coins",vm.profile.coins.toString())
                            Secondary("Settings",{vm.go(Page.Settings)})
                        }
                        Page.Settings->{
                            Surface(color=Panel,shape=Round,modifier=Modifier.fillMaxWidth()){
                                Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){Text("Vibration",fontWeight=FontWeight.Bold);Text("Haptic feedback on moves",color=Muted,fontSize=13.sp)}
                                    Switch(checked=vm.haptics,onCheckedChange=vm::setVibration,modifier=Modifier.semantics { contentDescription = "Move vibration" })
                                }
                            }
                            Secondary("My profile",{vm.go(Page.Profile)});Secondary("About Turnix",{vm.go(Page.About)})
                            Secondary("Sign out",{scope.launch{signOut()}})
                        }
                        Page.About->{
                            Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){BrandLockup(96);Spacer(Modifier.height(12.dp));Text("Version 1.0 · Tic Tac Toe",color=Muted)}
                            Info("How to play","Take turns placing one mark. Complete a row, column or diagonal to win.")
                            Info("Online rewards","Verified online wins earn 10 coins. Draws, losses and abandoned matches earn nothing.")
                            Info("Practice","Challenge a medium computer opponent without affecting your coin balance.")
                            Info("Coins","Virtual coins only in v1. Gift-card redemption is not available.")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
        if(confirmLeave)AlertDialog(onDismissRequest={confirmLeave=false},title={Text("Leave battle?")},text={Text("The match will end without a coin reward for either player.")},confirmButton={TextButton(onClick={confirmLeave=false;vm.leave()}){Text("Leave")}},dismissButton={TextButton(onClick={confirmLeave=false}){Text("Keep playing")}})
    }
}
@Composable
private fun BrandLockup(iconSize: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(iconSize)
        Spacer(Modifier.height(12.dp))
        Wordmark(220)
        Text(
            stringResource(R.string.brand_slogan),
            color = Mint,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Logo(size: Int) {
    Image(painterResource(R.drawable.turnix_logo), null, Modifier.size(size.dp))
}

@Composable
private fun Wordmark(width: Int) {
    Image(
        painterResource(R.drawable.turnix_wordmark),
        stringResource(R.string.app_name),
        Modifier.width(width.dp).aspectRatio(300f / 65f)
    )
}

@Composable private fun Mark(mark:String,size:Int){
    if(mark.isNotBlank())Image(painterResource(if(mark=="X")R.drawable.turnix_x else R.drawable.turnix_o),contentDescription=mark,modifier=Modifier.size(size.dp))
}
@Composable private fun CoinArt(size:Int){Image(painterResource(R.drawable.turnix_coin),contentDescription="Coins",modifier=Modifier.size(size.dp))}
@Composable private fun Balance(coins:Long){Surface(color=Panel,shape=CircleShape){Row(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){CoinArt(21);Spacer(Modifier.width(6.dp));Text(coins.toString(),color=Gold,fontWeight=FontWeight.Bold)}}}
@Composable private fun Primary(text:String,action:()->Unit,enabled:Boolean=true){Button(onClick=action,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=54.dp),shape=Round){Text(text,fontWeight=FontWeight.Bold)}}
@Composable private fun Secondary(text:String,action:()->Unit,enabled:Boolean=true){OutlinedButton(onClick=action,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=Round){Text(text)}}
@Composable private fun Info(label:String,value:String){Surface(color=Panel,shape=Round,modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp)){Text(label,fontWeight=FontWeight.Bold);Spacer(Modifier.height(4.dp));Text(value,color=Muted)}}}
@Composable private fun Banner(title:String,subtitle:String){Surface(color=Color(0xFF263C3A),shape=Round,modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(title,color=Mint,fontSize=22.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center);Text(subtitle,color=White,fontSize=13.sp,textAlign=TextAlign.Center)}}}
@Composable private fun ModeCard(mark:String,title:String,subtitle:String,enabled:Boolean,action:()->Unit){
    Surface(onClick=action,enabled=enabled,color=Panel,shape=Round,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(18.dp),verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(56.dp).clip(Round).background(Line),contentAlignment=Alignment.Center){Mark(mark,36)};Spacer(Modifier.width(14.dp));Column(Modifier.weight(1f)){Text(title,fontSize=19.sp,fontWeight=FontWeight.Bold);Text(subtitle,color=Muted,fontSize=13.sp)};Text("›",fontSize=26.sp,color=Mint)}
    }
}
@Composable private fun PlayerTile(name:String,mark:String,selected:Boolean,modifier:Modifier){
    Surface(color=Panel,shape=Round,modifier=modifier.border(1.dp,if(selected)Mint else Line,Round)){
        Column(Modifier.padding(12.dp)){Row(verticalAlignment=Alignment.CenterVertically){Mark(mark,25);Spacer(Modifier.width(8.dp));Text(name,fontWeight=FontWeight.Bold,maxLines=2)};Text(if(selected)"Playing" else "Waiting",color=if(selected)Mint else Muted,fontSize=12.sp)}
    }
}
@Composable private fun Board(board:List<String>,line:List<Int>,enabled:Boolean,haptic:Boolean,onTap:(Int)->Unit){
    val feedback=LocalHapticFeedback.current
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        Column(Modifier.widthIn(max=400.dp).fillMaxWidth().aspectRatio(1f),verticalArrangement=Arrangement.spacedBy(9.dp)){
            repeat(3){r->
                Row(Modifier.fillMaxWidth().weight(1f),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                    repeat(3){c->
                        val i=r*3+c;val value=board[i]
                        val cellLabel = "Row ${r+1}, column ${c+1}: ${value.ifEmpty { "empty" }}"
                        val anim by animateFloatAsState(if(value.isBlank())0.9f else 1f,label="mark")
                        Box(Modifier.weight(1f).fillMaxHeight().clip(Round).background(if(i in line)Color(0xFF263C3A) else Panel).border(1.dp,if(i in line)Mint else Line,Round)
                            .semantics { contentDescription = cellLabel }
                            .clickable(enabled=enabled&&value.isEmpty(),role=Role.Button,onClickLabel="Place mark at row ${r+1}, column ${c+1}"){if(haptic)feedback.performHapticFeedback(HapticFeedbackType.LongPress);onTap(i)}
                            ,contentAlignment=Alignment.Center){
                            Box(Modifier.fillMaxSize(.65f).scale(anim),contentAlignment=Alignment.Center){
                                if(value.isNotEmpty())Image(painterResource(if(value=="X")R.drawable.turnix_x else R.drawable.turnix_o),contentDescription=null,modifier=Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }
    }
}
