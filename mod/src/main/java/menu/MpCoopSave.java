package menu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import sosgsgmp.campaign.Campaign;
import sosgsgmp.campaign.CampaignRecord;
import sosgsgmp.game.DataFolders;
import sosgsgmp.game.SteamworksPort;
import sosgsgmp.lobby.LobbySettings;
import sosgsgmp.net.Pieces;
import sosgsgmp.net.SteamNode;
import sosgsgmp.session.CoopSave;
import sosgsgmp.session.HostedLobby;

/**
 * SOSGSGMP: a co-op lobby that starts from a save (spec §5 Co-op): its settings and the save, read from this PC's
 * files. A game save from vanilla's saves folder starts a new co-op campaign; a co-op campaign's save goes on with
 * whoever joins. The host sends the save to every PC at the start.
 */
record MpCoopSave(LobbySettings settings, CoopSave save) {

	/** Largest save that goes to the other PCs: what one transfer of pieces carries. */
	private static final long MAX_BYTES = (long) Pieces.MAX_PIECES * Pieces.PIECE_BYTES;

	/**
	 * A game save of vanilla's saves folder, {@code file}, named {@code name} (vanilla's name of it): a new co-op campaign,
	 * with Create Lobby's player limit and difficulty.
	 */
	static MpCoopSave ofGameSave(MpMenu mp, Path file, String name) throws IOException {
		LobbySettings s = new LobbySettings(mp.modes.keys[mp.modes.index(mp.prefs.difficulty)], mp.prefs.maxPlayers)
				.withFromSave(name);
		return new MpCoopSave(s, new CoopSave(read(file), null));
	}

	/** This PC's save {@code r} of a co-op campaign: the campaign goes on, with Create Lobby's player limit. */
	static MpCoopSave ofCampaign(MpMenu mp, CampaignRecord r) throws IOException {
		Campaign c = r.campaign();
		LobbySettings s = new LobbySettings(c.difficulty(), mp.prefs.maxPlayers).withTitles(c.titles())
				.withFromSave(c.name() + ", save " + r.number());
		return new MpCoopSave(s, new CoopSave(read(DataFolders.layout().save(r.file())), c));
	}

	private static byte[] read(Path file) throws IOException {
		if (Files.size(file) > MAX_BYTES)
			throw new IOException("the save is " + Files.size(file) / (1024 * 1024) + " MB; at most " + MAX_BYTES / (1024 * 1024)
					+ " MB go to the other PCs");
		return Files.readAllBytes(file);
	}

	/** The lobby, over IP on this PC's port or as a Steam lobby, hosted under this PC's name as Load Saved Lobby does. */
	void host(MpMenu mp, boolean steam) throws IOException {
		if (steam) {
			mp.invites.stop(); // Steam runs once in the process (SOS-103)
			SteamNode node = SteamNode.host(SteamworksPort::lease, LobbySettings.MAX_PLAYERS); // as Create Lobby (SOS-190)
			HostedLobby lobby = new HostedLobby(settings, mp.prefs.name, mp.prefs.playerKey, mp.builds, node);
			lobby.startFrom(save);
			mp.openLobby(lobby, node);
			return;
		}
		HostedLobby lobby = new HostedLobby(settings, mp.prefs.name, mp.prefs.playerKey, mp.builds, mp.prefs.port);
		lobby.startFrom(save);
		mp.openLobby(lobby, null);
	}
}
