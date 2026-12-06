package com.battlemage;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The three groups an action can fall into for PKP purposes. These are cost buckets only - they carry no
 * display name, because cast cards are labelled with the spell's own spellbook name.
 *
 * <p>The combat spells it recognises are listed in the resource {@code /combat-spells.txt}, every
 * spellbook's once. Membership of {@link #CURSE} is not decided here at all - it comes from the editable
 * curse-spell list in the codex.</p>
 */
public enum PsiAction
{
	/** Any melee attack. Restores PKP. */
	MELEE,
	/** Any spell that damages an opponent, in any spellbook. */
	COMBAT,
	/** Spells that target an opponent but only debuff or root it. */
	CURSE;

	/** Lower-case names of every recognised spell (Charge included, for recognition only). */
	private static final Set<String> SPELLS = loadSpells();

	private static Set<String> loadSpells()
	{
		final Set<String> out = new HashSet<>();
		try (InputStream in = PsiAction.class.getResourceAsStream("/combat-spells.txt"))
		{
			if (in != null)
			{
				final BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
				String line;
				while ((line = r.readLine()) != null)
				{
					line = line.trim();
					if (!line.isEmpty() && !line.startsWith("#"))
					{
						out.add(line.toLowerCase(Locale.ROOT));
					}
				}
			}
		}
		catch (IOException ignored)
		{
			// no list: no spell is recognised as a combat spell
		}
		return Collections.unmodifiableSet(out);
	}

	/** Every listed spell is a combat spell except the self-cast Charge buff. */
	public static boolean isKnownCombatSpell(String name)
	{
		if (name == null)
		{
			return false;
		}
		final String key = name.toLowerCase(Locale.ROOT).trim();
		return SPELLS.contains(key) && !"charge".equals(key);
	}
}
