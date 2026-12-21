# SOS GSG MP: Region rework: what the merge left for review

The compat mod's merge (ADR [0013](../../docs/decisions/0013-region-rework-compat.md)) builds Region rework 0.71.92.20 (commit `ac47b91`) on game 71.96 with SOSDET's and SOS GSG MP's changes. A clean text merge is not a correct one: this file lists what the merge itself fixed, every line Region rework changed in the files we share with it, and what M4 to M7 reviewed and changed so that Region rework plays for several humans in lockstep. Line numbers in the shared-file list are in the merged files the build writes to `build/rr-merge/src/` (`gradlew.bat -p compat/region-rework mergeGameFiles`), after every compat patch, at SOSDET's 71.94 port (2026-12-11) and this repository's hooks; the line numbers in M3 to M7 are those of the first build (Region rework 0.71.44.18, game 71.44).

## Writing a compat patch

When the build stops on a conflict, the merge with its markers is in `build/rr-merge/premerge/<game path>`. Copy it, resolve it keeping both sides' intent, and run `python compat/region-rework/tools/compat_patch.py <game path> <resolved copy>`: it writes `compat-patches/<game path>.patch`, which the build applies after the merge. A compat patch may also change lines the text merge got wrong without a conflict (Shipper below). The build fails when a compat patch stops applying, when markers are left, and when a compat patch names a file Region rework neither changes nor brings.

Region rework's own code (`vendor/java`) stays the pinned copy: the compat changes it with compat patches too, `compat-patches/<path under vendor/java>.patch`, which the merge applies to the vendored file and writes to `build/rr-merge/vendor/`. Copy the vendored file, change it, and run the same tool with its path (`prplegoo/...`). The compat's own code that uses Region rework's classes and the merged ones (commands, crossing, section, test driver) is in `src/rr/java`, compiled with them by ECJ; the compat's plain code (save format, hash helpers, supply totals, start-up check) is in `src/main/java`, unit-tested.

## Game 71.96

Game 71.96 changes no file Region rework replaces or the merge shares (`VERSION`, the launcher's window height, the screen blitter's filter, the in-game difficulty settings in `PBonusSetting`). `tools/vendor.py` needs no re-run, every compat patch applies unchanged, and the merge is the same as on 71.95.

## Game 71.95

Game 71.95 changes one file Region rework replaces, `RoomProduction` (`SourceRC` removed, `SourceR` private, so a consumer's total no longer counts production sources). The re-run `tools/vendor.py` diff from 71.95 to Region rework's copy now keeps Region rework's `SourceRC` and public `SourceR`. Its copy had already replaced the total loop that 71.95 edits, and the statistics are interface only, so the copy stays as shipped, like the rest of that file (below). Every compat patch applies unchanged, the merge is otherwise the same, and 108 class files are pinned, as on 71.94.

## Game 71.94 and Region rework 0.71.92.20

### What changed

- **Region rework 0.71.44.18 to 0.71.92.20** (`4f4451e` to `ac47b91`) changes four game-class copies and nothing of its own (`prplegoo`), its data or its persistence: `RD` (a hand-port of vanilla 71.92's: `RDInit.count`/`rCount` become the static nested `RD.DataRegion`/`RD.DataFaction`, which read `RD.self`, vanilla's own pattern; the debug entry "RD CHECK POP", read-only, is back), `GameSaver` (back to vanilla's `catch (IOException)` and its autosave rotation; only the five-times save buffer stays Region rework's), `RaidingMap` and `ROOMS` (imports). So the commands, the crossing, the world section, the hash and the per-human state of M4 to M7 carry over unchanged.
- **The merge on 71.94:** every earlier compat patch applies (`RDEdicts`' still resolves its one known conflict), except on `RDBuildPoints` (7 conflicts) and `RDBuilding` (3), whose SOSDET patches were rewritten for vanilla 71.94's new building-point code; the other 14 shared files merge clean. 108 class files are pinned (101 on 71.44).

### `RDBuildPoints` and `RDBuilding` (owner's choice: Region rework's rules)

Vanilla 71.94 rewrote government-point efficiency (`RDBuildPoints.calc` in three passes with an `added` array; `RDBuilding.amountHack`, a counter the interface sets and the `_KINGDOM` value reads; cost-efficiency boosters and partial unlock progress). Region rework's copies keep its 71.44 design of both, as the Workshop jar does on 71.94. The compat patches take Region rework's side of every conflict and keep the engine's lockstep parts:

- `RDBuildPoints`: Region rework's `calc` (the GOV point read once for the realm, from `realm.faction()`, the human `calc` works on; positive GOV boosts from region buildings counted as consumed; the value not cut to an int; no early return when not dirty, so `eff` still recomputes when a region's value changed) inside the engine's per-human loop (each human current in turn, dormant humans skipped) and its per-part arrays (`lastValue`, `consumed`, `eff`: one set for the world part, one for the city part and the interface). The engine's new per-part `added` array is left out: Region rework's `calc` doesn't use it. Region rework's `Json` reads (`get`, not vanilla's `gets`) and `hover(GUI_BOX, BOOSTABLE_O)` stay.
- `RDBuilding`: Region rework's copy has no `amountHack` at all, so the engine's interface slot for it (`sosdetUiHack`) has nothing to guard: the `_KINGDOM` value only counts the faction's building levels, world state, and no value the interface sets reaches world code. Nothing outside `RDBuilding` and vanilla's `PlayBuildingsPop` (which Region rework replaces, without the calls) uses `amountHack`. The earlier patches (the level clamp for old saves; every human pays for its own buildings) apply as before.

