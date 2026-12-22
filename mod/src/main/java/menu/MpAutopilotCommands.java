package menu;

import static menu.MpAutopilot.clean;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

import game.GAME;
import game.battle.div.Div;
import game.battle.state.BattleState;
import game.faction.FACTIONS;
import game.faction.Faction;
import game.faction.diplomacy.DIP;
import game.faction.npc.FactionNPC;
import game.raiding.Raider;
import init.constant.C;
import init.race.RACES;
import init.resources.RESOURCES;
import init.trade.TR;
import init.trade.TRADABLE;
import init.trade.TRADE_TYPE;
import settlement.entity.ENTITY;
import settlement.entity.humanoid.Humanoid;
import settlement.main.SETT;
import settlement.room.home.house.HomeInstance;
import settlement.room.main.Room;
import settlement.stats.STATS;
import snake2d.CORE;
import snake2d.pathing.PathTile;
import snake2d.util.datatypes.DIR;
import snake2d.util.sets.LIST;
import sosdet.Engine;
import sosdet.Hooks;
import sosdet.game.AiHooks;
import sosdet.game.OwnArmy;
import sosdet.game.cmd.Events;
import sosdet.game.cmd.MapBattles;
import sosdet.game.cmd.Sieges;
import sosdet.game.cmd.StepPrompts;
import sosdet.game.cmd.World;
import sosdet.game.cmd.WorldBattles;
import sosdet.game.deal.DealBook;
import sosdet.game.siege.AssaultTerms;
import sosgsgmp.game.EnginePlay;
import sosgsgmp.game.PlayerDeals;
import sosgsgmp.game.PlayerStations;
import sosgsgmp.net.ConditionedNode;
import sosgsgmp.net.NetConditions;
import sosgsgmp.session.DebugCommand;
import sosgsgmp.session.DebugSweep;
import sosgsgmp.session.SetupSession;
import util.data.DOUBLE_O.DOUBLE_OE;
import view.main.VIEW;
import world.WORLD;
import world.army.AD;
import world.battle.spec.BATTLE_RESULT;
import world.battle.spec.WBattleResult;
import world.battle.spec.WBattleSiege;
import world.battle.spec.WBattleSpec;
import world.entity.army.WArmy;
import world.map.regions.Region;

/**
 * SOSGSGMP test tooling, never active in play: the autopilot's hands for a long playtest (SOS-83). An outside player,
 * such as an LLM agent, writes actions to {@code command.txt} next to the autopilot's events file, one per line; each
 * frame the autopilot takes the file and does them through the same calls the UI's buttons make, and reports each as a
 * {@code cmd} event. Battles are fought on their own with {@code battles=auto}: Fight, Start, fight on, and accept the
 * result, so a battle never waits for the agent.
 *
 * <p>Actions: {@code status}; {@code shot} (an in-game screenshot, as the screenshot key); {@code ui diplomacy|world|city|profile};
 * {@code war}; {@code peace <denari>}; {@code trade}; {@code accept} (every proposal to this player); {@code army} (a new
 * army at the capital); {@code mercs} (the mercenary bands for hire); {@code merc <index>} (hire one into the first army);
 * {@code divs} (the city's divisions); {@code attach <division|all>} (the city army screen's send out, to the first army);
 * {@code attack} (the first army intercepts the other player's nearest army); {@code fight}, {@code start}, {@code retreat}
 * (the open battle prompt or battle); {@code speed <x>} (host); {@code press <x>} (a speed button on any PC); {@code view} (ask to view the other player's city) and
 * {@code closeview} (SOS-82); {@code route} (the walk to the other player's capital, SOS-122); {@code say <text>} (the chat, SOS-110); {@code pause} (as the pause key); {@code pop} (this
 * city's people); {@code besiege} (the first army besieges the other player's capital); {@code siegewait} (test tooling:
 * the siege of the other player's capital has waited long enough); {@code storm} (test tooling for the prompt: the next
 * siege prompt is answered with Storm, and the first army's siege order opens it); {@code sally}; {@code fallback} (the
 * next sally prompt is answered with Fall Back); {@code assault} (the
 * assault running and the last one over); {@code terms sack|vassalage <percent> [moved:killed:freed]} (the attacker's
 * outcome, the people being of the city's largest race); {@code order all|<division> <tx> <ty>} (as placing a division in
 * the battle UI, to that tile); {@code teleport <tx> <ty>} (test tooling: the
 * first army stands at that world tile); {@code npcbesiege} (test tooling: the strongest NPC army marches on this
 * city); {@code nudge} (test tooling: a forced desync in a battle or an assault); {@code assaultretreat} (an attacker orders the retreat from the assault);
 * {@code invasionattack} (the invasion message's Attack on this city's oldest invasion, SOS-145); {@code charge} (test
 * tooling: this PC's divisions in its battle fight on their own); {@code rout} (test tooling: on this PC, the enemy
 * divisions' morale stays below zero until the battle ends, so they desert; only for a battle nobody watches);
 * {@code raid} (this city's invasion, this player's raid and its state, the raiders, the treasury, the last messages);
 * {@code raidally} (test tooling: a free raider raids this player through its weakest NPC neighbour that trades with
 * it, made strong enough to destroy that neighbour, whose Help message then shows; SOS-223); {@code allyhelp} (that
 * message's Request Assistance, as its button);
 * {@code victoryaccept} (the Accept of the newest won invasion's spoils message, with every lot selected);
 * {@code nextmessage} (the open message closes, as its close button, and the next queued one opens); {@code ui look X Y}
 * (the world map centred on tile X Y, SOS-187).
 *
 * <p>Three-player test tooling (SOS-162), each applied at a step the host stamps, on every PC that runs what it changes:
 * {@code target <slot>} (the player that {@code war}, {@code peace}, {@code ally}, {@code trade}, {@code cancel},
 * {@code attack}, {@code besiege}, {@code siegewait}, {@code storm} and {@code view} act on; by default slot 1, or 0 on
 * slot 1's PC); {@code cancel} (every treaty with that player ends at once); {@code pick <n>} (the n-th of this player's
 * armies, from 0, is "the first army" of the army commands); {@code auto on|off} (battles=auto answers this PC's prompts,
 * or leaves them to their time-outs); {@code attacknpc} (the first army intercepts the nearest NPC army at war with this
 * player); {@code diplo} (the relations between the players, their NPC wars and vassals, and each one's stance with the others' NPC vassals); {@code dipmess} (this PC's game time and its "Relations Worsen"
 * and "Agreement Cancelled" messages, with their senders, SOS-226); {@code morale player|enemy|mine|theirs}
 * (from its step, that side's morale is held below zero until the battle ends, on every PC that runs the battle; it
 * replaces {@code rout} wherever a battle runs on more than one PC, and a view opened after it would desync);
 * {@code recruit <n>} (n of this city's citizens join a new division at once, trained and equipped; then {@code attach});
 * {@code giveregion <slot>} (the NPC region nearest that player's capital, not a capital, becomes theirs: a world command);
 * {@code givevassal <slot> [skip]} (the nearest NPC faction with no overlord, other than faction {@code skip}, becomes that
 * player's vassal: a world command);
 * {@code teleportnear <x> <y>} and {@code teleportarmy <army> <x> <y>} (the first army, or any army, an NPC's included,
 * stands on the passable tile nearest x, y); {@code besiegeregion <region>} (the first army besieges that region);
 * {@code regionat <region>} (its owner, centre and garrison); {@code townof <faction>} (that NPC faction's region nearest
 * the first army, not its capital); {@code stormnext} (the next siege prompt is answered with Storm); {@code ui region <region>} (its panel);
 * {@code armypower <army>} (its power, as vanilla weighs a world battle's sides: the weaker NPC side withdraws at once);
 * {@code fillarmy <army>} (any army's supplies full, which its power counts);
 * {@code battlemen} (the men on each side of the battle this PC runs);
 * {@code netoutage <seconds>} (this PC's connections carry nothing either way for up to 60 s), {@code netcut} (this
 * PC's internet drops: every connection breaks and comes back by itself, SOS-178) and {@code netstats}, all only with
 * {@code SOSGSGMP_NETEM} set (SOS-175); {@code leavelost} (join: once the lost-host window shows, its Leave the game
 * is pressed and the game quits: SOS-179); {@code chooselost} (host: from now a hold of players only lost is chosen
 * for too, as {@code ongone} says, as for players who left);
 * {@code state} (the prompts, battle, view and terms open on this PC); {@code save} (host: the escape menu's Save
 * Campaign, at any time, a battle included).
 *
 * <p>A battle's restart by vote (SOS-231): {@code restartcall [battle]} (this player calls a vote on the battle they
 * see: the multiplayer panel's Restart battle, or with {@code battle} the battle's own Restart); {@code restartanswer
 * yes|no|none} (this player's answer to the open vote, or none: the window waits out its 30 s); {@code restartstate}
 * (the battle this PC sees, its key, why it can't restart, and the open vote).
 *
 * <p>The developer debug panels in a test session (plan debug-panel-sync.md, stage 6; the host started with
 * {@code SOSGSGMP_DEVTOOLS=1}): {@code debugsweep} presses every entry of the three panels that isn't off in
 * multiplayer, from this PC, as a click on each would ({@link MpDebugSweep}): a few each frame, a {@code debugpress}
 * event each, a {@code debugsweep} event with the tally at the end. The city's entries only when this PC runs its own
 * city; for a viewer's check of them, another PC first asks to view this one's city ({@code target}, {@code view}).
 * One entry at a time, for scripting a test setup: {@code debugpress general|world|city <key...>} (the entry, through
 * the same path as a click on it) and {@code debugplace world|city <x1> <y1> <w> <h> <key...>} (the placer over those
 * tiles of that map, as a drag or click with its tool); the key is the rest of the line, in any case. Each writes a
 * {@code debugpress} event and answers with its result ({@code sent}, {@code ran}, {@code refused}, {@code unknown}).
 */
final class MpAutopilotCommands {

