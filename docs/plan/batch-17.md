# Batch 17: views, battles with allies, trade and goods on their way

From the two reviews of 2026-12-21 and the second reading of their findings on 2026-12-22; the owner delegated the decisions (2026-12-22). Batch 16 takes hosting, saves, joins and departures.

## Items

| # | What was wrong | What it does now |
| --- | --- | --- |
| 1 | A player leaving could cancel a view at once on one PC and at a later step on another, and a viewer whose view's owner had gone waited for a city that never came | A departure changes views only at its logged step; the viewer's own city runs on and the player is told |
| 2 | The mod's view code looped over the first players only, so the later ones' views were never sent, opened or closed | Every player's slot is covered |
| 3 | Over a slow link, view hashes and orders that came before the city were dropped, and the view ended; a second view could be asked for while the first was on its way; transactions for a frozen viewer went to the wrong moment | What comes is kept by step for the view it belongs to; one view at a time from the request on; held transactions apply at the thaw |
| 4 | Orders another PC's general logged, or a stationed player's, could reach a local battle; two commanders' Ready in one step counted once | A local battle takes only its own tape's orders; both count |
| 5 | In a battle with allies, survivors of an earlier retreat were dropped, an ally's divisions fell to the wrong commander, and a retreat counted one side's people only | Each attacker keeps and commands their own; a retreat counts everyone |
| 6 | Any commander could order another player's artillery, and a spectator's trade window read the first player's treasury | Artillery takes orders from the player who commands it; a spectator's window offers no money |
| 7 | A market purchase could take more than the seller had and paid the price of the last amount tried | It stops at the seller's stock and pays for the amount bought |
| 8 | Supplies on their way to an army were lost over a campaign save; the reserved conscripts weren't in the world hash; the battle general's thread filled a count the step shares; Region rework's cleared orders kept what was sent | Saved with the city and sent again; hashed; read apart; forgotten |

## State on 2026-12-22

**Built:** all eight. Engine: hash format 10, a new city-only save section `SOSDET_IN_FLIGHT`. Mod: no message or record changes. Region rework's companion: one patch.

**Tests**
- Engine: 553 `@Test`, all pass (`gradlew test assemble`), the reviews' reproducing cases among them; new ones for a supply in flight at a campaign save, waiting or in a report, and for a returning player's old save.
- Mod: 428 `@Test`, all pass (`gradlew test build`); the companion: 60, all pass.
- Games on one PC (`tools/twopc.py --here`):
  - two players, one views the other's city (steps 900 to 1,800), with a campaign save: PASS, 5 common hash steps, 0 differ;
  - three players, one asks to view another, whose game stops as the view starts (`--crash local:view`): PASS. The viewer never had the city, played on in their own, and the view ended for both remaining PCs at the step the player was removed; the campaign saved after it.

**Not seen in a game:** a battle with several allies and artillery on the new rules, a spectator's trade window (unit tests and reading only).

**Decided**
- A viewer whose view's owner is gone plays on in their own city until the logged end.
- A seller with nothing worth its price is left for the round; the price paid is the accepted amount's, which changes vanilla's overpay by one unit.
- Who commands an artillery piece is left out of the state hash; the orders are checked at the log instead.
- The world hash is format 10, so the engine's rig recordings have to be recorded again (they were out of date already).
- A returning player's save sends nothing again that was on its way: the others' worlds may have applied it.

**For the owner:** nothing open.