### Vanilla 71.94 fixes put back

Region rework's copies of eight game classes are still its 71.44 ones, so on 71.94 they quietly undo some of vanilla's changes. The compat keeps Region rework's copies as shipped (what Workshop players get) and puts back, with compat patches, the vanilla fixes that aren't part of Region rework's design:

| File | Put back | Why |
|---|---|---|
| `world/region/RD.java` | `PROSPECT().tt()` at the end of a load | Rebuilds the prospect averages and the mine mask from the map after a load (mine decorations, the city's recipe AI). Region rework's port left it out; its own code doesn't read prospects. Plain arithmetic on the map's fixed data: the same on every PC. |
| `world/region/RD.java` | the `;` after `if (false)` in the owner-change message | Without it the `if` swallowed `Str.TMP.clear().add(¤¤regChange)`: the world log's "changes master" line was built on whatever `Str.TMP` last held on that PC (the interface writes it too), so it read as garbage and could differ between PCs. |
| `init/race/RaceBoosts.java` | the three defaults `isMul ? 1.0 : 0` (a player's value; a class or region with no population) | Vanilla's fix: 71.44 gave an additive race boost +1 on the player and 0 for a multiplier with no population. Region rework's own changes in the file (its skill weights, `pushIfDoesntExist`) stay. |
| `settlement/entity/humanoid/ai/work/AIModule_Work.java` | `MAX_FETCH_DISTANCE` 200 (was 250); recruits count as law enforcement only while they work (`HPoll.Handler.works`) | Vanilla's fixes; Region rework's logistics worker (`PrPleGooWorkTransporterLogistics`) stays. City code: in a viewed city both PCs run the same jar. |
| `settlement/room/main/ROOMS.java` | `ROOM_M_TRAINER.create` for the training rooms, and the `RoomInitAction` hook other mods use to add rooms | The same rooms in the same place and order as Region rework's `BARRACKS` and `ARCHERIES` fields (nothing of Region rework's, SOSDET's or ours reads those fields), so room indexes and saves are unchanged. Other mods' rooms come after every vanilla room and Region rework's supply building. `tmpRooms` is vanilla's static, cleared by its `GameDisposable`. |

Left as Region rework's: `RDBuildPoints` and `RDBuilding` (its building-point rules, one design with its buildings; below), `PlayBuildingsPop` (vanilla's `amountHack` calls and a typo fix; the interface of the same design), `RoomProduction` (vanilla's production-statistics exclusions, interface only), `UIAdminPanel` (hover text), `Race` (an empty `if (false) {}`), and `world/overlay/OverlayMineral`, which vanilla deleted in 71.85 and Region rework still ships: vendored as Region rework's own class, compiled, used by nothing.

### What could make two PCs differ (audit, 2026-12-11)

Region rework's change from 0.71.44.18 to 0.71.92.20, and the merged `RD`, `RDBuildPoints` and `RDBuilding`, read for this PC's player in world code, interface values reaching world code, and random draws outside the step. Found:

- **Fixed by the compat (R4):** `RD`'s lost `;` built the owner-change log line on this PC's leftover `Str.TMP`. And without `PROSPECT().tt()` after a load, the prospect averages and the mine mask (world region data, `MINE_MASK`, saved with `RD`) were filled lazily on first use, from the city's recipe AI on some PCs and not others; a 71.44 save has no mask at all. Now every PC fills them as it loads, from the map alone.
- **`FACTIONS.player()` left in the merged files:** `RD.validateInit` (world generation, vanilla's); `RDBuilding.BBoost.vGet(HCLASS_RACE)` (vanilla's: the current human in the world part, the same on every PC); `RDLevelsTmp.canAfford` (the upgrade draft, interface only). The world code that meant "the player" names its human as before: `RDBuildPoints.calc` the realm's (`realm.faction()`), `RDBuilding.canAfford` the region's owner, `RD.update` each human's deficits with that human current, the owner change every human's new region.
- **Interface values:** none reaches world code. `RDBuilding` has no `amountHack`; `RDLevelsTmp.level` gives the step the real levels, never this PC's draft (the engine's `localDraft`); `RDBuildPoints` keeps one set of arrays for the world part and one for the city part and the interface, and its part key (`~updateI` in the world part, `updateI` elsewhere) never matches across them, so the world part recomputes on its first read of each step on every PC alike. Region rework's `calc` resets every value it fills, so it depends only on the state it reads.
- **Random draws:** only vanilla's `RDRandom.randomize` in `RD.prime` (world generation). Region rework's change adds none; its deficit caravan draws with the game's `RND` in the world part (M4).
- **Statics:** `RD.self` (vanilla's; 0.71.92.20's `DataRegion`/`DataFaction` read it as vanilla 71.94 does), `RDOwnerChanger.changeI` (vanilla's counter), `ROOMS.tmpRooms` (vanilla's, put back by R4, cleared per game; other mods' rooms land in it, so every PC must run the same mods).
- **Per PC by design, not state:** `GameSaver` (file writes; 0.71.92.20 catches only `IOException` again, so any other exception in a save now ends the game where 0.71.44.18 showed "save failed"); the "RD CHECK POP" debug entry (logs only).
- **To keep in mind:** the compat's version stays 0.71.92.20-1 through R3 to R5. No build of it has shipped; a pack must be built from this branch, since an earlier 0.71.92.20-1 build without R4 would play differently under the same version.

## What the merge fixes (M3)

17 game files are changed both by Region rework and by us: 16 by SOSDET's patches and `view/ui/advice/UIAdvice.java` by hook M10. The build works the list out from the patches every time (`build/rr-merge/shared.txt`).

- `world/region/pop/RDEdicts.java` (conflict): the engine made the static `dtime` a per-instance final field (patch 14); Region rework moved its value into the constructor. Kept the engine's field; dropped Region rework's assignment in the constructor (same value).
- `world/region/building/RDBuildPoints.java` (4 conflicts): kept the engine's per-part arrays and accessors (`lastValue()`, `consumed()`, `eff()`, patch 98) and its per-human `calc` loop; kept Region rework's new rules in them: the GOV point read once for the realm, positive GOV boosts from region buildings counted as consumed, and the value no longer cut to an int. Two more lines: Region rework's copy had lost the `Alloc` import the engine's arrays use, and its GOV read `FACTIONS.player()` now reads `realm.faction()`, the human whose realm `calc` works on.
- `world/region/updating/Shipper.java` (clean but wrong, plan section 4.1): Region rework's new "the player's regions only" check (`f != FACTIONS.player()`) became `!(f instanceof Player)`, as the engine's check a few lines above: every human's regions ship. The state they ship into is per human or per region since M4 (below).
- `view/world/ui/panels/UIAdminPanel.java`: Region rework keeps its copy in `world/region/updating`, but its package is the game's `view.world.ui.panels`: it replaces the game's class. It is kept as a patch like the other copies, not vendored as source.

The compat's copies of these 17 classes shadow SOSDET's and SOS GSG MP's own, so the build pins them (`pinMerged`): the SHA-256 of each one's class files, inner classes included, in the SOSDET or SOS GSG MP jar it was built with, written into the jar as `sosgsgmp/rr/merged.txt`. At start `RrStartup` reads the same entries from the enabled SOSDET and SOS GSG MP jars; a changed, missing or extra class file stops the game with a notice naming the first one: the compat must be rebuilt with them. ECJ builds the same bytes from the same source: SOSDET and SOS GSG MP rebuilt from the same commits in other folders gave the same 101 pins (108 on 71.94).

The build also checks what the compiler can't (`keptMembers`): every method, field and named class that SOSDET's and SOS GSG MP's other classes use of a replaced class is still there. It passes. Region rework did drop things the engine's copies have, which nothing of ours uses: `RDBuildPoints.RDBuildPoint.hover(GUI_BOX, Region)` (now takes a `BOOSTABLE_O`) and `RDBuilding.BBoost`'s `froms`, `tos`, `min`, `max`; on 71.94 also `RDBuilding.amountHack(Region)` and vanilla's cost-efficiency members.

## Region rework's lines in the shared files (M4)

Every line Region rework added or changed in each shared file, and below each the lines to look at first: `FACTIONS.player()`, `instanceof Player`, mutable statics, hash maps, random draws, and Region rework's world-wide systems (`RD.DEFICITS()` and the others). Its whole change per file is `rr-patches/java/<game path>.patch`.

### `game/raiding/RaidingMap.java` (ours: `98-world-fixes.patch`)

1 lines added or changed by Region rework, 1 removed; in the merged file, lines 590.

### `game/save/GameSaver.java` (ours: `39-save-safe.patch`)

1 lines added or changed by Region rework, 1 removed; in the merged file, lines 74.

### `settlement/room/industry/module/RoomProduction.java` (ours: `67-read-only-ui.patch`)

42 lines added or changed by Region rework, 13 removed; in the merged file, lines 35, 140-141, 371, 384, 528, 530, 558, 562-595.

- 572: `for (int i = 0; i < FACTIONS.player().realm().regions(); i++) {`
- 573: `int aa = (int) RD.INPUTS().get(res).get(FACTIONS.player().realm().region(i));`

### `view/ui/advice/UIAdvice.java` (ours: `M10-no-resettle.patch`)

14 lines added or changed by Region rework, 1 removed; in the merged file, lines 58, 103-106, 193, 514-521.

- 104: `private static CharSequence RegionSupplies = "Regions can require goods for their operations. When you have a supply deficit, all regions suffer. Regional Supply Depots in the capital work to solve these deficits. Build a depot or investigate your logistics if you are suffering from deficits.";`
- 105: `private static CharSequence RegionSuppliesG = "All your regions have suffient supplies";`
- 106: `private static CharSequence RegionSuppliesB = "Your regions are suffering from supply shortages.";`
- 517: `return RD.DEFICITS().anyDeficits();`

### `view/world/ui/region/ListPlayer.java` (ours: `16-humans-world.patch`)

23 lines added or changed by Region rework, 2 removed; in the merged file, lines 86, 94-101, 154-167.

- 158: `title = new HOVERABLE.Sprite(UI.icons().s.hammer).hoverTitleSet(RD.SLAVERY().getWorkforce().info.name);`
- 166: `GFORMAT.i(text, (int) RD.SLAVERY().getWorkforce().bo.get(reg(ier)));`

### `view/world/ui/region/PlayBuildingsPop.java` (ours: `96-cmd-world.patch`)

117 lines added or changed by Region rework, 16 removed; in the merged file, lines 6, 10-11, 15-18, 34-38, 72, 114-116, 118-121, 125-126, 130-148, 241, 377-381, 519-527, 529-571, 621-627, 690, 848-851, 860-865.

- 72: `private static CharSequence ¤¤ConstructedUp = "This building can be upgrades.";`
- 539: `if (RD.OPTIONAL_CONSUMPTION().hasRate(b)) {`
- 542: `double rate = RD.OPTIONAL_CONSUMPTION().getRate(b.index(), resource.index());`
- 622: `RESOURCE resource = RD.LOGISTICS().findElected(g.get().index(), RDLogistics.getIndex(bu));`

### `view/world/ui/region/PlayInfo.java` (ours: `96-cmd-world.patch`)

16 lines added or changed by Region rework, 24 removed; in the merged file, lines 4-5, 8, 13, 195-198, 203-206, 282, 293-294, 301.

### `view/world/ui/region/PlayOutput.java` (ours: `96-cmd-world.patch`)

163 lines added or changed by Region rework, 40 removed; in the merged file, lines 4-5, 7-8, 32, 40, 60, 76-77, 93-120, 128-132, 159-204, 210-211, 218-220, 252-256, 274-284, 286, 296, 312, 316-324, 328-369.

- 130: `butts.add(new RaceButt(RD.SLAVERY().get(i)));`
- 183: `for (int i = 0; i < RD.SLAVERY().all().size(); i++) {`
- 184: `RDSlavery.RDSlave rdSlave = RD.SLAVERY().all().get(i);`
- 278: `am -= RD.INPUTS().get(TR.RES().get(res.res.index()).t).get(g.get());`
- 281: `am -= Math.min(am, RD.LOGISTICS().get(TR.RES().get(res.res.index()).t).getDelivery(g.get()));`
- 321: `RD.INPUTS().get(TR.RES().get(res.res.index()).t).hover(text, g.get(), true);`
- 323: `RD.LOGISTICS().get(TR.RES().get(res.res.index()).t).boost.hover(text, g.get(), true);`
- 333: `return new Boostable[]{bu.boost, RD.INPUTS().get(TR.RES().get(res.res.index()).t)};`

### `world/region/RD.java` (ours: `15-humans.patch`)

60 lines added or changed by Region rework, 4 removed; in the merged file, lines 16, 62-70, 80, 98-99, 109-117, 449-484, 565. 1 more were changed again by the merge or a compat patch.

### `world/region/building/RDBuildPoints.java` (ours: `98-world-fixes.patch`)

28 lines added or changed by Region rework, 79 removed; in the merged file, lines 6, 48-49, 93, 106, 124-126, 128, 132-135, 140-143, 145-146, 277. 8 more were changed again by the merge or a compat patch.

### `world/region/building/RDBuilding.java` (ours: `15-humans.patch`)

149 lines added or changed by Region rework, 96 removed; in the merged file, lines 6, 15-16, 43, 45, 54-56, 58-59, 68, 70-73, 79, 85, 149-150, 190, 232, 270, 343-344, 369-376, 383-386, 391, 414, 416-417, 421-423, 428-431, 433-434, 443, 450, 452-460, 462-484, 497-500, 503, 516-532, 534-535, 538-542, 544, 548, 589-593, 595-615, 621, 626, 631, 634-638. 1 more were changed again by the merge or a compat patch.

### `world/region/building/RDLevelsTmp.java` (ours: `98-world-fixes.patch`)

8 lines added or changed by Region rework, 4 removed; in the merged file, lines 5, 19, 76-81.

### `world/region/pop/RDEdicts.java` (ours: `14-report-reads.patch`)

30 lines added or changed by Region rework, 66 removed; in the merged file, lines 10-12, 17, 29, 53-55, 99-103, 105-108, 138, 140-141, 146, 149-150, 157-158, 170, 174. 3 more were changed again by the merge or a compat patch.

### `world/region/pop/RDRace.java` (ours: `14-report-reads.patch`)

48 lines added or changed by Region rework, 23 removed; in the merged file, lines 20, 81, 107, 111-112, 130, 134, 231, 238-239, 248-256, 279-281, 283-284, 286-291, 293-307. 3 more were changed again by the merge or a compat patch.

### `world/region/updating/Builder.java` (ours: `15-humans.patch`)

3 lines added or changed by Region rework, 2 removed; in the merged file, lines 24, 85, 278.

### `world/region/updating/RDUpdater.java` (ours: `15-humans.patch`)

2 lines added or changed by Region rework, 1 removed; in the merged file, lines 25, 29.

### `world/region/updating/Shipper.java` (ours: `15-humans.patch`)

194 lines added or changed by Region rework, 35 removed; in the merged file, lines 6-9, 11-15, 18-22, 30-33, 35, 38, 40, 43-47, 72, 75-83, 85-134, 136, 141-142, 144-187, 191-197, 200-201, 204-205, 208-210, 212, 219-222, 225, 232-270. 2 more were changed again by the merge or a compat patch.

- 88: `double logi = RD.LOGISTICS().get(resource).getDelivery(r)*seconds*TIME.secondsPerDayI();`
- 92: `RD.LOGISTICS().addLogistics(r, resource, logi);`
- 96: `int logiForArmy = (int)Math.min((RD.LOGISTICS().get(resource).boost.get(r) - logiForResource), a);`
- 127: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 152: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 191: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 210: `double consumption = RD.INPUTS().get(TR.RES().get(res.res.index()).t).get(r)*seconds*TIME.secondsPerDayI();`

## M4: Region rework for several humans

In the engine's world part `FACTIONS.player()` is the human the world works on now: the same on every PC, but one human. Region rework's state and code that meant "the player" were reviewed one by one; world code now names its human: a region's owner, or the human made current around a call (`sosdet.ext.Humans.swap`, as the engine's own per-human loops do). The interface and the city keep "this PC's human" (`Humans.index()` there), which is right for them.

### Per human or per region

| Region rework state | Decision | Why |
|---|---|---|
| `RDDeficits`: new deficits, deficits, old deficits, supplies, unresolved deficits (by resource), `since` | **per human**: `[Humans.MAX][resource]`, `since[Humans.MAX]` | One realm-wide pool per player. `RD.update` runs `deficits.update` once per human that isn't dormant, that human current; a region's deficit goes to its own human (`Shipper` passes the region's faction); a region's deficit modifier is its owner's, 1 for a region no human holds. |
| `RDDeficits`' static `timer` | a per-instance constant | It is one game day, the same for everyone; only `since` is per human. |
| `RDDeficits`: supplies received in total (new) | **per human**, `received[Humans.MAX][resource]` | The world's side of the supply crossing (M6). |
| `RDLogistics.register` (where each resource's search for capacity goes on) | **per human**, `register[Humans.MAX][resource]` | A deficit is covered from the same human's regions' capacity only; Region rework searched every region (only the player's had any). |
| `RDLogistics` capacity (by resource and region) and choices (by region and logistics building) | per region | A region has one owner; the search above skips other owners' regions. The interface's total (`getValue`) counts this PC's human's regions. |
| `RDOptionalConsumption.enabled` | per region | It is `[region][building][resource]` already (the plan thought it per building). Its `rates` are fixed data from the buildings' files. |
| `RDRecipe` (by region, building, blueprint), `RDUpgrades` (by region and building) | per region | |
| `RDSlavery`: choices and deliveries (by region and race) | per region | The choices are now an array, not a `HashMap<Integer, HashMap<Integer, Boolean>>`: no map order, no boxed index in the step. |
| `Shipper`: `since`, resources and slaves held for the tax caravan (by region) | per region | |
| `RDEstates` | per human, computed | No state; the count and the multiplier are of the region's human (Region rework used the player's for every region, NPC regions included). A region no human holds gets no estates penalty. |
| `RDSchoolScience`, `RDInputs`, `RDLogistics`' shipping boosts, `RDSlavery`'s boosts | no state | Boostables on regions: world values. |
| `RDResettlement` and the race edicts | per region (edict bits in `RD`'s region data, saved by the game) | The encourage and discourage counts are of the realm that holds the region (Region rework counted the player's). The edicts are vanilla's edict slots: the engine's `regionEdict` command carries them (M5). |
| `ProspectCache`, `RacePreferenceCache` (static singletons) | kept static, dropped at every reset and load | Both are built lazily from the map's fixed data (region terrain, area, moisture, climate; races; blueprints) with plain arithmetic, so every PC builds the same values. Region rework dropped them only on its own load; the section drops them at every new game, load and world-only load, so a new game in the same process, or a carve (always followed by a load), rebuilds them. |
| `RDRace`'s two `DTime` statics | per-instance finals | Set to constants by each constructor; no longer mutable statics. |

### "The player" in world code

Every `FACTIONS.player()` Region rework adds, and its lines in the shared files:

- `RDDeficits` (111, 144, 147): the resolution uses the current human (`RD.update` makes each current in turn); the region it sends the caravan to is drawn with the game's `RND`, the engine's seeded stream in the world part. The caravan, a picture of the resolution, may be null (no free caravan): Region rework then threw; now the picture is skipped and the deficit still resolves. A human with no regions or no capital sends no caravan at all (no region to draw from, none to leave from); its supplies still resolve the deficit.
- `RDEstates` (40, 55), `RDResettlement` (19, 37): the region's realm (above).
- `RDUpgrades.setLevel` (68): checks the level's requirements for `FACTIONS.player()`; it is called only from the upgrade command's applier (the issuer current, its unlocks read from its report) or in single player. Kept.
- `Creator` (merged 567, 590, 614): the "lacking input" boosts apply to every human's region with its own human's deficits (`!(faction instanceof Player)` for "not a human"). 810 and 815 are vanilla's.
- `RDBuilding.canAfford` (375): the credits check applies to every human's region, not only the player's.
- `RDRace` (282): the "full regions" growth boost applies to every human's regions.
- `Shipper` (merged 68, M3): every human's regions ship; a region's deficit goes to its own human.
- `RD.update`: the per-human deficits loop. `RD` (merged 236, 238) is vanilla's.
- `RDBuildPoints`' GOV read: fixed by M3 (`realm.faction()`).
- Interface and city code, kept as this PC's human: `UIAdminPanel` (now passes `FACTIONS.player()` to the estates' count and multiplier), `UpgradeButt` (54), `UIAdvice` (517), `ListPlayer`, `PlayBuildingsPop`, `PlayOutput`, `RoomProduction` (572), the supply building (`Crate` 125, 333: the city's own statistics of goods leaving; `Gui`).
- Region rework's copy of `RD` has no world debug entry "RD CHECK POP" (vanilla's `RD`, line 131); the engine doesn't patch it. Left out, as Region rework has it.
- Vanilla drift in the shared files, checked: `RDUpdater`'s `secondsPerDay() >> 2` is 71.44's `/4`; `RDLevelsTmp`'s `new int[]` for `Alloc.ii` makes the same array; `RaidingMap`'s `Math.max(0, ...)` is Region rework's own fix. `GameSaver`: Region rework's save buffer is five times vanilla's (its JSON needed it; the section is small, the buffer only costs memory while saving). Kept. (0.71.44.18's own autosave rotation and its catch of any exception are gone in 0.71.92.20: vanilla's again.)

