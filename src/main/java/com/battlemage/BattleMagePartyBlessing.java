package com.battlemage;

import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * A party member cast a Lunar support spell on a teammate: Heal Other ({@link #HEAL}) or Vengeance
 * Other ({@link #VENGEANCE}). The target applies the blessing to their own PKP.
 *
 * <p>The class name is the message's type on the wire: renaming it stops versions hearing each other.
 */
public class BattleMagePartyBlessing extends PartyMemberMessage
{
	static final int HEAL = 1;
	static final int VENGEANCE = 2;
	/**
	 * A follower of Saradomin drank a Snowy knight mix (sent to the whole party, target 0): anyone it
	 * also healed has their overload and depletion cleared.
	 */
	static final int MIX = 3;
	/** Never sent: how a MIX is handed on when the drinker wore the Bearhead (they can be seen to). */
	static final int MIX_BEAR = 4;
	/**
	 * A follower of Zamorak's Chain Fury just went off (sent to the whole party, target 0): every other
	 * follower of Zamorak in the group has 2 seconds taken off their own Chain Fury cooldown.
	 */
	static final int FURY = 5;

	/** Which spell. */
	int k;
	/** The party member it was cast on. */
	long t;

	public BattleMagePartyBlessing()
	{
	}

	BattleMagePartyBlessing(int kind, long target)
	{
		this.k = kind;
		this.t = target;
	}
}
