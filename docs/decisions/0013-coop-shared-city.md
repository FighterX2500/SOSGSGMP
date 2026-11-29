# 0013: Co-op, one shared city

Status: Proposed (Stonefletcher fork, 2026-11-29), for the owner's approval · Spec §5 Co-op · Engine: SOSDET's co-op mode (no `Engine.ownCity()`), and a one-line fix in our SOSDET fork's `Engine.resyncLoad` (branch `coop-session`)

## Context

- The mod always runs SOSDET in own-city mode (ADR 0005): each PC runs its player's city, and only the world is lockstep.
- SOSDET's default mode is co-op: without `Engine.ownCity()`, every PC runs the same city and world in lockstep, every player's action in the city is a command applied at one step on every PC, and the state hash covers the city too. Players asked for a game where friends build one city together.
- Own-city mode gives each player a human slot, and the mod reads a player's slot as both their human and their PC's engine number (`FactionStep.slotOf`). The engine links, the pace, the hashes and the logs are keyed by the PC number.
- Every player places their own landing party at step 0 in own-city mode. In co-op only one city exists, and a landing placed on one PC changes the city there only, outside any step.
- `Engine.resyncSave` and `resyncLoad` save and load the whole game at a step with no own cities; `worldResyncSave` refuses co-op, and `resyncLoad` did not end a desync hold the way `worldResyncLoad` does.

## Decision

- **A lobby setting.** `LobbySettings.coop`, carried in the Welcome (protocol 38), chosen on Create Lobby as the world row's third choice. Not with a living world, nor at a resume.
- **Setup.** `FactionStep.coopHost` and `coopJoiner`: only the host picks and is ready, the world is built with the host's pick alone (slot 0), and every player still gets a slot 0 to N-1, which is only their PC's number. `FactionStep.humanSlotOf` is 0 for every player in co-op; play-time code that means "this player's faction" reads it instead of `slotOf`.
- **Session.** `WorldSetupAdapter.beginSession` skips `Engine.ownCity()` and local battles; `humans` sets `pcHuman(pc, 0)` for every PC. No city reports go out (`reportsOut` refuses co-op), and there is no hold before a battle (`battleHold` is own-city only).
- **Landing.** Only the host opens vanilla's landing view. Once its party is placed and the view has closed itself (vanilla's tool gives the custom bonuses and starts the game there), the host calls `Engine.resyncSave` and sends the state and the save as a `Message.Resync` at step 0; every PC, the host too, calls `Engine.resyncLoad` (`menu.MpCoopStart`). Each PC reports its start spot only after that load, and the host's Go follows every PC's, as before. The joining PCs never open the landing view.
- **Why a resync at step 0 is valid.** The engine holds at step 0 until `runUntil` or `runFreely`, which the mod calls only at Go. `resyncSave` needs no own cities and no step in progress, and holds the host at its step; the `Resync` carries the step, the seed, the speed, the hash interval and a new epoch, the draws and the AI log not yet applied. `Session.afterLoad`'s resync branch resets the clock to that step (0), so every call that must come at step 0 (`seed`, `speed`, `pcHuman`) stays valid, and the session's per-PC settings (`localPc`, `pcHuman`, `aiHost`/`aiPeer`, the load seed) survive the load. Every PC then holds the same freshly loaded game and the same engine state, whatever it had before; anything the save leaves out is rebuilt alike by the load. Vanilla reopens the landing view on every load of a landed city and closes it on its next update, so each PC waits for that before it reports.
- **Desyncs.** In co-op `EnginePlay.worldResyncSave` calls `Engine.resyncSave` and `worldResyncLoad` calls `Engine.resyncLoad`, a whole-game load with the next frames; the mod lets the engine run on after it, from `resumeAfterLoad`, and before Go never. Our SOSDET fork's `resyncLoad` now ends a desync hold at the resync's step and holds the clock there until the load, as `worldResyncLoad` and `battleResyncLoad` do; without it a co-op desync's resync would leave every PC held.
- **Hidden or refused in co-op.** Deals and the player window, city views and stationing, Sally out on the panel, the restart vote, Leave and freeze, and hot-join (`Refusal.STARTED`). A player who leaves is dropped from the roster and from the host's pace, with no hold. Leaving, drops and joining the running game: [ADR 0015](0015-coop-leave-and-join.md), which replaces the refusal of hot-join. A co-op campaign is marked (`Campaign.coop`, record format 7); Load Saved Lobby resumes it as co-op from a save (ADR 0014).

## Options rejected

- **Every PC lands the same party from the host's tile.** Vanilla's landing draws on the game's random generator outside a step and runs one-off actions; matching them on every PC needs engine work, and a missed difference would show only as a desync later.
- **Landing as a command applied at step 1.** The landing is no command in SOSDET, and the city before it differs by nothing but its people, so a resync is smaller and already proven by the rig's `--resync`.
- **Keeping `slotOf` as the faction slot and adding a PC number.** The PC number is what the network, the engine links, the pace and the hashes use; keeping it as the slot touched the fewest places.

## Consequences

- Resume of a co-op campaign was refused at first; it now resumes as co-op from the host's save ([ADR 0014](0014-coop-from-a-save.md)).
- A co-op desync's resync in a battle on the battle map isn't handled: `resyncLoad`'s `afterSet` would need the battle's exiter, which the engine keeps in `sosdet.game`.
- The region panel's sally row (hook M9) still shows in co-op; only the multiplayer panel's Sally out is hidden.
- A joining player's Quit saved the campaign on every PC and ended the session, as in own-city mode, until [ADR 0015](0015-coop-leave-and-join.md): now they leave and the others play on.
