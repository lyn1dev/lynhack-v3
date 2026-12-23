# My Mod

## Setup

For setup instructions, please see the [Fabric Documentation page](https://docs.fabricmc.net/develop/getting-started/creating-a-project#setting-up) related to the IDE that you are using.

## Virtual keyboard (`dev.lyn1.mymod.input`)

Presses keys and mouse buttons inside the game at exact milliseconds, the way a physical keyboard would. The events go
through the game's own input handlers, so key bindings, clicks, screens, chat and key repeat all behave normally. On
Windows, when *External keystrokes (Windows)* is enabled (on by default) and the Minecraft window is focused, every
press and release is also mirrored synchronously through Win32 `SendInput` with zero delay so external tools (like
Medal) and GLFW-level keystroke mods (`glfwGetKey`/`glfwGetMouseButton` and GLFW callback wrappers) see the presses
immediately; the OS echo is filtered at `KeyboardHandler`/`MouseHandler` so the game never double-processes a key. No OS
input is sent while unfocused or during self-tests, and all held OS keys are released immediately on focus loss, bot
off, disconnect or JVM shutdown.

```java
Keys.press(GameKeys.jump(), 65);                  // jump now, hold 65 ms (follows the jump key binding)
Keys.pressIn(VKey.W, 120, 400);                   // W in 120 ms, held 400 ms
Keys.pressAt(VKey.MOUSE_LEFT, gameMs, 1);         // a 1 ms click at an exact game-clock time
PressHandle sneak = Keys.hold(GameKeys.sneak());  // held until sneak.release()
Keys.pressThisTick(GameKeys.jump(), 1);           // guaranteed to be seen by the tick that's running (or the next)
Keys.chord(50, VKey.LEFT_CONTROL, VKey.A);
Keys.type("gg", 40);                              // real key presses + characters (open a text box first)
```

- **Timing rule:** times are on the game clock (`Util.getMillis()`). Tick k sees a key down iff some press of it has
  `down <= B_k < up`, and it gets one click per press in `(B_k-1, B_k]`. `B_k` is when the frame timer made tick k
  due (`Keys.nextTickBoundaryMs()` predicts the next one). This holds at any frame rate.
- **Threads:** every `Keys` method can be called from any thread, e.g. the network thread. Callbacks
  (`PressOpts.onDown/onUp`) run on the game thread.
- **Hardware rules:** overlapping presses of one key merge (`PressOpts.retrigger(true)` re-presses instead).
  Releases come before presses in the same ms. Held keys auto-repeat like Windows (500 ms, then every 33 ms), which
  `PressOpts.repeat(false)` turns off. Chars use a US layout.
- **Checks:** `./gradlew test` runs the simulations against the real `DeltaTracker.Timer`. `./gradlew runKeyboardSelfTest`
  opens the game, runs a few minutes of timed presses at 10 to max fps in a temporary flat world, writes
  `run/mymod-keyboard-selftest.txt` and quits. Don't touch the window while it runs.

## Jump reset (`dev.lyn1.mymod.bot.jumpreset`)

When the bot is sprint-hit while it sprints on the ground, it presses jump so the jump runs on the first client tick
after the knockback.

1. **Detect** (network thread): one hit's knockback sound, damage event, hurt animation and velocity, in that order and
   within the burst window. Normal hits, crits and sweeps have no knockback sound, so they are skipped.
2. **Check**: the bot is on the ground, the knockback launched it (vy > 0), and it is sprinting.
3. **FOV**: the attacker's hitbox is inside the bot's view frustum (optionally also in line of sight).
   Optionally (*Don't jump reset stun hits*), the bot also skips hits it could not hit back, see *Stun hits* below.
4. **Rolls**:
   - *Attempt chance* decides whether the bot tries at all (90% = 9 of 10 such hits).
   - *Success chance* decides whether an attempt is on time (60% = 6 of 10 attempts work).
5. **Press**:
   - **On time:** jump at a random ms between the knockback's arrival and the last ms the next tick can still see.
     If the knockback arrives after that tick's boundary but before the tick runs (low fps), the press is forced into
     that tick and the log says so.
   - **Late (a failed jump reset):** jump a random *Min lateness* (1) to *Max lateness* (50) ms after the last ms that tick can see.
     The next tick sees it, but by then the knockback has lifted the bot off the ground, so it doesn't jump. This press
     is planned when the target tick starts, from the boundary that tick really uses, so it can never land in time by
     accident.
   - Either way, the key is held 60 to 70 ms.

**Config:** Mod Menu → My Mod → *PvP Bot Settings* → *Jump Reset*. It is saved to `config/mymod-bot.json5` in the game
folder.

**Stun hits:** a stun hit is a hit from further away than you can hit back, mostly because of ping desync. Jump
resetting one only keeps you in place for the attacker's next hit, so with *Don't jump reset stun hits* on, the bot
skips it.
- **How it is checked:** the bot uses its own view of the attacker, so the ping delay is included, and its eye position
  before the knockback moves it.
  - Best aim is the nearest point of the attacker's hitbox. If that point is not closer than the reach, the bot can't
    hit back: `min(Stun hit distance, 3.0)`, where 3.0 is the player's entity interaction range.
  - If a block hides the nearest point, the bot tries aim lines to a grid of points on each hitbox face that faces it,
    so a block in front of only part of the attacker doesn't count. If blocks stop every line, it is a stun hit too.
  - It follows the game's attack raycast: a line hits where it enters the hitbox, that must be closer than the reach,
    and a block hit at exactly that distance counts as blocked.
- **Settings:** under *Behaviour*:
  - *Don't jump reset stun hits* (yes/no, default no)
  - *Stun hit distance* (slider 2.50 to 3.00 blocks, default 2.85)
- **Log:** measured for every hit from a player, option on or off. Each attempt's block has a `reach` line after
  `checks` (SKIP lines are one line; the CSV has the numbers for every hit):
  `reach    hitbox 2.20 blocks from the eye (stun hit from 2.85) -> reachable, aim at the nearest point (2.20 blocks, 1 ray)`.
  A stun hit ends `-> out of range: STUN HIT, skipped`, or `-> blocked by blocks: STUN HIT, attempted anyway (Skip stun
  hits is off)` when the option is off. A skipped hit shows `SKIP - stun hit: attacker's hitbox 3.40 blocks away,
  beyond the stun-hit distance 2.85` (or `stun hit: blocks stop every aim line to the attacker (...)`). The chat line
  of an attempted stun hit gets ` (stun hit)`. The CSV has `reachVerdict`, `reachDistance`, `reach`,
  `reachAimDistance`, `reachRays`, `stunHit` and `stunSkipped` after `losClear`.
- **Testing in-game:** hit the bot from about 3.5 to 4 blocks away.
  - Option off: the log says `STUN HIT, attempted anyway`.
  - Option on: it says `SKIP - stun hit`.
  - From 2.5 blocks it still jump resets.

**Testing against yourself on a local server:**
- Dev clients log in offline, so set `online-mode=false` on the server.
- On the bot client:
  - set *Attempt chance* to 100%, and *Success chance* to 100% (every hit reset), 0% (every attempt late), or anything
    in between
  - press F3+P so it keeps playing when its window loses focus
  - press J (*Test walk*): it holds W + sprint until you press J again (the bot must be on: Caps Lock on)
- Sprint-hit the bot from the front. It must see you, or the log says `attacker outside the FOV`.

**Log:** `logs/mymod-jumpreset.log` in the game folder (`run/logs/` for `./gradlew runClient`) has one block per hit.
`logs/mymod-jumpreset.csv` has the same data, one row per hit. Times are in ms relative to the arrival of the velocity
packet (t0):

```
[JumpReset #2] OK - jumped on tick 297, the first tick after the knockback (press 33.000 ms before the boundary)
  packets  sound -0.063 | damage -0.039 | hurt -0.006 | velocity +0.000 ms  (t0 = 19458.212 ms game clock)
  arrival  8.211 ms into its tick; tick 297 is due at +41.789 ms
  applied  +2.928 ms at frame start (last tick 296, 0 ticks due this frame, 50.0 ms/tick)
  checks   ground yes | vy 0.400 | sprinting yes | attacker JRTestAttacker #3, 0.28 blocks from the sound | FOV yes, ...
  plan     window [-0.212, +41.788] ms -> press at +8.788 ms (RANDOM), hold 70 ms, must be seen by tick 297
  press    down at +8.788 ms, delivered +9.370 ms (frame start), first seen by tick 297
  jump     tick 297 at +50.829 ms: vy 0.400 -> 0.420, boost 0.200 b/t (ground yes, sprinting yes, noJumpDelay 0)
  release  up at +78.788 ms, delivered +81.911 ms, first seen by tick 298 (held 70 ms, 1 ticks)
```

- **First line:** the result.
  - `OK`: an on-time attempt, and the jump ran on the first tick after the knockback.
  - `LATE`: a planned late attempt worked as intended. It shows how many ms after the boundary the press came and
    which tick saw it.
  - Errors, which should not appear: `MISS` (an on-time attempt didn't jump on that tick), `WRONG TICK` (it jumped on
    a later tick), `NOT LATE` (a late attempt reached the target tick anyway).
  - Hits the bot didn't try show as one `SKIP - <reason>` line. That includes `attempt roll`.
- **packets:** when each packet arrived.
- **arrival:** where in the tick the knockback landed, and when the next tick is due.
- **applied:** when the game thread applied the knockback.
- **checks:** steps 2 and 3, and both rolls.
- **reach:** for every hit from a player, whether or not *Don't jump reset stun hits* is on: how far the attacker's
  hitbox is and whether the bot could hit back (see *Stun hits*).
- **plan:** the press window, the chosen press time and its mode:
  - `RANDOM` is a normal pick.
  - `ELAPSED` means the picked ms had already passed when the knockback was applied, so the press counts at that ms.
  - `ASAP` means no time was left, so the press is forced into the tick.
- **press / release:** the key on the keyboard's timeline, and which tick first saw it.
- **jump:** the tick that jumped, the vertical speed before and after, and the sprint-jump boost. For a late attempt it
  shows `none` and what the target tick saw (`input.jump no, keyJump no`).
- **totals:** since joining the world, sprint hits that passed every check, how many were attempted, and how many of
  those were on time. Use it to check the two chances.

**Checks:**
- `./gradlew test` runs the unit tests and a simulation of 14 frame-rate profiles.
- `./gradlew runJumpResetSelfTest` opens the game and fakes:
  - 60 on-time sprint hits at 260, 144, 60, 30 and 10 fps
  - 20 late attempts at 144 and 10 fps
  - 12 mixed attempts at 60 fps
  - 14 hits that must be skipped
  - stun hits, a raycast against real blocks, and the targeting rules (a second fake player, switching, death,
    teleports, leaving, the bot switched off and on, the bot teleported). The switch is driven by the test, not by
    your Caps Lock, and the report shows whether Caps Lock could be read.

  It feeds them through the real packet handlers in a temporary flat world, writes
  `run/mymod-jumpreset-selftest.txt` and quits.

## Targeting (`dev.lyn1.mymod.bot.target`)

The bot fights one target at a time. The rules live in `TargetTracker` (no game types, unit tested), and `BotTarget`
feeds it from the game.

- **Choosing:** the first player the bot hits, or the first player whose damage hits the bot (any damage caused by that
  player), becomes the target. Whenever the bot hits a different player, that player becomes the target. Another
  player hurting the bot does not change it.
- **Jump resets:** they only happen against the target. A hit from anyone else is logged as
  `SKIP - not the target (the target is Steve #57)`.
- **Clearing:** the target is cleared when it dies, leaves (out of render distance, or off the server), or is
  teleported (moved more than *Teleport distance* in one tick, measured on its server position rather than the smoothed
  on-screen one). It is also cleared when the bot dies, respawns or changes world, is teleported, or disconnects.
- **Log:** every change is a line in `logs/mymod-jumpreset.log`, and also goes to chat if *Log to chat* is on:
  `[Target] set: Steve #57 (they hurt the bot)`,
  `[Target] switched: Steve #57 -> Alex #80 (the bot hit them)`,
  `[Target] cleared: Steve #57 (the target died)`.
- **For fight code:** `BotTarget.target()` returns the target player (or null). There are also
  `BotTarget.isTarget(entity)`, `BotTarget.set(player)` and `BotTarget.clear(reason)`.
- **Config:** *PvP Bot Settings* → *Targeting* → *Teleport distance* (4 to 64 blocks, default 10).

**Bot on/off = Caps Lock:** on the bot's PC, Caps Lock on means the bot is on, and Caps Lock off means it is off.
The keyboard light shows the state, and the bot window doesn't need focus. A background thread reads Caps Lock every
20 ms (Windows `GetKeyState`, through the JNA that ships with Minecraft), and the bot follows it at the next tick end.
- While the bot is off, the mod does nothing: no target, no jump resets, and the test walk key J doesn't work.
- Every switch clears the target. Switching off also stops a running jump reset and the test walk.
- It is logged as `[Bot] turned OFF (Caps Lock off)`.
- Not on Windows, or if Caps Lock can't be read, the bot stays on.

## Fight back (`dev.lyn1.mymod.bot.fight`)

While the bot is on (Caps Lock), it attacks its target with **sprint hits** and **crits**. With no target, it attacks the first player under its crosshair when a hit is possible, and that player becomes the target. With a target, it only clicks when the crosshair is on the target, so it never switches by itself (switching takes a manual attack on someone else, and clearing works as described under Targeting).

The check runs at the end of every client tick. A click pressed then is read at the start of the next tick, before anything moves, so the state checked is the state the attack is made with. "Under the crosshair" uses the game's own pick (`LocalPlayer.raycastHitResult`): within reach (3 blocks), with no block in front.

| Hit | Conditions (all needed) | Reaction |
|---|---|---|
| Sprint hit | the **server** sees the bot sprinting (see below); attack charge above 90% (`getAttackStrengthScale(0.5) > 0.9`, which is 11 ticks or 550 ms for a sword); not falling (on the ground, or vertical velocity of at least 0); target under the crosshair | 0–5 ms when the target comes into reach from outside while moving steadily across the bot's view; otherwise 15–55 ms, closer to 55 the more erratic that movement is |
| Crit | the server does **not** see the bot sprinting (a desynced sprint counts as not sprinting); charge above 90%; in the air with a fall distance above 0 (exactly vanilla's check: velocity does not matter, so a bot knocked upward mid-fall still crits until it lands); not climbing, in water, blind or riding; target under the crosshair | 1–10 ms |

On the ground, vanilla gravity leaves a small negative vertical velocity every tick, so "on the ground" counts as not falling for sprint hits.

**First hit.** Opening with a crit is the meta, and a sprint hit thrown on the way up from a jump is a bad opener. So while the first hit on a target is still to come, a sprint hit also needs the bot on the ground; crits are unchanged. The first hit is armed when there is no target, when the target is new, or when the target is further than `firstHitDistance` (4.5 blocks by default, from the bot's eye to the target's hitbox). It ends when the bot lands any hit on the target. Log lines mark it with `FIRST HIT` and `[first hit]`. Releasing W in the air to land the crit comes with movement, later.

**Click timing (hold, then commit).** The game reads clicks only at the start of a tick, with the crosshair as it is then. So the bot checks at every frame start and at every tick end, not only once per tick. When every condition comes true (say at ms 13 of a tick), the bot takes its reaction time (say 21 ms, so ready at ms 34). It then picks a send time between ms 35 (always at least +1 ms) and ms 49, the last ms that tick reads. The pick is `49 - (49 - 35) * u^2` for a random u, so sends land near ms 49 more often. The conditions must hold from ms 13 until the send time; if anything breaks first (the crosshair leaves the target, the hit type changes, the charge or sprint state changes), the click is cancelled (`hold broken` in the log) and the bot waits for the conditions to come true again. If the reaction leaves no room in the tick, the send time moves to a later tick and the conditions must hold until then. Once sent, the click can't be taken back: if the crosshair moves between the send time and the tick read, it whiffs, like a real player's click.

**Sprint desync.** The client only tells the server about sprinting when its own sprint flag changes. After a full-charge sprint hit, the server turns the attacker's sprint off. The client turns its own sprint off too, but with the sprint key held it turns it back on within the same tick, before it compares the flag with what it last sent. So nothing is sent, and while W and sprint stay held the next hits land without the sprint bonus. `ServerSprintMirror` follows what the server sees: it is on after START_SPRINTING, off after STOP_SPRINTING, and off after the bot's own full-charge sprint hit. Only releasing W or sprint (a W tap) puts it back in step. The bot does not W-tap yet (movement comes later), so after a sprint hit it waits.

**Reach sense.** When the look ray enters the target's hitbox just past reach (up to `missBand`, 0.2 blocks, with no block in front) and a hit would otherwise be thrown, the bot rolls `missChance` (8%) once per time the target enters that band. On a success it clicks anyway, as if the target were hittable. The click whiffs and resets the attack charge.

The attack key is held for a random time between the jump key's minimum and maximum hold. Every click and every attack (with what the server makes of it: sprint hit, crit, normal or weak hit, and any desync) goes to `logs/mymod-fight.log`, and also to chat with `fightLogToChat`. All of the settings are in the **Fight back** group of the config screen.

## License

This template is available under the CC0 license. Feel free to learn from it and incorporate it in your own projects.