	private final Path file;
	private long traceAt = -1;
	/** From {@code trace desync}: each desync this PC finds writes the world draws before it; the last one written. */
	private boolean traceDesyncs;
	private long tracedDesync = -1;
	/** The steps before a desync's step whose draws go with it: back past the resync before it (SOS-222). */
	private static final int TRACE_BEFORE_DESYNC = 150;
	private final boolean host;
	private boolean autoBattles;
	/** The player the two-player commands act on, from {@code target}; -1 for the default. */
	private int target = -1;
	/** Which of this player's armies the army commands use, from {@code pick}. */
	private int armyPick;
	/** The last simulation question answered, by its key. */
	private long answeredQuestion = -1;
	private final BiConsumer<String, String> event;
	private Object answeredPrompt;
	/** The prompt last seen open, when, and whether its screenshot was taken (SOS-162). */
	private Object shotPrompt;
	private long promptSeenAt;
	private boolean promptShot;
	private boolean started;
	private boolean concluded;
	private int chatSeen;
	/** The next siege prompt is answered with Storm, not Wait. */
	private boolean storm;
	/** The next sally prompt against a player is answered with Fall Back, not Fight. */
	private boolean fallBack;
	/** When the victory or defeat panel was first seen open; -1 before. */
	private long concludeShotAt = -1;
	private boolean concludeShot;
	/** The enemy's morale is held below zero each frame while this PC's battle runs. */
	private boolean routing;
	/** The battle's morale of each division ({@code DivFactors.morale}), once {@code rout} needs it. */
	private DOUBLE_OE<Div> morale;
	/** The step this PC's run ends at instead of its {@code steps}, from {@code endat}; -1 before. */
	private long endAt = -1;
	/** The running {@code debugsweep}, or null. */
	private MpDebugSweep sweep;

	MpAutopilotCommands(Path events, boolean host, boolean autoBattles, BiConsumer<String, String> event) {
		this.file = events.resolveSibling("command.txt");
		this.host = host;
		this.autoBattles = autoBattles;
		this.event = event;
	}

	/** The host's escape menu Save Campaign is due, from {@code save}. */
	private boolean saveWanted;

	/** True once after {@code save}: the host presses Save Campaign. */
	boolean takeSave() {
		boolean due = saveWanted;
		saveWanted = false;
		return due;
	}

	/** A joining PC presses the lost-host window's Leave the game once it shows, from {@code leavelost} (SOS-179). */
	private boolean leaveLost;

	boolean leaveLost() {
		return leaveLost;
	}

	/** The escape menu's Quit to menu, pressed once, from {@code quitask} (SOS-203): its question shows, unanswered. */
	private boolean quitAsk;

	boolean takeQuitAsk() {
		boolean ask = quitAsk;
		quitAsk = false;
		return ask;
	}

	/** The host chooses for a hold of players only lost too, from {@code chooselost} (SOS-179). */
	private boolean chooseLost;

	boolean chooseLost() {
		return chooseLost;
	}

	/** The step {@code endat} set for this PC's run to end at, or -1. */
	long endAt() {
		return endAt;
	}

	/** Once per frame while playing, outside the step. */
	void frame(EnginePlay engine, SetupSession setup) {
		traceDue();
		rout();
		if (autoBattles)
			battles(setup);
		int added = setup.chat().added();
		if (added != chatSeen) {
			// every line since the last frame that the chat still holds: two lines in one frame lost the first (RV3: J
			// missed "The vote restarts..." under "The battle restarts...")
			int size = setup.chat().size();
			for (int i = Math.max(0, size - (added - chatSeen)); i < size; i++)
				event.accept("chatline", "\"added\":" + (added - (size - 1 - i)) + ",\"step\":" + engine.step() + ",\"text\":\""
						+ clean(setup.chat().line(i).text()) + "\"");
			chatSeen = added;
		}
		try {
			if (sweep != null && sweep.frame(engine.step()))
				sweep = null;
		} catch (RuntimeException e) { // each press is guarded; this is the sweep's own bookkeeping: it ends, the game goes on
			event.accept("debugsweep", "\"step\":" + engine.step() + ",\"error\":\"" + clean(e.toString()) + "\"");
			sweep = null;
		}
		if (!Files.exists(file))
			return;
		List<String> lines;
		try {
			lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			Files.delete(file);
		} catch (IOException e) {
			return; // the writer still holds it: the next frame
		}
		for (String line : lines) {
			String l = line.trim();
			if (l.isEmpty() || l.startsWith("#"))
				continue;
			String result;
			try {
				result = run(l.split("\\s+"), engine, setup);
			} catch (RuntimeException e) {
				result = "failed: " + e;
			}
			event.accept("cmd", "\"action\":\"" + clean(l) + "\",\"step\":" + engine.step() + ",\"result\":\"" + clean(result) + "\"");
		}
	}

	/**
	 * Test aid (SOS-197): the factions whose capitals this PC's human reaches by vanilla's diplomatic rule (SEA when over
	 * water), and for each human how many of its regions this PC's fog leaves clear, with "reach" when vanilla's rule
	 * reaches it and "trade" when its trade does, which player treaties need.
	 */
	private static String reach() {
		world.map.regions.Region cap = FACTIONS.player().capitolRegion();
		if (cap == null)
			return "reach: no capital";
		StringBuilder b = new StringBuilder("reach of slot " + FACTIONS.player().index() + " from " + cap.cx() + "," + cap.cy() + ":");
		for (world.map.pathing.WRegFinder.RegDist d : world.WORLD.PATH().regFinder.all(cap,
				world.map.pathing.WRegFinder.Treaty.FACTION_REACHABLE, world.map.pathing.WRegSel.DUMMY()))
			if (d.reg.capitol() && d.reg.faction() != null && d.reg.faction() != FACTIONS.player())
				b.append(" [").append(d.reg.faction().index()).append(' ').append(d.reg.faction().name)
						.append(d.water ? " SEA" : "").append(" d").append(d.distance).append(']');
		b.append(" | clear regions of humans:");
		for (int h : Hooks.humanSlots()) {
			Faction f = FACTIONS.getByIndex(h);
			int seen = 0;
			int all = 0;
			for (world.map.regions.Region r : world.WORLD.REGIONS().active())
				if (r.faction() == f) {
					all++;
					seen += world.WORLD.FOW().is(r.cx(), r.cy()) ? 0 : 1;
				}
			b.append(' ').append(h).append(':').append(seen).append('/').append(all)
					.append(world.region.RD.DIST().reachable(f) ? " reach" : "")
					.append(f != FACTIONS.player() && Engine.tradeReaches(h) ? " trade" : "");
		}
		return b.toString();
	}

	/**
	 * Test aid (SOS-224): this PC's city's stock of one good as a deal reads it, live: owned and vanilla's available,
	 * what a deal may give (spare), the export depots' stock, goods promised and leaving, and what a deal brings in:
	 * diplomacy goods still owed (bought, on the way or being carried in) and those already stored (in, the kept days).
	 */
	private static String goods(TRADABLE t) {
		int export = t instanceof init.trade.TRADABLEO<?> o && o.t instanceof init.resources.RESOURCE r
				? SETT.ROOMS().EXPORT.tally.amount.get(r) : 0;
		TRADE_TYPE d = TRADE_TYPE.diplomacy;
		util.statistics.HISTORY_INT in = FACTIONS.player().res().in(game.faction.FResources.RTYPE.DIPLOMACY).history(t);
		int stored = 0;
		for (int k = 0; k < in.historyRecords(); k++)
			stored += in.get(k);
		return "good " + t.index() + " " + t.name + ": owned " + t.ps().playerOwned() + " available "
				+ FACTIONS.player().res().getAvailable(t) + " spare " + PlayerDeals.spare(t.index()) + " export " + export
				+ " promised " + t.ps().promised().get(null) + " outgoing " + t.ps().attempting(null) + " owed "
				+ (t.pb().toBeAdded().get(d) + t.pb().toBeStored().get(d) + t.pb().attempting(d)) + " in " + stored;
	}

	/** Test aid (SOS-224): {@link #goods} of each good this city has in its export depots, the most there first. */
	private static String goodsInExport() {
		List<init.trade.TRADABLEO<init.resources.RESOURCE>> held = new ArrayList<>();
		for (init.trade.TRADABLEO<init.resources.RESOURCE> t : TR.RES())
			if (SETT.ROOMS().EXPORT.tally.amount.get(t.t) > 0)
				held.add(t);
		held.sort((x, y) -> Integer.compare(SETT.ROOMS().EXPORT.tally.amount.get(y.t), SETT.ROOMS().EXPORT.tally.amount.get(x.t)));
		StringBuilder b = new StringBuilder("goods:");
		for (TRADABLE t : held)
			b.append(' ').append(goods(t)).append(';');
		return b.toString();
	}

	private Faction other() {
		return FACTIONS.getByIndex(target >= 0 ? target : Engine.local() == 0 ? 1 : 0);
	}

