package com.battlemage;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

/**
 * Settings. Everything that decides what is legal lives in the codex, not here.
 *
 * <p>Nothing here is shown in RuneLite's configuration panel except a note pointing to the side panel.
 * Everything visual is stored here, but hidden: it is edited from the side panel's <b>Customize appearance</b> menu,
 * which previews each change on screen before applying it. The overlays read those values through
 * {@link Appearance}, never directly.
 */
@ConfigGroup(BattleMageConfig.GROUP)
public interface BattleMageConfig extends Config
{
	/** The RuneLite settings group. Changing it orphans every saved setting. */
	String GROUP = "battlemage";

	/**
	 * The only thing the configuration panel shows: a pointer to the side panel, where every setting
	 * lives. A section with no items still draws its header, which carries the note.
	 */
	@ConfigSection(name = "Check the side panel", description = "Every Battle Mage setting is in the Battle Mage side panel (the toolbar icon on the right)", position = 0)
	String note = "note";

	// ------------------------------------------------------------------ appearance (hidden)
	// Edited from the side panel and read through Appearance. Keep defaults in step with
	// Appearance.DEFAULTS.

	/** The last party joined or created from the side panel, for Rejoin. */
	/** Shields whose block PKP the player has switched off: canonical item ids, comma separated. */
	@ConfigItem(keyName = "auraMode", name = "auraMode", description = "", hidden = true)
	default AuraMode auraMode()
	{
		return AuraMode.SOUL;
	}
}
