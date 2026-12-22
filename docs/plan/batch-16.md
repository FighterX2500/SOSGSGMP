# Batch 16: any player hosts, saves that end, departures and identity

From the two reviews of 2026-12-21 (the lockstep, network and save code read for faults that tests can show) and a second reading of their findings on 2026-12-22. The owner asked for every finding to be fixed in batches and delegated the decisions (2026-12-22). This batch takes what stops a campaign: another host, saves, joins, departures and who a player is. Batch 17 takes views, battles and trade.

## Items

| # | What was wrong | What it does now |
| --- | --- | --- |
| 1 | A campaign resumed by a player other than its first host didn't work: the host's orders were stamped as slot 0's, slot 0's player was refused, and a resume without them couldn't start, freeze or remove them | The host is any PC ([ADR 0014](../decisions/0014-any-player-hosts-a-resume.md)); slot 0's player joins, is frozen or removed like any other |
| 2 | An autosave waiting on a player who was leaving with a freeze ended the host's game: two saves ran at once | A campaign save is ordered once, and a player on their way out isn't asked. A leaver whose PC can't save stays in the game and is told |
| 3 | After the last joining player left during the picks, the host could start alone and the session broke; a hold that came in with another one was dropped; a departed player's messages were still read | A lone host is refused with the reason; holds follow one another; what a departed player still sends isn't read, on any PC |
| 4 | A player who was removed while their connection was lost was never told, and the others kept them listed | Everyone drops them at once; their own PC says what happened when it is heard again; the host's last word to a peer waits for the link with a limit |
| 5 | A join's save waited for ever on a spectator watching a city, or on a PC whose save fails | The view closes for a join's save; after three failed saves the join ends, the newcomer is told, and the others play on |
| 6 | The question about missing players could act on a list that had changed | The players are named by slot, and the question is asked again when the list changed |
| 7 | One damaged lobby setting could cost the player their key, and with it their place in every campaign; players' keys went to the host with the campaign records | Each setting is read on its own, the damaged file is kept beside the new one, the write is atomic; records are sent without keys; reports stay off when their setting can't be read |
| 8 | A frozen player came back from whichever save the host resumed, and could be frozen with no save at all | The record keeps the save each frozen player comes back from; no freeze without one |
| 9 | A resume whose first autosaves fail could write over the save it came from | The resumed save counts as the last good one until a newer one is confirmed |

## State on 2026-12-22

**Built:** all nine. Engine: the host's own PC number, slot 0 removed or frozen, a freeze only with a city report, and three gaps found by the game runs and the review: the army strength scale read a removed slot 0's bonuses and stopped the game about a minute into such a resume; one player traded twice a round once slot 0 was out; a frozen slot 0's capital took the next player's population. Mod: protocol 39, campaign record 7.

**Tests**
- Engine: 548 `@Test`, all pass (`gradlew test assemble`); new `HostChangeTest`.
- Mod: 441 `@Test`, all pass (`gradlew test build`), the reviews' reproducing cases among them.
- Two games on one PC (`tools/twopc.py --here`), every one PASS:
  - a new two-player game, 3,600 steps with a campaign save: 6 common hash steps, 0 differ;
  - that campaign resumed with the other player as host (`--swap-host`), both present: 4 common hash steps, 0 differ, saved on both;
  - without the first host, frozen: played on, saved;
  - without the first host, removed: failed first (the strength scale above), passes since; saved, and that save resumed again;
  - without the first host, frozen, who then comes back into the running game: 9,000 steps, no desync; run again, after a new game, on the review's fixes.

**Decided**
- The host's copies of players' saves (`reports`) aren't used for a return (ADR 0014).
- A record of an older version doesn't say which save a frozen player froze in: their PC takes its newest, as before.
- Three failed saves end a join, a new player's too; an ordinary campaign save that fails still names the players who couldn't, as before.

**Not seen in a game:** a resume by another host over Steam; the join that ends after three failed saves (loopback tests only).

**For the owner:** nothing open.
