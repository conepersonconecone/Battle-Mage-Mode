package com.battlemage;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.EnumMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.ImageUtil;

/**
 * Small god crests on screen for the god bonds running in your party: lit for a Bond, with a second
 * pip for a Pact. Hover one to see what it does. Alt-drag to move it.
 */
class GodBondsOverlay extends Overlay
{
	private static final int SIZE = 20;
	private static final int GAP = 4;

	private final Client client;
	private final BattleMagePlugin plugin;
	private final TooltipManager tooltipManager;
	private final Map<Faction, BufferedImage> icons = new EnumMap<>(Faction.class);

	@Inject
	GodBondsOverlay(Client client, BattleMagePlugin plugin, TooltipManager tooltipManager)
	{
		this.client = client;
		this.plugin = plugin;
		this.tooltipManager = tooltipManager;
		setPosition(OverlayPosition.TOP_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setMovable(true);
	}

	private BufferedImage icon(Faction f)
	{
		return icons.computeIfAbsent(f, k ->
		{
			try
			{
				return ImageUtil.resizeImage(ImageUtil.loadImageResource(GodBondsOverlay.class,
					"/nav-icon-" + k.name().toLowerCase(java.util.Locale.ROOT) + ".png"), SIZE, SIZE);
			}
			catch (RuntimeException ex)
			{
				return null;
			}
		});
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		final GodBonds.Snapshot s = plugin.godBonds();
		if (s == null || !s.anyActive())
		{
			return null;
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		final Rectangle bounds = getBounds();
		final Point mouse = client.getMouseCanvasPosition();
		int x = 0;
		for (Faction f : Faction.values())
		{
			final int tier = f.isGod() ? s.tier(f) : 0;
			if (tier == 0)
			{
				continue;
			}
			final BufferedImage img = icon(f);
			final Composite was = g.getComposite();
			g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 1f));
			if (img != null)
			{
				g.drawImage(img, x, 0, null);
			}
			g.setComposite(was);
			// one pip for a Bond, two for a Pact
			for (int i = 0; i < tier; i++)
			{
				g.setColor(Color.BLACK);
				g.fillOval(x + i * 7, SIZE + 1, 6, 6);
				g.setColor(f.getPrimary());
				g.fillOval(x + i * 7 + 1, SIZE + 2, 4, 4);
			}
			if (mouse != null && bounds != null)
			{
				final Rectangle hit = new Rectangle(bounds.x + x, bounds.y, SIZE, SIZE + 8);
				if (hit.contains(mouse.getX(), mouse.getY()))
				{
					tooltipManager.add(new Tooltip(GodBonds.overlayTooltip(f, s)));
				}
			}
			x += SIZE + GAP;
		}
		return new Dimension(Math.max(1, x - GAP), SIZE + 8);
	}
}
