package com.battlemage;

import com.battlemage.ChatDialogue.Line;
import com.battlemage.ChatDialogue.Mood;
import com.battlemage.ChatDialogue.Option;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.widgets.Widget;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.util.Text;
import java.util.function.Consumer;

/**
 * The Wise Old Man of Draynor Village, keeper of the oath.
 *
 * <ul>
 *   <li><b>The ritual.</b> With no god sworn, ringing the Cowbell amulet (charged or not, carried or
 *       worn) from exactly two tiles directly south of him starts his introduction. Ring three
 *       times from one tile or three tiles south and he tells you which way to step instead. It ends in a
 *       choice: <i>Begin Battle-Mage Mode</i> opens the faction pop-up, <i>Reject</i> gets a telling
 *       off. This is the only way to the faction pop-up.</li>
 *   <li><b>Change of heart.</b> Ringing from the same spot while sworn asks whether to denounce;
 *       yes plays a short denouncing between him and the player, then leaves the faction.</li>
 *   <li><b>BMM.</b> Once a god is sworn he gains a <i>BMM</i> right-click option, which opens a
 *       question-and-answer conversation explaining the mode. Sworn to a god, it also offers the
 *       PKP system without one: after a warning and a yes, he denounces the player's god and then
 *       casts Vengeance Other on them, leaving them faction-less.</li>
 * </ul>
 *
 * <p>The ring itself is left alone - the game still plays it - the conversation simply starts
 * alongside it. Registered on the event bus by {@link BattleMagePlugin} for as long as the plugin
 * runs.
 */
@Singleton
public class WiseOldMan
{
	static final String NAME = "Wise Old Man";

	/** The Cowbell amulet: uncharged, charged, and the bank placeholder (harmless to include). */
	private static final int[] COWBELL_IDS = {33103, 33104, 33105};
	private static final String COWBELL_NAME = "cowbell amulet";

	static boolean isCowbellId(int itemId)
	{
		for (int id : COWBELL_IDS)
		{
			if (id == itemId)
			{
				return true;
			}
		}
		return false;
	}
	private static final String RING = "Ring";
	private static final String BMM = "BMM";
	/** The player must stand this many tiles directly south of him. */
	private static final int TILES_SOUTH = 2;
	/** Rings from a tile too close or too far that it takes before he points out the mistake. */
	private static final int MISPLACED_RINGS = 3;

	private final Client client;
	private final ChatDialogue dialogue;
	private final Oath oath;
	private final Rules rules;

	/** Rings so far from one tile too close or too far; reset once he says something. */
	private int misplacedRings;

	/** Opens the faction pop-up. Set by the plugin. */
	private Runnable onBegin = () ->
	{
	};
	/** Plays the denouncing between him and the player, then denounces. Set by the plugin. */
	private Consumer<NPC> onDenounce = npc ->
	{
	};

	/** Denounces the player's god, then makes them faction-less. Set by the plugin. */
	private Consumer<NPC> onFactionless = npc ->
	{
	};

	@Inject
	WiseOldMan(Client client, ChatDialogue dialogue, Oath oath, Rules rules, CombatGate gate)
	{
		this.client = client;
		this.dialogue = dialogue;
		this.oath = oath;
		this.rules = rules;
		this.gate = gate;
	}

	private final CombatGate gate;

	void setOnBegin(Runnable onBegin)
	{
		this.onBegin = onBegin == null ? () ->
		{
		} : onBegin;
	}

	void setOnDenounce(Consumer<NPC> onDenounce)
	{
		this.onDenounce = onDenounce == null ? npc ->
		{
		} : onDenounce;
	}

	void setOnFactionless(Consumer<NPC> onFactionless)
	{
		this.onFactionless = onFactionless == null ? npc ->
		{
		} : onFactionless;
	}

