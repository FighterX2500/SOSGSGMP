# Region rework with SOS GSG MP: analysis and a compatibility plan

Date: 2026-11-05, refreshed 2026-12-07. Status: **approved, in progress** (owner, 2026-12-07: the decisions in section 8; the work runs on the `region-rework` branches, State at the end). Spec 0.79 changes §2, §3, §5, §11 and §15 for it.

The mod is PrPleGoo's **Region rework**, the `regions` folder of [PrPleGoo/PrPleGooQoL](https://github.com/PrPleGoo/PrPleGooQoL). The same repository holds two smaller mods, PrPleGooQoL (`qol`) and Employment (`employment`, unfinished); section 2.4 covers them in a few lines.

## 1. Short answer

- **Today the two can't run together.** Region rework replaces 27 of the game's classes with its own copies. 16 of them are classes our engine or mod also change. The game loads mod jars ahead of its own, in launcher order, and for a class two mods both ship, the first one listed wins whole. Either order loses one side's changes and breaks (section 3).
- **A compatibility mod is possible, but not with the engine as it is.** Region rework adds player actions, city-to-world deliveries and world data that the engine doesn't know about. The engine has no way for another mod to add commands, transactions, world save sections or hash parts: its lists are closed. With those extension points added to SOSDET, a third mod can carry Region rework (section 4).
- **Current saves:** the author says Region rework doesn't work with existing saves, and saves made with it don't load without it. Reading the code, the game's save format is keyed, so an old save may load, with Region rework's new systems starting empty. That needs one test (M0). For our campaigns there's more: a resync doesn't carry Region rework's data, and its data has no per-human form yet (section 5).
- **Size:** large. The text merge is the easy part (2 of 16 shared files conflict). The work is making a single-player mod run for several humans in lockstep: 8 new commands, city-to-world deliveries as transactions, per-human state, saves and resync.
- **Recommendation:** after V1, staged: the lobby check first (useful now), then the engine's extension points, then the compat mod, piloted on PrPleGooQoL. Contact the author early.

## 2. What Region rework is

### 2.1 Facts

