package com.battlemage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.util.Text;

/**
 * The god bonds: when members of your group sworn to the same god are playing together (same world,
 * within {@link #RANGE} tiles of you), that god's bonus covers everyone in the group within range,
 * whatever their own god. Two of them make a Bond; three or more a Pact, which adds a second,
 * stronger bonus. The party box and on-screen crests show which are running.
 */
final class GodBonds
{
	/** Members of one god needed for the first tier (Bond) and the second (Pact). */
	static final int BOND = 2;
	static final int PACT = 3;
	/** How close (tiles) a party member must be to count toward a bond. */
	static final int RANGE = 20;

	private GodBonds()
	{
	}

	/** Who counts toward each god's bond right now, as seen from your screen. */
	static final class Snapshot
	{
		static final Snapshot EMPTY = new Snapshot(Collections.emptyMap(), Collections.emptyMap(),
			Collections.emptyList(), null);

		/** Per god: the group member ids counting (you included when you're sworn to that god). */
		final Map<Faction, List<Long>> members;
		/** Per member id: their shared state flags (yours are not in here). */
		final Map<Long, Integer> states;
		/** Everyone in your group within range (not you), whatever their god: who the bonds cover. */
		final List<Long> nearby;
		final Faction mine;

		Snapshot(Map<Faction, List<Long>> members, Map<Long, Integer> states, List<Long> nearby, Faction mine)
		{
			this.members = members;
			this.states = states;
			this.nearby = nearby;
			this.mine = mine;
		}

		int count(Faction f)
		{
			final List<Long> l = members.get(f);
			return l == null ? 0 : l.size();
		}

		/** 0 none, 1 Bond, 2 Pact. */
		int tier(Faction f)
		{
			final int n = count(f);
			return n >= PACT ? 2 : n >= BOND ? 1 : 0;
		}

		/** Is this god's bonus (1 Bond, 2 Pact) covering your group? Everyone in it gets it. */
		boolean active(Faction f, int tier)
		{
			return tier(f) >= tier;
		}

		List<Long> of(Faction f)
		{
			final List<Long> l = members.get(f);
			return l == null ? Collections.emptyList() : l;
		}

		boolean anyActive()
		{
			for (Faction f : Faction.values())
			{
				if (f.isGod() && tier(f) > 0)
				{
					return true;
				}
			}
			return false;
		}
	}

	/** Works out who counts toward each god's bond. Client thread. */
	static Snapshot compute(Client client, PartySync party, Faction mine, long myId)
	{
		final Player me = client.getLocalPlayer();
		if (me == null || !party.inParty())
		{
			return Snapshot.EMPTY;
		}
		final WorldPoint here = me.getWorldLocation();
		final Map<String, Player> byName = new java.util.HashMap<>();
		for (Player p : client.getPlayers())
		{
			if (p != null && p != me && p.getName() != null)
			{
				byName.put(Text.standardize(p.getName()), p);
			}
		}
		final Map<Faction, List<Long>> members = new EnumMap<>(Faction.class);
		final Map<Long, Integer> states = new java.util.HashMap<>();
		final List<Long> nearby = new ArrayList<>();
		if (mine != null && mine.isGod())
		{
			members.computeIfAbsent(mine, k -> new ArrayList<>()).add(myId);
		}
		for (PartySync.Mate m : party.mates())
		{
			if (!m.loggedIn || m.name == null)
			{
				continue;
			}
			final Player p = byName.get(Text.standardize(m.name));
			if (p == null || here == null || p.getWorldLocation() == null
				|| p.getWorldLocation().getPlane() != here.getPlane()
				|| p.getWorldLocation().distanceTo2D(here) > RANGE)
			{
				continue;
			}
			nearby.add(m.memberId);
			states.put(m.memberId, m.state);
			if (m.faction != null && m.faction.isGod())
			{
				members.computeIfAbsent(m.faction, k -> new ArrayList<>()).add(m.memberId);
			}
		}
		for (List<Long> l : members.values())
		{
			Collections.sort(l);
		}
		return new Snapshot(members, states, nearby, mine);
	}

