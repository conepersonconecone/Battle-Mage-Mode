package com.battlemage;

import net.runelite.client.party.messages.PartyMemberMessage;

/**
 * A group leader moving their group into another party (linking up into an alliance, or back out to a
 * fresh party of its own). Only members of that group, hearing it from their own leader, follow.
 *
 * <p>The class name is the message's type on the wire: renaming it stops versions hearing each other.
 */
public class BattleMagePartyLink extends PartyMemberMessage
{
	/** The passphrase to move to. */
	String p;
	/** The group that moves. */
	String g;
	/** The group's new id, when it moves to a fresh party of its own (unlinking); else null. */
	String ng;

	public BattleMagePartyLink()
	{
	}

	BattleMagePartyLink(String passphrase, String group)
	{
		this.p = passphrase;
		this.g = group;
	}
}