- **Version:** the Workshop item 3417936451 is 0.71.44.17 (subscribed on the dev PC; jar dated 2026-10-27). GitHub's latest commit is 0.71.44.16 (2026-10-27), one release behind. It targets game 71.44, our pinned build.
- **Pace:** 17 releases since late May, from days to two months apart, following the game's builds: 71.19, 71.28, 71.30, 71.35, 71.38, 71.40, then 71.44 since July. Someday it will move to a newer build than our pin.
- **Licence:** MIT for the repository. Its copies of game classes are Gamatron's code under the Game Modding License, the same position as SOSDET's patched classes.
- **Build:** Maven, Java 21, Lombok. The jar shades Jackson 2.17.2 without relocating it (about 1,140 classes).
- **Its features** (from the mod's description): refineries and workshops in regions, supplied by shipments from a new building in the capital. Science and ambassadors from regions. Estates that make government points from capital supplies. Global buildings that can't be upgraded. School science applied to region production. Prisoners of war as a region tax. Building levels capped by terrain. New race edicts (encourage, discourage, massacre). Growth moving between regions. Custom AI behaviour for empires.
- **Compatibility the author lists:** PrPleGooQoL, and a third-party patch, "[Comp Patch] Create-A-Culture+Region Rework". That is a precedent for compatibility patches made by someone else.

### 2.2 What it changes

| Kind | Count | Notes |
|---|---|---|
| Game classes replaced by whole copies | 27 | About 1,435 changed or added lines, once whitespace is ignored. The copies are reformatted (4 spaces, not tabs), so a plain diff shows nearly every line changed. |
| New classes inside game packages | 2 | A hauling job for the new building; an admin panel. |
| Its own code (`prplegoo.regions`) | 53 files, 4,806 lines | Region systems, the supply building, saving, UI buttons. |
| Data files | 58 | 30 world buildings, 10 player levels, 5 races, tech, religion, titles, a new room (`_LOGISTICS`), audio. Our mods ship no data files, so none collide. |
| Save | 1 script | Its data as one JSON blob through a script (`RegionsPersistence`). `GameSaver` gets a save buffer 5 times bigger and a changed autosave rotation. |

### 2.3 Inside its region code

- `RD` gains nine systems: slavery, school science, recipes, deficits, optional consumption, inputs, upgrades, estates, logistics.
- The supply building (`ROOM_LOGISTICS`) sits in the capital. Haulers fill its crates, and each delivery is added to the world's region deficits (`RD.DEFICITS().addSupplies`). The world part then sends caravans from the capital to the regions that lack goods.
- It looks deterministic in itself: no threads or clocks, random draws through the game's `RND`, hash maps keyed by integers, and caches built from fixed map data only. Two singleton caches and two timers are mutable statics. One of the timers, `RDEdicts.dtime`, is the same static the engine already made per-instance in its own patch of that file.

### 2.4 The other two modules

- **PrPleGooQoL:** interface only. Number fields take digits only, keypad Enter works, and holding Ctrl skips some confirmations. It replaces 11 classes; 4 are also changed by our engine (`stockade/Gui`, `GInputInt`, `GSliderInt`, `PlayPop`), all interface code where the engine captures commands. It changes no world state. It's a good first target for the compat pipeline (M3).
- **Employment:** a placeholder (its description is "TODO"), 3 classes. Not looked at further.

## 3. Why they can't run together today

**How the game loads mod classes.** The launcher starts the game with every enabled mod's `script/*.jar` on the classpath ahead of `SongsOfSyx.jar`, in the launcher's mod order (`init/Main.java`, `Proccesser.exec`, `VirtualFolder.listFilesOrdered`). The JVM takes a class from the first jar that has it. So for a game class two mods both ship, the mod listed first wins, with all of its copy, and the other mod's copy is never loaded.

**The overlap.** 16 of Region rework's 27 replaced classes are classes we change:

| Game file | Our change | Our lines | Its lines | Text merge |
|---|---|---|---|---|
| `world/region/pop/RDEdicts.java` | engine 14-report-reads | 10 | 97 | 1 conflict |
| `world/region/pop/RDRace.java` | engine 14-report-reads | 8 | 71 | clean |
| `world/region/RD.java` | engine 15-humans | 2 | 85 | clean |
| `world/region/building/RDBuilding.java` | engine 15-humans | 7 | 200 | clean |
| `world/region/updating/Builder.java` | engine 15-humans | 3 | 5 | clean |
| `world/region/updating/RDUpdater.java` | engine 15-humans | 3 | 4 | clean |
| `world/region/updating/Shipper.java` | engine 15-humans | 3 | 214 | clean, but wrong (4.1) |
| `view/world/ui/region/ListPlayer.java` | engine 16-humans-world | 2 | 25 | clean |
| `settlement/room/industry/module/RoomProduction.java` | engine 67-read-only-ui | 6 | 46 | clean |
| `view/world/ui/region/PlayBuildingsPop.java` | engine 96-cmd-world | 7 | 125 | clean |
| `view/world/ui/region/PlayInfo.java` | engine 96-cmd-world | 10 | 40 | clean |
| `view/world/ui/region/PlayOutput.java` | engine 96-cmd-world | 3 | 203 | clean |
| `game/raiding/RaidingMap.java` | engine 98-world-fixes | 25 | 2 | clean |
| `world/region/building/RDBuildPoints.java` | engine 98-world-fixes | 69 | 29 | 4 conflicts |
| `world/region/building/RDLevelsTmp.java` | engine 98-world-fixes | 2 | 12 | clean |
| `view/ui/advice/UIAdvice.java` | mod hook M10 | 6 | 15 | clean |

Lines are changed lines against vanilla 71.44, with whitespace ignored. The merge is `git merge-file` of vanilla, SOSDET `main` (`acaf338`) and Region rework (GitHub 0.71.44.16), all three in the same whitespace.

**Either order breaks** (reasoning from the source; not run):

- **Engine first:** our `RD` wins. Region rework's other classes call members only its `RD` has (`RD.RECIPES()`, `RD.DEFICITS()`...), so the game fails with `NoSuchMethodError`, at the latest at the first save.
- **Region rework first:** its 15 copies win. The engine's changes in them are gone: every human treated as a player, the command hooks, the report reads. The engine's own code calls members its patches add (for example `RDBuildPoints`' accessors), and the world would differ between PCs.

**The lobby wouldn't notice.** `Builds` compares the game build, the SOSDET jar and the SOSGSGMP jar. Other enabled mods aren't compared, so a player with Region rework can join a host without it. The same gap would let SyxSpeed in.

## 4. What a compatibility mod has to solve

### 4.1 The 16 shared classes

The text merge is small: 14 files merge cleanly, and `RDEdicts` and `RDBuildPoints` need hand merges. But a clean merge can still be wrong. In the merged `Shipper`, line 61 has the engine's "any human" check (`instanceof Player`), while line 68 keeps Region rework's new "the player only" check. In our world, only one human's regions would ship anything. Every line Region rework changed in these 16 files needs reviewing against what the engine did there.

### 4.2 One player becomes several humans

- Region rework adds 26 uses of `FACTIONS.player()`. About 15 are in world code: `RDDeficits`, `RDEstates`, `RDResettlement`, `RDUpgrades`, `Creator`, `RDBuilding`, `RDRace` and `Shipper`. The rest are interface or city code, where "this PC's player" is right.
- In the engine's world part, `FACTIONS.player()` is "the human the world is working on". So these calls give the same result on every PC (no desync), but only one human gets Region rework's systems.
- Some state exists once per game, not per human:
  - `RDDeficits`: five arrays by resource, plus a timer;
  - `RDOptionalConsumption`: by building and resource, not by region.

  These become per-human state. The engine's pattern applies: `instanceof Player` for "every human", and a loop over the humans with `currentHumanSwap` where vanilla ran once for the player (as SOSDET's patch does in `RDBuildPoints`).

### 4.3 Player actions become commands

These change world or city state straight from the interface, so only the clicking PC would change:

| Action | Call |
|---|---|
| Recipe of a region building | `RD.RECIPES().setRecipe` |
| Upgrade level | `RD.UPGRADES().setLevel` |
| Logistics choice | `RD.LOGISTICS().elect` |
| Optional consumption | `RD.OPTIONAL_CONSUMPTION().flip` |
| Slaves taken from a region | `RD.SLAVERY().toggleSlave` |
| Supply building: fetching, priority, allowed goods | its `Gui` (city state; matters when the city is viewed, ADR 0006) |

That makes 8 new commands. The new race edicts reuse vanilla's edict slots, so the engine's `regionEdict` command (7023) should already carry them (to confirm in M5). Drafted building levels already go through `regionBuildings`.

**Blocker:** the engine's command list is closed. `Commands.BY_ID` is built from fixed areas with fixed id ranges, and `Command` is package-private. Another mod can't add a command (M2).

### 4.4 Goods and values crossing between a city and the world

- **City to world:** a crate's delivery adds to the world's deficits from inside the city's update (`Cache.deliver`). Only the owner's PC runs that city, so the other PCs never add it: a desync. It needs a transaction with an ID, applied once at a confirmed step (AGENTS.md "Persistence").
- **Accounting:** the crate also changes `FACTIONS.player().res()`, which the world load keeps as "the city's own data". This needs checking against how the engine splits that faction data.
- **World to city:** caravans from the capital to regions, and prisoners of war carried to the capital. Vanilla's caravan arrival is already handled; that it covers slaves as cargo is to check.
- **World reading city values:** school science (the player's tech) and estates (government points). These become report fields, as `RDRace` and `RDEdicts` already read reports in the engine's patch.

**Blocker:** transactions and report fields are fixed sets in the engine (`sosdet.txn`, `sosdet.report.Field`) (M2).

### 4.5 Saves, resync, views and the hash

- **Resync and views:** the world-only load (`GameWorldLoad.KEYS`) reads a fixed list of save sections. Region rework's data is in the scripts section, which isn't on it. After a resync or a view's thaw, every reloaded PC would keep stale Region rework data and split again.
- **Hash:** the world hash covers armies, entities, region owners, faction credits and stances, populations, events, NPC stocks and time. It doesn't cover region building levels or any Region rework data, so a split there would show only once it reached something hashed.
- **Format:** Region rework's JSON has no format version. Our saves need one written first (AGENTS.md).

**Blocker:** world sections and hash parts are fixed in the engine (M2).

### 4.6 Versions, load order and distribution

- **Three exact builds:** game 71.44, one SOSDET build (its patched classes and `Hooks` change with every batch) and Region rework 0.71.44.17. Any update of either mod needs a compat rebuild.
- **The Workshop updates Region rework in place,** and players can't hold back an item. When it moves to a game build after 71.44, it stops working on our pinned game. So the compat mod should carry its own pinned copy of Region rework rather than shadow the live item. MIT allows that with the notice kept. Ask the author first. A vendored copy brings Jackson, a third-party runtime library: it needs an ADR and relocation (AGENTS.md "Dependencies").
- **Load order:** the compat mod must be listed before SOSDET, SOSGSGMP and Region rework, and it must check this at start. Every shared class must come from its jar, or it shows a notice naming the right order, as hook M11 does for a missing engine.

## 5. Current saves

- **The author:** "Not compatible with existing saves! Saves made with this mod cannot be loaded without it!"
- **The code says a load may work.** Vanilla 71's save is keyed:
  - resource maps (`RMAPS`) by key, with defaults for new entries;
  - data fields (`DataO`) by key;
  - scripts (`ScriptEngine`) by key and length: a script with no data in the save is skipped, and its `load` never runs.

  So an old save loaded with Region rework should start its new systems empty, with new edict and building fields at 0. What happens to existing region buildings under the new rules is unknown, for example levels above the new terrain caps or upgraded global buildings. That's gameplay, and it's why the author warns.
- **Our campaign saves** need more than that:
  - a migration at the first load with the compat mod: every human's Region rework state starts empty, in the new per-human format;
  - the world-section fix, so a resync carries it (4.5).
- **One-way door:** once a campaign runs Region rework, every PC needs it and the compat mod for that campaign. Taking them out later breaks the save.
- **To verify (M0):** load a copy of save 76 of the real campaign, or of Mogus-72, in single player with Region rework only. Play 10 game minutes, open the region panel, autosave and load again.

## 6. Options

- **A. A third compat mod on new engine extension points** (recommended). The engine gets a public API for other mods. The compat mod uses it and ships the merged classes. It also opens SOSDET to other modders, as planned when it went open source.
- **B. Ask PrPleGoo to make Region rework multiplayer-aware:** per-faction state, and its actions sent through one replaceable call. That would shrink the compat mod a lot, but depends on the author. Worth asking alongside A.
- **C. Our own fork, "Region rework MP":** full control and a fixed version, but we'd own a 5,000-line mod. A's vendored copy is a light form of this.
- **D. Region rework support inside SOSDET:** rejected. The engine stays vanilla's deterministic core, and other modders couldn't reuse it.

## 7. Plan

Each step is its own card. M0 and M1 are useful whatever happens next.

### M0. Facts spike (small)

- The save test in section 5.
- Run SOSDET, SOSGSGMP and Region rework together in both orders, to confirm the failure that section 3 expects.
- Owner: contact PrPleGoo (option B, and a vendored copy).

**Verified by:** a spike report, `docs/archive/spikes/region-rework.md`.

### M1. The lobby compares every enabled mod (SOSGSGMP, small)

- `Builds` gains the list of enabled mods in order, each with a hash of its jars and data files. The host refuses a joiner whose list differs, and names the difference.
- Known-incompatible mods are refused with a reason: SyxSpeed (the card from the SyxSpeed analysis), and Region rework without the compat mod.

**Tests:** unit tests of the comparison; protocol round trip; a loopback join refused.

### M2. The engine's API for other mods (SOSDET, medium, ADR)

- **Commands:** a mod registers its commands at load, under its own key. They apply at the confirmed step on every PC, as the issuing human.
- **World sections:** a mod's save section joins the world-only load (resync, view thaw), with a hash part of its own.
- **Transactions:** between a city and the world, with IDs, applied once. A repeated one changes nothing.
- **Report fields:** for city values the world part reads.
- **Humans:** `humanSlots`, `retired` and `currentHumanSwap` become public API, so mods don't call `Hooks`.
- SOSDET's determinism rules apply to every mod that uses this. They're documented for outside modders.

**Tests:** a rig fixture mod that registers one of each; two copies stay identical; a resync carries the mod's section; a repeated transaction does nothing.

### M3. The compat mod's skeleton and build (medium)

- **Build:** vanilla 71.44, plus SOSDET's patches and SOSGSGMP's hooks, plus Region rework 0.71.44.17's changes kept as patches, plus the compat's own patches. A three-way merge that fails the build on any conflict.
- **Start-up checks:** the pinned builds of the game, SOSDET and Region rework; and the load order (4.6).
- **Pilot it on PrPleGooQoL first:** 4 shared interface classes and no world state.

**Tests:** the build fails on a planted conflict; a wrong order shows the notice; QoL plays in a two-copy rig run.

### M4. Region rework for several humans (large)

- Per-human state (4.2).
- Every `FACTIONS.player()` that Region rework adds, and every line it changed in the 16 shared files, reviewed (4.1).

**Tests:** unit tests of the per-human state; a rig run with 3 humans, each with region buildings and logistics, identical copies.

### M5. Commands (medium)

The 8 actions in 4.3 become commands through M2. The edicts are confirmed to go through `regionEdict`.

**Tests:** each command applies once, on every PC, as the issuing human. A click on one copy changes every copy's state the same way.

### M6. Crossings (medium)

- Supply deliveries become transactions, and the accounting is checked.
- Prisoners by caravan are checked.
- School science and estates read reports.

**Tests:** delivery exactly once, and a repeated message changes nothing; two copies stay identical over a long run with deliveries.

### M7. Saves (medium)

- A format version and the per-human data.
- The world section and hash part.
- Migration of an old campaign save.

**Tests:** save → load → equal state; an old campaign save loads with empty per-human state; a resync in the middle of a run keeps the copies identical.

### M8. Rig and playtest (medium)

- A two-copy rig run with Region rework, and a resync in the middle.
- A view of a city that has the supply building.
- A two-PC playtest on a fresh campaign, then on a migrated one.

## 8. Decisions (owner, 2026-12-07)

1. **Scope:** now, with a spec change (spec 0.79, section 2).
2. **Approach:** A, with a vendored, pinned Region rework: the newest the owner has, 0.71.44.18 (the Workshop item; GitHub commit `4f4451e`, checked against the decompiled Workshop jar). A decompiler is a development tool only, never committed or shipped.
3. **The author:** no contact (option B dropped).
4. **Pilot:** no PrPleGooQoL pilot; M3 goes straight to Region rework.
5. **M1:** only a list of mods known not to work, refused with a reason (SyxSpeed; Region rework without the compat mod). The lobby already compares every enabled mod's files (spec §5, item 6).
6. **Docs for outside modders:** the engine's API for other mods (M2) gets documentation for future modders.

The owner delegated every other decision to the lead (2026-12-07); they are recorded in the State section.

## 9. Sources and what wasn't checked

- **Region rework:** GitHub `a8c7781` (0.71.44.16), read in full for the parts above; the Workshop jar 0.71.44.17 compared by class list only (the same 29 classes; `UIAdminPanel` moved to `view/world/ui/panels`).
- **Ours:** SOSDET `main` `acaf338` (37 patches, 360 game files) and SOSGSGMP `main` `5da42ed` (hooks M1 to M12). Game source V71 build 71.44.
- **Not run:** no game was started. The failure in section 3 and the save behaviour in section 5 are read from the source. M0 checks both.
- **Not checked:**
  - Region rework's AI changes for NPC empires, beyond the shared files.
  - The 11 Region rework classes we don't share, line by line.
  - Some of its copies seem to come from an earlier 71 build (in `RD`, vanilla's `Alloc.ii` is `new int[]`), so a few of its "changes" may be vanilla drift rather than its features.

## State on 2026-12-07

### R0: the refresh

- **Region rework 0.71.44.18** (Workshop item, downloaded 2026-11-29) is GitHub `4f4451e`: its one fix (`Shipper` checks the resources' second size on load) and 0.71.44.17's two changes (`RDBuildPoints`' government points, `RDBuilding`'s loop) are in the decompiled jar, and the jar's classes are GitHub's. GitHub's newest commit, `ac47b91` ("update to .92", 2026-12-03), moves Region rework to a later game build than our pin, so it can't be used: the pin is `4f4451e`.
- From 0.71.44.16 (the analysis) to 0.71.44.18: 3 files, 10 lines (`RDBuildPoints`, `RDBuilding`, `Shipper`); nothing new in the overlap.
- **The overlap against today's main** (SOSDET 45 patches, SOSGSGMP hooks M1 to M16): Region rework replaces 29 game files (27 plus 2 new classes in game packages), and **17** of them are files we change: the 16 in section 3 plus `game/save/GameSaver.java` (SOSDET's patch 39, a save written to a temporary file first). Re-merged three ways (vanilla, ours, Region rework, whitespace made the same): 15 clean, conflicts in `RDBuildPoints` (4) and `RDEdicts` (1), as before. Patch names moved: `RaidingMap`, `RDBuildPoints` and `RDLevelsTmp` are in `98-world-fixes`, `PlayBuildingsPop`, `PlayInfo` and `PlayOutput` in `96-cmd-world`.

### Decisions by the lead (owner's delegation, 2026-12-07)

- **Repository:** the compat mod lives in this repository, `compat/region-rework/`, as its own Gradle build, and ships as a third mod folder, `SOSGSGMP-RR` ("SOS GSG MP: Region rework"). A new repository would need the owner; the compat depends on both of ours and is released with them.
- **Vendored, not shadowed:** the compat mod carries Region rework 0.71.44.18 itself (MIT notice kept): Region rework's own code as source, its changes to game classes as patches against vanilla (game code is never committed), its new data files as files and its changed vanilla data files as patches. Players don't need the Workshop item; with it enabled after the compat mod, it is shadowed.
- **No Jackson:** Region rework's JSON save is replaced by the game's own save format, with a format version, per player. No third-party runtime library, so no relocation.
- **Load order:** the compat mod first, then SOSDET, then SOS GSG MP; it checks at start that the classes are its own and says the order when they aren't.
- **The build:** for each shared file, vanilla, ours (after SOSDET's or SOS GSG MP's patch) and Region rework's copy are merged three ways; the compat's own patches apply on top and resolve the two known conflicts; any conflict left fails the build.
- **M0's single-player save test** (an old save loaded with the Workshop Region rework only) is replaced by M7's test with the compat mod: an old campaign save loads with every player's state empty. Region rework's own single-player behaviour on old saves is not ours to support.

### What was built

- **M0** ([spike report](spikes/region-rework.md)): Region rework next to our mods breaks in both load orders, before any play (after them: a crash at start; first: a crash as the world is made).
- **M1** (this repository): the lobby refuses SyxSpeed, and Region rework without the companion mod, on the PC that has them, with the reason (spec 0.79, section 5 item 6). The companion counts as one of ours. twopc: `--first-mod`, `--rr-test`, and a refusal by the joiner's own lobby ends `--expect-refused`.
- **M2** (SOSDET, branch `mod-api`, SOSDET ADR 0006, its `docs/modding.md` for outside modders): the engine's API for other mods, `sosdet.ext`: world and city commands by key, world save sections (every save, the world-only load, the hash), city-to-world crossings applied exactly once (cumulative totals in the city report, the world's applied totals saved and hashed), report values, and the humans calls. With no mod registered, saves, reports and hashes are as before. Registering a key again replaces the object, since the game constructs script objects at every scan.
- **M3** (`compat/region-rework/`, ADR 0013): `tools/vendor.py` makes the pinned copy; the build merges the 28 game classes three ways (17 shared), applies the compat's patches (`compat-patches/`, game classes and Region rework's own code), fails on any conflict, checks that every member our other classes use of a replaced class is still there (`keptMembers`), compiles with ECJ at 16, and checks the jar. At start the companion checks the game build, both our mods, that every class came from its jar, and what it uses of them; otherwise it stops with the game's notice naming the order. Region rework's JSON save is gone: its data is written field by field with a format version.
- **M4:** every "the player" state in world code per human (`RDDeficits` and the logistics register); the world update runs for each human that isn't dormant, with that human current; Region rework's `FACTIONS.player()` in world code made the region's human or any human (`compat/region-rework/REVIEW.md` has the table). `RDOptionalConsumption` was already per region (section 4.2 was wrong there).
- **M5:** five world commands (`sosgsgmp-rr.recipe`, `.upgrade`, `.logistics`, `.optional`, `.slave`) and four city commands for the supply building (`.supplyFetch`, `.supplyPrio`, `.supplyAllow`, `.supplyAllowAll`). A choice is sent as the value it is set to; every applier checks the region is the issuer's. The new race edicts go through the engine's region edict command.
- **M6:** the supply building's deliveries are a crossing, `sosgsgmp-rr.supplies`; the city subtracts what it sent that the world hasn't taken yet. No report values were needed: school science, estates and government points are boosts the engine's city report already carries per human. Prisoners by caravan go through vanilla's arrival, which the engine already turns into a transaction.
- **M7:** one world section, `sosgsgmp-rr.world` (format version 2): each human's deficits and logistics register, then the per-region data; its hash covers it all; a save without it (any campaign before the companion) starts every human's state empty.
- **Test driver** (test tooling, `SOSGSGMP_RR_TEST=1`, twopc `--rr-test`): each PC's player issues each action, a test deficit (`sosgsgmp-rr.testDeficit`) and three deliveries, through the same capture a click uses.

### Bugs the game runs found, fixed

- **A campaign save from before the companion didn't load:** a region building at level 2 where Region rework has one level. A loaded level past the top is now the top level (compat patch to `RDBuilding`).
- **A view's or a resync's world load crashed after such a save** (SOSDET): a world-only load used the data layouts of the last whole save loaded, and a pre-companion save has another layout. The engine now gives each layout header the running game's own layout before a world-only load (`GameWorldLoad.layoutLoaders`); with the same layout it changes nothing.
- **A viewer crashed on a tourist's review:** a citizen's profession is saved as the room's index, and Region rework made its supply building among the vanilla rooms, shifting every room after it. The companion makes it after every vanilla room (compat patch to `ROOMS`), so an old save's indices stay right.

### Tests (2026-12-07)

- Builds: SOSDET `gradlew.bat build` (535 tests, 0 failed); this repository `gradlew.bat build` against it (427 tests, 0 failed; `LoopbackSetupTest.aPlayerWhoLeavesFrozenLeavesAfterTheSaveWithoutAHold` timed out twice in full runs under load and passed alone and in quiet full runs, so it is timing-sensitive, not broken by this work); the companion `gradlew.bat -p compat/region-rework build` (51 tests, 0 failed, `checkJar` and `keptMembers` pass).
- SOSDET rig `M2A` (the engine's fixture mod: one command, section, crossing and report value; two copies, a world resync at 3,000): `RESULT: all copies identical to step 7000; engine hashes agree`.
- **No change without mods:** rig `NOMODMAIN` (main's engine) and `NOMODAPI` (this branch), Mogus-72, two copies, 3,000 steps: both `RESULT: all copies identical to step 3000`, and the hash at every one of the 3,001 steps is the same in both runs.
- `M0A`, `M0B`: the failures above (main's builds with the Workshop Region rework).
- `RRS1`: a new two-player world with the companion first, 6,000 steps, a save at 3,000: `RESULT: PASS: 10 common hash steps, 0 differ`, the campaign saved on both, no crash file.
- `RRS2`: the companion after our mods: both games stop at the menu with the notice naming `game.raiding.RaidingMap$1` from `SOSDET.jar` and the order.
- `RRT1d`: the owner's region rework save (campaign 6a3dfa272df0eaf1, record 110, three players on one PC, the companion first, `--rr-test`, the joiner viewing the host's city from step 4,000 to 6,090, a campaign save at 8,560, 10,000 steps): `RESULT: PASS`, 48 hash lines with no desync, no crash file. The host issued all five actions on its own regions; the joiners hold only their capitals, so theirs were the recipe only. Each player's three deliveries arrived once: supplies 0, 50, 100 against received 0, 50, 100.
- `RRT2`: that campaign's save 111 resumed (the companion's section loaded), a desync forced at step 2,010, the world resync at 2,041 on all three PCs, 5,000 steps: `RESULT: PASS`.
- Leak check: clean on both branches.

### Review (2026-12-07)

The lead read every diff but the vendored copy; then one independent review per repository. Fixed:
- **SOSDET:** a hot-join's or setup's new city kept the host save's crossing totals, so every PC would have applied the host's deliveries again for the newcomer: a new own city's totals now start at none (`GameMods.newCity`). A report's mod values are read into a buffer, not copied, in the world part. `modding.md`: a repeated command with the same arguments is dropped until the first applies (as the engine's own).
- **Companion:** it is pinned to the SOSDET and SOS GSG MP builds it merged: the build writes the hash of each shared class it shadows (101 class files), and the start-up check compares them with the running jars and names the first that changed; a `git merge-file` error (exit 128 to 255 on Linux and macOS) or an empty merge fails the build; `checkJar` and `keptMembers` run before the mod folder is made; a human with no region or no capital skips the deficits' caravan instead of a draw over none.
- **Lobby:** the Workshop's Region rework beside the companion is refused unless it is the version the companion carries (another version's data files would mix with the pinned copy; spec 0.79, section 5 item 6).
- Not changed: an unknown mod command key stops every PC; the lobby's game-files check makes every PC's mods the same, so it can't arise in a session.

After the fixes: SOSDET 535 tests, this repository 428, the companion 60 (each 0 failed); `RRT3`, the `RRT1d` run again on the final builds (record 110, three games, the companion first and pinned, the test driver, a view from 4,000 to 6,090, a campaign save at 8,560, 10,000 steps): `RESULT: PASS`, 48 hash lines with no desync, every delivery once, no crash file.

### Not seen yet

- A real two-PC session, Steam, the Steam Deck and a Mac; a player building the supply building and its haulers filling crates in a campaign (the driver delivers through the crate's own call, not a hauler); the joiners' upgrade, logistics, optional input and slave actions (record 110 gives them no region besides the capital); hot-join with the companion.
- Region rework's AI for NPC empires and the 11 classes we don't share were read for the per-human review but not played at length.
- Each world save walks Region rework's recipe table (every region by every blueprint pair); a save took no visible longer in these runs, not measured.

