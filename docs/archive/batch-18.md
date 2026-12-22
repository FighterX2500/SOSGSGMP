# Batch 18: two player reports

Two reports from players, passed on by the owner on 2026-12-21, with no logs or saves. The owner delegated the decisions (2026-12-22). Batches 16 and 17 take the reviews of 2026-12-21.

## 1. A desync that comes back after every resync, once armies return to their capital

**The report:** two players could play about 30 minutes at a time; 41 of their 42 desyncs came as an army returned to its capital after a commanded battle earlier. A resync didn't clear it.

**The cause:** a city's soldiers come home division by division, and the game keeps whose turn it is in a counter that no save holds. The PC that commands a battle loads its own game back at the end, so its counter starts again at the first division; the others load only the world and go on from theirs. The same after a view of a city. Nothing shows while nobody is on the way home. Then each PC sends home a different soldier in the same step, and the worlds differ. A resync loads the world on every PC but left each PC's counter as it was, so the next soldiers split them again.

**The fix (engine):** the counters go with the other world state that no save holds (`GameWorldLoad.unsaved`), which every PC gets back after a view, a battle's return, a rejoin and a resync.

## 2. One garrison squad starts every battle without its weapons, with its armour on

**The report:** the same on the host and the joining PC; the squads are the city's guards.

**What was found:** in a battle outside the walls, a garrison squad gets each piece by the share of it that the city has. The game adds up what the city has and needs at every count and never clears the sums, so that share is the average since the load. Single player counts only when something asks. In a session every city report counts, about twice a second. A squad whose weapons were made after its armour, or whose equipment was changed, keeps the old share for days; and a stock of 50,000 runs the sum over in about 70 game days, after which nobody gets that piece.

**The fix (engine):** the sums are cleared before each count, so a squad gets what the city has now.

This is the only fault found on that path that takes one piece from one squad and does it alike on both PCs. Without the players' save it isn't proven to be theirs.

## State on 2026-12-22

Both fixes are in the engine; the mod gets one test command, `garrisonkit`: what each garrison squad would carry, beside what the city has.

- Engine `gradlew test assemble`: 539 tests, 0 failures. Mod `gradlew test build`: 428 tests, 0 failures.
- **The desync, three games on one PC** (a three-player campaign's late save, 25x; one player views another's city, then every army is recalled). Without the fix: a desync within some 20,000 steps, and again about every 200 steps after each resync, as in the report. With it: the same run to step 39,937, no desync, no resync, `RESULT: PASS`. The view stands in for the commanded battle: both load the player's own game back whole.
- **The squad's weapons, three games on one PC**, share carried / share the city has, after the target was raised: without the fix 0.51 / 0.44, then 0.49 / 0.53; with it 0.41 / 0.41, then 0.58 / 0.58. Both runs `RESULT: PASS`.

Not seen: either report's own save, and a squad entering a battle with the new share.

**For the owner:** ask both players to try the next pack; the second one's save from just before a battle would settle whether anything is left.
