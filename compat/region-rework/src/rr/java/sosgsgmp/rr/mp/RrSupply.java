package sosgsgmp.rr.mp;

import game.faction.FACTIONS;
import game.faction.Faction;
import game.faction.player.Player;
import init.resources.RESOURCE;
import init.resources.RESOURCES;
import sosdet.ext.Humans;
import sosdet.ext.ModCrossing;
import sosdet.ext.Mods;
import sosgsgmp.rr.state.SupplySent;
import world.region.RD;

/**
 * The supply building's deliveries from a city to its human's deficits in the world, as the engine's crossing
 * {@code sosgsgmp-rr.supplies} (engine ADR 0006): one counter per resource, by index. The city adds a crate's goods
 * ({@link #deliver}, in the city's update inside the step); in a session the world takes each amount exactly once on
 * every PC when the city's next report applies, through saves, resyncs and views; in single player at once. The world's
 * side is {@code RDDeficits.receiveSupplies}: the human's supplies, and its total received, which the city compares
 * with its own total sent ({@link SupplySent}) to know what is still on its way.
 */
public final class RrSupply {

	/** The most resources the crossing carries: the game's data isn't loaded when it registers (Region rework adds none). */
	public static final int MAX_RESOURCES = 256;

	static final ModCrossing SUPPLIES = Mods.crossing(RrCommands.MOD + ".supplies", MAX_RESOURCES, RrSupply::receive);

	private RrSupply() {
	}

	static void register() {
		// the static field above
	}

	/** A new city's totals sent, empty. */
	public static SupplySent newSent() {
		return new SupplySent(MAX_RESOURCES);
	}

	/**
	 * This PC's city delivers {@code amount} of {@code res}: into its totals sent, and to the world through the crossing.
	 * City code inside the step (a crate's departure); in single player the world takes it at once.
	 */
	public static void deliver(SupplySent sent, RESOURCE res, int amount) {
		if (amount <= 0)
			return;
		if (res.index() >= MAX_RESOURCES)
			throw new IllegalStateException("SOSGSGMP-RR: resource " + res.key + " has index " + res.index() + ", past the "
					+ MAX_RESOURCES + " the supply crossing carries");
		sent.send(res.index(), amount);
		SUPPLIES.add(res.index(), amount);
	}

	/**
	 * What this PC's human's city still needs to deliver of {@code res}: the world's outstanding deficit less what the
	 * city sent that the world hasn't taken yet.
	 */
	public static int outstanding(SupplySent sent, RESOURCE res) {
		long pending = sent.pending(res.index(), RD.DEFICITS().getReceived(res));
		return (int) Math.max(Integer.MIN_VALUE, RD.DEFICITS().getOutstandingDeficit(res) - pending);
	}

	/** The crossing's applier: the world part (that human current), every PC; in single player inside {@link #deliver}. */
	private static void receive(int slot, int i, long amount) {
		Faction f = FACTIONS.getByIndex(slot);
		if (!(f instanceof Player) || i >= RESOURCES.ALL().size())
			return; // no human there any more, or a counter past this game's resources: nothing to take it
		RD.DEFICITS().receiveSupplies(Humans.index(f), i, amount);
	}
}
