package com.battlemage;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Locale;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ImageUtil;

/**
 * The little picture beside a PKP popup that says where it came from: the Magic, Ranged or Attack
 * skill icon for a cast or an attack of that style, Defence for a block, the combat tab's crossed
 * swords for a special attack, the god's symbol for a Pact or Bond, and the item itself for a
 * consumable or worn gear.
 */
@Singleton
class PopupIcons
{
	private final ItemManager itemManager;
	private final SkillIconManager skillIcons;
	private final SpriteManager sprites;
	private final Appearance look;
	/** Scaled pictures by "kind:key@height"; an item still loading is not cached until it has. */
	private final Map<String, BufferedImage> cache = new ConcurrentHashMap<>();

	@Inject
	PopupIcons(ItemManager itemManager, SkillIconManager skillIcons, SpriteManager sprites, Appearance look)
	{
		this.look = look;
		this.sprites = sprites;
		this.itemManager = itemManager;
		this.skillIcons = skillIcons;
	}

	/** The picture for this source, scaled to the given height, or null when there is none. */
	BufferedImage icon(BattleMagePlugin.PopupSrc src, int height)
	{
		if (src == null || height <= 0)
		{
			return null;
		}
		if (src.generic != null && !look.exactIndicators())
		{
			src = src.generic;
		}
		final String key = src.key() + "@" + height;
		final BufferedImage hit = cache.get(key);
		if (hit != null)
		{
			return hit;
		}
		BufferedImage raw = null;
		boolean ready = true;
		try
		{
			if (src.spriteId > 0)
			{
				// a spell's icon; not loaded yet means no picture this frame, ask again next
				raw = sprites.getSprite(src.spriteId, 0);
			}
			else if (src.skill != null)
			{
				raw = skillIcons.getSkillImage(src.skill, true);
			}
			else if (src.god != null)
			{
				// the god's own symbol (the star, the horns...), not the Party box's hat crest
				raw = ImageUtil.loadImageResource(PopupIcons.class,
					"/sigils/" + src.god.name().toLowerCase(Locale.ROOT) + ".png");
			}
			else if (src.itemId > 0)
			{
				final AsyncBufferedImage img = itemManager.getImage(src.itemId);
				raw = img;
				// an item picture arrives a moment later the first time: draw what there is, keep asking
				ready = false;
				img.onLoaded(() -> cache.remove(key));
			}
		}
		catch (RuntimeException ex)
		{
			raw = null;
		}
		if (raw == null || raw.getHeight() <= 0)
		{
			return null;
		}
		final BufferedImage out = scale(raw, height);
		if (ready || src.itemId > 0)
		{
			cache.put(key, out);
		}
		return out;
	}

	private static BufferedImage scale(BufferedImage src, int h)
	{
		final int w = Math.max(1, (int) Math.round(src.getWidth() * (h / (double) src.getHeight())));
		final BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		final Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(src, 0, 0, w, h, null);
		g.dispose();
		return out;
	}
}
