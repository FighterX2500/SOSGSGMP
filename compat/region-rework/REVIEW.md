# SOS GSG MP: Region rework: what the merge left for review

The compat mod's merge (ADR [0013](../../docs/decisions/0013-region-rework-compat.md)) builds Region rework 0.71.44.18 with SOSDET's and SOS GSG MP's changes. A clean text merge is not a correct one: this file lists what the merge itself fixed, every line Region rework changed in the files we share with it (for M4's review), and what turned up for M4 to M7. Line numbers are in the merged files the build writes to `build/rr-merge/src/` (`gradlew.bat -p compat/region-rework mergeGameFiles`), at SOSDET `main` as of 2026-12-07 and this repository's hooks.

## Writing a compat patch

When the build stops on a conflict, the merge with its markers is in `build/rr-merge/premerge/<game path>`. Copy it, resolve it keeping both sides' intent, and run `python compat/region-rework/tools/compat_patch.py <game path> <resolved copy>`: it writes `compat-patches/<game path>.patch`, which the build applies after the merge. A compat patch may also change lines the text merge got wrong without a conflict (Shipper below). The build fails when a compat patch stops applying, when markers are left, and when a compat patch names a file Region rework doesn't change.

## What the merge fixes (M3)

17 game files are changed both by Region rework and by us: 16 by SOSDET's patches and `view/ui/advice/UIAdvice.java` by hook M10. The build works the list out from the patches every time (`build/rr-merge/shared.txt`).

- `world/region/pop/RDEdicts.java` (conflict): the engine made the static `dtime` a per-instance final field (patch 14); Region rework moved its value into the constructor. Kept the engine's field; dropped Region rework's assignment in the constructor (same value).
- `world/region/building/RDBuildPoints.java` (4 conflicts): kept the engine's per-part arrays and accessors (`lastValue()`, `consumed()`, `eff()`, patch 98) and its per-human `calc` loop; kept Region rework's new rules in them: the GOV point read once for the realm, positive GOV boosts from region buildings counted as consumed, and the value no longer cut to an int. Two more lines: Region rework's copy had lost the `Alloc` import the engine's arrays use, and its GOV read `FACTIONS.player()` now reads `realm.faction()`, the human whose realm `calc` works on.
- `world/region/updating/Shipper.java` (clean but wrong, plan section 4.1): Region rework's new "the player's regions only" check (`f != FACTIONS.player()`) became `!(f instanceof Player)`, as the engine's check a few lines above: every human's regions ship. The state they ship into (`RD.DEFICITS()`, `RD.LOGISTICS()`, `RD.SLAVERY()`) is still one for the whole world: M4.
- `view/world/ui/panels/UIAdminPanel.java`: Region rework keeps its copy in `world/region/updating`, but its package is the game's `view.world.ui.panels`: it replaces the game's class. It is kept as a patch like the other copies, not vendored as source.

The build also checks what the compiler can't (`keptMembers`): every method, field and named class that SOSDET's and SOS GSG MP's other classes use of a replaced class is still there. It passes. Region rework did drop two things the engine's copies have, which nothing of ours uses: `RDBuildPoints.RDBuildPoint.hover(GUI_BOX, Region)` (now takes a `BOOSTABLE_O`) and `RDBuilding.BBoost`'s `froms`, `tos`, `min`, `max`.

## Region rework's lines in the shared files (M4)

Every line Region rework added or changed in each shared file, and below each the lines to look at first: `FACTIONS.player()`, `instanceof Player`, mutable statics, hash maps, random draws, and Region rework's world-wide systems (`RD.DEFICITS()` and the others). Its whole change per file is `rr-patches/java/<game path>.patch`.

### `game/raiding/RaidingMap.java` (ours: `98-world-fixes.patch`)

1 lines added or changed by Region rework, 1 removed; in the merged file, lines 590.

### `game/save/GameSaver.java` (ours: `39-save-safe.patch`)

3 lines added or changed by Region rework, 4 removed; in the merged file, lines 74, 97, 243.

### `settlement/room/industry/module/RoomProduction.java` (ours: `67-read-only-ui.patch`)

45 lines added or changed by Region rework, 9 removed; in the merged file, lines 35, 140-141, 371, 528-530, 558-595.

- 572: `for (int i = 0; i < FACTIONS.player().realm().regions(); i++) {`
- 573: `int aa = (int) RD.INPUTS().get(res).get(FACTIONS.player().realm().region(i));`

