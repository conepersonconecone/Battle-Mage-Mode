package com.battlemage;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.RoundRectangle2D;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.api.Point;

/**
 * A speech bubble over your own head that pops in, floats a little and fades away: shown when you put
 * on the Pink skirt. Only you see it.
 */
class BaldBubbleOverlay extends Overlay
{
	private static final String TEXT = "faux is bald";
	private static final long LIFE_MS = 2600;
	private static final long POP_MS = 220;

	private final Client client;
	private long shownAt = -1;

	@Inject
	BaldBubbleOverlay(Client client)
	{
		this.client = client;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	/** Pops the bubble up again from the start. */
	void show()
	{
		shownAt = System.currentTimeMillis();
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (shownAt < 0)
		{
			return null;
		}
		final long age = System.currentTimeMillis() - shownAt;
		if (age >= LIFE_MS || age < 0)
		{
			shownAt = -1;
			return null;
		}
		final Player me = client.getLocalPlayer();
		final Point head = me == null ? null
			: me.getCanvasTextLocation(g, "", me.getLogicalHeight() + 40);
		if (head == null)
		{
			return null;
		}
		final double t = age / (double) LIFE_MS;
		// pop: grows past full size and settles; then fades out over the last 40%
		final double pop = age < POP_MS ? easeOutBack(age / (double) POP_MS) : 1.0;
		final double alpha = t < 0.6 ? 1.0 : Math.max(0.0, 1.0 - (t - 0.6) / 0.4);
		final int rise = (int) Math.round(14 * t);

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
		final FontMetrics fm = g.getFontMetrics();
		final int padX = 10;
		final int padY = 6;
		final int w = fm.stringWidth(TEXT) + padX * 2;
		final int h = fm.getHeight() + padY * 2;
		final int tail = 12;
		final int cx = head.getX();
		final int bottom = head.getY() - rise;

		final AffineTransform was = g.getTransform();
		final Composite comp = g.getComposite();
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) alpha));
		// scale about the tail's tip, so the bubble pops out of your head
		g.translate(cx, bottom);
		g.scale(pop, pop);
		final RoundRectangle2D box = new RoundRectangle2D.Double(-w / 2.0, -tail - h, w, h, 14, 14);
		// the arrow hangs below the box (from just under its edge to the tip), not over it
		final int arrowTop = -tail + 3;
		final Polygon point = new Polygon(new int[]{-6, 6, 0}, new int[]{arrowTop, arrowTop, 0}, 3);
		g.setColor(new Color(255, 250, 235));
		g.fill(box);
		g.setColor(new Color(40, 30, 20));
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(box);
		g.setColor(new Color(255, 250, 235));
		g.fill(point);
		g.setColor(new Color(40, 30, 20));
		g.drawLine(-6, arrowTop, 0, 0);
		g.drawLine(6, arrowTop, 0, 0);
		g.drawLine(-6, arrowTop, 6, arrowTop);
		g.drawString(TEXT, -w / 2 + padX, -tail - h + padY + fm.getAscent());
		g.setTransform(was);
		g.setComposite(comp);
		return null;
	}

	/** A small overshoot, like a pop. */
	private static double easeOutBack(double x)
	{
		final double c1 = 1.70158;
		final double c3 = c1 + 1;
		return 1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2);
	}
}