	// ------------------------------------------------------------------ the ritual

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		MenuEntry entry = event.getMenuEntry();
		if (!isRingingCowbell(entry))
		{
			return;
		}
		if (oath.isSworn())
		{
			// Already sworn: ringing from the same spot asks whether you've had a change of heart.
			Player sworn = client.getLocalPlayer();
			NPC man = sworn == null ? null : wiseOldManNorthOf(sworn.getWorldLocation(), TILES_SOUTH);
			if (man != null)
			{
				changeOfHeart(man);
			}
			return;
		}
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return;
		}
		WorldPoint at = me.getWorldLocation();
		NPC man = wiseOldManNorthOf(at, TILES_SOUTH);
		if (man != null)
		{
			misplacedRings = 0;
			if (gate.tooHighToStart())
			{
				turnAway(man.getId());
				return;
			}
			introduce(man.getId());
			return;
		}
		// Close, but not quite: one tile or three tiles south of him. On the third such ring he
		// tells the player which way to step.
		NPC tooClose = wiseOldManNorthOf(at, TILES_SOUTH - 1);
		NPC tooFar = tooClose == null ? wiseOldManNorthOf(at, TILES_SOUTH + 1) : null;
		if (tooClose == null && tooFar == null)
		{
			return;
		}
		if (++misplacedRings < MISPLACED_RINGS)
		{
			return;
		}
		misplacedRings = 0;
		if (tooClose != null)
		{
			dialogue.play(tooClose.getId(), NAME, Line.npc(Mood.LAUGH,
				Txt.t("q7d")), null);
		}
		else
		{
			dialogue.play(tooFar.getId(), NAME, Line.npc(Mood.LAUGH,
				Txt.t("q7e")), null);
		}
	}

	/** True for a click on the Cowbell amulet's Ring option, carried or worn. */
	static boolean isRingingCowbell(MenuEntry entry)
	{
		String option = entry.getOption();
		if (option == null || !RING.equalsIgnoreCase(Text.removeTags(option).trim()))
		{
			return false;
		}
		int itemId = entry.getItemId();
		if (itemId <= 0)
		{
			Widget w = entry.getWidget();
			if (w != null)
			{
				itemId = w.getItemId();
			}
		}
		for (int id : COWBELL_IDS)
		{
			if (id == itemId)
			{
				return true;
			}
		}
		// Worn items don't always carry their id on the menu entry; the name always comes along.
		String target = entry.getTarget();
		return target != null && Text.removeTags(target).toLowerCase(Locale.ROOT).contains(COWBELL_NAME);
	}

	/** The Wise Old Man, if he stands exactly this many tiles directly north of {@code at}; otherwise null. */
	private NPC wiseOldManNorthOf(WorldPoint at, int tiles)
	{
		for (NPC npc : client.getNpcs())
		{
			if (npc == null || !NAME.equalsIgnoreCase(npc.getName()))
			{
				continue;
			}
			WorldPoint him = npc.getWorldLocation();
			if (him.getPlane() == at.getPlane() && him.getX() == at.getX()
				&& him.getY() - at.getY() == tiles)
			{
				return npc;
			}
		}
		return null;
	}

	private void introduce(int npcId)
	{
		dialogue.play(npcId, NAME, Arrays.asList(
			Line.npc(Mood.HAPPY, Txt.t("q7f")),
			Line.npc(Mood.NEUTRAL, Txt.t("q7g")),
			Line.npc(Mood.NEUTRAL, Txt.t("q7h")),
			Line.npc(Mood.LAUGH, Txt.t("q7i")),
			Line.player(Mood.CONFUSED, "...Tithes?")
		), () -> dialogue.menu("Select an Option", Arrays.asList(
			new Option(Txt.t("q7j"), () ->
			{
				dialogue.close();
				onBegin.run();
			}),
			new Option("Reject", () -> dialogue.play(npcId, NAME,
				Line.npc(Mood.ANGRY, Txt.t("q7k")), null))
		)));
	}

	/** Too high a combat level to begin for the first time: he doesn't think it's you. */
	private void turnAway(int npcId)
	{
		// his line, then the reason as a plain message in the chatbox (no chat head)
		dialogue.play(npcId, NAME, Arrays.asList(
			Line.npc(Mood.CONFUSED,
				Txt.t("q7l")),
			Line.message(CombatGate.START_NOTICE)
		), null);
	}

	/** Faction-less and ringing in front of him: he offers a god again (until the combat lock). */
	private void factionlessReturn(NPC man)
	{
		final int npcId = man.getId();
		dialogue.play(npcId, NAME, Line.npc(Mood.QUESTION, Txt.t("q7m")),
			() -> dialogue.menu("Select an Option", Arrays.asList(
				new Option("Choose a god", () ->
				{
					if (gate.denounceLocked())
					{
						tooLateToLeave(npcId);
						return;
					}
					dialogue.close();
					onBegin.run();
				}),
				new Option("Nevermind", () -> dialogue.play(npcId, NAME,
					Line.npc(Mood.HAPPY, Txt.t("q7n")), null))
			)));
	}

	/** Past the denounce lock: there is no leaving your faction now. */
	private void tooLateToLeave(int npcId)
	{
		// his line, then the reason as a plain message in the chatbox (no chat head)
		dialogue.play(npcId, NAME, Arrays.asList(
			Line.npc(Mood.LAUGH, Txt.t("q7o")),
			Line.message(CombatGate.CHANGE_NOTICE)
		), null);
	}

	/** Sworn and ringing in front of him: he offers to release the player from their oath. */
	private void changeOfHeart(NPC man)
	{
		final int npcId = man.getId();
		if (oath.getFaction() == Faction.FACTIONLESS)
		{
			factionlessReturn(man);
			return;
		}
		dialogue.play(npcId, NAME, Line.npc(Mood.CONFUSED, Txt.t("q7p")),
			() -> dialogue.menu("Select an Option", Arrays.asList(
				new Option("Denounce faction", () ->
				{
					// past the combat lock there is no leaving
					if (gate.denounceLocked())
					{
						tooLateToLeave(npcId);
						return;
					}
					if (gate.inCombat())
					{
						dialogue.play(npcId, NAME, Arrays.asList(
							Line.npc(Mood.ANGRY, Txt.t("q7q")),
							Line.message(CombatGate.IN_COMBAT_NOTICE)), null);
						return;
					}
					dialogue.close();
					onDenounce.accept(man);
				}),
				new Option("Nevermind", () -> dialogue.play(npcId, NAME,
					Line.npc(Mood.HAPPY, Txt.t("q7n")), null))
			)));
	}

	// ------------------------------------------------------------------ BMM

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (!oath.isSworn() || !"Talk-to".equalsIgnoreCase(event.getOption()))
		{
			return;
		}
		NPC npc = event.getMenuEntry().getNpc();
		if (npc == null || !NAME.equalsIgnoreCase(npc.getName()))
		{
			return;
		}
		final int npcId = npc.getId();
		// Just under Talk-to, so his normal left-click is untouched.
		client.getMenu().createMenuEntry(-2)
			.setOption(BMM)
			.setTarget(event.getTarget())
			.setIdentifier(event.getIdentifier())
			.setType(MenuAction.RUNELITE)
			.onClick(e -> ask(npc));
	}

	/** The NPC the current conversation is with, for the ceremony at the end of the faction-less offer. */
	private NPC talkingTo;

	private void ask(NPC npc)
	{
		talkingTo = npc;
		int npcId = npc.getId();
		dialogue.play(npcId, NAME, Line.npc(Mood.QUESTION, Txt.t("q7r")), () -> questions(npcId, 0));
	}

	/** The questions, two pages of them; each answer comes back to the page it was asked from. */
	private void questions(int npcId, int page)
	{
		Runnable here = () -> questions(npcId, page);
		Faction f = oath.getFaction();
		boolean god = f != null && f.isGod();
		List<Option> options = page == 2
			? Arrays.asList(
				new Option(Txt.t("q7s"), () -> answer(npcId, ideas(), here)),
				new Option(Txt.t("q7t"), dialogue::close))
			: page == 1 && god
			? Arrays.asList(
				new Option(Txt.t("q7u"), () -> answer(npcId, blocking(), here)),
				new Option(Txt.t("q7v"), () -> answer(npcId, specsAndFood(), here)),
				new Option(Txt.t("q7w"), () -> answer(npcId, changeGod(), here)),
				new Option("More questions...", () -> questions(npcId, 2)))
			: page == 0
			? Arrays.asList(
				new Option("What is PKP?", () -> answer(npcId, whatIsPkp(), here)),
				new Option(Txt.t("q7x"), () -> answer(npcId, earnAndSpend(), here)),
				new Option(Txt.t("q7y"), () -> answer(npcId, overdoIt(), here)),
				new Option(Txt.t("q7z"), () -> answer(npcId, gear(), here)),
				new Option("More questions...", () -> questions(npcId, 1)))
			: Arrays.asList(
				new Option(Txt.t("q7u"), () -> answer(npcId, blocking(), here)),
				new Option(Txt.t("q7v"), () -> answer(npcId, specsAndFood(), here)),
				new Option(Txt.t("q7w"), () -> answer(npcId, changeGod(), here)),
				new Option(Txt.t("q7t"), dialogue::close),
				new Option(Txt.t("q7s"), () -> answer(npcId, ideas(), here)));
		dialogue.menu("Select an Option", options);
	}

	private void answer(int npcId, List<Line> lines, Runnable then)
	{
		dialogue.play(npcId, NAME, lines, then);
	}

	// The answers. Numbers come from the god currently sworn, so they are always that god's rules.

	private List<Line> whatIsPkp()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, "What is PKP?"),
			Line.npc(Mood.NEUTRAL, Txt.t("q80")),
			Line.npc(Mood.NEUTRAL, "Your bar holds " + rules.maxPkp() + Txt.t("q81")),
			Line.npc(Mood.HAPPY, Txt.t("q82")));
	}

	private List<Line> earnAndSpend()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7x")),
			Line.npc(Mood.NEUTRAL, Txt.t("q83") + rules.combatSpellCost() + Txt.t("q84")
				+ rules.curseSpellCost() + Txt.t("q85")),
			Line.npc(Mood.NEUTRAL, Txt.t("q86") + rules.meleeRestore()
				+ Txt.t("q87")),
			Line.npc(Mood.NEUTRAL, Txt.t("q88")
				+ (rules.sitDoublesRegen() ? Txt.t("q89") : "")),
			Line.npc(Mood.HAPPY, Txt.t("q8a")));
	}

	private List<Line> overdoIt()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7y")),
			Line.npc(Mood.SHOCKED, Txt.t("q8b")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8c")),
			Line.npc(Mood.ANGRY, Txt.t("q8d")),
			Line.npc(Mood.SHOCKED, Txt.t("q8e")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8f")));
	}

	private List<Line> gear()
	{
		if (oath.getFaction() == Faction.FACTIONLESS)
		{
			return Arrays.asList(
				Line.player(Mood.QUESTION, Txt.t("q7z")),
				Line.npc(Mood.NEUTRAL, Txt.t("q8g")),
				Line.npc(Mood.NEUTRAL, Txt.t("q8h")));
		}
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7z")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8i") + rules.magicAttackMinimum()
				+ Txt.t("q8j") + (rules.magicAttackThreshold() + 1) + "."),
			Line.npc(Mood.NEUTRAL, Txt.t("q8k")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8l")),
			Line.npc(Mood.HAPPY, Txt.t("q8m")));
	}

	private List<Line> blocking()
	{
		int block = rules.blockRestore();
		int swing = rules.blockSwing();
		String plain = swing > 0 && block == 0 ? "gains or loses " + swing + " PKP, at random"
			: block > 0 ? "restores " + block + " PKP"
			: block < 0 ? "costs you " + (-block) + " PKP"
			: Txt.t("q8n");
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7u")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8o")),
			Line.npc(Mood.NEUTRAL, (oath.getFaction() == Faction.FACTIONLESS ? "Without a god" : "Under your god")
				+ Txt.t("q8p") + plain + "."),
			Line.npc(Mood.HAPPY, Txt.t("q8q")));
	}

	private List<Line> specsAndFood()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7v")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8r")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8s")),
			Line.npc(Mood.SHOCKED, Txt.t("q8t")),
			Line.npc(Mood.HAPPY, Txt.t("q8u")));
	}

	private List<Line> changeGod()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7w")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8v")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8w")));
	}

	private List<Line> ideas()
	{
		return Arrays.asList(
			Line.player(Mood.QUESTION, Txt.t("q7s")),
			Line.npc(Mood.HAPPY, Txt.t("q8x")),
			Line.npc(Mood.NEUTRAL, Txt.t("q8y")),
			Line.npc(Mood.LAUGH, Txt.t("q8z")));
	}
}
