# The developer debug panels in multiplayer test sessions

Date: 2026-12-07. Status: **approved 2026-12-07, in progress.** Repos: SOSDET (most of the work) and SOSGSGMP. Spec sections touched: §4 (debug mode), §15 (its [AT]): both get the test-session exception (D1).

## 1. Goal and scope

In a multiplayer **test** session, a player can use the game's three developer debug panels (general, world, city) as in single player, and every PC ends up in the same state. Players never get this: in a normal multiplayer game the panels stay off, as spec §4 says.

Owner decisions so far (2026-12-07):

- Test sessions only; players never get it.
- Every player may click; a click applies as the player who clicked.
- No new entries (no vassal or region entries); the owner prepares saves with the panels' own entries.
- **Off in multiplayer:** `crash`, `Regenerate settlement`, `Reload Assets`, `battle threads pause`, `battle threads unpause`; and (D3) `battle general pause`, `battle general unpause`, `video maker`, `STEAM ACHIEVE`, `STEAM ACHIEVE_ALL`, `STEAM ACHIEVE_CLEAR`, the six world battle tests (`battle create`, `battle assist`, `battle lastStand`, `battle sally`, `battle siege`, `battle conquer`), `Place Division` and `Place Division Enemy`.
- The outside PR #133 is left alone (owner): this work neither needs nor changes it.
- **Tile placers are in.**
- Any entry that crashes the game is a bug to fix.

**Acceptance (owner):** every in-scope entry is used in a multiplayer test session on a copy of the 3-player campaign save (record 94), with no desync; after the last one, the session runs 5 more minutes with no desync.

## 2. What is there today

### The panels (game V71)

- **Where:** three panels, `IDebugPanel` (general), `IDebugPanelWorld` and `IDebugPanelSett`. Each holds its entries in a static map keyed by the lowercased label, filled by static `add(...)` calls. The panel's constructor copies the map and clears it; panels are built once per game session.
- **Opening:** a cog in each top bar opens its panel. The cog is there only when the launcher's Developer setting is on. There is no shortcut key.
- **Three kinds of entry:**
  - an action: runs at once;
  - a toggle: a checkbox that sets a flag;
  - a placer: arms a placement tool, and the change happens later, at each click or drag on the map. Placers come in five tool kinds:
    - multi: a dragged area;
    - simple: a pixel point, again while the button is held;
    - simple tile: one tile;
    - single: a start tile, then a flood fill;
    - fixed: a footprint with rotation and size.
- **Size:** about 180 entries in vanilla.
  - General panel: about 45 actions and toggles; no placers.
  - World panel: about 10 actions; about 20 placers (terrain painting, 5 army spawners, 6 battle tests, path and army debug).
  - City panel: about 50 actions; about 70 placers once the lists are counted (humanoids alone are 7 types × 8 races, plus resources, terrain, floors, ground, minerals, animals and more).
- **Entries that can't be reached:**
  - `Profile` is added after the panel is built, so it never shows.
  - Two pairs of duplicate labels hide one entry each: `Event: race war` and `GROUND: set color`.
  - A few path-test entries exist only when Developer is on.
- **Follow-up controls:** some entries open a popup whose own controls change state.
  - `event engine`: Expire, and each row forces an event.
  - `weather`: one slider per weather value.
  - The world battle tests: Engage starts a generated battle.
  - The rest of the popups (audio, `Light Test`, `Region Visuals`, `values`, `production & trade panel`, `Portraits`) only change the screen.
- **Outside the panels:** the Developer setting unlocks about 30 more controls that change state, such as forced deals, free region buildings, typed army supplies, admin points, subject stats and the battle "win" button. The panels are this plan's scope; those controls are not (section 3.1 keeps them off).

### SOSGSGMP and SOSDET

- **Today:**
  - Nothing captures a panel click: in a session it runs on the clicking PC only.
  - With Developer on in the launcher, the panels open in multiplayer today.
  - The open outside PR #133 turns the Developer and debug flags off when the multiplayer menu opens. The review recommends merging it, with one fix: restore the flags on Back.