### `view/ui/advice/UIAdvice.java` (ours: `M10-no-resettle.patch`)

14 lines added or changed by Region rework, 1 removed; in the merged file, lines 58-59, 104-106, 193, 514-521.

- 517: `return RD.DEFICITS().anyDeficits();`

### `view/world/ui/region/ListPlayer.java` (ours: `16-humans-world.patch`)

30 lines added or changed by Region rework, 9 removed; in the merged file, lines 86-101, 103-106, 158-167.

- 158: `title = new HOVERABLE.Sprite(UI.icons().s.hammer).hoverTitleSet(RD.SLAVERY().getWorkforce().info.name);`
- 166: `GFORMAT.i(text, (int) RD.SLAVERY().getWorkforce().bo.get(reg(ier)));`

### `view/world/ui/region/PlayBuildingsPop.java` (ours: `96-cmd-world.patch`)

115 lines added or changed by Region rework, 12 removed; in the merged file, lines 6, 10-11, 15-18, 34-38, 114-116, 118-121, 125-126, 130-148, 377-381, 519-571, 621-627, 848-851, 853, 861-865.

- 539: `if (RD.OPTIONAL_CONSUMPTION().hasRate(b)) {`
- 542: `double rate = RD.OPTIONAL_CONSUMPTION().getRate(b.index(), resource.index());`
- 622: `RESOURCE resource = RD.LOGISTICS().findElected(g.get().index(), RDLogistics.getIndex(bu));`

### `view/world/ui/region/PlayInfo.java` (ours: `96-cmd-world.patch`)

16 lines added or changed by Region rework, 24 removed; in the merged file, lines 4-5, 8, 13, 195-198, 203-206, 282, 293-294, 301.

### `view/world/ui/region/PlayOutput.java` (ours: `96-cmd-world.patch`)

167 lines added or changed by Region rework, 44 removed; in the merged file, lines 4-5, 7-8, 32, 40, 60, 76-78, 93-121, 129-132, 157-202, 210-211, 218-220, 252-256, 274-284, 286, 296-297, 300, 307, 318-369.

- 130: `butts.add(new RaceButt(RD.SLAVERY().get(i)));`
- 159: `private static void extracted(Shipper shipper, GBox b, GETTER_IMP<Region> g) {`
- 183: `for (int i = 0; i < RD.SLAVERY().all().size(); i++) {`
- 184: `RDSlavery.RDSlave rdSlave = RD.SLAVERY().all().get(i);`
- 278: `am -= RD.INPUTS().get(TR.RES().get(res.res.index()).t).get(g.get());`
- 281: `am -= Math.min(am, RD.LOGISTICS().get(TR.RES().get(res.res.index()).t).getDelivery(g.get()));`
- 321: `RD.INPUTS().get(TR.RES().get(res.res.index()).t).hover(text, g.get(), true);`
- 323: `RD.LOGISTICS().get(TR.RES().get(res.res.index()).t).boost.hover(text, g.get(), true);`
- 333: `return new Boostable[]{bu.boost, RD.INPUTS().get(TR.RES().get(res.res.index()).t)};`

### `world/region/RD.java` (ours: `15-humans.patch`)

63 lines added or changed by Region rework, 28 removed; in the merged file, lines 16, 60-68, 74-78, 96-97, 107-115, 302, 304-305, 408-441.

- 408: `public static RDSlavery SLAVERY() {`
- 412: `public static RDSchoolScience SCHOOL() {`
- 416: `public static RDRecipe RECIPES() {`
- 420: `public static RDDeficits DEFICITS() {`
- 424: `public static RDOptionalConsumption OPTIONAL_CONSUMPTION() {`
- 428: `public static RDInputs INPUTS() {`
- 432: `public static RDUpgrades UPGRADES() {`
- 436: `public static RDEstates ESTATES() {`
- 440: `public static RDLogistics LOGISTICS() {`

### `world/region/building/RDBuildPoints.java` (ours: `98-world-fixes.patch`)

15 lines added or changed by Region rework, 14 removed; in the merged file, lines 6, 48-49, 124-126, 128, 133-135, 143, 277. 3 more were changed again by the merge or a compat patch.

### `world/region/building/RDBuilding.java` (ours: `15-humans.patch`)

149 lines added or changed by Region rework, 60 removed; in the merged file, lines 6, 15-16, 43, 45, 54-56, 58-59, 61, 70-73, 79, 85, 147-148, 230, 268, 367-375, 381-384, 386, 412, 414-415, 418-422, 427-432, 441, 448-482, 495-498, 501, 504, 515-535, 537, 539, 587-613, 619, 624, 629, 632-636.

