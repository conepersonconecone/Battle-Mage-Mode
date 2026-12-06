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
import java.util.HashMap;

/**
 * The god bonds: when members of your group sworn to the same god are playing together (same world,
 * within {@link #RANGE} tiles of you), that god's bonus covers everyone in the group within range,
 * whatever their own god. One of them makes a Pact; two or more a Bond, which adds a second,
 * stronger bonus. Saradomin gives both from one follower, unless a Zamorakian is within
 * {@link #ZAMORAK_BLOCK} tiles of a Saradominist: then only the Bond. The party box and on-screen crests show which are running.
 */
final class GodBonds
{
	/** Members of one god needed for the first tier (Bond) and the second (Pact). */
	static final int BOND = 1;
	static final int PACT = 2;
	/** How close (tiles) a party member must be to count toward a bond. */
	static final int RANGE = 20;
	/** A Zamorakian this close (tiles) to a Saradominist holds back Saradomin's Pact. */
	static final int ZAMORAK_BLOCK = 10;

	private GodBonds()
	{
	}

	/** Who counts toward each god's bond right now, as seen from your screen. */
	static final class Snapshot
	{
		static final Snapshot EMPTY = new Snapshot(Collections.emptyMap(), Collections.emptyMap(),
			Collections.emptyList(), null, Collections.emptyMap(), false);

		/** Per god: the group member ids counting (you included when you're sworn to that god). */
		final Map<Faction, List<Long>> members;
		/** Per member id: their shared state flags (yours are not in here). */
		final Map<Long, Integer> states;
		/** Everyone in your group within range (not you), whatever their god: who the bonds cover. */
		final List<Long> nearby;
		final Faction mine;
		/** Where each counted member (you included) stands. */
		final Map<Long, WorldPoint> where;
		/** In a party at all? Saradomin's one-follower Pact needs one. */
		final boolean inParty;

		Snapshot(Map<Faction, List<Long>> members, Map<Long, Integer> states, List<Long> nearby, Faction mine,
			Map<Long, WorldPoint> where, boolean inParty)
		{
			this.inParty = inParty;
			this.members = members;
			this.states = states;
			this.nearby = nearby;
			this.mine = mine;
			this.where = where;
		}

		/** Is any Zamorakian within {@link #ZAMORAK_BLOCK} tiles of any Saradominist? */
		boolean zamorakBlocksSaradomin()
		{
			for (long z : of(Faction.ZAMORAK))
			{
				final WorldPoint zp = where.get(z);
				for (long s : of(Faction.SARADOMIN))
				{
					final WorldPoint sp = where.get(s);
					if (zp != null && sp != null && zp.getPlane() == sp.getPlane()
						&& zp.distanceTo2D(sp) <= ZAMORAK_BLOCK)
					{
						return true;
					}
				}
			}
			return false;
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
			if (f == Faction.SARADOMIN && n >= BOND)
			{
				// Saradomin's light gives the whole Pact from one follower - unless Zamorak stands nearby
				return zamorakBlocksSaradomin() ? 1 : 2;
			}
			if (f == Faction.ZAMORAK && n >= PACT && zamorakBlocksSaradomin())
			{
				// Saradomin's light, that close, smothers Chain Fury; Bloodlust burns on
				return 1;
			}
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
		if (me == null)
		{
			return Snapshot.EMPTY;
		}
		// playing alone (no party): your own god's Bond still applies to you
		final WorldPoint here = me.getWorldLocation();
		final Map<String, Player> byName = new HashMap<>();
		for (Player p : client.getPlayers())
		{
			if (p != null && p != me && p.getName() != null)
			{
				byName.put(Text.standardize(p.getName()), p);
			}
		}
		final Map<Faction, List<Long>> members = new EnumMap<>(Faction.class);
		final Map<Long, Integer> states = new HashMap<>();
		final List<Long> nearby = new ArrayList<>();
		final Map<Long, WorldPoint> where = new HashMap<>();
		if (mine != null && mine.isGod())
		{
			members.computeIfAbsent(mine, k -> new ArrayList<>()).add(myId);
			if (here != null)
			{
				where.put(myId, here);
			}
		}
		for (PartySync.Mate m : party.inParty() ? party.mates() : Collections.<PartySync.Mate>emptyList())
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
			where.put(m.memberId, p.getWorldLocation());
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
		return new Snapshot(members, states, nearby, mine, where, party.inParty());
	}

	/** Each god's bonuses: name and what it does, for the Bond (index 0) and the Pact (index 1). */
	static String[][] bonuses(Faction f)
	{
		switch (f)
		{
			case SARADOMIN:
				return new String[][]{
					{"Shield of Faith", Txt.t("q51")},
					{"Sanctuary", Txt.t("q52")}};
			case GUTHIX:
				return new String[][]{
					{"Equilibrium", Txt.t("q53")},
					{"Equal Arms", Txt.t("q54")}};
			case ZAMORAK:
				return new String[][]{
					{"Bloodlust", Txt.t("q55")},
					{"Chain Fury", Txt.t("q56")}};
			case ZAROS:
				return new String[][]{
					{"Ancient Accord", Txt.t("q57")},
					{"Empty Lord's Will", Txt.t("q58")}};
			default:
				return new String[0][];
		}
	}

	/** For the faction choice: what this god brings a group, in RuneLite's tooltip format. */
	static String choiceTooltip(Faction f)
	{
		final String[][] b = bonuses(f);
		if (b.length == 0)
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder("<col=ffcc66>").append(f.getDisplayName()).append("</col>");
		sb.append(Txt.t("q59")).append(b[0][0]).append(" - ").append(noDistances(b[0][1]));
		sb.append("</br><col=7cfc7c>Bond</col>").append(f == Faction.SARADOMIN ? "" : " (" + PACT + "+ in party)").append(": ").append(b[1][0]).append(" - ").append(noDistances(b[1][1]));
		if (f == Faction.SARADOMIN)
		{
			sb.append(Txt.t("q5a"));
		}
		return sb.toString();
	}

	/** A bond's description without its tile distances (the faction choice keeps those to be found out in play). */
	private static String noDistances(String text)
	{
		return text
			.replace(Txt.t("q5b"), "")
			.replace(Txt.t("q5c"), "");
	}

	/** A tooltip (HTML) for one god's bond as it stands. */
	static String tooltip(Faction f, Snapshot s)
	{
		final int n = s.count(f);
		final int tier = s.tier(f);
		final String[][] b = bonuses(f);
		final StringBuilder sb = new StringBuilder("<html><b>").append(f.getDisplayName()).append("</b> - ");
		sb.append(n == 0 ? "nobody nearby" : n + " nearby");
		sb.append(tier == 2 ? " (Bond)" : tier == 1 ? " (Pact)" : "");
		for (int i = 0; i < b.length; i++)
		{
			final boolean on = tier > i;
			sb.append("<br>").append(on ? Txt.t("q5d") : Txt.t("q5e"))
				.append(i == 0 ? "Pact (" + BOND + "): " : "Bond (" + PACT + "+): ")
				.append(b[i][0]).append("</font> - ").append(b[i][1]);
		}
		if (f == Faction.SARADOMIN)
		{
			sb.append(Txt.t("q5f"));
		}
		sb.append(Txt.t("q5g")).append(RANGE).append(" tiles.</i>");
		return sb.append("</html>").toString();
	}
}