	/** Each god's bonuses: name and what it does, for the Bond (index 0) and the Pact (index 1). */
	static String[][] bonuses(Faction f)
	{
		switch (f)
		{
			case SARADOMIN:
				return new String[][]{
					{"Shield of Faith", "your first Depletion every 15 seconds is prevented"},
					{"Sanctuary", "when someone in the group is Depleted, everyone else's next spell can't deplete them"}};
			case GUTHIX:
				return new String[][]{
					{"Equilibrium", "every 10 seconds your PKP drifts 5% toward the middle"},
					{"Equal Arms", "a magic, ranged and melee attack in a row (any order) freezes PKP for your next 2 attacks (15 second cooldown)"}};
			case ZAMORAK:
				return new String[][]{
					{"Bloodlust", "overload and depletion prevention have a 25% chance not to use a charge"},
					{"Chain Fury", "when someone in the group overloads, everyone else loses 25 PKP (never depleting; 10 second cooldown)"}};
			case ZAROS:
				return new String[][]{
					{"Ancient Accord", "when everyone has cast within 4 seconds, PKP freezes for 4 seconds (12 second cooldown)"},
					{"Empty Lord's Will", "ranged attacks have a 25% chance to gain no PKP, and Ancient Magicks cost 25% less"}};
			default:
				return new String[0][];
		}
	}

	/** The same, in RuneLite's on-screen tooltip format. */
	static String overlayTooltip(Faction f, Snapshot s)
	{
		final int n = s.count(f);
		final int tier = s.tier(f);
		final String[][] b = bonuses(f);
		final StringBuilder sb = new StringBuilder(f.getDisplayName()).append(" - ").append(n).append(" nearby")
			.append(tier == 2 ? " (Pact)" : tier == 1 ? " (Bond)" : "");
		for (int i = 0; i < b.length; i++)
		{
			final boolean on = tier > i;
			sb.append("</br>").append(on ? "<col=7cfc7c>" : "<col=9a9a9a>").append(b[i][0]).append("</col>: ")
				.append(b[i][1]);
		}
		sb.append("</br><col=9a9a9a>Covers everyone in your group within ").append(RANGE).append(" tiles.</col>");
		return sb.toString();
	}

	/** For the faction choice: what this god brings a group, in RuneLite's tooltip format. */
	static String choiceTooltip(Faction f)
	{
		final String[][] b = bonuses(f);
		if (b.length == 0)
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder("<col=ffcc66>").append(f.getDisplayName())
			.append(" in a group</col>");
		sb.append("</br><col=7cfc7c>Bond</col> (" + BOND + " of " + f.getDisplayName() + " in your group): ")
			.append(b[0][0]).append(" - ").append(b[0][1]);
		sb.append("</br><col=7cfc7c>Pact</col> (" + PACT + "+): ").append(b[1][0]).append(" - ").append(b[1][1]);
		sb.append("</br><col=9a9a9a>Covers everyone in the group within ").append(RANGE).append(" tiles, whatever their god.</col>");
		return sb.toString();
	}

	/** A tooltip (HTML) for one god's bond as it stands. */
	static String tooltip(Faction f, Snapshot s)
	{
		final int n = s.count(f);
		final int tier = s.tier(f);
		final String[][] b = bonuses(f);
		final StringBuilder sb = new StringBuilder("<html><b>").append(f.getDisplayName()).append("</b> - ");
		sb.append(n == 0 ? "nobody nearby" : n + " nearby");
		sb.append(tier == 2 ? " (Pact)" : tier == 1 ? " (Bond)" : "");
		for (int i = 0; i < b.length; i++)
		{
			final boolean on = tier > i;
			sb.append("<br>").append(on ? "<font color='#7CFC7C'>" : "<font color='#9a9a9a'>")
				.append(i == 0 ? "Bond (" + BOND + "): " : "Pact (" + PACT + "+): ")
				.append(b[i][0]).append("</font> - ").append(b[i][1]);
		}
		sb.append("<br><i>Covers everyone in your group within ").append(RANGE).append(" tiles.</i>");
		return sb.append("</html>").toString();
	}
}