- 375: `if (reg.faction() == FACTIONS.player()) {`
- 412: `public static class BBoost extends Booster implements BValue {`

### `world/region/building/RDLevelsTmp.java` (ours: `98-world-fixes.patch`)

8 lines added or changed by Region rework, 4 removed; in the merged file, lines 5, 19, 76-81.

### `world/region/pop/RDEdicts.java` (ours: `14-report-reads.patch`)

30 lines added or changed by Region rework, 66 removed; in the merged file, lines 10-12, 17, 29-30, 53-55, 99-103, 105-108, 138, 140-141, 146, 149-150, 157-158, 170, 174. 2 more were changed again by the merge or a compat patch.

- 138: `public static abstract class RDRaceEdict {`

### `world/region/pop/RDRace.java` (ours: `14-report-reads.patch`)

50 lines added or changed by Region rework, 25 removed; in the merged file, lines 20, 81, 106-107, 111-112, 130, 134, 231, 233, 235, 239, 248-256, 279-307.

- 106: `private static double DTime;`
- 233: `private static double DTime;`
- 282: `if (t.faction() != FACTIONS.player()) {`

### `world/region/updating/Builder.java` (ours: `15-humans.patch`)

3 lines added or changed by Region rework, 2 removed; in the merged file, lines 24, 85, 278.

### `world/region/updating/RDUpdater.java` (ours: `15-humans.patch`)

2 lines added or changed by Region rework, 1 removed; in the merged file, lines 25, 29.

### `world/region/updating/Shipper.java` (ours: `15-humans.patch`)

217 lines added or changed by Region rework, 58 removed; in the merged file, lines 6-9, 11-15, 17-21, 27-32, 35-44, 51, 64-65, 73-133, 138-210, 216-219, 222-266. 1 more were changed again by the merge or a compat patch.

- 81: `a = RD.DEFICITS().handleDeficit(resource, a);`
- 85: `double logi = RD.LOGISTICS().get(resource).getDelivery(r)*seconds*TIME.secondsPerDayI();`
- 89: `RD.LOGISTICS().addLogistics(r, resource, logi);`
- 93: `int logiForArmy = (int)Math.min((RD.LOGISTICS().get(resource).boost.get(r) - logiForResource), a);`
- 124: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 149: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 188: `for (RDSlavery.RDSlave rdSlave : RD.SLAVERY().all()) {`
- 207: `double consumption = RD.INPUTS().get(TR.RES().get(res.res.index()).t).get(r)*seconds*TIME.secondsPerDayI();`

## Found for M4: several humans

- **World-wide state that must become per human.** `RD.DEFICITS()` (five arrays by resource and a timer), `RD.OPTIONAL_CONSUMPTION()` (by building and resource), and the shared per-region arrays that are only right while one human owns the regions they cover: `Shipper` (`since`, `resources`, `slaves`), `RD.LOGISTICS()`, `RD.SLAVERY()`, `RD.UPGRADES()`, `RD.RECIPES()`. The per-region ones are safe per human as long as a region has one owner; their totals and timers are not.
- **`FACTIONS.player()` outside the shared files:** `prplegoo/regions/api/region/rd/RDDeficits.java` (111, 144, 147), `RDEstates.java` (40, 55), `RDUpgrades.java` (68), `prplegoo/regions/api/resettlement/RDResettlement.java` (19, 37), `prplegoo/regions/buildings/supply/Crate.java` (125, 333: city code, this PC's player is right there), `prplegoo/regions/ui/UpgradeButt.java` (54, interface), `view/world/ui/panels/UIAdminPanel.java` (interface), `world/region/building/Creator.java` (merged lines 567, 590, 614, 810, 815). In the engine's world part `FACTIONS.player()` is the human it works on, so these give the same answer on every PC, but only that human gets Region rework's systems.
- **Random draws:** `RDDeficits.findRandomRegionConsuming` draws with `RND.rInt`. In the world part that must be the engine's world stream (SOSDET's determinism rules); check where it runs.
- **Mutable statics:** `RDRace`'s two `DTime` (merged lines 106 and 233; set in constructors, the same value every game, so harmless but against AGENTS.md); `ProspectCache` and `RacePreferenceCache` singletons (reset by `RegionsPersistence.load`; must also reset for a new game and be the same on every PC).
- **Hash map order:** `RDSlavery`'s choices are a `HashMap<Integer, HashMap<Integer, Boolean>>`. The save writes them in key order (`RegionsSaveFormat`); any loop over them in the step must not depend on the map's order.
- **Vanilla drift.** Some of Region rework's copies come from an older 71 build, so its patch also undoes small 71.44 changes, for example `RDBuildPoints`' `new int[]` where 71.44 has `Alloc.ii`, and the lost `Alloc` import; others are a decompiler's spelling of the same code (`RDUpdater`'s `TIME.secondsPerDay() >> 2` for 71.44's `/4`). Each such line in the shared files should be checked against 71.44 and the engine's intent, not only Region rework's.