	private String run(String[] a, EnginePlay engine, SetupSession setup) {
		int slot = other().index();
		switch (a[0]) {
		case "say":
			setup.say(String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)));
			return "said";
		case "pause":
			GAME.SPEED.togglePause();
			return "pause toggled";
		case "status":
			return status(engine);
		case "reach":
			return reach();
		case "shot":
			if (setup.loading().shown() != null) // a shot at a loading window's freeze would deadlock the game (SOS-158)
				return "refused: a loading window is open";
			CORE.getGraphics().makeScreenShot();
			return "screenshot taken";
		case "ui":
			if (a.length < 2)
				return "ui what?";
			if (a[1].equals("diplomacy")) {
				MpPlayers.open(other(), true);
				return "opened " + other().name + "'s window, Diplomacy tab";
			}
			if (a[1].equals("world")) {
				VIEW.world().activate();
				return "world view";
			}
			if (a[1].equals("look") && a.length > 3) { // the world map centred on tile X Y, for a shot (SOS-187)
				VIEW.world().activate();
				VIEW.world().window.centererTile.set(Integer.parseInt(a[2]), Integer.parseInt(a[3]));
				return "world view at " + a[2] + "," + a[3];
			}
			if (a[1].equals("city")) {
				VIEW.s().activate();
				return "city view";
			}
			if (a[1].equals("citymap")) { // the city's map with its division cards, for a shot (SOS-211)
				VIEW.s().activate();
				VIEW.s().mini.open();
				return "city map";
			}
			if (a[1].equals("region") && a.length > 2) { // a region's panel, as clicking it on the map (SOS-162)
				Region r = WORLD.REGIONS().getByIndex(Integer.parseInt(a[2]));
				VIEW.world().activate();
				VIEW.world().UI.regions.open(r);
				return "region " + r.index() + "'s panel";
			}
			if (a[1].equals("menu")) { // the escape menu, for a shot (SOS-203)
				VIEW.inters().menu.show();
				return "escape menu";
			}
			if (a[1].equals("profile")) {
				VIEW.UI().profile.activate();
				return "profile window";
			}
			return "unknown view " + a[1];
		case "war": {
			String why = PlayerDeals.warRefusal(slot);
			if (why != null)
				return "refused: " + why;
			PlayerDeals.declareWar(slot);
			return "war declared on " + other().name;
		}
		case "peace":
		case "ally":
		case "pact":
		case "trade": {
			int treaty = a[0].equals("peace") ? DealBook.PEACE : a[0].equals("ally") ? DealBook.ALLY
					: a[0].equals("pact") ? DealBook.PACT : DealBook.TRADE;
			int credits = a.length > 1 ? Integer.parseInt(a[1]) : 0;
			DealBook.Terms t = new DealBook.Terms(treaty, credits, 0, new int[0], new int[0]);
			String why = PlayerDeals.refusal(slot, t);
			if (why != null)
				return "refused: " + why;
			PlayerDeals.propose(slot, t);
			return "proposed";
		}
		case "accept": {
			int n = 0;
			for (DealBook.Proposal p : PlayerDeals.open())
				if (p.to() == FACTIONS.player().index() && PlayerDeals.acceptRefusal(p.id()) == null) {
					PlayerDeals.answer(p.id(), true);
					n++;
				}
			return "accepted " + n;
		}
		case "give": { // test tooling (SOS-224): a deal giving N of tradable I to the target, nothing in return
			DealBook.Terms t = new DealBook.Terms(DealBook.NO_TREATY, 0, 0,
					new int[] {Integer.parseInt(a[1]), Integer.parseInt(a[2])}, new int[0]);
			String why = PlayerDeals.refusal(slot, t);
			if (why != null)
				return "refused: " + why;
			PlayerDeals.propose(slot, t);
			return "proposed";
		}
		case "acceptid": { // test tooling (SOS-224): accepts the one proposal with this ID
			int id = Integer.parseInt(a[1]);
			String why = PlayerDeals.acceptRefusal(id);
			if (why != null)
				return "refused: " + why;
			PlayerDeals.answer(id, true);
			return "answered " + id;
		}
		case "declineid": { // test tooling (SOS-224): declines the one proposal with this ID
			int id = Integer.parseInt(a[1]);
			PlayerDeals.answer(id, false);
			return "declined " + id;
		}
		case "goods": // test tooling (SOS-224): this city's goods as a deal reads them; one tradable with an index
			return a.length > 1 ? goods(TR.ALL().get(Integer.parseInt(a[1]))) : goodsInExport();
		case "army": {
			int[] at = armyTile(); // the engine picks a tile itself only for a player with no army yet
			if (!World.armyCreate(at[0], at[1]))
				return "refused: no session";
			return "army ordered at the capital";
		}
		case "pop":
			return "population " + STATS.POP().POP.data().get(null);
		case "target":
			target = Integer.parseInt(a[1]);
			return "acting on " + other().name + " (slot " + target + ")";
		case "pick":
			armyPick = Integer.parseInt(a[1]);
			return firstArmy() == null ? "no army " + armyPick : "army " + firstArmy().armyIndex();
		case "auto":
			autoBattles = a[1].equals("on");
			return "battles answered " + (autoBattles ? "by the autopilot" : "by their time-outs");
		case "cancel": {
			String why = PlayerDeals.cancelRefusal(slot);
			if (why != null)
				return "refused: " + why;
			PlayerDeals.cancel(slot);
			return "treaties with " + other().name + " cancelled";
		}
		case "diplo":
			return diplo();
		case "dipmess":
			return dipmess();
		case "state":
			return state(engine);
		case "regions":
			return a.length < 4 ? "regions X Y R" : regions(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
		case "quitask":
			quitAsk = true;
			return "Quit to menu pressed";
		case "leavelost":
			if (host)
				return "refused: the host has no lost-host window";
			leaveLost = true;
			return "leaves once the host is lost";
		case "chooselost":
			if (!host)
				return "refused: the host chooses";
			chooseLost = true;
			return "chooses for lost players too";
		case "save":
			if (!host)
				return "refused: the host saves the campaign";
			saveWanted = true;
			return "Save Campaign pressed";
		case "morale": {
			if (VIEW.b().state() == null)
				return "refused: no battle on this PC";
			game.battle.Army mine = OwnArmy.own();
			game.battle.Army side = a[1].equals("enemy") ? GAME.ARMIES().enemy()
					: a[1].equals("player") ? GAME.ARMIES().player()
					: a[1].equals("mine") ? mine : mine == GAME.ARMIES().player() ? GAME.ARMIES().enemy() : GAME.ARMIES().player();
			MapBattles.moraleForTest(side == GAME.ARMIES().player() ? 0 : 1);
			return "army " + (side == GAME.ARMIES().player() ? 0 : 1) + "'s morale held below zero from its step";
		}
		case "recruit":
			sosdet.game.cmd.Military.recruitForTest(Integer.parseInt(a[1]));
			return a[1] + " citizens join an empty division, at its step in this city";
		case "giveregion": {
			Faction to = FACTIONS.getByIndex(Integer.parseInt(a[1]));
			Region r = nearestNpcRegion(to);
			if (r == null)
				return "refused: no NPC region";
			Sieges.regionGiveForTest(to.index(), r.index());
			return "region " + r.index() + " " + r.info.name() + " of " + r.faction().name + " goes to " + to.name;
		}
		case "givevassal": {
			Faction to = FACTIONS.getByIndex(Integer.parseInt(a[1]));
			FactionNPC f = nearestFreeNpc(to, a.length > 2 ? Integer.parseInt(a[2]) : -1);
			if (f == null)
				return "refused: no NPC faction";
			Sieges.npcVassalForTest(to.index(), f.index());
			return f.name + " (" + f.index() + ") becomes " + to.name + "'s vassal";
		}
		case "attacknpc": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			WArmy target = nearestNpcEnemy(w);
			if (target == null)
				return "refused: no NPC army at war with this player";
			World.armyIntercept(w, target);
			return "intercepting " + target.faction().name + "'s army " + target.armyIndex() + " (" + AD.men(null).get(target) + " men)";
		}
		case "divs": {
			StringBuilder b = new StringBuilder();
			for (Div d : GAME.ARMIES().player().divisions())
				if (d.menNrOf() > 0 || AD.cityDivs().attachedArmy(d) != null)
					b.append(d.index()).append(": men ").append(d.menNrOf()).append(" stored ").append(AD.cityDivs().get(d).men())
							.append(" army ").append(AD.cityDivs().attachedArmy(d) == null ? -1 : AD.cityDivs().attachedArmy(d).armyIndex())
							.append("; ");
			return b.length() == 0 ? "no divisions" : b.toString();
		}
		case "attach": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			int n = 0;
			for (Div d : GAME.ARMIES().player().divisions())
				if ((a[1].equals("all") ? d.menNrOf() > 0 && AD.cityDivs().attachedArmy(d) == null : d.index() == Integer.parseInt(a[1]))
						&& World.cityDivAttach(w, d))
					n++;
			return n + " divisions sent to army " + w.armyIndex();
		}
		case "mercs": {
			StringBuilder b = new StringBuilder();
			for (int i = 0; i < Math.min(AD.mercenaries().max(), AD.mercenaries().size()); i++) // the rest aren't for hire yet, as in vanilla's list
				b.append(i).append(':').append(AD.mercenaries().get(i).name()).append(" men ").append(AD.mercenaries().get(i).men())
						.append(" cost ").append(AD.mercenaries().signingCost(i)).append(AD.mercenaries().get(i).army() != null ? " hired" : "")
						.append("; ");
			return b.length() == 0 ? "none for hire" : b.toString();
		}
		case "merc": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			World.mercHire(w, Integer.parseInt(a[1]));
			return "hiring into army " + w.armyIndex();
		}
		case "besiege": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			w.besiege(other().capitolRegion());
			return "besieging " + other().name + "'s capital";
		}
		case "siegewait":
			Sieges.waitPassedForTest(slot);
			return "the siege has waited long enough, at its step on every PC";
		case "storm": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			String why = Sieges.stormRefusal(other().capitolRegion());
			if (why != null)
				return "refused: " + why;
			storm = true;
			w.besiege(other().capitolRegion());
			return "the siege order opens the prompt; Storm answers it";
		}
		case "nudge":
			for (ENTITY e : SETT.ENTITIES().getAllEnts())
				if (e instanceof Humanoid && !e.isRemoved() && ((Humanoid) e).division() != null) {
					STATS.NEEDS().INJURIES.COUNT.indu().set(((Humanoid) e).indu(), STATS.NEEDS().INJURIES.COUNT.indu().max(((Humanoid) e).indu()));
					return "a soldier here dies, on this PC only";
				}
			return "no soldier";
		case "npcs":
			return npcs();
		case "why":
			return Engine.holdWhy();
		case "supplies": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			StringBuilder b = new StringBuilder("health ").append(AD.supplies().health(w)).append(", morale ").append(AD.supplies().morale(w));
			for (init.resources.ResSupply s : init.resources.RESOURCES.SUP().ALL)
				b.append("; ").append(s.resource.name).append(' ').append(AD.supplies().get(s).current().get(w)).append('/')
						.append(AD.supplies().get(s).targetAmount(w)).append(" stock ")
						.append(settlement.main.SETT.ROOMS().STOCKPILE.tally().amountReservable.get(s.resource));
			return b.toString();
		}
		case "trace":
			if (a.length < 2)
				return "trace at which step, or desync?";
			if (a[1].equals("desync")) { // every desync this PC finds, with the world draws before it (SOS-222)
				traceDesyncs = true;
				Engine.traceDraws(1400);
				return "world draws traced, written to trace-<step>.txt at every desync";
			}
			traceAt = Long.parseLong(a[1]);
			if (a.length > 2 && a[2].equals("city")) { // the city's draws too: a viewed city against its viewer's copy
				Engine.traceAllDraws(1400);
				return "world and city draws traced, written to trace.txt at step " + traceAt;
			}
			Engine.traceDraws(1400);
			return "world draws traced, written to trace.txt at step " + traceAt;
		case "npcbesiege":
			Sieges.npcBesiegeForTest(FACTIONS.player().index());
			return "the strongest NPC army marches on this city";
		case "fill": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			Sieges.fillForTest(w);
			return "army " + w.armyIndex() + "'s supplies filled, at its step on every PC";
		}
		case "teleport": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			Sieges.teleportForTest(w, Integer.parseInt(a[1]), Integer.parseInt(a[2]));
			return "army " + w.armyIndex() + " teleports, at its step on every PC";
		}
		case "teleportnear": { // test tooling: the first army stands on the passable tile nearest X Y (SOS-162)
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			int[] at = passableNear(Integer.parseInt(a[1]), Integer.parseInt(a[2]));
			if (at == null)
				return "refused: no passable tile near " + a[1] + "," + a[2];
			Sieges.teleportForTest(w, at[0], at[1]);
			return "army " + w.armyIndex() + " teleports to " + at[0] + "," + at[1] + ", at its step on every PC";
		}
		case "teleportarmy": { // test tooling: any army, an NPC's included, stands on the passable tile nearest X Y (SOS-162)
			WArmy w = WORLD.ENTITIES().armies.tryGet(Integer.parseInt(a[1]));
			if (w == null)
				return "refused: no army " + a[1];
			int[] at = passableNear(Integer.parseInt(a[2]), Integer.parseInt(a[3]));
			if (at == null)
				return "refused: no passable tile near " + a[2] + "," + a[3];
			Sieges.teleportForTest(w, at[0], at[1]);
			return "army " + w.armyIndex() + " of " + w.faction().name + " teleports to " + at[0] + "," + at[1] + ", at its step on every PC";
		}
		case "regionat": { // a region's owner, centre and garrison (SOS-162)
			Region r = WORLD.REGIONS().getByIndex(Integer.parseInt(a[1]));
			if (r == null)
				return "refused: no region " + a[1];
			return "region " + r.index() + " " + r.info.name() + " of " + (r.faction() == null ? "nobody" : r.faction().name) + " at "
					+ r.cx() + "," + r.cy() + ", garrison " + world.region.RD.MILITARY().garrison.get(r) + ", capital " + r.capitol();
		}
		case "townof": { // the region of NPC faction F nearest the first army, not its capital (SOS-162)
			WArmy w = firstArmy();
			Faction f = FACTIONS.getByIndex(Integer.parseInt(a[1]));
			Region best = null;
			long bestD = Long.MAX_VALUE;
			for (Region r : WORLD.REGIONS().active()) {
				if (r.faction() != f || r.capitol() || w == null)
					continue;
				long dx = r.cx() - w.ctx(), dy = r.cy() - w.cty();
				if (dx * dx + dy * dy < bestD) {
					bestD = dx * dx + dy * dy;
					best = r;
				}
			}
			return best == null ? "refused: no town of " + a[1] : "region " + best.index() + " at " + best.cx() + "," + best.cy()
					+ ", garrison " + world.region.RD.MILITARY().garrison.get(best);
		}
		case "stormnext": // the next siege prompt is answered with Storm (SOS-162: an NPC town's)
			storm = true;
			return "the next siege prompt storms";
		case "besiegeregion": { // the first army besieges the region with this index (SOS-162)
			WArmy w = firstArmy();
			Region r = WORLD.REGIONS().getByIndex(Integer.parseInt(a[1]));
			if (w == null || r == null)
				return "refused: no army or no region " + a[1];
			w.besiege(r);
			return "besieging region " + r.index() + " of " + (r.faction() == null ? "nobody" : r.faction().name);
		}
		case "route": { // the walk to the other player's capital (SOS-122)
			Region me = FACTIONS.player().capitolRegion();
			Region to = other().capitolRegion();
			double walked = 0;
			for (PathTile p = WORLD.PATH().path(me.cx(), me.cy(), to.cx(), to.cy()); p != null && p.getParent() != null; p = p.getParent())
				walked += Math.hypot(p.x() - p.getParent().x(), p.y() - p.getParent().y());
			return String.format(Locale.ROOT, "route %d,%d to %d,%d: %.1f tiles apart, %.1f walked", me.cx(), me.cy(), to.cx(), to.cy(),
					Math.hypot(me.cx() - to.cx(), me.cy() - to.cy()), walked);
		}
		case "npcarmies": { // the NPC armies with men, for a two-PC test of an ally in an NPC battle
			StringBuilder b = new StringBuilder();
			for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
				WArmy e = WORLD.ENTITIES().armies.tryGet(i);
				if (e != null && e.faction() instanceof FactionNPC && AD.men(null).get(e) > 0)
					b.append(e.faction().index()).append(' ').append(AD.men(null).get(e)).append(' ').append(e.ctx()).append(' ').append(e.cty()).append(' ').append(e.armyIndex()).append("; ");
			}
			return b.toString();
		}
		case "fillarmy": { // any army's supplies full, an NPC's included: its power counts its supplies (SOS-162)
			WArmy w = WORLD.ENTITIES().armies.tryGet(Integer.parseInt(a[1]));
			if (w == null)
				return "refused: no army " + a[1];
			Sieges.fillForTest(w);
			return "army " + w.armyIndex() + "'s supplies filled, at its step on every PC";
		}
		case "allies": // the last battle prompt's ally question as the engine saw it (SOS-162)
			return "allies " + Hooks.worldPromptAlliesSeen();
		case "sallyseen": // the last sally with allies: its layout, power and each ally's share as shipped (SOS-232)
			return "sally " + Hooks.sallySeen();
		case "raidcapital": { // test tooling: the raider nearest <men> (300) invades this player's capital now, at its step on every PC (SOS-232)
			int men = a.length > 1 ? Integer.parseInt(a[1]) : 300;
			int raider = sosdet.game.cmd.Events.raiderNearForTest(men);
			sosdet.game.cmd.Events.raidCapitalForTest(raider);
			return "raider " + raider + " invades the capital, " + GAME.raiders().ALL().get(raider).army.men + " men";
		}
		case "station": { // the picked army stations at the target player's capital (SOS-233)
			WArmy w = firstArmy();
			String why = PlayerStations.stationRefusal(w, slot);
			if (why != null)
				return "refused: " + why;
			PlayerStations.station(w, slot);
			return "army " + w.armyIndex() + " stations at " + other().name + "'s capital";
		}
		case "stationend": // the picked army, stationed, comes back (its player), or the target's first one at this capital is sent away (the host)
		case "stationsupply": { // the target's first army stationed at this capital, supplied from this city (SOS-233)
			WArmy w = PlayerStations.stationed(firstArmy()) ? firstArmy() : null;
			for (PlayerStations.Stationed s : PlayerStations.between(slot, FACTIONS.player().index()))
				if (w == null)
					w = s.army();
			boolean end = a[0].equals("stationend");
			String why = end ? PlayerStations.endRefusal(w) : PlayerStations.supplyRefusal(w);
			if (why != null)
				return "refused: " + why;
			if (end)
				PlayerStations.end(w);
			else
				PlayerStations.supply(w);
			return (end ? "ends the stationing of army " : "supplies army ") + w.armyIndex();
		}
		case "stationgrant": { // the picked army, stationed: its host commands its soldiers (on, the default) or no longer (off) (batch 13)
			WArmy w = firstArmy();
			boolean on = a.length < 2 || !a[1].equals("off");
			String why = PlayerStations.grantRefusal(w);
			if (why != null)
				return "refused: " + why;
			PlayerStations.grant(w, on);
			return "army " + w.armyIndex() + (on ? " gives its host command" : " takes command back");
		}
		case "stationmarch": // hook M15's click: the picked army marches beside the target player's capital and stations there (batch 13)
			if (!MpStationFlow.offers(firstArmy(), other().capitolRegion()))
				return "refused: the map offers no Station at " + other().name + "'s capital";
			MpStationFlow.order(firstArmy(), other().capitolRegion());
			return "army " + firstArmy().armyIndex() + " marches to " + other().name + "'s capital to station";
		case "stations": { // every stationed army: its player, host, men, tile, supplies and command (SOS-233)
			StringBuilder b = new StringBuilder("stations:");
			for (PlayerStations.Stationed s : PlayerStations.all()) {
				b.append(" [").append(s.owner()).append(" at ").append(s.host());
				if (s.army() != null) {
					int sup = 0;
					for (int i = 0; i < AD.supplies().all.size(); i++)
						sup += AD.supplies().all.get(i).current().get(s.army());
					b.append(" army ").append(s.army().armyIndex()).append(" men ").append(AD.men(null).get(s.army()))
							.append(" at ").append(s.army().ctx()).append(',').append(s.army().cty()).append(" supplies ").append(sup)
							.append(" granted ").append(PlayerStations.granted(s.army()))
							.append(" city ").append(PlayerStations.inCity(s.army())).append(" camp ").append(PlayerStations.inCamp(s.army()));
				}
				b.append(']');
			}
			return b.toString();
		}
		case "entries": { // the city's active entry points' tiles (owner, 2026-11-19: stationed soldiers come and go by them)
			StringBuilder b = new StringBuilder("entries: size ").append(settlement.main.SETT.TWIDTH).append(' ').append(settlement.main.SETT.THEIGHT);
			for (settlement.entry.EntryPoints.EntryPoint p : settlement.main.SETT.ENTRY().points.active())
				b.append(" [").append(p.coo().x()).append(',').append(p.coo().y()).append(']');
			return b.toString();
		}
		case "campstate": { // the division popup's Leave for the camp for division D: hidden, ready, or why not (owner, 2026-11-19)
			String st = PlayerStations.campState(Integer.parseInt(a[1]));
			return "camp " + (st == null ? "hidden" : st.isEmpty() ? "ready" : "refused: " + st);
		}
		case "camp": { // Leave for the camp pressed for division D (owner, 2026-11-19)
			int d = Integer.parseInt(a[1]);
			String st = PlayerStations.campState(d);
			if (!"".equals(st))
				return "refused: " + (st == null ? "no Leave for the camp for division " + d : st);
			PlayerStations.camp(d);
			return "division " + d + " leaves for the camp";
		}
		case "moverefusal": // why the picked army can't move, as the move tool says (owner, 2026-11-19)
			return "move " + (PlayerStations.moveRefusal(firstArmy()) == null ? "allowed" : "refused: " + PlayerStations.moveRefusal(firstArmy()));
		case "moveto": { // the picked army walks to X Y, as the move tool's click orders (a command, applied at its step)
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			int[] at = passableNear(Integer.parseInt(a[1]), Integer.parseInt(a[2]));
			if (at == null)
				return "refused: no passable tile near " + a[1] + "," + a[2];
			w.setDestination(at[0], at[1]);
			return "army " + w.armyIndex() + " ordered to " + at[0] + "," + at[1];
		}
		case "recallall": { // the conscripts window's Recall for every city division out with an army (owner, 2026-11-19)
			int n = 0;
			for (Div d : GAME.ARMIES().player().divisions())
				if (AD.cityDivs().attachedArmy(d) != null) {
					AD.cityDivs().attach(null, d);
					n++;
				}
			return n + " divisions recalled, each a command";
		}
		case "stationdivs": { // the city's divisions holding a stationed army's soldiers: player, men, mustered, centre tile (SOS-234)
			StringBuilder b = new StringBuilder("stationdivs:");
			for (Div d : GAME.ARMIES().player().divisions()) {
				int owner = PlayerStations.divOwner(d.index());
				if (owner < 0)
					continue;
				long x = 0, y = 0;
				int n = 0;
				for (settlement.entity.ENTITY e : settlement.main.SETT.ENTITIES().getAllEnts())
					if (e instanceof settlement.entity.humanoid.Humanoid h && !e.isRemoved() && h.division() == d) {
						x += h.tc().x();
						y += h.tc().y();
						n++;
					}
				b.append(" [div ").append(d.index()).append(" of ").append(owner).append(" men ").append(d.menNrOf())
						.append(" target ").append(d.info.men()).append(" mustered ").append(d.settings().mustering())
						.append(" at ").append(n == 0 ? -1 : x / n).append(',').append(n == 0 ? -1 : y / n)
						.append(" selectable ").append(OwnArmy.selectable(d)).append(']');
			}
			return b.toString();
		}
		case "garrisonkit": { // per garrison division, the share of its target of each piece it would carry into a battle / the share the city has now; "garrisonkit max" sets every piece in use to its most
			LIST<settlement.stats.equip.EquipBattle> equip = STATS.EQUIP().BATTLE_ALL();
			int n = equip.size();
			double[] have = new double[n], need = new double[n];
			for (ENTITY e : SETT.ENTITIES().getAllEnts())
				if (e instanceof Humanoid h && !e.isRemoved() && h.division() != null && h.division().army() == GAME.ARMIES().player())
					for (int k = 0; k < n; k++) {
						have[k] += equip.get(k).stat().indu().get(h.indu());
						need[k] += equip.get(k).target(h.division());
					}
			if (a.length > 1) {
				int set = 0;
				for (Div d : GAME.ARMIES().player().divisions())
					for (settlement.stats.equip.EquipBattle e : equip)
						if (d.menNrOf() > 0 && e.target(d) > 0) {
							e.targetSet(d, e.max());
							set++;
						}
				return set + " targets set, each a command";
			}
			StringBuilder b = new StringBuilder("garrisonkit:");
			for (world.army.WDIV w : world.region.RD.MILITARY().divisions(FACTIONS.player().capitolRegion())) {
				b.append(" [").append(w.name()).append(" men ").append(w.men());
				for (int k = 0; k < n; k++) {
					double target = w.target().equip(equip.get(k));
					if (target > 0)
						b.append(' ').append(equip.get(k).resource().key).append(String.format(Locale.ROOT, " %.2f/%.2f", w.equip(equip.get(k)) / target,
								Math.min(1, (have[k] + SETT.ROOMS().STOCKPILE.tally().amountReservable.get(equip.get(k).resource())) / need[k])));
				}
				b.append(']');
			}
			return b.toString();
		}
		case "stationkit": { // a stationed army's kit in this city (or division N's): per training the division's target / its soldiers' mean, per equipment its target / their total
			int only = a.length > 1 ? Integer.parseInt(a[1]) : -1;
			LIST<settlement.stats.colls.StatsBattle.StatTraining> training = STATS.BATTLE().TRAINING_ALL;
			LIST<settlement.stats.equip.EquipBattle> equip = STATS.EQUIP().BATTLE_ALL();
			StringBuilder b = new StringBuilder("stationkit:");
			for (Div d : GAME.ARMIES().player().divisions()) {
				if (only < 0 ? PlayerStations.divOwner(d.index()) < 0 : d.index() != only)
					continue;
				double[] tr = new double[training.size()];
				int[] eq = new int[equip.size()];
				int n = 0;
				for (ENTITY e : SETT.ENTITIES().getAllEnts())
					if (e instanceof Humanoid h && !e.isRemoved() && h.division() == d) {
						n++;
						for (int t = 0; t < tr.length; t++)
							tr[t] += training.get(t).stat.indu().getD(h.indu());
						for (int k = 0; k < eq.length; k++)
							eq[k] += equip.get(k).stat().indu().get(h.indu());
					}
				b.append(" [div ").append(d.index()).append(" men ").append(n);
				for (int t = 0; t < tr.length; t++)
					b.append(" t").append(t).append(' ').append(String.format(Locale.ROOT, "%.3f/%.3f",
							d.info.training(training.get(t)), n == 0 ? 0 : tr[t] / n));
				for (int k = 0; k < eq.length; k++)
					b.append(" e").append(k).append(' ').append(equip.get(k).target(d)).append('/').append(eq[k]);
				b.append(']');
			}
			return b.toString();
		}
		case "armypower": { // an army's power, as vanilla weighs the sides of a world battle (SOS-162)
			WArmy w = WORLD.ENTITIES().armies.tryGet(Integer.parseInt(a[1]));
			return w == null ? "refused: no army " + a[1] : "power " + (long) AD.power().get(w);
		}
		case "battledivs": { // army 0's divisions with men in the battle this PC runs, and whether this PC selects each (batch 13)
			StringBuilder b = new StringBuilder("battledivs:");
			for (Div d : GAME.ARMIES().player().divisions())
				if (d.menNrOf() > 0)
					b.append(" [").append(d.index()).append(" men ").append(d.menNrOf()).append(" sel ")
							.append(OwnArmy.selectable(d)).append(']');
			return b.toString();
		}
		case "deploylabel": // the deploy panel's button text with several commanders: Ready or Waiting (batch 13)
			return "deploy " + Hooks.deployLabel();
		case "battlemen": // the men on each side of the battle this PC runs: an NPC ally's count in it (SOS-162, C4)
			return "player " + GAME.ARMIES().player().men() + ", enemy " + GAME.ARMIES().enemy().men();
		case "netoutage": { // test tooling (SOS-175): this PC's connections carry nothing for <seconds>, at most 60
			ConditionedNode n = setup.testNetwork();
			if (n == null)
				return "refused: no test network (" + NetConditions.VARIABLE + " unset)";
			n.outage(Integer.parseInt(a[1]));
			return "outage of " + a[1] + " s from step " + engine.step();
		}
		case "netcut": { // test tooling (SOS-175): this PC's internet drops; every connection breaks, then comes back (SOS-178)
			ConditionedNode n = setup.testNetwork();
			if (n == null)
				return "refused: no test network (" + NetConditions.VARIABLE + " unset)";
			n.cutAll();
			return "connections cut at step " + engine.step();
		}
		case "netstats": {
			ConditionedNode n = setup.testNetwork();
			return n == null ? "no test network" : n.conditions().describe() + " | " + n.stats();
		}
		case "npcwar":
			Sieges.npcWarForTest(FACTIONS.player().index(), Integer.parseInt(a[1]));
			return "at war with " + a[1] + ", at its step on every PC";
		case "assaultretreat":
			MpViews.current().retreat();
			return "retreat ordered";
		case "fallback":
			fallBack = true;
			return "the next sally prompt falls back";
		case "invasionattack":
			for (int ref = 1; ref < 10_000; ref++) {
				if (SETT.INVADOR().spec(ref) != null)
					return "attack on invasion " + ref + ": " + Hooks.invasionSally(ref);
			}
			return "refused: no invasion runs in this city";
		case "charge": {
			int n = 0;
			for (Div d : GAME.ARMIES().player().divisions()) {
				if (d.menNrOf() > 0) {
					AiHooks.running(d, true);
					AiHooks.guard(d, true);
					AiHooks.mopUp(d, true);
					n++;
				}
			}
			return n + " divisions charge";
		}
		case "rout":
			if (VIEW.b().state() == null)
				return "refused: no battle on this PC";
			routing = true;
			return "the enemy's morale stays below zero on this PC until the battle ends";
		case "raid":
			return raid();
		case "raidally": { // test tooling (SOS-223): a raid through an NPC neighbour, which the raider destroys if asked
			if (call(call(GAME.raiders(), "current"), "current") != null)
				return "refused: this player is raided already";
			int[] spot = Events.raidAllySpotForTest();
			if (spot == null)
				return "refused: no NPC neighbour that trades with this player";
			int raider = Events.raiderFreeForTest();
			if (raider < 0)
				return "refused: no free raider";
			Faction f = FACTIONS.getByIndex(spot[2]);
			Events.raidAllyForTest(raider, spot[0], spot[1], spot[2]);
			return "raider " + raider + " raids through " + f.name + " (" + f.index() + ", capital region "
					+ f.capitolRegion().index() + ") at " + spot[0] + "," + spot[1] + ", at its step on every PC";
		}
		case "allyhelp": // test tooling (SOS-223): the ally's Help message's Request Assistance, as its button
			return Events.allyHelpForTest() ? "help asked, at its step on every PC" : "refused: no raid";
		case "victoryaccept":
			return victoryAccept();
		case "close": // the battle panel's Close while battles answer by their time-outs (B5, SOS-162)
			if (!Hooks.battleConcludeOpen())
				return "refused: no battle panel to close";
			if (!MapBattles.conclude())
				return "refused: the Close wasn't taken";
			event.accept("battle", "\"what\":\"close\",\"step\":" + Engine.step());
			return "battle closed";
		case "nextmessage":
			VIEW.inters().messages.hide();
			return "message closed";
		case "sally": {
			String why = Engine.sallyRefusal();
			if (why != null)
				return "refused: " + why;
			Engine.sallyOut();
			return "sallying out";
		}
		case "assault":
			return "now " + Engine.assault() + "; last " + Engine.lastAssault() + "; awaiting terms " + Engine.assaultTaken()
					+ (Engine.assault() != null ? "; " + sosdet.game.GameAssault.fight() : "");
		case "terms": {
			int kind = a[1].equals("vassalage") ? AssaultTerms.VASSALAGE
					: a[1].equals("eliminate") ? AssaultTerms.ELIMINATE : AssaultTerms.SACK;
			int percent = Integer.parseInt(a[2]);
			int[] people = a.length > 3 ? people(a[3]) : AssaultTerms.NO_PEOPLE;
			String why = Engine.assaultTermsRefusal(kind, percent, people);
			if (why != null)
				return "refused: " + why;
			Engine.assaultTerms(kind, percent, people);
			return "terms chosen";
		}
		case "order": {
			int x = Integer.parseInt(a[2]) * C.TILE_SIZE, y = Integer.parseInt(a[3]) * C.TILE_SIZE, n = 0;
			for (Div d : OwnArmy.own().divisions())
				if (d.menNrOf() > 0 && OwnArmy.selectable(d) && (a[1].equals("all") || d.index() == Integer.parseInt(a[1]))) {
					GAME.ARMIES().placer.deploy(d, x, x + 12 * C.TILE_SIZE, y + n * 3 * C.TILE_SIZE, y + n * 3 * C.TILE_SIZE);
					n++;
				}
			return n + " divisions ordered";
		}
		case "besiegenpc": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			Region target = nearestNpc(w);
			if (target == null)
				return "refused: no NPC settlement";
			w.besiege(target);
			return "besieging region " + target.index() + " of " + target.faction().name;
		}
		case "attack": {
			WArmy w = firstArmy();
			if (w == null)
				return "refused: no army";
			WArmy target = nearestOf(other(), w);
			if (target == null)
				return "refused: the other player has no army";
			if (!DIP.WAR().is(FACTIONS.player(), other()))
				return "refused: not at war";
			World.armyIntercept(w, target);
			return "intercepting army " + target.armyIndex();
		}
		case "join":
			return WorldBattles.allyAnswer(true) ? "Join" : "no session";
		case "stayout":
			return WorldBattles.allyAnswer(false) ? "Stay out" : "no session";
		case "fight":
			return WorldBattles.engage() ? "Fight" : "no session";
		case "start":
			return MapBattles.deploy() ? "Start" : "no session";
		case "retreat":
			return MapBattles.retreat() ? "Retreat" : "no session";
		case "view": {
			MpViews views = MpViews.current();
			String why = views == null ? "no session" : views.askRefusal(slot);
			if (why != null)
				return "refused: " + why;
			views.ask(slot);
			return "asked to view " + other().name + "'s city";
		}
		case DebugCommand.PRESS:
		case DebugCommand.PLACE: {
			String why = MpDebugSweep.refusal();
			if (why != null)
				return "refused: " + why;
			DebugCommand c = DebugCommand.parse(a);
			return DebugSweep.name(MpDebugSweep.press(c.panel(), c.key(), c.area(), a[0], null, engine.step(), event))
					+ ": " + c;
		}
		case "debugsweep": {
			if (sweep != null)
				return "refused: a sweep is running";
			String why = MpDebugSweep.refusal();
			if (why != null)
				return "refused: " + why;
			sweep = MpDebugSweep.start(event);
			return "sweeping: " + sweep.describe();
		}
		case "endat": // a driver ends the run early, at the same step on every PC
			endAt = Long.parseLong(a[1]);
			return "the run ends at step " + endAt;
		case "closeview":
			if (MpViews.current() == null)
				return "no session";
			MpViews.current().close(sosdet.View.CLOSED);
			return "closing the view";
		case "look":
			return look(a);
		case "speed":
			if (!host && !Hooks.speedVoteHere()) // a battle's commanders vote (spec §8)
				return "refused: the host sets the speed";
			GAME.SPEED.speedSet(Double.parseDouble(a[1]));
			return "speed set";
		case "press": // a speed button pressed on any PC; a joiner's only asks the host (playtest 2026-11-14)
			GAME.SPEED.speedSet(Double.parseDouble(a[1]));
			return "speed pressed";
		case "muster": { // a player's muster of division I in this city, as the UI gives it (SOS-209)
			Div d = GAME.ARMIES().player().divisions().get(Integer.parseInt(a[1]));
			AiHooks.muster(d, !a[2].equals("0"));
			return "division " + d.index() + " muster " + a[2] + " ordered";
		}
		case "mustered": { // this city's mustered divisions (SOS-209)
			StringBuilder b = new StringBuilder();
			for (Div d : GAME.ARMIES().player().divisions())
				if (d.settings().mustering())
					b.append(d.index()).append(" (men ").append(d.menNrOf()).append(") ");
			return b.length() == 0 ? "none mustered" : "mustered: " + b;
		}
		case "restartcall": // a vote to restart the battle this PC sees: the panel's button, or the battle's own (SOS-231)
			return restartCall(a.length > 1 && a[1].equals("battle"), engine, setup);
		case "restartanswer": { // this PC's answer to the open restart vote: yes, no, or none (SOS-231)
			int vote = setup.restartVotes().heardOpen();
			if (vote == 0)
				return "refused: no restart vote open";
			if (a[1].equals("none"))
				return "vote " + vote + " left unanswered";
			setup.answerRestart(vote, a[1].equals("yes"));
			return "vote " + vote + " answered " + a[1];
		}
		case "restartstate": { // the battle this PC sees, whether it can restart, the open vote (SOS-231)
			long k = engine.battleHere();
			return "battle " + k + (k == sosdet.BattleKey.NONE ? "" : " " + sosdet.BattleKey.of(k) + ", refusal "
					+ engine.restartRefusal(k)) + ", open vote " + setup.restartVotes().heardOpen();
		}
		case "depotmsg": // the depot's message with player traders counted, beside vanilla's (SOS-210)
			return depotMessage(a[1].equals("import"));
		default:
			return "unknown action";
		}
	}

	/**
	 * Test tooling (SOS-231): this PC's player calls a vote to restart the battle they see, with the multiplayer panel's
	 * Restart battle, or with {@code battle} the battle's own Restart, which SOSDET turns into the call.
	 */
	private static String restartCall(boolean own, EnginePlay engine, SetupSession setup) {
		long k = engine.battleHere();
		if (k == sosdet.BattleKey.NONE)
			return "refused: no battle here";
		if (!own) {
			MpRestartVote.call(setup, engine);
			return "restart vote called for battle " + k;
		}
		BattleState b = VIEW.b().state();
		if (b == null)
			return "refused: no battle map on this PC";
		b.reloadBattle();
		return "battle's Restart pressed for battle " + k;
	}

	/**
	 * Test tooling (SOS-210): for goods another player trades with this one, sets this city's price cap to one only
	 * that player meets, opens the depot's window for a shot, and says vanilla's message and the mod's. Goods where the
	 * NPCs alone miss the cap come first.
	 */
	private String depotMessage(boolean importing) {
		String fallback = null;
		for (int i = 0; i < TR.ALL().size(); i++) {
			TRADABLE t = TR.ALL().get(i);
			if (importing ? !t.pb().importing() : t.ps().exporting() != null)
				continue; // this city's depot isn't set to the goods: vanilla's own message stands
			LIST<Faction> all = FACTIONS.active();
			for (int k = 0; k < all.size(); k++) {
				Faction f = all.get(k);
				if (!PlayerDeals.otherPlayer(f) || !PlayerDeals.tradeReaches(f.index()))
					continue;
				int p = MpPlayers.depotPrice(f, t, importing);
				if (p <= 0)
					continue;
				int cap;
				int npc;
				if (importing) {
					npc = FACTIONS.player().trade.pricesBuy.get(t);
					cap = p + 1; // the player sells under it
					if (npc > 0 && npc != Integer.MAX_VALUE && npc <= cap && fallback == null) {
						fallback = t.key();
						continue; // the NPCs meet it too: vanilla is right there
					}
				} else {
					npc = FACTIONS.player().trade.pricesSell.get(t);
					int toll = p - t.ps().priceCapsI.get();
					cap = sosgsgmp.trade.DepotPrice.highestAsked(PlayerDeals.price(f.index(), t.index(), false), toll);
					if (cap <= npc || cap <= 0)
						continue; // no cap the player pays and the NPCs don't
				}
				if (importing) {
					t.pb().priceCapsI.set(cap);
					view.ui.goods.UIGoodsImport im = new view.ui.goods.UIGoodsImport();
					im.res.set(t);
					VIEW.inters().popup.show(im, null);
				} else {
					t.ps().priceCapsI.set(cap);
					view.ui.goods.UIGoodsExport ex = new view.ui.goods.UIGoodsExport(true);
					ex.res.set(t);
					VIEW.inters().popup.show(ex, null);
				}
				return t.key() + " with " + f.name + ": player " + MpPlayers.depotPrice(f, t, importing) + ", npc " + npc + ", cap "
						+ cap + ", trade agreement " + DIP.get(FACTIONS.player(), f).trades + " | vanilla: "
						+ message(importing ? t.pb().problem() : t.ps().problem(), importing ? t.pb().warning() : t.ps().warning())
						+ " | mod: " + message(importing ? MpDepotMessages.importProblem(t) : MpDepotMessages.exportProblem(t),
								importing ? MpDepotMessages.importWarning(t) : MpDepotMessages.exportWarning(t));
			}
		}
		return "no goods where only another player meets a cap" + (fallback == null ? "" : " (NPCs meet it too for " + fallback + ")");
	}

	private static String message(CharSequence problem, CharSequence warning) {
		return problem != null ? "problem: " + problem : warning != null ? "warning: " + warning : "none";
	}

	/** Test tooling: holds every enemy division's morale below zero, so its soldiers desert (vanilla's PlanEscape). */
	private void rout() {
		if (!routing)
			return;
		if (VIEW.b().state() == null) {
			routing = false;
			return;
		}
		if (morale == null)
			morale = moraleOfDivisions();
		for (Div d : GAME.ARMIES().enemy().divisions())
			morale.setD(d, -10);
	}

	// DivFactors.morale is a DataDiv, a DOUBLE_OE<Div>: the cast only names its type
	@SuppressWarnings("unchecked")
	private static DOUBLE_OE<Div> moraleOfDivisions() {
		return (DOUBLE_OE<Div>) field(GAME.ARMIES().factors, "morale");
	}

	/**
	 * The city's camera to what drawing changed in vanilla (SOS-154), for a screenshot: {@code house} the house whose
	 * residents have the most furniture, {@code fence} a fence, wall or edge with floor on both sides, {@code heads} the
	 * death monument; or a tile, {@code look X Y}.
	 */
	private static String look(String[] a) {
		if (a.length == 3)
			return lookAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), "tile");
		String what = a.length > 1 ? a[1] : "";
		int best = -1;
		double bestScore = 0;
		for (int tile = 0; tile < SETT.TAREA; tile++) {
			int tx = tile % SETT.TWIDTH;
			int ty = tile / SETT.TWIDTH;
			double score = lookScore(what, tx, ty, tile);
			if (score > bestScore) {
				bestScore = score;
				best = tile;
			}
		}
		if (best < 0)
			return "nothing to look at for '" + what + "'";
		return lookAt(best % SETT.TWIDTH, best / SETT.TWIDTH, what);
	}

	private static double lookScore(String what, int tx, int ty, int tile) {
		switch (what) {
		case "house": {
			HomeInstance h = SETT.ROOMS().HOME.getter.get(tile);
			if (h == null || h.occupants() == 0 || h.body().x1() != tx || h.body().y1() != ty)
				return 0;
			double am = 0;
			for (int i = 0; i < h.occupants(); i++) {
				Humanoid o = h.occupant(i);
				for (int ri = 0; ri < o.race().home().clas(o).resources().size(); ri++)
					am += STATS.HOME().current(o, ri);
			}
			return am / h.occupants();
		}
		case "fence": {
			if (SETT.ROOMS().map.is(tile) || !SETT.TERRAIN().get(tx, ty).wantsFloorUnderneath(tx, ty))
				return 0;
			int floors = 0;
			for (int di = 0; di < DIR.ORTHO.size(); di++)
				if (SETT.FLOOR().getter.get(tx, ty, DIR.ORTHO.get(di)) != null)
					floors++;
			return floors >= 2 ? floors : 0;
		}
		case "heads": {
			Room r = SETT.ROOMS().map.get(tx, ty);
			return r != null && "MONUMENT_DEATH".equals(r.blueprint().key) ? 1 : 0;
		}
		default:
			return 0;
		}
	}

	private static String lookAt(int tx, int ty, String what) {
		VIEW.s().activate();
		VIEW.s().getWindow().setZoomout(0);
		VIEW.s().getWindow().centerAtTile(tx, ty);
		return "looking at " + what + " " + tx + "," + ty;
	}

	/** What a sally's end changes (SOS-149): this city's invasion, the raid and its state, the raiders, the treasury. */
	private static String raid() {
		StringBuilder b = new StringBuilder("invading ").append(SETT.INVADOR().invading());
		Object current = call(GAME.raiders(), "current");
		Raider raider = (Raider) call(current, "current");
		b.append(", raid ").append(raider == null ? "none" : raider.name).append(" state ").append(field(current, "state"));
		int defeated = 0;
		for (Raider r : GAME.raiders().ALL()) {
			if (r.defeated)
				defeated++;
		}
		b.append(", raiders active ").append(GAME.raiders().active().size()).append(" defeated ").append(defeated);
		b.append(", treasury ").append((long) FACTIONS.player().credits().getD()).append(", messages");
		LIST<?> all = (LIST<?>) field(VIEW.messages(), "all");
		for (int i = Math.max(0, all.size() - 4); i < all.size(); i++)
			b.append(' ').append(all.get(i).getClass().getSimpleName());
		return b.toString();
	}

	/**
	 * The spoils message's Accept ({@code Attack.MVictory2}), with every lot selected: the same calls its button makes,
	 * which a test can't click.
	 */
	private static String victoryAccept() {
		LIST<?> all = (LIST<?>) field(VIEW.messages(), "all");
		for (int i = all.size() - 1; i >= 0; i--) {
			Object m = all.get(i);
			if (!m.getClass().getSimpleName().equals("MVictory2"))
				continue;
			if ((Boolean) field(m, "accepted"))
				return "refused: already answered";
			int[] res = (int[]) field(m, "res");
			StringBuilder b = new StringBuilder("accepted");
			for (TRADABLE r : TR.ALL()) {
				int am = res[r.index()];
				if (am > 0) {
					FACTIONS.player().buyer(r).addReserveAndDeliver(am, TRADE_TYPE.spoils);
					b.append(' ').append(am).append(' ').append(r.key());
				}
			}
			set(m, "accepted", true);
			VIEW.inters().messages.hide();
			return b.toString();
		}
		return "refused: no spoils message";
	}

	private static void set(Object target, String name, Object value) {
		try {
			Field f = target.getClass().getDeclaredField(name);
			f.setAccessible(true);
			f.set(target, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("SOSGSGMP: no " + target.getClass().getSimpleName() + "." + name, e);
		}
	}

	/** A private field's value: test tooling only. */
	private static Object field(Object target, String name) {
		try {
			Field f = target.getClass().getDeclaredField(name);
			f.setAccessible(true);
			return f.get(target);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("SOSGSGMP: no " + target.getClass().getSimpleName() + "." + name, e);
		}
	}

	/** A public method of the engine's patched game classes, which the mod doesn't compile against: test tooling only. */
	private static Object call(Object target, String name) {
		try {
			return target.getClass().getMethod(name).invoke(target);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("SOSGSGMP: no " + target.getClass().getSimpleName() + "." + name + "()", e);
		}
	}

	/** Answers this PC's oldest simulation question yes; false with none. */
	private boolean question() {
		long question = Hooks.stepPromptOldest();
		if (question < 0 || question == answeredQuestion)
			return false;
		answeredQuestion = question;
		if (Hooks.stepPromptShown() == question && VIEW.inters().yesNo.isActivated())
			VIEW.inters().yesNo.deactivate(); // the button hides the dialog as it is clicked; nobody clicks here
		StepPrompts.answer(question, true);
		event.accept("battle", "\"what\":\"question yes\",\"step\":" + Engine.step());
		return true;
	}

	/** The battles on their own (battles=auto): Fight, Start, fight on, Close, and accept the result. */
	private void battles(SetupSession setup) {
		BattleState b = VIEW.b().state();
		if (Engine.viewing() != null) {
			question(); // a watcher only watches, but a question holds its view open
			return;
		}
		if (b != null) {
			if (Engine.battle() != null && Engine.battle().awaiting())
				return;
			if (b.deploying() && !started) {
				started = MapBattles.deploy();
				if (started)
					event.accept("battle", "\"what\":\"start\",\"step\":" + Engine.step());
			}
			if (Hooks.battleConcludeOpen() && !concluded) {
				if (concludeShotAt < 0) // the panel on screen first, for the run's report: a shot once it is drawn
					concludeShotAt = System.currentTimeMillis();
				long open = System.currentTimeMillis() - concludeShotAt;
				if (open < 1500) {
					if (open >= 500 && !concludeShot) {
						CORE.getGraphics().makeScreenShot();
						concludeShot = true;
					}
					return;
				}
				concluded = MapBattles.conclude();
				if (concluded)
					event.accept("battle", "\"what\":\"close\",\"step\":" + Engine.step());
			}
			return;
		}
		started = concluded = false;
		concludeShotAt = -1;
		concludeShot = false;
		if (question())
			return;
		Object open = Hooks.worldPromptHere() ? Hooks.worldPrompt() : null;
		if (open == null) {
			answeredPrompt = null;
			return;
		}
		if (open == answeredPrompt)
			return;
		if (open != shotPrompt) { // the prompt on screen first, for the run's report: a shot once it is drawn (SOS-162)
			shotPrompt = open;
			promptSeenAt = System.currentTimeMillis();
			promptShot = false;
		}
		long shown = System.currentTimeMillis() - promptSeenAt;
		if (shown >= 500 && !promptShot && setup.loading().shown() == null) { // never at a loading window's freeze (SOS-158)
			CORE.getGraphics().makeScreenShot();
			promptShot = true;
			event.accept("battle", "\"what\":\"prompt shot\",\"prompt\":\"" + open.getClass().getName() + "\",\"step\":" + Engine.step());
		}
		if (shown < 1500 || !promptShot && shown < 20_000)
			return;
		answeredPrompt = open;
		String what;
		if (open instanceof WBattleSiege) {
			boolean stormNow = storm;
			storm = false;
			WorldBattles.decide(stormNow ? WorldBattles.AUTO : WorldBattles.WAIT);
			what = stormNow ? "storm" : "siege wait";
		} else if (open instanceof WBattleSpec && fallBack && Hooks.worldPromptSally() >= 0) {
			fallBack = false;
			WorldBattles.decide(WorldBattles.RETREAT);
			what = "fall back";
		} else if (open instanceof WBattleSpec) {
			WorldBattles.engage();
			what = "fight";
		} else if (open instanceof WBattleResult) {
			WBattleResult result = (WBattleResult) open;
			boolean won = Hooks.resultWon(result);
			WorldBattles.accept(won ? result.capturedRaces.clone() : null, won ? result.lostResources.clone() : null, 0); // all of it
			what = won ? "victory accept" : "defeat accept";
		} else {
			return; // a captured settlement's choice: left to its time-out
		}
		event.accept("battle", "\"what\":\"" + what + "\",\"step\":" + Engine.step());
	}

	/** The people by race and fate for the terms: a split of the city's largest race, moved:killed:freed. */
	private static int[] people(String split) {
		int[] in = Engine.assaultPeopleInCity(Engine.assaultTaken().defender);
		int largest = 0;
		for (int r = 0; r < in.length; r++)
			if (in[r] > in[largest])
				largest = r;
		int[] people = new int[in.length * AssaultTerms.FATES];
		String[] counts = split.split(":");
		for (int f = 0; f < counts.length; f++)
			people[largest * AssaultTerms.FATES + f] = Integer.parseInt(counts[f]);
		return people;
	}

	/** The nearest settlement of an NPC faction: a test's way to a battle against NPCs. */
	private static Region nearestNpc(WArmy from) {
		Region best = null;
		long bestD = Long.MAX_VALUE;
		for (Region r : WORLD.REGIONS().active()) {
			if (!(r.faction() instanceof FactionNPC))
				continue;
			long dx = r.cx() - from.ctx(), dy = r.cy() - from.cty();
			if (dx * dx + dy * dy < bestD) {
				bestD = dx * dx + dy * dy;
				best = r;
			}
		}
		return best;
	}

	private WArmy firstArmy() {
		int n = 0;
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w != null && w.faction() == FACTIONS.player() && n++ == armyPick)
				return w;
		}
		return null;
	}

	/**
	 * The tile nearest x, y, by rings, that an army can walk on, that is no settlement's centre and has no other army on
	 * it or next to it, so a teleport starts no battle by itself; null for none.
	 */
	private static int[] passableNear(int x, int y) {
		for (int r = 0; r < 8; r++)
			for (int dy = -r; dy <= r; dy++)
				for (int dx = -r; dx <= r; dx++) {
					if (Math.max(Math.abs(dx), Math.abs(dy)) != r)
						continue;
					int tx = x + dx, ty = y + dy;
					Region reg = WORLD.REGIONS().map.get(tx, ty);
					if (WORLD.PATH().map.is.is(tx, ty) && (reg == null || reg.cx() != tx || reg.cy() != ty) && !armyNear(tx, ty))
						return new int[] { tx, ty };
				}
		return null;
	}

	private static boolean armyNear(int tx, int ty) {
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w != null && Math.abs(w.ctx() - tx) <= 1 && Math.abs(w.cty() - ty) <= 1)
				return true;
		}
		return false;
	}

	/** A tile of the capital's region next to its centre that an army can stand on; -1, -1 for the engine's choice. */
	private static int[] armyTile() {
		Region c = FACTIONS.player().capitolRegion();
		if (c == null || FACTIONS.player().armies().all().size() == 0)
			return new int[] { -1, -1 };
		for (int r = 1; r < 6; r++)
			for (int dy = -r; dy <= r; dy++)
				for (int dx = -r; dx <= r; dx++) {
					int x = c.cx() + dx, y = c.cy() + dy;
					if (WORLD.PATH().map.is.is(x, y) && WORLD.REGIONS().map.get(x, y) == c)
						return new int[] { x, y };
				}
		return new int[] { -1, -1 };
	}

	/** The NPC region nearest {@code f}'s capital that is no faction's capital: what {@code giveregion} gives. */
	private static Region nearestNpcRegion(Faction f) {
		Region best = null;
		long bestD = Long.MAX_VALUE;
		Region c = f.capitolRegion();
		for (Region r : WORLD.REGIONS().active()) {
			if (!(r.faction() instanceof FactionNPC) || r.capitol() || c == null)
				continue;
			long dx = r.cx() - c.cx(), dy = r.cy() - c.cy();
			if (dx * dx + dy * dy < bestD) {
				bestD = dx * dx + dy * dy;
				best = r;
			}
		}
		return best;
	}

	/**
	 * The active NPC faction nearest {@code f}'s capital with no overlord, other than faction {@code skip}: what
	 * {@code givevassal} makes a vassal.
	 */
	private static FactionNPC nearestFreeNpc(Faction f, int skip) {
		FactionNPC best = null;
		long bestD = Long.MAX_VALUE;
		Region c = f.capitolRegion();
		for (int i = 0; i < FACTIONS.MAX(); i++) {
			Faction n = FACTIONS.getByIndex(i);
			if (!(n instanceof FactionNPC) || !n.isActive() || n.capitolRegion() == null || DIP.overlord(n) != null || c == null
					|| i == skip)
				continue;
			long dx = n.capitolRegion().cx() - c.cx(), dy = n.capitolRegion().cy() - c.cy();
			if (dx * dx + dy * dy < bestD) {
				bestD = dx * dx + dy * dy;
				best = (FactionNPC) n;
			}
		}
		return best;
	}

	/** The NPC army with men nearest {@code from} whose faction is at war with this player. */
	private static WArmy nearestNpcEnemy(WArmy from) {
		WArmy best = null;
		long bestD = Long.MAX_VALUE;
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w == null || !(w.faction() instanceof FactionNPC) || AD.men(null).get(w) == 0 || !DIP.WAR().is(FACTIONS.player(), w.faction()))
				continue;
			long dx = w.ctx() - from.ctx(), dy = w.cty() - from.cty();
			if (dx * dx + dy * dy < bestD) {
				bestD = dx * dx + dy * dy;
				best = w;
			}
		}
		return best;
	}

	/** What waits for this PC's player: the prompts, the battle and its panel, a view, an assault's terms. */
	/** Every active region whose centre is within {@code r} tiles of {@code x, y}: its index, name, centres and owner (SOS-190's labels). */
	private static String regions(int x, int y, int r) {
		StringBuilder s = new StringBuilder();
		for (world.map.regions.Region reg : world.WORLD.REGIONS().active()) {
			if (Math.abs(reg.info.cx() - x) > r || Math.abs(reg.info.cy() - y) > r)
				continue;
			s.append(s.length() == 0 ? "" : "; ").append(reg.index()).append(' ').append(reg.info.name()).append(" info ")
					.append(reg.info.cx()).append(',').append(reg.info.cy()).append(" centre ").append(reg.cx()).append(',')
					.append(reg.cy()).append(" owner ").append(reg.faction() == null ? -1 : reg.faction().index())
					.append(reg.capitol() ? " capital" : "");
		}
		return s.length() == 0 ? "none" : s.toString();
	}

	private static String state(EnginePlay engine) {
		BattleState b = VIEW.b().state();
		Object prompt = Hooks.worldPromptHere() ? Hooks.worldPrompt() : null;
		return "prompt " + (prompt == null ? "none" : prompt.getClass().getSimpleName()) + ", sally " + Hooks.worldPromptSally()
				+ ", ally asked " + engine.allyAsked() + ", battle " + (b == null ? "none" : b.deploying() ? "deploying"
						: Hooks.battleConcludeOpen() ? "over" : "running")
				+ ", viewing " + (Engine.viewing() != null) + ", terms " + (Engine.assaultTaken() != null)
				+ ", notice " + VIEW.inters().fullScreen.isActivated() + ", step " + engine.step()
				+ String.format(Locale.ROOT, ", speed %.1f%s", GAME.SPEED.speedTarget(), GAME.SPEED.isPaused() ? " paused" : "")
				+ ", own army " + (b == null ? -1 : sosdet.game.OwnArmy.own().index())
				+ ", table " + (Hooks.commanders() != null && Hooks.commanders().set());
	}

	/**
	 * Each human's relations with the others, their NPC wars and vassals, and their stance with another human's NPC
	 * vassal ({@code npc-Colleagues}: SOS-140, SOS-226), for a test's log.
	 */
	private static String diplo() {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < FACTIONS.MAX(); i++) {
			Faction h = FACTIONS.getByIndex(i);
			if (!(h instanceof game.faction.player.Player) || !h.isActive())
				continue;
			b.append(h.index()).append(' ').append(h.name).append(":");
			for (int j = 0; j < FACTIONS.MAX(); j++) {
				Faction o = FACTIONS.getByIndex(j);
				if (o == h || o == null || !o.isActive())
					continue;
				boolean human = o instanceof game.faction.player.Player;
				String rel = DIP.WAR().is(h, o) ? "war" : DIP.overlord(o) == h ? "vassal" : DIP.overlord(h) == o ? "overlord"
						: human && DIP.get(h, o) != null ? DIP.get(h, o).name.toString()
						: DIP.overlord(o) instanceof game.faction.player.Player ? "npc-" + DIP.get(h, o).name.toString().replace(' ', '-')
						: null;
				if (rel != null)
					b.append(' ').append(o.index()).append('=').append(rel);
			}
			b.append(" regions ").append(h.realm().regions()).append("; ");
		}
		return b.toString();
	}

	/**
	 * This PC's game time, and each vanilla diplomacy message in its list that lowers a stance: "Relations Worsen"
	 * (money asked to keep it) or "Agreement(s) Cancelled", with the NPC that sent it and that NPC's overlord (-1 for
	 * none), as {@code hit <title>@<second> from <npc> overlord <slot>} (SOS-226), for a test's log.
	 */
	private static String dipmess() {
		StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "played %.0f s, year %.0f s, messages",
				game.time.TIME.playedGame(), game.time.TIME.years().bitSeconds()));
		LIST<?> all = (LIST<?>) field(VIEW.messages(), "all");
		b.append(' ').append(all.size());
		for (int i = 0; i < all.size(); i++) {
			Object m = all.get(i);
			String title = String.valueOf(fieldUp(m, "title"));
			if (!title.contains("Relations Worsen") && !title.contains("Cancelled"))
				continue;
			Object intro = fieldUp(m, "intro"); // a diplomacy message's sender; none in a plain text message
			int npc = intro == null ? -1 : (Integer) fieldUp(intro, "fi");
			Faction f = npc < 0 ? null : FACTIONS.getByIndex(npc);
			Faction overlord = f == null ? null : DIP.overlord(f);
			b.append("; hit ").append(title).append('@').append(String.format(Locale.ROOT, "%.0f", (Double) fieldUp(m, "currentSecond")))
					.append(" from ").append(npc).append(" overlord ").append(overlord == null ? -1 : overlord.index());
		}
		return b.toString();
	}

	/** A field declared by the object's class or one of its superclasses, or null with none: test tooling only. */
	private static Object fieldUp(Object target, String name) {
		for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (!f.getName().equals(name))
					continue;
				try {
					f.setAccessible(true);
					return f.get(target);
				} catch (ReflectiveOperationException e) {
					throw new IllegalStateException("SOSGSGMP: no access to " + c.getSimpleName() + "." + name, e);
				}
			}
		}
		return null;
	}

	private static WArmy nearestOf(Faction f, WArmy from) {
		WArmy best = null;
		long bestD = Long.MAX_VALUE;
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w == null || w.faction() != f || AD.men(null).get(w) == 0)
				continue;
			long dx = w.ctx() - from.ctx(), dy = w.cty() - from.cty();
			if (dx * dx + dy * dy < bestD) {
				bestD = dx * dx + dy * dy;
				best = w;
			}
		}
		return best;
	}

	/** A desync hunt: the kept draws go to trace.txt once the step has come, before the desync's hold stops the game. */
	private void traceDue() {
		traceDesync();
		if (traceAt < 0 || Engine.step() < traceAt)
			return;
		try {
			Files.writeString(file.resolveSibling("trace.txt"), Engine.drawTrace(traceAt - 1200, traceAt), StandardCharsets.UTF_8);
		} catch (IOException e) {
			event.accept("trace", "\"failed\":\"" + clean(e.getMessage()) + "\"");
		}
		event.accept("trace", "\"step\":" + Engine.step());
		traceAt = -1;
	}

	/**
	 * A clock-only desync hunt (SOS-222): at each desync this PC finds, the world draws of the steps before it go to
	 * {@code trace-<step>.txt}. The same file from two PCs differs first at the code that drew on one of them only.
	 */
	private void traceDesync() {
		sosdet.hash.Desync d = traceDesyncs ? Engine.desync() : null;
		if (d == null || d.step == tracedDesync)
			return;
		tracedDesync = d.step;
		try {
			Files.writeString(file.resolveSibling("trace-" + d.step + ".txt"), Engine.drawTrace(d.step - TRACE_BEFORE_DESYNC, d.step),
					StandardCharsets.UTF_8);
		} catch (IOException e) {
			event.accept("trace", "\"failed\":\"" + clean(e.getMessage()) + "\"");
		}
		event.accept("trace", "\"desync\":" + d.step + ",\"step\":" + Engine.step());
	}

	/** The NPC armies: how many, and the three nearest this PC's capital. */
	private String npcs() {
		Faction me = FACTIONS.getByIndex(Engine.local());
		int cx = me.capitolRegion() == null ? 0 : me.capitolRegion().cx();
		int cy = me.capitolRegion() == null ? 0 : me.capitolRegion().cy();
		ArrayList<WArmy> found = new ArrayList<>(WORLD.ENTITIES().armies.max());
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w != null && w.faction() instanceof FactionNPC && AD.men(null).get(w) > 0)
				found.add(w);
		}
		StringBuilder b = new StringBuilder().append(found.size()).append(" NPC armies");
		for (int n = 0; n < 3 && found.size() > 0; n++) {
			WArmy near = found.get(0);
			for (WArmy w : found)
				if (Math.abs(w.ctx() - cx) + Math.abs(w.cty() - cy) < Math.abs(near.ctx() - cx) + Math.abs(near.cty() - cy))
					near = w;
			found.remove(near);
			b.append("; ").append(near.faction().name).append(" men ").append(AD.men(null).get(near)).append(" at ").append(near.ctx())
					.append(',').append(near.cty()).append(' ').append(near.state().name(near));
		}
		return b.toString();
	}

	private String status(EnginePlay engine) {
		StringBuilder armies = new StringBuilder();
		for (int i = 0; i < WORLD.ENTITIES().armies.max(); i++) {
			WArmy w = WORLD.ENTITIES().armies.tryGet(i);
			if (w != null && (w.faction() == FACTIONS.player() || w.faction() == other()))
				armies.append(w.faction() == FACTIONS.player() ? "mine " : "theirs ").append(w.armyIndex()).append(" men ")
						.append(AD.men(null).get(w)).append(" at ").append(w.ctx()).append(',').append(w.cty()).append(' ')
						.append(w.state().name(w)).append("; ");
		}
		if (engine.anyBattle())
			armies.append("a battle is running: nothing else happens until it ends; ");
		return String.format(Locale.ROOT, "step %d, credits %d, at war %b, spectating %b, last player %d, my capital besieged %b, theirs %b, armies: %s",
				engine.step(), (long) FACTIONS.player().credits().getD(),
				DIP.WAR().is(FACTIONS.player(), other()), Engine.spectating(), Engine.lastHuman(),
				Engine.besiegedSince(FACTIONS.player().index()) >= 0, Engine.besiegedSince(other().index()) >= 0, armies);
	}
}
