package com.battlemage;

import java.awt.Color;

/**
 * The god-bond procs that flash on your own X-Ray aura ring when they fire. Each lasts
 * {@link #LIFE_MS}; {@link FactionAuraOverlay} draws them.
 */
enum BondFx
{
	SHIELD_OF_FAITH(new Color(255, 222, 130)),
	SANCTUARY(new Color(150, 205, 255)),
	EQUILIBRIUM(new Color(110, 220, 120)),
	EQUAL_ARMS(new Color(200, 255, 200)),
	BLOODLUST(new Color(220, 30, 40)),
	CHAIN_FURY(new Color(255, 110, 30)),
	ANCIENT_ACCORD(new Color(175, 110, 255)),
	EMPTY_LORDS_WILL(new Color(90, 40, 140)),

	// in your faction's colour (null here): saves and gained effects
	/** An overload or depletion averted: motes orbit the ring, then fly off, in that state's colour. */
	AVERTED(null),
	/** A prevention charge kept: a shield arc cracks into falling shards, in that charge's colour. */
	CHARGE_SAVED(null),
	/** A PKP effect gained from a consumable or an ally's spell: embers rise from the ring. */
	EFFECT_GAINED(null),
	/** A PKP effect gained from a special attack: a burst of sparks. */
	SPEC_EFFECT(null);

	/** How long one proc's effect plays (ms). */
	static final long LIFE_MS = 1100L;

	final Color colour;

	BondFx(Color colour)
	{
		this.colour = colour;
	}

	/** One proc, and when it fired. */
	static final class Fired
	{
		final BondFx fx;
		final long atMs;
		/** A colour for just this one (a saved charge in its own overload/depletion colour), or null. */
		final Color colour;

		Fired(BondFx fx, long atMs)
		{
			this(fx, atMs, null);
		}

		Fired(BondFx fx, long atMs, Color colour)
		{
			this.fx = fx;
			this.atMs = atMs;
			this.colour = colour;
		}
	}
}