## Found for M5: commands

The eight actions of the plan's section 4.3 all go straight to state from the interface: `RD.RECIPES().setRecipe` (`RecipeButt`), `RD.UPGRADES().setLevel` (`UpgradeButt`), `RD.LOGISTICS().elect` (`LogisticsElectorButt`), `RD.OPTIONAL_CONSUMPTION().flip` (`OptionalConsumptionButt`), `RD.SLAVERY().toggleSlave` (`SlaveSelector`), and the supply building's `Gui` (fetching, priority, allowed goods). The engine's API for them is `sosdet.ext.Mods.worldCommand` / `cityCommand`.

## Found for M6: crossings

- City to world: `prplegoo/regions/buildings/supply/Cache.java` adds a delivered crate to `RD.DEFICITS().addSupplies` from inside the city's update (lines 35, 39); `Crate.java` takes the goods from `FACTIONS.player().res()` (125, 333). Through `sosdet.ext.Mods.crossing`.
- World reading city values: school science (`RDSchoolScience`) and estates (`RDEstates`, government points): `sosdet.ext.Mods.reportValues`.
- World to city: `Shipper` loads slaves into the tax caravan (`c.load(TR.get(race), a)`): check the engine's caravan arrival carries them.

## Found for M7: saves

- **Now (M3):** Region rework's data is saved by its script `prplegoo.regions.RegionsPersistence` (vendored unchanged) through the compat's `FilePutterApi` / `FileGetterApi`, which write one block of bytes in `RegionsSaveFormat` version 1 (format version first, every entry field by field, maps in key order). No Jackson. Unit tests: `RegionsSaveFormatTest`.
- **The game keys a script's save by jar and class** (`SOSGSGMP-RR.jar->prplegoo.regions.RegionsPersistence`). A save made with the Workshop Region rework (`Region rework.jar->...`) therefore loads with the compat's Region rework data empty, not refused; to check in the single-player game test. If a JSON block ever reaches `RegionsSaveFormat`, it is refused by name.
- **Moving into the engine's world section:** `sosdet.ext.ModSection` is `save(FilePutter)`, `load(FileGetter)`, `reset()`, `hash(long)`. `save` and `load` are `RegionsPersistence`'s two methods with `RegionsSaveFormat` under them, unchanged; `reset` is `putData(null)` on each of the seven systems, which Region rework already takes as "start empty"; `hash` must mix the arrays without allocating, so it can't go through `encode`. Per-human data (M4) needs a format version 2, and version 1 kept readable.
- `GameSaver`: Region rework makes the save buffer five times bigger and changes the autosave rotation; merged cleanly with the engine's patch 39. Check the save size and the rotation against the campaign's saves.

## For the lead: a single-player game check

Not run by this work (no games started). Suggested, with the pack's SOSDET and SOS GSG MP and this build's `build/mod/SOSGSGMP-RR` installed (`gradlew.bat -p compat/region-rework installMod`):

1. Launcher order SOS GSG MP: Region rework, SOSDET, SOS GSG MP. New single-player game; open a region panel (Region rework's recipe, upgrade, logistics and slave buttons), build a supply building (`_LOGISTICS`) in the capital, play ten game minutes, save, load. Expect: no notice, Region rework's panels, the save loads with its choices kept.
2. Same, order SOSDET, SOS GSG MP, SOS GSG MP: Region rework. Expect the compat's notice ("must come first ... took ... from SOSDET/V71/script/SOSDET.jar"), and the game closing.
3. Order SOS GSG MP: Region rework, SOSDET only (SOS GSG MP off). Expect the notice naming SOS GSG MP.
4. Optional: the Workshop Region rework enabled after the three: as in 1; enabled before them: the notice naming `Region rework.jar`.