## M5: commands

Every Region rework action that changes state goes through `sosgsgmp.rr.mp.RrCommands` (world) or `prplegoo.regions.buildings.supply.SupplyCommands` (city; in the supply building's package for its package-private instances). In a session `capture` takes it and every PC applies it at the stamped step as the issuer; outside one the action runs at once, as Region rework did (its developer-mode bypass of the recipe lock included). Each applier re-checks what the button checked and skips on every PC alike when it fails. A choice travels as the value it is set to, never as a toggle: a click the engine keeps over held frames, or two quick clicks, can't undo itself.

| Key | Kind | Arguments | From |
|---|---|---|---|
| `sosgsgmp-rr.recipe` | world | region, RD building, blueprint, recipe index on it | `RecipeButt` (applier: the issuer's region, the recipe unlocked for it) |
| `sosgsgmp-rr.upgrade` | world | region, RD building, level | `UpgradeButt` (applier: the issuer's region, a level of the building's blueprint; `setLevel` checks the requirements) |
| `sosgsgmp-rr.logistics` | world | region, logistics building (0 to 4), resource (-1 none) | `LogisticsElectorButt` |
| `sosgsgmp-rr.optional` | world | region, RD building, resource, enabled | `OptionalConsumptionButt` (was a flip) |
| `sosgsgmp-rr.slave` | world | region, race, taken | `SlaveSelector` (was a toggle) |
| `sosgsgmp-rr.supplyFetch` | city | room, blueprint, fetching | supply `Gui` |
| `sosgsgmp-rr.supplyPrio` | city | room, blueprint, prioritising | supply `Gui` |
| `sosgsgmp-rr.supplyAllow` | city | room, blueprint, resource, allowed | supply `Gui`, one building |
| `sosgsgmp-rr.supplyAllowAll` | city | resource, allowed | supply `Gui`, every supply building of the city |
| `sosgsgmp-rr.testDeliver` | city | resource, amount | the test driver only |

- Race edicts: Region rework's three (encourage, discourage, massacre) are vanilla's `RDEdicts.all` slots, toggled from vanilla's region population panel (`PlayPop`, which Region rework doesn't replace), whose click the engine's patch 96 turns into its `regionEdict` command (7023). Nothing else writes them but world code (`Builder` for NPCs, owner changes).
- Drafted building levels already go through the engine's `regionBuildings`, squeezing through `regionSqueeze`.
- Viewers and eliminated players: the engine drops their captured clicks (watch-only) and `capture` still returns true, so nothing runs locally either.

## M6: crossings and report reads

- **Supply deliveries:** `Cache.deliver` (a crate leaving the supply building, in the city's update inside the step) goes through the crossing `sosgsgmp-rr.supplies` (`RrSupply`; 256 counters, one per resource index). The applier, in the world part on every PC (at once in single player), adds the amount to that human's supplies and to its total received. The city keeps its own total sent (`SupplySent`: city state in Region rework's script save, which the whole loads of a view and a hot-join carry) and needs only the outstanding deficit less what it sent that the world hasn't taken yet (`sent - received`, never below 0). The engine gives each amount once on every PC through saves, resyncs and views; a report seen twice gives the applier nothing.
- **What else a crate changes:** the crate's own goods (city storage) and `FACTIONS.player().res()`, the city's statistics of goods in and out (`FResources`, history only, no stock): city data, written in the city part as this PC's human. The world's resolution also writes a statistic (`player.res().dec(..., TAX, ...)`) on the human current in the world part; on the other PCs that is a copy of that human's statistics nobody reads or hashes. Kept.
- **City values the world reads:** school science reaches the world as a region boost (`SCHOOL_SCIENCE`, from the academy's realm-wide boost), and the recipe booster reads the recipe's consumption bonus on the city's population class (`conBonus(HCLASS_RACE.clP())`). The engine's world part reads that from the *current* human's city report, so the booster now makes the region's human current around the read; a region no human holds reads as before. Estates read `MAX_ESTATE_COUNT` on the human, and the government points (`RDBuildPoints`, `RDLevelsTmp`, `BBoost.canAfford`) read GOV on the region's faction: boosts on a `Player`, which the engine's world part reads from that human's report. The engine's city report carries every booster's value per human (Region rework's boostables are made with the world, before the report's layout), so **no `ModReportValues` are registered**: they would copy what the report has. A booster added after the layout would be read live and counted in the engine's report misses, which the rig's stats show.
- **Prisoners by caravan:** `Shipper` loads a region's slaves into its tax caravan to the human's capital as race tradables (`c.load(TR.get(race), a)`). The arrival is vanilla's: every tradable, races included, goes to `f.buyer(tt).addDeliver` with that human current (engine patch 15), and `PBuyer.addDeliver` becomes the engine's `BUYER_DELIVER` transaction to that human's city (patch 13). Covered; nothing to change.

## M7: the save section

- **One world section** `sosgsgmp-rr.world` (`RrSection`, registered from the script's constructor through `RrMod`). Written: the section's format version (2), the body's length, the body (`RegionsSaveFormat`): its version (2), the number of human slices and each slice's deficits (new, deficits, old, supplies, unresolved, since, received) and logistics register, then the per-region data in a fixed order: slavery (choices, deliveries), recipes, shipper, optional consumption, upgrades, logistics (choices, capacity). The recipes (`[1023 regions][2 x blueprints][blueprints]`, tens of megabytes, nearly all 0) and the optional consumption are written as their sizes and the cells that aren't 0. `load` reads the same order and refuses any other version by name.
- **reset()** empties every system (Region rework's own "start empty", `putData(null)`) and drops the two caches. As a game is made the engine calls it inside `FACTIONS`' constructor, when `RD` is the new game's with every system just made and its updater not made yet: then it only drops the caches. A save without the section (from before the compat, the Workshop Region rework's, the compat's first build's) therefore starts every human's Region rework state empty: the migration.
- **hash()** mixes, through `Mods.mix`, every human's deficits, the logistics, the slavery, the shipper's holdings, the upgrade levels, and a digest of the recipes and of the optional consumption (the sum of a mix of each non-zero cell's place and value, kept up to date by `setRecipe` and `setEnabled`, recomputed on load). No allocation (the mixer is one method reference made once).
- **Registration and repeats:** every key is a `static final` of its class, made by the class's initialiser, which runs once per class loader: the script's constructor (and the game's class scan) touches the classes, a repeat does nothing, and a new class loader registers the same keys again, which the engine takes as the newest objects.
- **The script save** (`RegionsPersistence`) no longer writes world data: only the city's supply totals, a magic number first (`SupplySent`). A save from the compat's first build (world data there, its format 1) is told apart, logged and skipped. The compat's Jackson stand-ins (`FilePutterApi`, `FileGetterApi`, `IFileLoad`, `IFileSave`) are gone; `IDataPersistence` and the data classes stay.

## Test driver

`RrTestDriver`, with `SOSGSGMP_RR_TEST=1` (`tools/twopc.py --rr-test`), in a session, for this PC's own human, after each frame's update (outside the step), at engine steps (`sosdet.Engine.step()`): 300 a recipe change, 600 an upgrade (level 1, or 0 if at 1), 900 a logistics choice (resource 0 or none, on logistics building 1), 1200 an optional input flipped, 1500 the first race's slave choice flipped, 1800, 2200 and 2600 a delivery of 50 of the first resource the human's world deficits lack, through `ROOM_LOGISTICS.deliver` (the crate's `Cache.deliver`) in a city command. Targets: the human's first region besides the capital (the recipe: any of its regions, the first building with two recipes). Each logs `SOSGSGMP-RR test: step N, human H: ...`; a delivery also logs `SOSGSGMP-RR test: delivered A R` on the issuing PC when it applies. After a load it goes on with the steps still ahead.

## Gaps and risks

- **Not unit-tested:** the code compiled with Region rework (`src/rr`, the compat patches) can't run outside the game. Tested in plain Java: the save format (round trip, version, sparse boxes, refusals), the hash helpers and the digest, the supply totals. The rest needs the rig (M8).
- **Saving the recipes** walks Region rework's whole recipe box twice (count, write), and a load recomputes its digest: some tens of millions of bytes per world save and load. Region rework allocates that box itself, per game.
- **NPC regions' recipe bonus** reads the current human's report, as Region rework read the player's city: the same on every PC, but which human depends on the part of the step.
- **Engine API:** nothing missing for M4 to M7. The crossing's applied totals per human are world state the engine keeps but doesn't expose, so the compat keeps its own copy (`received`); `Humans.swap` takes a slot, so a faction is made current as `faction.index()` after an `instanceof Player` check.

## For the lead: a single-player game check

Not run by this work (no games started). Suggested, with the pack's SOSDET and SOS GSG MP and this build's `build/mod/SOSGSGMP-RR` installed (`gradlew.bat -p compat/region-rework installMod`):

1. Launcher order SOS GSG MP: Region rework, SOSDET, SOS GSG MP. New single-player game; open a region panel (Region rework's recipe, upgrade, logistics and slave buttons), build a supply building (`_LOGISTICS`) in the capital, play ten game minutes, save, load. Expect: no notice, Region rework's panels, the save loads with its choices kept.
2. Same, order SOSDET, SOS GSG MP, SOS GSG MP: Region rework. Expect the compat's notice ("must come first ... took ... from SOSDET/V71/script/SOSDET.jar"), and the game closing.
3. Order SOS GSG MP: Region rework, SOSDET only (SOS GSG MP off). Expect the notice naming SOS GSG MP.
4. Optional: the Workshop Region rework enabled after the three: as in 1; enabled before them: the notice naming `Region rework.jar`.

## For the lead: what M8 checks in a session

Not run by M4 to M7 (no games started). With this build's three mods (order as in 1):

1. **Two copies, three humans, the driver** (`twopc.py --rr-test`, each human with regions besides the capital and a supply building, `_LOGISTICS`, in its capital): no desync through step 3,000. Each PC's log has the eight `SOSGSGMP-RR test:` lines for its own human and the `delivered` lines; the engine's stats show the mod commands applied (not skipped) and no report misses; the world hash's engine-sections part stays equal.
2. **Deficits per human:** a human's region building short of an input shows that human's "Lacking" efficiency, not another's; after a delivery the human's supplies rise once on every PC (region panel hover, `Gui`'s meter), and the crate needs less by what is on its way.
3. **A resync in the middle** (`--resync`) and **a view** of a city with a supply building: the copies stay equal after both; the viewed city's crates deliver once.
4. **Single player:** as in 1 above, plus a supply building delivering into a deficit, save, load: choices, deficits and supplies kept; Region rework plays as before.
5. **Migration:** a campaign save from before the compat loads with every human's Region rework state empty, and runs.
6. The game log at a new game and at each load: `SOSGSGMP-RR: Region rework's world state reset` on world-only loads, Region rework's `onGameSaveLoaded: data found, writing` lines on loads of a save with the section.
