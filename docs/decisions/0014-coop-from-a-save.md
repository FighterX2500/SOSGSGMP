# 0014: Co-op from a save, and a co-op campaign's resume

Status: Proposed (Stonefletcher fork, 2026-11-29), for the owner's approval · Spec §5 Co-op 7 and 8 · Builds on [ADR 0013](0013-coop-shared-city.md) · Engine: no change

## Context

- Players want to go on with a city they already have, a single player game or one from an older lockstep mod, with a friend. Those are plain vanilla saves in the game's saves folder, about 1.4 MB.
- SOSDET runs such a save in lockstep on several PCs when every PC loads the same file in one session, with `pcHuman(pc, 0)` for each PC (its rig does it, `docs/api.md` "Starting a session").
- A co-op game (ADR 0013) needs every PC to start from the same game; a new one gets there by the host's landing travelling as a resync at step 0.
- A co-op campaign's saves hold the same city on every PC, but the resume flow (spec §11) loads each PC's own save of a numbered campaign save and wants every player of it back in their slot; ADR 0013 refused it.

## Decision

- **A lobby setting.** `LobbySettings.fromSave`: the name of the save a co-op lobby starts from, carried in the Welcome (protocol 39). The save's bytes stay on the host (`session.CoopSave`, given to the lobby with `HostedLobby.startFrom`), with the co-op campaign they continue, if any.
- **The save travels as a built world does.** At the start, `HostedSetup` gives every player a slot in join order, the host's 0, which is only their PC's number (`FactionStep.coopFromSave`, resumed's co-op twin), and sends the slot map and the save in `WorldPart` pieces, the path every new game's built world takes (about the size of the landing's resync). The joining PCs need nothing but the mod.
- **Every PC loads it as a built world.** `MpWorldLoad` runs the save's load in the engine session as for a new world, seeded from the save's bytes (`Campaign.seedOf`), the same on every PC; `pcHuman(pc, 0)` for every PC, as in co-op. Nobody lands: the city stands. Each PC is ready once the landing view the load opens has closed (`MpCoopStart`), as after the co-op resync, so vanilla's one update there happens on every PC before step 1. The world hashes at step 0 are compared as for any load, and the host's Go follows every PC's ready.
- **The campaign.** A new co-op campaign named after the save, its id from the save's bytes; or, for a co-op campaign's save, that campaign with the players who joined (the same id, name and seed), so its saves go on in the same list.
- **Resume = co-op from a save.** Load Saved Lobby hosts a co-op campaign's save as co-op from the host's save of it (`menu.MpCoopSave`); anyone can join, and nobody is missing.
- **The UI.** Create Lobby has Co-op from a save, active with Co-op chosen: a list of the game's saves, newest first, with Host (IP) and Host Steam lobby, as Load Saved Lobby's list.

## Options rejected

- **The host loads the save, then the co-op resync.** It works without a new transfer, but the joining PCs would need some world loaded before they can take a resync, and it costs the host a second load; sending the save itself reuses the built world's path end to end.
- **The resume flow with a numbered save on every PC.** Every PC would need its own copy of the save, which a friend joining a single player city doesn't have; and a co-op campaign has no per-player cities to keep.
- **Carrying the save in the lobby's Welcome.** The Welcome is one message; the save needs pieces, and only players who stay need it.

## Consequences

- A co-op resume starts the engine at step 0 again, as every resume does.
- The save's own difficulty and game settings are the save's; the lobby's difficulty is only the new campaign's record.
- A save made with other mods than the players' loads only if their game files match, as the lobby's same-files check already says.
- A save of more than 16 MB can't be sent (`Pieces.MAX_PIECES`): hosting it says so.