- **What the engine already has that this plan reuses:**
  - commands that carry a text key, for example `Events.eventChoice`;
  - the `TileArea` codec for dragged areas;
  - the multi-tool capture in `PlacableMultiTool` (patch 96-cmd-tools). It sets the issuer's tool options, replays vanilla's placement loop and restores this PC's own options;
  - world commands applied as the issuing human (`GameAi.worldPart` with `currentHuman`);
  - city commands applied on every PC that runs the owner's city, the owner's PC and a viewer's.
- **What the engine doesn't have yet:**
  - **Engine-wide switch:** no switch for test tooling. Each test-only command is gated only by its caller (the rig, or the mod's autopilot variable).
  - **Debug-panel hooks:** no patch touches the debug panels, nor the simple, simple-tile, single and fixed tools. Only `PlacableMultiTool` is hooked.
  - **Viewers:** a viewer's PC is watch-only and drops its own commands.
  - **Repeated clicks:** an identical command is dropped until the earlier one applies, so two quick clicks on the same entry would send only one.
- **City data isn't hashed:** the world hash doesn't cover a city's rooms, stock and stats. A city split shows only in a view's lockstep check (`viewdesync`).

## 3. Design

### 3.1 The test switch (SOSGSGMP)

- **The variable:** the host's environment variable `SOSGSGMP_DEVTOOLS=1`. It is read once, like the other test variables. It is a separate variable from `SOSGSGMP_AUTOPILOT` (decision D2) because the owner plays these sessions by hand.
- **The lobby:** the host's lobby settings carry the switch, with the settings' format version raised. The lobby and the session log show "Developer tools (test) on", and joining PCs follow the host. Without the variable, nothing changes for players.
- **The launcher flags are left as they are:** the outside PR #133, which turns them off in multiplayer, is not part of this work (owner). The ~30 Developer controls outside the panels stay as today: open when the launcher's Developer setting is on, and not synced. For a test session, keep the launcher's Developer setting off; the mod's buttons below open the panels without it. (`GAME.Error` already behaves the same on every PC in a session: SOSDET's `uniformWarnings`.)
- **Opening the panels:** the mod's own top-bar panel (hook M8, mod-owned) gets three buttons, General, World and City. They are shown only when the switch is on, and they open the panels directly, so the panels don't depend on the Developer flag. The general panel's cog lives in a SOSDET-owned file (`UIPanelTop`), so the mod doesn't use it.
- **Telling the engine:** the mod tells the engine at session start, through a new Engine API call, `Engine.devTools(boolean)`. The engine captures panel clicks only when that is on.

### 3.2 Entry clicks become commands (SOSDET)

- **The hooks:** patches on the three panels' `get(name, ACTION)` and `get(name, BOOLEAN_MUTABLE)`. A click calls `sosdet.game.cmd.Debug.click(panel, key)`, or `toggle(panel, key, value)`, before the entry runs.
  - Outside a session, the entry runs as vanilla.
  - In a session without dev tools, the click is refused with a notice (the panels can't normally be opened there anyway).
  - In a session with dev tools, the click becomes a command, or runs locally, by the entry's class (below).
- **A new command area, the 9100s, `debug`:**
  - **Payload:** panel, key (string), a per-PC click counter (so a repeated click isn't dropped) and, for a toggle, its new value.
  - **Applying it:** the applier finds the entry in the session's panel map, which the panel constructor's hook keeps. It then runs the entry's action, or sets its toggle.
- **The entry table, `DebugEntries`:** one fixed table in the engine gives every vanilla key one class:
  - **WORLD:** applied in the step's world part, on every PC, as the issuing human. Examples: `Total War`, `add credits`, `diplomacy + 10000`, `Conscripts 1000`, raider entries, `Rebellion`, `mercs randomize`, `INIT_REGIONS`, `generate paths`.
  - **CITY:** applied in the city part, on the PCs that run the clicker's city (the owner's PC and any viewer's). Examples: city events, invasions, `Spawn immigrants`, diseases, `happiness++`, `Convert to: …`, `WEATHER DROUGHT`.
  - **LOCAL:** runs at once, with no command, because it only changes this PC's screen or log. Examples: `show stats`, `hideUI`, `garbage Collect`, audio, overlays, `values`, `Light Test`, `Region Visuals`, `toggle fow`, log-only tests.
  - **OFF:** refused in multiplayer, with a notice. These are the five owner exclusions, plus anything decision D3 adds.
  - **Unknown keys:** a key that isn't in the table (for example from another mod) is OFF.
- **Checking the split:** each entry's WORLD or CITY class is checked against the engine's world/city split. One example is the player's credits, level and tech: which part owns them in a session? An entry that writes both parts is split in two, or runs as CITY with a report field. This is the biggest source of work, done entry by entry in stage 3.
- **Entries that use `FACTIONS.player()`** are right under WORLD because of the human swap. Two cases are checked as a special group:
  - entries registered from a per-faction object, such as `Player`'s own `add credits`, which runs on the object that registered it;
  - the NPC-index-5-only `Faction bonus max test`.

### 3.3 Follow-up controls

The controls inside popups that change state are captured too, as `debug` commands with their own sub-key:

- `event engine`: Expire, and forcing a row's event (WORLD or CITY, by the event).
- `weather`: each slider (CITY).

Popups that only change the screen stay LOCAL.

### 3.4 Placers (SOSDET)

- **The hooks:** patches on the four tools that have none yet. Each sends a `debug` placement command instead of placing:
  - `PlacableSimpleTool`: pixel point;
  - `PlacableSimpleTileTool`: tile;
  - `PlacableSingleTool`: start tile; every PC runs the flood fill itself from the same map state;
  - `PlacableFixedTool`: tile, rotation, size.

  `PlacableMultiTool`'s existing hook gets a debug branch: a placer from a debug panel is keyed by panel and entry, not by the fixed tool list. It carries the PLACER_TYPE, the size and the final area as `TileArea`.
- **On the world map:** the same tool classes serve the world panel's terrain painters and army spawners. Those commands are WORLD; the city placers are CITY.
- **Placer options:** placers with option buttons carry the option in the payload, and the applier sets it and restores it as `applyMulti` does. These are the climate, the ground type, the water depth, the undo swaps, the humanoid kill cause and the division editor.
- **Two-click placers:** `projectile` and `Path Comp` hold a start point. The command carries both points.
- **Viewers** may use the city panel only on their own city. Clicks in a viewed city are refused with a notice (decision D4); viewers stay watch-only.

### 3.5 Randomness

Many entries draw from the game's one `RND`. WORLD and CITY commands run inside the step, so their draws are the same on every PC, as for every other command. LOCAL entries that draw from `RND` outside the step (`RAIDER mess`, `King message test`, `path test`, `find safety`, `terrain test`) need checking against SOSDET's randomness rules. If an outside draw can shift the step's stream, such an entry becomes OFF or gets its own random source.

## 4. Stages

Each stage builds and passes its tests before the next. Engine stages come first.

1. **No prerequisite:** the outside PR #133 is left alone (owner).
2. **The switch and the buttons** (SOSGSGMP; SOSDET's API call):
   - lobby setting and format version;
   - session log line;
   - M8 panel buttons;
   - `Engine.devTools`.

   Tests: lobby settings round trip, old format still read, switch off by default; a loopback session shows the buttons only with the variable set.
3. **Entry capture and the entry table** (SOSDET):
   - patches on the three panels;
   - the `debug` command area with the click counter;
   - `DebugEntries` with every vanilla key classified;
   - the WORLD/CITY split checked entry by entry.

   Tests:
   - the codec round trip;
   - an unknown key is OFF;
   - the table covers every key the game registers: a rig check that lists the panels' maps at start;
   - a two-copy rig run with every WORLD entry clicked keeps the copies identical.
4. **Follow-up controls** (SOSDET): event engine and weather.
5. **Placers** (SOSDET): the four tool hooks, the multi-tool debug branch, the placer options, the two-click placers. Tests: the payload codecs; a two-copy rig run that places every world placer keeps the copies identical.
6. **The sweep driver** (SOSGSGMP test tooling): an autopilot command, `debugsweep`. From the PC it runs on, it clicks every in-scope entry through the real buttons and tools, so the same capture path as a hand click is tested. World placers act on a fixed area near that player's capital; city placers act on a fixed area in its own city. Before the city entries, it asks another player to view the city, so the view's check covers them.
7. **Fixes:** every entry that crashes or desyncs in the sweep is fixed. Each fix is a commit of its own.
8. **The acceptance run:** a copy of the campaign save (record 94), with three games on this PC (`twopc` with the campaign, `SOSGSGMP_DEVTOOLS=1` on the host).
   - Each player in turn runs `debugsweep`.
   - Then the session runs 5 minutes.
   - **Pass:** no "desync hold" or "found a desync" line in any game's session log, no `*-desync.rec` file, no `viewdesync`, no crash file, the hash agrees at every common step, and the campaign save made at the end loads.

   Then the owner's own session by hand.
9. **Docs:**
   - `docs/hooks.md` in both repos (every new hook, with the reason);
   - SOSDET's `docs/commands.md` (the `debug` area);
   - `docs/architecture.md` (the test switch);
   - the spec note, if D1 approves it;
   - HANDOFF.

### New hooks to approve

- **SOSDET:**
  - `IDebugPanel`, `IDebugPanelWorld`, `IDebugPanelSett`: the click capture;
  - `IDebugPanelAbs`: keeps the session's entry map;
  - `PlacableSimpleTool`, `PlacableSimpleTileTool`, `PlacableSingleTool`, `PlacableFixedTool`: placement capture;
  - `UIEventDebug`, `UIWeather`: the follow-up controls;
  - an extension of the existing `PlacableMultiTool` hook.

  None of these files is the mod's.
- **SOSGSGMP:** the existing M8 patch grows the three buttons. No new game file.

## 5. Decisions (owner, 2026-12-07)

- **D1: Spec text.** Yes: spec §4 and its [AT] get "except in test sessions started with the test switch, never available to players".
- **D2: The switch.** Yes: `SOSGSGMP_DEVTOOLS=1` on the host, carried to the joiners by the lobby.
- **D3: More entries off.** All of them: `battle general pause` and `unpause`, `video maker`, the three `STEAM ACHIEVE` entries, the six world battle tests, `Place Division` and `Place Division Enemy`.
- **D4: Viewers.** Yes: the city panel works on a player's own city only; viewers stay watch-only.
- **D5: The sweep driver.** Yes: `debugsweep` is the main proof, then the owner's own session.
- The outside PR #133 is not touched.

## 6. Risks

- **Entry-by-entry work:** the WORLD/CITY split (stage 3) is the bulk of the work and the place where desyncs will come from. Some entries may need small engine fixes of their own.
- **Entries that are already broken in vanilla:** some may crash or misbehave in single player too. The owner's rule is to fix them, which can grow stage 7.
- **City entries without a viewer:** they apply only on the owner's PC, and no hash covers city state. The sweep proves their sync only while a view is open. That is the right check: without a viewer, nobody else runs that city.

## 7. State on 2026-12-07 (SOSGSGMP, stages 2 and 6)

Commits on `debug-panels` (not pushed):

- `0e09afe` The developer tools test switch, carried by the lobby to every PC
- `50faac3` Top bar buttons for the debug panels in a test session
- `2c91fa3` The autopilot's debugsweep: every debug panel entry pressed from one PC
- `93bbbca` twopc: --devtools for a test session, --cmd for commands at a step
- `14ad8b5` debugsweep places every placer through Engine.devPlace
- `4f1ea57` Docs: the developer tools test switch, the debug panel buttons and the sweep
- after review: `9f968d2` DebugSweep keeps the engine out (ADR 0007); `6893c76` hook M8's row without a card key; `7bfd517` docs.
- owner's requests: `67df65e` autopilot commands debugpress and debugplace; `f05fa17` the autopilot lands through the game's own tool; `36f8141` docs.
- second review: `5b02b49` second presses wait for their commands, a press that throws is counted; `7d00cfc` DebugCommand's panel in any case, no test-only public API; `270c1de` General and this view's button; `1a61741` twopc's remote commands renamed in whole, steps read once; `aac0d83` the landing counts only a real landing; `5575ae5` a wrong SOSGSGMP_DEVTOOLS leaves the tools off; and this docs commit.

**Built:**

- **The switch:** the host's `SOSGSGMP_DEVTOOLS=1`, read once by the multiplayer menu, goes into every lobby it hosts, new or resumed (`LobbySettings.devTools`). The Welcome carries it to the joining PCs and to a PC joining the running game; restarts keep it. Every PC calls `Engine.devTools` with it at its engine session's start (`WorldSetupAdapter.beginSession`); the lobby shows "Developer tools (test) on" and the session log has a line at the start. Network protocol 37 → 38.
- **The buttons:** in hook M8's top bars, only with the session's developer tools on: General, and the bar's own view's panel (World on the world map, City in the city; second review). The M8 patch is unchanged: `MpPanelButton.beside` builds them.
- **The sweep:** the autopilot command `debugsweep` (`menu.MpDebugSweep`; its order and tally are plain Java, `sosgsgmp.session.DebugSweep`). Each press is a `debugpress` event; the end is a `debugsweep` event with the count of each result and the refused or unknown entries by name.
- **twopc:** `--devtools` (the host's variable) and `--cmd WHO:STEP:COMMANDS` (repeatable; `;` separates commands). A run fails when a command was never sent, or a sweep didn't end or had a press refused or unknown.

**Commands and results:**

- `gradlew.bat compileJava compileTestJava`, `test` and `build`, with `SOSDET_DIR` pointing at the engine's `debug-panels` worktree: pass. 418 tests, 0 failures. 13 are new: `LobbySettingsTest` 4, `ProtocolTest` 1, `LoopbackSetupTest` 2, `DebugSweepTest` 6. One earlier run had 3 failures from engine classes missing while the engine's jar was being rebuilt; the rerun passed.
- No game was run (the rig was busy). The buttons, the lobby line and the sweep in a game are for the acceptance run (stage 8).

**Decisions taken here (delegated by the owner):**

- **Old versions:** the switch travels in the Welcome, so the protocol version is raised. A PC of version 37 is refused as another version, never read as on or off. Every settings constructor without the switch leaves it off. Nothing persists it: no campaign record or save format changes.
- **A bad value is off:** a `SOSGSGMP_DEVTOOLS` other than `1`, `0` or empty leaves the tools off. The game's log has a line naming the value, and the host's lobby shows it (second review; it first stopped the menu).
- **The buttons** are text buttons in the small font, the toggle's height. They are not on views without a top bar (the battle view, the setup's screens).
- **The sweep's order:**
  - the general, world and city panels, each in the engine's key order;
  - then the placers;
  - then every checkbox again, so it ends as it was and both values travel;
  - then `comp debug` on, and off again once its command applied here and 60 steps more passed.

  Four presses a frame. Every entry that isn't OFF is pressed, local ones too. So the sweeping PC opens the local popups and runs `hideui` (Esc brings the UI back).
- **The sweep refuses:** with developer tools off (no notices are tested that way), and while another sweep runs.
- **Own city:** on a viewer's or an eliminated player's PC, the sweep leaves out the city panel and every CITY entry, but still runs. The engine refuses that PC's world entries, and the tally names them.
- **No `viewfor` command:** the viewer's PC asks for the view with the existing commands, `--cmd "<viewer>:<step>:target <slot>;view"`. The owner's autopilot allows it (`viewanswer=allow`, twopc's default). The view must be open before the sweep starts, since one sweep presses all three panels.
- **Placer areas:**
  - world: 3 × 3 tiles, 4 tiles south-east of the capital's centre;
  - city: 4 × 4 tiles, 10 tiles south-east of the throne.
- **`Engine.devPlace`:** used as it is in the engine's built jar, `devPlace(panel, key, x1, y1, w, h)`. It was not yet committed in SOSDET when this was written.
- **After review:**
  - **ADR 0007:** `DebugSweep` has its own `Panel`, `Button`, `Cls`, `Result` and `Entry` types and imports nothing from `sosdet`. `MpDebugSweep`, the adapter, maps the engine's `DevEntry` numbers to them.
  - **Public repo:** hook M8's row in `docs/hooks.md` describes its problem instead of naming a tracker card.
  - **The autopilot's landing stays as it is.** A review found that the landing party placer is also in the city debug panel, and the engine's tool hook caught real landings. The autopilot's tests missed it because the autopilot lands by calling the placer directly (`MpAutopilot.landParty`), not through the game's tool.
    - Why it can't simply switch: a player's landing reaches `PlacableFixedTool.click(GameWindow)`, which takes its tile from `window.tile()`. The window updates that tile from the mouse every frame, in a private `SubMouse`. To land there from code, the autopilot would have to write that private mouse after the window's update and before the click (reflection on several members, and the order within a frame matters), or move the OS cursor (unreliable with three games on one PC, or on a locked screen).
    - `view/tool` is the engine's to patch (no game file is patched by both), so the mod can't add a hook there.
    - **Proposed for the engine:** a test call that runs the armed tool's click as if the mouse were on a given tile (for example `Engine.toolClickAt(tx, ty)`). The autopilot would then arm the placer with `VIEW.s().tools.place(landingParty)`, call it, and every new-game twopc run would land as a player does.
    - **Done later the same day:** the engine added `Engine.toolClickAt`, and the autopilot now lands through it (next item).
- **Single-entry commands** (owner's request, for scripting a test setup such as a save prepared with chosen entries):
  - `debugpress general|world|city <key...>` presses one entry through `Engine.devPress`.
  - `debugplace world|city <x1> <y1> <w> <h> <key...>` places one placer over those tiles through `Engine.devPlace`.
  - The key is the rest of the line, its words joined by one space and lower-cased, as the panels' maps hold keys. So a key with two spaces in a row can't be typed.
  - Each writes a `debugpress` event and answers with its result. Both are refused while developer tools are off; a malformed command answers `failed:` with its usage.
  - The words are parsed in plain Java (`sosgsgmp.session.DebugCommand`, 4 tests). The sweep presses through the same method (`MpDebugSweep.press`).
- **The autopilot's landing** (`WorldSetupAdapter.landAt`):
  - It finds its spot as before (`MpAutopilot.fits`), arms vanilla's landing party placer with `VIEW.s().tools.place`, and calls `Engine.toolClickAt` at that tile. Then `place(null)` puts the default tool back, so the city view doesn't keep the landing tool.
  - It uses the city view's tool manager, not the landing view's own (`SettViewStart`), which is private. Both reach the same `PlacableFixedTool.click` and its hooks.
  - When the engine finds no armed tool, the `landfail` event says so.
  - Checked by compiling only; the first twopc new-game run shows it.

- **Second review (owner's delegation; all fixed):**
  - **Second presses wait for their commands.** A checkbox's command carries the value it flips to, read from this PC's game. So the second press of a checkbox that is a command waits until this PC's applied ring (`Engine.applied`) holds every debug command (ids 9100–9199) the sweep sent from this PC; `comp debug`'s off press waits the same way, then its 60 steps. Local checkboxes flip at once.
    - When the ring overwrote entries before the sweep read them, the sweep stops waiting rather than guess.
    - There is no time cap: a command that never applies leaves the sweep unfinished, and twopc says so.
  - **A press that throws** is counted `failed` and named in the tally, and the sweep goes on. A failure in the sweep's own bookkeeping ends the sweep with an `error` event; the game goes on. twopc fails a run with either.
  - **One escaper:** the event JSON is built in the adapter with `MpAutopilot.clean`, which now also turns every control character into a space. `MpAutopilotCommands`' copy and `DebugSweep.json` are gone. `DebugSweep.count(Result)` and `problems()` stay public, since the adapter reads them.
  - **`DebugCommand`:** the panel word is matched in any case; `area(int)` is gone and `place()` is package-private.
  - **Buttons:** one view-dependent button instead of World and City, so the M8 patch stays unchanged.
  - **twopc:** a remote joiner's command file is written beside it and renamed in one remote call, as the local ones are. `--cmd` reads each game's step from the events the loop already parsed.
  - **The landing:** `landAt` returns null only when the city has people after the click (the placer creates them at once), else the reason, which `landfail` carries. Arming and disarming no longer disturb the city view.
  - **A wrong `SOSGSGMP_DEVTOOLS`** leaves the tools off (above).

**Open points:**

- The acceptance run (stage 8), for example: `python tools\twopc.py --here --campaign <campaign id>:94 --devtools --steps <N> --cmd "join:<s1>:target <host slot>;view" --cmd "host:<s2>:debugsweep" ...`, then the same for each player in turn. The run must also check the pass criteria of stage 8 (no desync hold, no `viewdesync`, no `*-desync.rec`, no crash file).
- A placer's area may land on water, a building or the map's edge, where the tool places nothing. The tally then shows `sent` with no effect. Only the run shows how much is really placed.
- The `devPlace` signature must stay as built; if the engine changes it, `MpDebugSweep.press` changes with it.
- The top bar's look with the two buttons is unchecked (the owner checks GUI in the game).

### Acceptance runs (stage 8)

All on this PC, three games, a copy of campaign `6a3dfa272df0eaf1` record 94, `twopc.py --here --local-joiner --campaign 6a3dfa272df0eaf1:94 --devtools --battles auto --view-answer allow --manual-deals`, each player's `debugsweep` while another player views its city (local views the host's city, the host the joiner's, the joiner local's), `--window 1280x768`.

| Run | Code | Result |
|---|---|---|
| DPACC1, 20,000 steps | before the review fixes | `RESULT: PASS`. Each sweep: 374 presses, sent 339, ran 35, refused 0, unknown 0, 19 off. Hashes equal on all three PCs at every step. Only about 3 minutes after the last sweep (the game runs 60 steps a second), so it was run again longer. |
| DPLAND1, new game, 2 games, 2,400 steps | after the first review round | `RESULT: PASS: 4 common hash steps, 0 differ`. Both games landed through the game's own tool (`Engine.toolClickAt`); `debugpress general add credits+` and `debugpress world conscripts 1000` sent. |
| DPACC2, 30,000 steps | after the first review round | `RESULT: FAIL` at step 4,890: the game-data check found 1,439 boosters on two PCs and 1,432 on the PC whose view had ended. Fixed in SOSDET (debug boosters left out of the city report's layout). |
| DPACC3, 30,000 steps | final | `RESULT: PASS`. Each sweep: 374 presses, sent 339, ran 35, refused 0, unknown 0, failed 0, 19 off. The last sweep ended at step 9,446 and the session ran on to 30,000, about 5.7 minutes, with the hashes equal on all three PCs at every step, no desync, no view desync, no crash file. |

- **The `UnhandledDump.txt` windows** at the end of DPACC3: every game's own log dump, which the game writes at exit when something logged at error level during the session. Here it is the world panel's `path test` entry, a vanilla performance test whose flood fill logs a stack trace from `snake2d` (`DebugTest.java:109`); the game carried on and every hash agreed. Vanilla single player does the same.
- **The campaign save at step 28,500 (`--save`) did not happen** in DPACC3 (no save event; twopc doesn't check it). The save and load of the debug state is covered by SOSDET's codec round-trip tests and its rig runs with a world resync and a view (DBG8, DBGV5), not by a campaign save in this run.
- **Open (owner, 2026-12-07: not investigated):** SOSDET's rig stalled in DBG9 and DBG10 when a view began during the world-panel sweep; the mod's runs, with views during whole sweeps, did not.
