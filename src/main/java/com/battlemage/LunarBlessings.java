package com.battlemage;

import java.util.function.BiConsumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.GraphicChanged;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.StatChanged;
import net.runelite.api.gameval.SpotanimID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.party.PartyMember;
import net.runelite.client.party.PartyService;
import net.runelite.client.util.Text;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import net.runelite.api.coords.WorldPoint;

/**
 * Lunar support spells between party members:
 * <ul>
 * <li>Heal Other on a teammate: their overload and depletion are cleared, their PKP goes to 0, and
 * they can't be depleted for their next 2 attacks.</li>
 * <li>Vengeance Other on a teammate: they can't overload for their next 2 attacks.</li>
 * </ul>
 *
 * <p>The caster's client confirms the cast went off (the spell's effect appears on the target, or the
 * caster gains Magic experience) before telling the party; the target's own client applies it.
 * Client thread.
 */
@Singleton
class LunarBlessings
{
	/** Ticks after the click to see the cast land. */
	private static final int CONFIRM_TICKS = 8;

	private final Client client;
	private final ClientThread clientThread;
	private final PartyService party;

	/** Applies a blessing to you: (kind, caster's name). Set by the plugin, which owns the PKP. */
	private volatile BiConsumer<Integer, String> onBlessed = (k, n) -> { };

	/** A cast clicked and not yet confirmed. */
	private int pendingKind;
	private String pendingTarget;
	private int pendingUntilTick;
	private int magicXp = -1;

	/**
	 * A teammate says they cast on you. It only counts once the spell's effect is seen on you: a
	 * message alone (from a tampered client) does nothing. Held this long waiting for the effect (ms).
	 */
	private static final long INCOMING_WAIT_MS = 3_000L;
	private int incomingKind;
	private String incomingFrom;
	private long incomingUntilMs;
	/** When the Heal Other / Vengeance Other effect last appeared on you (ms). */
	private long healSeenMs;
	private long vengSeenMs;

	/**
	 * Snowy knight mix: in a multi-combat area it also heals up to three players within 2 tiles of the
	 * drinker. A teammate's word that they drank one only counts if they are a follower of Saradomin
	 * (asked of the plugin), they stand within 2 tiles of you, you are in a multi-combat area, and your
	 * own Hitpoints were seen to rise just before or after.
	 */
	private static final int MIX_REACH = 2;
	private LongPredicate mixFromSaradomin = id -> false;
	private Predicate<Player> wearsBearhead = p -> false;
	private LongConsumer onFury = id -> { };
	/** When each member's last Chain Fury word was taken, so a spammed message counts once a while. */
	private final Map<Long, Long> furyHeardMs = new HashMap<>();
	private static final long FURY_MIN_GAP_MS = 5_000L;
	private long mixFromId;
	private String mixFrom;
	private long mixUntilMs;
	private long hpGainMs;
	private int lastHp = -1;

	@Inject
	LunarBlessings(Client client, ClientThread clientThread, PartyService party)
	{
		this.client = client;
		this.clientThread = clientThread;
		this.party = party;
	}

	void setOnBlessed(BiConsumer<Integer, String> r)
	{
		onBlessed = r == null ? (k, n) -> { } : r;
	}

	/** Is this party member a follower of Saradomin in your group? Set by the plugin. */
	void setMixFromSaradomin(LongPredicate p)
	{
		mixFromSaradomin = p == null ? id -> false : p;
	}

	/** A teammate's Chain Fury went off (their member id). Set by the plugin. */
	void setOnFury(LongConsumer c)
	{
		onFury = c == null ? id -> { } : c;
	}

	/** Your Chain Fury went off: tells the party. */
	void sendFury()
	{
		if (party.isInParty() && party.getLocalMember() != null)
		{
			party.send(new BattleMagePartyBlessing(BattleMagePartyBlessing.FURY, 0L));
		}
	}

	/** Is this player wearing the Bearhead? Set by the plugin. */
	void setWearsBearhead(Predicate<Player> p)
	{
		wearsBearhead = p == null ? x -> false : p;
	}

