# Turnix screen inventory

Every row has Compose implementation coverage. Device screenshots, visual inspection, TalkBack and large-text checks, and frame timing remain pending for all rows. Some rows are states of the same navigation destination.

| Area | Screen or state | Implementation |
| --- | --- | --- |
| Account | Splash / account loading | System launch background, cold-start logo and scoped account loading or recovery. |
| Account | Google sign-in | Compact raised sign-in panel and outlined brand accent. |
| Navigation | Play dashboard | Featured game header, clay daily goals, two-column game library and separate community links. |
| Navigation | Right account drawer | Compact horizontal identity, clay wallet, inset selection and collapsible routes. |
| Navigation | Drawer / More features expanded | Additional destinations in compact rows, above fixed sign out. |
| Navigation | Bottom navigation | Raised Play / Coins / Profile bar with recessed selected tab. |
| Account | My profile | Horizontal account header, seasonal medal, streak and wallet tiles, and private account details. |
| Rewards | Coin wallet | Gold balance card with a once-per-visit coin and a primary history action. |
| Rewards | Transaction history | Inset rows with transaction-type artwork and accessible amounts, refresh and pagination. |
| Rewards | History / empty | Illustrated confirmed empty state. |
| Rewards | History / sync and error | Cached entries with sync status or explicit retry. |
| Rewards | Daily check-in | Reward hero and seven tiles with distinct credited, available and upcoming labels. |
| Rewards | Daily check-in / credited | Server-confirmed coin and completion motion. |
| Rewards | Login streak | Hero flame, streak summary and recessed seven-day check-in calendar. |
| Rewards | Missions / daily | Segmented scope, compact status cards and recessed progress. |
| Rewards | Missions / weekly | Weekly mission scope in the same reusable layout. |
| Rewards | Missions / monthly | Monthly mission scope in the same reusable layout. |
| Rewards | Mission reward / rank-up | Clay completion panel, verified XP and optional new medal. |
| Rewards | Season rank | Rank hero, progress to the next tier and labeled locked and unlocked ranks. |
| Rewards | Medal archive | Clay collection rows from existing archived seasons and a confirmed empty state. |
| Rewards | Season calendar | Four quarter cards, exact IST date spans and current-quarter label. |
| Community | Leaderboard / Today | Soft segmented control, sculpted podium, personal rank and inset rows. |
| Community | Leaderboard / week | Period-specific rankings and cached list. |
| Community | Leaderboard / quarter | Period-specific rankings and cached list. |
| Community | Leaderboard / all time | Period-specific rankings and cached list. |
| Community | Refer & Earn | Gift feature card, inset referral code, raised sharing and progress history. |
| Community | Referral code dialog | Rounded system-themed dialog and inset entry field. |
| Community | Friends / search and requests | Player ID, search, avatar cards and reachable request and friend actions. |
| Community | Private room / join or create | Code entry above the six room creation actions. |
| Community | Private room / lobby | Inset room code, copy and share, and separate player readiness rows. |
| Community | Challenges | Distinct incoming and sent invitations, expiration and reply actions. |
| Community | Notification centre | Activity and announcements with a visible New label for unread entries. |
| Games | Game mode selection | Original game art or preview board, accessible mode cards and game instructions. |
| Games | Matchmaking / searching or expired | Two player tiles, bounded search motion, reward timer and cancel action. |
| Games | Tic Tac Toe / online | Recessed 3 × 3 board, raised occupied tiles and highlighted winning cells. |
| Games | Tic Tac Toe / computer | Shared board and practice controls. |
| Games | Connect Four / online | Inset circular slots, clay discs and existing drop animation. |
| Games | Connect Four / computer | Same board and computer-turn feedback. |
| Games | Hero Duel / online | Paired hero cards, inset health bars and attack, guard, heal and power controls. |
| Games | Hero Duel / computer | Same combat layout and practice actions. |
| Games | Number Duel / online | Shared total and inset keypad with raised move controls. |
| Games | Number Duel / computer | Same score and number-entry layout. |
| Games | Dots & Boxes / online | Recessed board, accessible edges and text labels on completed boxes. |
| Games | Dots & Boxes / computer | Same board, edge targets and practice feedback. |
| Games | Mini Battleship / fleet placement | Inset fleet grid with selected tile and raised private ships. |
| Games | Mini Battleship / online | Fleet and targeting grids with distinct hit and miss symbols. |
| Games | Mini Battleship / computer | Same grid, fleet setup and practice result. |
| Games | Battle result / victory | Gold clay result panel with server-confirmed reward when applicable. |
| Games | Battle result / defeat | Defeat panel and available next actions. |
| Games | Battle result / draw | Neutral draw panel and available next actions. |
| Games | Battle result / rematch | Existing rematch and waiting actions in the result layout. |
| Games | Leave battle confirmation | Rounded system-themed dialog with labeled actions. |
| Account | Settings | System, Light and Dark selector and grouped existing preferences. |
| Account | Privacy policy | Intro panel and the existing account, game and data disclosures. |
| Account | About Turnix | Raised brand and runtime version card followed by existing app information. |

## Existing surfaces

The inventory covers all app navigation destinations, the OS entry, both app-owned dialogs, tabs, drawer and game result states. Google sign-in, the Android share sheet and the notification permission prompt use system UI. The current app does not expose an admin, blocked-user management or profile edit destination, or a custom bottom sheet. The Friends page retains the existing block action.

Skeletons use screen-shaped placeholder rows and one draw-only phase. Presenting errors or existing cached records continues to follow the destination's current data state. The drawer, splash, wallet, check-in, streak, medal, result and board motion use the existing lifecycle and motion preferences.
