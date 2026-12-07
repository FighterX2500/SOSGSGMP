# Spike: Region rework next to SOSDET and SOS GSG MP (M0)

Date: 2026-12-07. Question: what happens when Region rework is enabled together with our two mods, in either load order (plan [region-rework-compat.md](../region-rework-compat.md), section 3)? Result: **both orders break before any play.** Neither order can run, so a compat mod is the only way to play them together.

## Setup

- Main's builds (SOSDET #135, SOS GSG MP #155), game 71.44, two games on one PC (`twopc.py --here`, a new game, 4,000 steps, a save at 2,500).
- Region rework 0.71.44.18, the Workshop item as the owner downloaded it, copied as a mod folder.
- Order A: our mods first, Region rework after them (`--extra-mod`). Order B: Region rework first (`--first-mod`, added to twopc on this branch). The game's console was captured to a file for B, since its error file isn't kept.

## Results

| Order | What happened | Where |
|---|---|---|
| A: SOSDET, SOS GSG MP, Region rework | Both games crash at start, before the main menu: `IncompatibleClassChangeError: class prplegoo.regions.api.resettlement.RDRaceEdictDiscourage cannot inherit from final class world.region.pop.RDEdicts$RDRaceEdict` | The menu's scan of script jars (`ScriptLoad.processJarEntry`). Region rework's own copy of `RDEdicts` makes `RDRaceEdict` non-final; SOSDET's copy wins and keeps vanilla's `final`. |
| B: Region rework, SOSDET, SOS GSG MP | The menu and the lobby work. Both games crash as the world is created: `NoSuchMethodError: 'void game.raiding.RaidingMap.<init>(int)'` at `RAIDING.<init>` | SOSDET's patched `RAIDING` makes one raiding map per human; Region rework's copy of `RaidingMap` wins and has vanilla's constructor only. |

Section 3 expected order A to fail at the latest at the first save (`NoSuchMethodError` on `RD`'s new members); it fails earlier, at start. Order B fails as section 3 expected: the engine's own code calls members only its copies have.

## Not run

- The single-player save test of section 5 (an old save loaded with the Workshop Region rework only). Decision of the lead (owner's delegation, 2026-12-07): replaced by M7's test with the compat mod, where an old campaign save loads with every player's Region rework state empty. How Region rework itself treats an old single-player save is its author's to support.

## Consequence

Nothing to change in the plan: the compat mod (M3) must ship its own merged copies of all 29 classes and be listed first. Both failures are also what its start-up check guards against: a class from the wrong jar is named before it can crash.
