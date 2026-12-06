package com.battlemage;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Area;
import java.awt.geom.RoundRectangle2D;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayPriority;

/**
 * CRITICAL OVERLOAD takes your inventory away: every slot goes dark but the Cowbell amulet's, until it
 * wears off.
 */
@Singleton
class CriticalBlackoutOverlay extends Overlay
{
	private static final Color DARK = new Color(6, 0, 2, 244);
	private static final Font TITLE = new Font(Font.SANS_SERIF, Font.BOLD, 13);

	private final Client client;
	private final BattleMagePlugin plugin;
	private final Appearance look;

	@Inject
	CriticalBlackoutOverlay(Client client, BattleMagePlugin plugin, Appearance look)
	{
		this.client = client;
		this.plugin = plugin;
		this.look = look;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPriority(OverlayPriority.HIGH);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!plugin.criticalOverloadActive())
		{
			return null;
		}
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		final Color crit = look.criticalColor();
		final double pulse = 0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 140.0);

		// the inventory: dark all over but the Cowbell amulet's slot
		final Widget inv = client.getWidget(InterfaceID.Inventory.ITEMS);
		if (inv == null || inv.isHidden())
		{
			return null;
		}
		final Rectangle box = inv.getBounds();
		if (box == null || box.width <= 0 || box.height <= 0)
		{
			return null;
		}
		final Area dark = new Area(new Rectangle(box.x - 2, box.y - 2, box.width + 4, box.height + 4));
		Rectangle bell = null;
		final Widget[] slots = inv.getDynamicChildren();
		if (slots != null)
		{
			for (Widget w : slots)
			{
				if (w != null && !w.isHidden() && BattleMagePlugin.isCowbell(w.getItemId()))
				{
					bell = w.getBounds();
					break;
				}
			}
		}
		if (bell != null)
		{
			dark.subtract(new Area(new RoundRectangle2D.Double(bell.x - 2, bell.y - 2, bell.width + 4,
				bell.height + 4, 8, 8)));
		}
		g.setColor(DARK);
		g.fill(dark);

		// a pulsing frame in the critical colour, and the state's name across the top
		g.setColor(new Color(crit.getRed(), crit.getGreen(), crit.getBlue(), (int) (110 + 120 * pulse)));
		g.setStroke(new BasicStroke(2f));
		g.drawRect(box.x - 2, box.y - 2, box.width + 4, box.height + 4);
		if (bell != null)
		{
			g.drawRoundRect(bell.x - 2, bell.y - 2, bell.width + 4, bell.height + 4, 8, 8);
		}
		g.setFont(TITLE);
		final FontMetrics fm = g.getFontMetrics();
		final String text = "CRITICAL OVERLOAD";
		final int tx = box.x + (box.width - fm.stringWidth(text)) / 2;
		// across the top, or the bottom if the bell sits in the top row
		final int ty = bell != null && bell.y < box.y + 30 ? box.y + box.height - 8 : box.y + fm.getAscent() + 4;
		g.setColor(new Color(0, 0, 0, 230));
		g.drawString(text, tx + 1, ty + 1);
		g.setColor(new Color(crit.getRed(), crit.getGreen(), crit.getBlue(), (int) (170 + 85 * pulse)));
		g.drawString(text, tx, ty);
		return null;
	}

}
