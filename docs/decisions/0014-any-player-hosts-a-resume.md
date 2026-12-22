# 0014: Any player hosts a resume, and a frozen player comes back from the save they froze in

Status: Accepted (2026-12-22, decided under the owner's delegation of that day)

## Context

- The spec has always let any player host a resumed campaign (§11). The lobby offered it, but the engine took the host for PC 0, the slot of the campaign's first host: with another host its orders were stamped as the first host's, the first host's own orders were refused, and a resume without the first host couldn't start, freeze them or remove them.
- A player's slot is their identity in the world: their faction, city save and place in the campaign record. It can't move to another number at a resume.
- A frozen player came back from the save the host resumed, whichever save their own city was frozen in. The host may resume an older or newer one, and a player whose last save had failed, or who never had one, was frozen with nothing to come back to.

## Decision

- **PC numbers stay the slots, and the host is any of them.** `Engine.localPc` names this PC on every PC, the host's too, and the engine asks for the host's own number where it used to assume 0. Slot 0's player joins, is frozen or is removed as any other. Nothing in the saves changes.
- **The campaign record keeps, for each frozen player, the number of the campaign save their city comes back from** (`Campaign.Player.save`, record format 7): the last save their PC confirmed. At their return the lobby tells them that number, and their PC looks for that save, or for its newest older one. With neither, they are told so before the host is asked.
- **A freeze needs such a save.** With none, the host is offered the other choices, with the reason.
- **The host's copies of a player's saves are not used for a return.** They are bug reports: a player can turn them off, and they are paced behind the game's own traffic, so they can be missing or late.

## Options rejected

- **Swap the slots so that the host is always slot 0.** Every faction index in the world save, the city saves, the deals, the armies and the campaign record would have to move together.
- **A host number of its own in the engine's log.** One more number to carry everywhere, for the same result as asking who this PC is.
- **Send a returning player the host's copy of their save.** It would let them return from any PC, but it depends on reports being on, and moves a whole city save while everyone waits. It can be added later on top of the number the record now keeps.

## Consequences

- Protocol 39 and campaign record 7. Older records are read: a frozen player's save is then unknown, and their PC takes its newest, as before.
- What happened in a player's city after the save they return from is lost, as the spec says.
- The engine's world part has no player who is always there. Where the game reads "the player" outside any human's turn, the first living human stands in.