	/** You (a follower of Saradomin) drank a Snowy knight mix: tells the party. */
	void sendMix()
	{
		if (party.isInParty() && party.getLocalMember() != null)
		{
			party.send(new BattleMagePartyBlessing(BattleMagePartyBlessing.MIX, 0L));
		}
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked e)
	{
		if (e.getMenuAction() != MenuAction.WIDGET_TARGET_ON_PLAYER || !party.isInParty())
		{
			return;
		}
		final String target = Text.removeTags(e.getMenuTarget());
		final int kind = target.startsWith("Heal Other") ? BattleMagePartyBlessing.HEAL
			: target.startsWith("Vengeance Other") ? BattleMagePartyBlessing.VENGEANCE : 0;
		final Player p = e.getMenuEntry().getPlayer();
		if (kind == 0 || p == null || p.getName() == null || memberId(p.getName()) < 0)
		{
			return;
		}
		pendingKind = kind;
		pendingTarget = p.getName();
		pendingUntilTick = client.getTickCount() + CONFIRM_TICKS;
		magicXp = client.getSkillExperience(Skill.MAGIC);
	}

	/** The spell's effect appeared on the target: it went off. */
	@Subscribe
	public void onGraphicChanged(GraphicChanged e)
	{
		final Actor a = e.getActor();
		if (a != null && a == client.getLocalPlayer())
		{
			final long now = System.currentTimeMillis();
			if (a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_ENERGY_HEAL_SPOT_ANIM))
			{
				healSeenMs = now;
			}
			if (a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_VENGEANCE_OTHER_SPOT_ANIM)
				|| a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_VENGEANCE_SPOT_ANIM))
			{
				vengSeenMs = now;
			}
			tryIncoming();
		}
		if (pendingKind == 0)
		{
			return;
		}
		if (!(a instanceof Player) || a.getName() == null || !Text.standardize(a.getName()).equals(Text.standardize(pendingTarget)))
		{
			return;
		}
		final boolean landed = pendingKind == BattleMagePartyBlessing.HEAL
			? a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_ENERGY_HEAL_SPOT_ANIM)
			: a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_VENGEANCE_OTHER_SPOT_ANIM)
				|| a.hasSpotAnim(SpotanimID.QUEST_LUNAR_SPELLBOOK_VENGEANCE_SPOT_ANIM);
		if (landed)
		{
			confirm();
		}
	}

	/** Magic experience for the cast: it went off. */
	@Subscribe
	public void onStatChanged(StatChanged e)
	{
		if (e.getSkill() == Skill.HITPOINTS)
		{
			final int hp = e.getBoostedLevel();
			if (lastHp >= 0 && hp > lastHp)
			{
				hpGainMs = System.currentTimeMillis();
				tryMix();
			}
			lastHp = hp;
		}
		if (pendingKind != 0 && e.getSkill() == Skill.MAGIC && magicXp >= 0 && e.getXp() > magicXp)
		{
			confirm();
		}
	}

	@Subscribe
	public void onGameTick(GameTick e)
	{
		if (pendingKind != 0 && client.getTickCount() > pendingUntilTick)
		{
			pendingKind = 0;
		}
	}

	private void confirm()
	{
		final long id = memberId(pendingTarget);
		final int kind = pendingKind;
		pendingKind = 0;
		if (id >= 0 && party.isInParty() && party.getLocalMember() != null)
		{
			party.send(new BattleMagePartyBlessing(kind, id));
		}
	}

	/** A blessing was cast in the party; if it was on you, it applies. */
	@Subscribe
	public void onBattleMagePartyBlessing(BattleMagePartyBlessing e)
	{
		final PartyMember me = party.getLocalMember();
		if (me != null && e.k == BattleMagePartyBlessing.FURY && e.getMemberId() != me.getMemberId())
		{
			final long id = e.getMemberId();
			clientThread.invoke(() ->
			{
				final long now = System.currentTimeMillis();
				final Long last = furyHeardMs.get(id);
				if (last != null && now - last < FURY_MIN_GAP_MS)
				{
					return;
				}
				furyHeardMs.put(id, now);
				onFury.accept(id);
			});
			return;
		}
		if (me != null && e.k == BattleMagePartyBlessing.MIX && e.getMemberId() != me.getMemberId())
		{
			final PartyMember drinker = party.getMemberById(e.getMemberId());
			if (drinker == null || drinker.getDisplayName() == null)
			{
				return;
			}
			final long id = e.getMemberId();
			final String name = drinker.getDisplayName();
			clientThread.invoke(() ->
			{
				mixFromId = id;
				mixFrom = name;
				mixUntilMs = System.currentTimeMillis() + INCOMING_WAIT_MS;
				tryMix();
			});
			return;
		}
		if (me == null || e.t != me.getMemberId() || e.getMemberId() == me.getMemberId())
		{
			return;
		}
		if (e.k != BattleMagePartyBlessing.HEAL && e.k != BattleMagePartyBlessing.VENGEANCE)
		{
			return;
		}
		final PartyMember from = party.getMemberById(e.getMemberId());
		final String name = from == null ? "A party member" : from.getDisplayName();
		clientThread.invoke(() ->
		{
			incomingKind = e.k;
			incomingFrom = name;
			incomingUntilMs = System.currentTimeMillis() + INCOMING_WAIT_MS;
			tryIncoming();
		});
	}

	/** Client thread: applies a teammate's blessing once its effect has been seen on you (just before or after). */
	private void tryIncoming()
	{
		if (incomingKind == 0)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (now > incomingUntilMs)
		{
			incomingKind = 0;
			return;
		}
		final long seen = incomingKind == BattleMagePartyBlessing.HEAL ? healSeenMs : vengSeenMs;
		if (seen > 0 && now - seen <= INCOMING_WAIT_MS)
		{
			final int kind = incomingKind;
			incomingKind = 0;
			// each effect seen on you counts once
			if (kind == BattleMagePartyBlessing.HEAL)
			{
				healSeenMs = 0;
			}
			else
			{
				vengSeenMs = 0;
			}
			onBlessed.accept(kind, incomingFrom);
		}
	}

	/** Client thread: a teammate's Snowy knight mix counts for you once it is seen to have healed you. */
	private void tryMix()
	{
		if (mixFrom == null)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (now > mixUntilMs)
		{
			mixFrom = null;
			return;
		}
		final Player drinker = findPlayer(mixFrom);
		// the Bearhead on the drinker doubles the reach; past the game's own 2 tiles there is no heal to wait for
		final boolean bear = drinker != null && wearsBearhead.test(drinker);
		if (!bear && (hpGainMs <= 0 || now - hpGainMs > INCOMING_WAIT_MS))
		{
			return;
		}
		final String from = mixFrom;
		final long fromId = mixFromId;
		mixFrom = null;
		hpGainMs = 0;
		if (client.getVarbitValue(VarbitID.MULTIWAY_INDICATOR) != 1 || !mixFromSaradomin.test(fromId)
			|| !within(drinker, bear ? MIX_REACH * 2 : MIX_REACH))
		{
			return;
		}
		onBlessed.accept(bear ? BattleMagePartyBlessing.MIX_BEAR : BattleMagePartyBlessing.MIX, from);
	}

	/** Another player in view, by name, or null. */
	private Player findPlayer(String name)
	{
		final Player me = client.getLocalPlayer();
		final String want = Text.standardize(name);
		for (Player p : client.getPlayers())
		{
			if (p != null && p != me && p.getName() != null && Text.standardize(p.getName()).equals(want))
			{
				return p;
			}
		}
		return null;
	}

	/** Is this player standing within so many tiles of you? */
	private boolean within(Player p, int tiles)
	{
		final Player me = client.getLocalPlayer();
		if (p == null || me == null || me.getWorldLocation() == null)
		{
			return false;
		}
		final WorldPoint w = p.getWorldLocation();
		return w != null && w.getPlane() == me.getWorldLocation().getPlane()
			&& w.distanceTo2D(me.getWorldLocation()) <= tiles;
	}

	/** The party member id for a character name, or -1 if they aren't in your party. */
	private long memberId(String name)
	{
		final String want = Text.standardize(name);
		for (PartyMember m : party.getMembers())
		{
			if (m.getDisplayName() != null && Text.standardize(m.getDisplayName()).equals(want))
			{
				return m.getMemberId();
			}
		}
		return -1;
	}
}
