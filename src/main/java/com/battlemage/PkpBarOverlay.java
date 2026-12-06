package com.battlemage;

import java.awt.BasicStroke;
import java.awt.Composite;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.GeneralPath;
import java.awt.geom.RoundRectangle2D;
import javax.inject.Inject;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import java.awt.Rectangle;
import java.awt.Stroke;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.runelite.api.MenuAction;

/**
 * The horizontal PKP bar. A normal movable overlay - drag it so it sits just above the chat box.
 */
class PkpBarOverlay extends Overlay
{
	private final BattleMagePlugin plugin;
	private final Appearance look;

	@Inject
	PkpBarOverlay(BattleMagePlugin plugin, Appearance look)
	{
		this.plugin = plugin;
		this.look = look;
		setPosition(OverlayPosition.BOTTOM_LEFT);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setMovable(true);
		setSnappable(true);
	}

	/** Whether the bar was drawn last frame: the PKP numbers follow it only while it is. */
	private volatile boolean shown;
	/** The numbers' place the right-click menu was last built for: -1 Report button, else a corner. */
	private int menuFor = -2;

	private static final String TARGET = "PKP bar";

	/** Where the bar is on screen right now, or null while it isn't showing. */
	Rectangle shownBounds()
	{
		final Rectangle b = getBounds();
		return shown && b != null && b.width > 0 ? new Rectangle(b) : null;
	}

	/**
	 * The right-click menu: put the PKP gain/loss numbers at any corner of the bar they aren't at
	 * already (above or below it, lined up with its left or right end).
	 */
	private void syncMenu()
	{
		final boolean atBar = look.pkpBarPopupsAtBar();
		final boolean right = look.pkpBarPopupsRight();
		final boolean below = look.pkpBarPopupsBelow();
		final int now = atBar ? (right ? 1 : 0) + (below ? 2 : 0) : -1;
		if (now == menuFor)
		{
			return;
		}
		menuFor = now;
		getMenuEntries().clear();
		final String[] names = {"above left", "above right", "below left", "below right"};
		for (int corner = 0; corner < 4; corner++)
		{
			if (corner == now)
			{
				continue;
			}
			final boolean r = (corner & 1) != 0;
			final boolean b = (corner & 2) != 0;
			addMenuEntry(MenuAction.RUNELITE_OVERLAY, "PKP numbers " + names[corner], TARGET, e ->
			{
				look.setNow("pkpBarPopupsRight", r);
				look.setNow("pkpBarPopupsBelow", b);
				look.setNow("pkpBarPopupsAtBar", true);
			});
		}
	}

	/** How long the bar glints after the amulet catches a spill (matches the amulet's own glint). */
	private static final long SPARKLE_MS = 700L;

	/**
	 * When the Cowbell amulet catches a spill, a few of its glints show at that end of the bar too:
	 * more of them, and further in, the bigger the spill - up to a quarter of the bar.
	 */
	private void drawSpillSparkles(Graphics2D g, int w, int h)
	{
		long now = System.currentTimeMillis();
		long start = plugin.spillStartMs();
		int side = plugin.spillSide();
		long age = now - start;
		if (start == 0 || side == 0 || age < 0 || age >= SPARKLE_MS)
		{
			return;
		}
		double life = 1.0 - age / (double) SPARKLE_MS;
		double spill = Math.min(0.25, plugin.spillAmount());
		double reach = Math.max(6, w * spill);
		int count = 2 + (int) Math.round(spill / 0.25 * 6);
		Color c = side > 0 ? look.barColorFull() : look.barColorLow();
		Random r = new Random(start * 5 + 1);
		Stroke old = g.getStroke();
		for (int k = 0; k < count; k++)
		{
			double in = reach * r.nextDouble();
			int cx = (int) Math.round(side > 0 ? w - 3 - in : 3 + in);
			int cy = 3 + r.nextInt(Math.max(1, h - 6));
			double beat = 0.5 + 0.5 * Math.sin(age / (60.0 + r.nextInt(50)) + r.nextDouble() * 6.28);
			double size = (1.5 + 2.5 * beat) * life;
			if (size < 1)
			{
				continue;
			}
			int a = clamp((int) Math.round(255 * life * (0.55 + 0.45 * beat)));
			int x0 = (int) Math.round(cx - size - 1);
			int x1 = (int) Math.round(cx + size + 1);
			int y0 = (int) Math.round(cy - size - 1);
			int y1 = (int) Math.round(cy + size + 1);
			// a dark edge first, so the star reads on its own colour of fill
			g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(new Color(0, 0, 0, clamp(a * 2 / 3)));
			g.drawLine(x0, cy, x1, cy);
			g.drawLine(cx, y0, cx, y1);
			// a coloured halo, then a white core
			g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), clamp(a / 2)));
			g.fillOval(cx - 3, cy - 3, 6, 6);
			g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(new Color(255, 255, 255, a));
			g.drawLine(x0, cy, x1, cy);
			g.drawLine(cx, y0, cx, y1);
			g.fillOval(cx - 1, cy - 1, 3, 3);
		}
		g.setStroke(old);
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		// Hidden while banking (the bank covers the spot it usually sits in), except while the
		// appearance editor is open and the bar is being judged.
		if (!look.showBar() || (!look.isEditing() && plugin.bankOpen()))
		{
			shown = false;
			return null;
		}
		shown = true;
		syncMenu();

		plugin.noteBarBounds(getBounds());
		final int w = look.barWidth();
		final int h = look.barHeight();
		final int max = Math.max(1, plugin.getMaxPkp());
		final int cur = plugin.getCurrentPkp();
		// The appearance editor can ask for a sample fill (to judge the low/full colours) or a sample
		// overcharge; otherwise this is the real bar.
		final double sampleFill = look.sampleFill();
		final double frac = sampleFill >= 0 ? Math.min(1.0, sampleFill)
			: Math.max(0, Math.min(1.0, cur / (double) max));
		final boolean overcharged = look.sampleOvercharge() || (sampleFill < 0 && plugin.isOvercharged());

		// Hidden until the oath is sworn, then a one-time pop-in. Always shown while it is being edited.
		final double reveal = look.isEditing() ? 1.0 : plugin.revealProgress();
		if (reveal <= 0.0)
		{
			return null;
		}
		final AffineTransform savedTransform = g.getTransform();
		final Composite savedComposite = g.getComposite();
		RevealAnim.apply(g, reveal, w, h);

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		g.setColor(new Color(0, 0, 0, 200));
		g.fillRoundRect(0, 0, w, h, 8, 8);

		final int pad = 2;
		final int innerW = w - pad * 2;
		final int innerH = h - pad * 2;
		final int fillW = (int) Math.round(innerW * frac);
		g.setColor(overcharged ? look.overchargeColor()
			: lerp(look.barColorLow(), look.barColorFull(), frac));
		g.fillRoundRect(pad, pad, Math.max(0, fillW), innerH, 6, 6);

		if (look.showCostTicks())
		{
			g.setColor(new Color(255, 255, 255, 90));
			g.setStroke(new BasicStroke(1f));
			int cost = plugin.minSpellCost();
			if (cost > 0)
			{
				for (int v = cost; v < max; v += cost)
				{
					int x = pad + (int) Math.round(innerW * (v / (double) max));
					g.drawLine(x, pad, x, pad + innerH);
				}
			}
		}

		// regen shimmer: a glowing streak that sweeps across, brightest at the centre,
		// scaling speed + brightness with the regen rate and matching the border colour
		if (plugin.regenActive())
		{
			double intensity = plugin.regenIntensity();
			long period = (long) Math.max(280.0, 1000.0 / intensity);
			double p = (System.currentTimeMillis() % period) / (double) period; // 0..1 sweep
			double envelope = Math.sin(p * Math.PI);                            // 0 at ends, 1 at centre
			int peakAlpha = clamp((int) Math.round(130 * (0.45 + 0.55 * Math.min(1.0, intensity / 2.0))));
			int bandAlpha = clamp((int) Math.round(peakAlpha * envelope));
			if (bandAlpha > 0)
			{
				Color sc = plugin.barFrameColor();
				double bandX = pad + p * innerW;
				double sigma = Math.max(6.0, innerW / 14.0);
				int reach = (int) Math.round(sigma * 2.5);
				Shape oldClip = g.getClip();
				g.setClip(pad, pad, innerW, innerH);
				for (int dx = -reach; dx <= reach; dx++)
				{
					double falloff = Math.exp(-(dx * dx) / (2 * sigma * sigma));
					int a = clamp((int) Math.round(bandAlpha * falloff));
					if (a <= 0)
					{
						continue;
					}
					g.setColor(new Color(sc.getRed(), sc.getGreen(), sc.getBlue(), a));
					g.fillRect((int) Math.round(bandX) + dx, pad, 1, innerH);
				}
				g.setClip(oldClip);
			}
		}

		// poison water: green liquid sloshing inside the bar while poisoned/venomed, only across the
		// remaining PKP (the filled width). Its motion is paused via the plugin's freeze-aware clock
		// whenever the bar is frozen, and resumes on unfreeze.
		if (plugin.isPoisoned())
		{
			drawPoisonWater(g, pad, Math.max(0, fillW), innerH);
		}

		Color frame = plugin.barFrameColor();

		final double pulse = look.barPulse()
			? 0.6 + 0.4 * (0.5 + 0.5 * Math.sin(System.currentTimeMillis() / 320.0))
			: 1.0;
		final int glow = look.barGlow();
		final float thick = look.barBorderThickness();
		for (int i = glow; i >= 1; i--)
		{
			int a = clamp((int) Math.round(45.0 * pulse * (glow - i + 1) / glow));
			g.setColor(new Color(frame.getRed(), frame.getGreen(), frame.getBlue(), a));
			g.setStroke(new BasicStroke(thick + i * 2f));
			g.drawRoundRect(0, 0, w, h, 8, 8);
		}
		g.setColor(new Color(frame.getRed(), frame.getGreen(), frame.getBlue(),
			clamp((int) Math.round(frame.getAlpha() * pulse))));
		g.setStroke(new BasicStroke(thick));
		g.drawRoundRect(0, 0, w, h, 8, 8);

		drawEffectBorder(g, w, h, thick, pulse);
		drawMoonBorder(g, w, h, thick);

		double criticalLeft = plugin.criticalOverloadRemaining();
		if (criticalLeft > 0)
		{
			drawCriticalCountdown(g, w, h, pad, criticalLeft);
		}

		StringBuilder sb = new StringBuilder();
		String barText = look.barLabel();
		if (barText != null && !barText.isEmpty())
		{
			sb.append(barText);
		}
		if (look.showPkpValue())
		{
			if (sb.length() > 0)
			{
				sb.append("  ");
			}
			sb.append(cur).append(" / ").append(max);
		}
		if (plugin.isPkpFrozen())
		{
			if (sb.length() > 0)
			{
				sb.append("  ");
			}
			sb.append("FROZEN");
		}
		String label = sb.toString();
		Color labelColor = Color.WHITE;
		// in a PKP state the bar names it instead, in that state's colour (the HUD style's state text)
		{
			final Appearance.Sample s = look.sample();
			final boolean preview = s != Appearance.Sample.NONE;
			final boolean critical = preview ? s == Appearance.Sample.CRITICAL : plugin.criticalOverloadActive();
			final boolean overloaded = preview ? s == Appearance.Sample.OVERLOAD : plugin.isOverloaded();
			final boolean depleted = preview ? s == Appearance.Sample.DEPLETED : plugin.isDepleted();
			if (critical || overloaded || depleted)
			{
				label = critical ? Appearance.CRITICAL_WORD : overloaded ? Appearance.OVERLOADED_WORD : Appearance.DEPLETED_WORD;
				if (plugin.isPkpFrozen())
				{
					label += "  FROZEN";
				}
				final Color c = critical ? look.criticalColor() : overloaded ? look.overloadColor() : look.depletedColor();
				// lifted towards white so it reads on its own colour of fill
				labelColor = new Color((c.getRed() + 255 * 2) / 3, (c.getGreen() + 255 * 2) / 3, (c.getBlue() + 255 * 2) / 3);
			}
		}
		if (!label.isEmpty())
		{
			FontMetrics fm = g.getFontMetrics();
			int tx = (w - fm.stringWidth(label)) / 2;
			int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
			g.setColor(Color.BLACK);
			g.drawString(label, tx + 1, ty + 1);
			g.setColor(labelColor);
			g.drawString(label, tx, ty);
		}

		if (look.barExhaust() && !look.isEditing())
		{
			drawSpillSparkles(g, w, h);
		}

		RevealAnim.restore(g, savedTransform, savedComposite);
		return new Dimension(w, h);
	}

	/**
	 * Overlays the active freeze / immunity effects on the bar's border. One effect paints a solid ring in
	 * its colour; several are interleaved as equal-length dashed segments (one pass per effect, each offset
	 * by one segment) that march around the border, so every running effect stays visible at once. The
	 * colours are the same ones the effect-timer chips use.
	 */
	private void drawEffectBorder(Graphics2D g, int w, int h, float thick, double pulse)
	{
		if (!look.effectBorderEnabled())
		{
			return;
		}
		// only effects that are actually locking the bar get a border segment; an armed-but-not-started
		// freeze shows on its timer badge alone, since it is not restricting the bar yet
		final List<BattleMagePlugin.ActiveEffect> fx = new ArrayList<>();
		for (BattleMagePlugin.ActiveEffect e : plugin.activeEffects())
		{
			if (!e.pending)
			{
				fx.add(e);
			}
		}
		if (fx.isEmpty())
		{
			return;
		}

		final int k = fx.size();
		final float ringThick = thick + 2f;
		final int alpha = clamp((int) Math.round(255 * pulse));

		if (k == 1)
		{
			Color c = fx.get(0).color;
			g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha));
			g.setStroke(new BasicStroke(ringThick));
			g.drawRoundRect(0, 0, w, h, 8, 8);
			return;
		}

		// segment length scales with the bar so short bars don't turn into a blur of dashes
		final float seg = Math.max(8f, (w + h) / (float) (6 * k));
		final float cycle = seg * k;
		final float march = (System.currentTimeMillis() % 2400L) / 2400f * cycle;

		for (int i = 0; i < k; i++)
		{
			Color c = fx.get(i).color;
			g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha));
			g.setStroke(new BasicStroke(ringThick, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
				new float[]{seg, seg * (k - 1)}, march + i * seg));
			g.drawRoundRect(0, 0, w, h, 8, 8);
		}
	}

	/**
	 * The border of a Moon of Peril while you are in its chamber, drawn over everything else on the
	 * frame so the arena reads at a glance:
	 * <ul>
	 * <li>Eclipse Moon: a dark ring with a gold corona, and one bright bead (the "diamond ring" of an
	 * eclipse) slowly circling it.</li>
	 * <li>Blood Moon: deep red that beats like a heart (two quick pulses, then a rest), with drops
	 * falling from the bottom edge as the bar bleeds.</li>
	 * <li>Blue Moon: still, icy blue edged in white, with frost spikes along the top and bottom that
	 * glint one after another.</li>
	 * </ul>
	 */
	private void drawMoonBorder(Graphics2D g, int w, int h, float thick)
	{
		MoonsOfPeril.Moon moon = plugin.activeMoon();
		if (moon == null || moon == MoonsOfPeril.Moon.NONE)
		{
			return;
		}
		long now = System.currentTimeMillis();
		Stroke oldStroke = g.getStroke();
		Color base = moon.base;
		Color glow = moon.glow;
		float ring = thick + 2f;
		switch (moon)
		{
			case ECLIPSE:
			{
				// the corona: soft gold haze outside a dark ring
				for (int i = 4; i >= 1; i--)
				{
					g.setColor(alpha(glow, 26 * (5 - i)));
					g.setStroke(new BasicStroke(ring + i * 2.5f));
					g.drawRoundRect(0, 0, w, h, 8, 8);
				}
				g.setColor(alpha(base, 245));
				g.setStroke(new BasicStroke(ring));
				g.drawRoundRect(0, 0, w, h, 8, 8);
				g.setColor(alpha(glow, 200));
				g.setStroke(new BasicStroke(1f));
				g.drawRoundRect(-1, -1, w + 2, h + 2, 9, 9);
				// the diamond ring: a bright bead orbiting the border every 6 seconds
				double t = (now % 6000L) / 6000.0;
				Point2D.Double p = perimeterPoint(w, h, t);
				for (int r = 7; r >= 2; r--)
				{
					g.setColor(alpha(glow, 40 + (7 - r) * 30));
					g.fillOval((int) Math.round(p.x - r), (int) Math.round(p.y - r), r * 2, r * 2);
				}
				g.setColor(Color.WHITE);
				g.fillOval((int) Math.round(p.x - 1.5), (int) Math.round(p.y - 1.5), 3, 3);
				break;
			}
			case BLOOD:
			{
				// a heartbeat: two quick beats then a rest, every 1.2 seconds
				double t = (now % 1200L) / 1200.0;
				double beat = Math.max(bump(t, 0.08, 0.07), 0.7 * bump(t, 0.28, 0.07));
				for (int i = 3; i >= 1; i--)
				{
					g.setColor(alpha(glow, (int) Math.round((20 + 70 * beat) * (4 - i) / 3.0)));
					g.setStroke(new BasicStroke(ring + i * 2f + (float) (3 * beat)));
					g.drawRoundRect(0, 0, w, h, 8, 8);
				}
				g.setColor(lerp(base, glow, 0.6 * beat));
				g.setStroke(new BasicStroke(ring));
				g.drawRoundRect(0, 0, w, h, 8, 8);
				// drops sliding off the bottom edge, staggered across the bar
				int drops = Math.max(3, w / 40);
				for (int i = 0; i < drops; i++)
				{
					double phase = ((now + i * 517L) % 1700L) / 1700.0;
					int x = (int) Math.round((i + 0.5) * w / drops + 6 * Math.sin(i * 2.3));
					int y = h + (int) Math.round(phase * 10);
					int len = 2 + (int) Math.round(3 * (1 - phase));
					g.setColor(alpha(base, (int) Math.round(230 * (1 - phase))));
					g.fillOval(x - 2, y - len, 4, len + 3);
				}
				break;
			}
			case BLUE:
			default:
			{
				g.setColor(alpha(glow, 70));
				g.setStroke(new BasicStroke(ring + 4f));
				g.drawRoundRect(0, 0, w, h, 8, 8);
				g.setColor(alpha(base, 240));
				g.setStroke(new BasicStroke(ring));
				g.drawRoundRect(0, 0, w, h, 8, 8);
				g.setColor(alpha(glow, 230));
				g.setStroke(new BasicStroke(1f));
				g.drawRoundRect(1, 1, w - 2, h - 2, 7, 7);
				// frost spikes along the top and bottom, glinting one after another
				int spikes = Math.max(4, w / 18);
				double sweep = (now % 2600L) / 2600.0;
				for (int i = 0; i < spikes; i++)
				{
					int x = (int) Math.round((i + 0.5) * w / spikes);
					double d = Math.abs((i + 0.5) / spikes - sweep);
					double glint = Math.max(0, 1 - d * 8);
					int len = 3 + (i % 3 == 0 ? 3 : i % 2 == 0 ? 1 : 2);
					g.setColor(lerp(alpha(glow, 200), Color.WHITE, glint));
					g.setStroke(new BasicStroke(1.3f));
					g.drawLine(x, 0, x - 2, -len);
					g.drawLine(x, 0, x + 2, -len);
					g.drawLine(x, h, x - 2, h + len);
					g.drawLine(x, h, x + 2, h + len);
				}
				break;
			}
		}
		g.setStroke(oldStroke);
	}

	/** A smooth pulse peaking at {@code at}, {@code width} wide (both as fractions of the cycle). */
	private static double bump(double t, double at, double width)
	{
		double d = (t - at) / width;
		return Math.exp(-d * d * 2);
	}

	/** The point a fraction {@code t} of the way round the bar's border, clockwise from top left. */
	private static Point2D.Double perimeterPoint(int w, int h, double t)
	{
		double d = t * 2 * (w + h);
		if (d < w)
		{
			return new Point2D.Double(d, 0);
		}
		d -= w;
		if (d < h)
		{
			return new Point2D.Double(w, d);
		}
		d -= h;
		if (d < w)
		{
			return new Point2D.Double(w - d, h);
		}
		d -= w;
		return new Point2D.Double(0, h - d);
	}

	private static Color alpha(Color c, int a)
	{
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
	}

	/**
	 * The CRITICAL OVERLOAD countdown, drawn as a bar inside the bar.
	 *
	 * <p>It lives on the bar because that is where the player is already looking. The lit span shrinks from the full width to nothing over the ten ticks, so a
	 * reset - any further attack refills it - reads as the bar snapping back to full.
	 *
	 * <p>It is drawn over the fill rather than beside it, in the critical colour, because the state
	 * it reports overrides everything the fill is saying at that moment.
	 */
	private void drawCriticalCountdown(Graphics2D g, int w, int h, int pad, double remaining)
	{
		final int innerW = w - pad * 2;
		final int lit = (int) Math.round(innerW * Math.max(0.0, Math.min(1.0, remaining)));
		final int band = Math.max(3, (h - pad * 2) / 4);
		final int y = h - pad - band;
		Color c = look.criticalColor();

		// the track, so the burned-through part stays legible against a full bar
		g.setColor(new Color(0, 0, 0, 150));
		g.fillRoundRect(pad, y, innerW, band, band, band);

		// a hard flash at the top of each tick makes a reset unmistakable
		int alpha = 200 + (int) Math.round(55 * Math.sin(System.currentTimeMillis() / 90.0));
		g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), clamp(alpha)));
		g.fillRoundRect(pad, y, Math.max(0, lit), band, band, band);
	}

	private void drawPoisonWater(Graphics2D g, int pad, int innerW, int innerH)
	{
		Shape oldClip = g.getClip();
		g.setClip(new RoundRectangle2D.Float(pad, pad, innerW, innerH, 6, 6));

		long t = plugin.poisonAnimTime();
		double phase = t / 240.0;
		double level = pad + innerH * 0.45;

		GeneralPath body = new GeneralPath();
		body.moveTo(pad - 2, pad + innerH + 2);
		for (int x = pad - 2; x <= pad + innerW + 2; x++)
		{
			body.lineTo(x, surfaceY(x, level, phase));
		}
		body.lineTo(pad + innerW + 2, pad + innerH + 2);
		body.closePath();
		g.setColor(new Color(60, 170, 70, 150));
		g.fill(body);

		GeneralPath surf = new GeneralPath();
		boolean first = true;
		for (int x = pad - 2; x <= pad + innerW + 2; x++)
		{
			double yy = surfaceY(x, level, phase);
			if (first)
			{
				surf.moveTo(x, yy);
				first = false;
			}
			else
			{
				surf.lineTo(x, yy);
			}
		}
		g.setColor(new Color(130, 235, 140, 200));
		g.setStroke(new BasicStroke(1.5f));
		g.draw(surf);

		g.setClip(oldClip);
	}

	private static double surfaceY(int x, double level, double phase)
	{
		return level + 2.0 * Math.sin(x * 0.18 + phase) + 1.0 * Math.sin(x * 0.09 - phase * 1.3);
	}

	private static Color lerp(Color a, Color b, double t)
	{
		int r = clamp((int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t));
		int g = clamp((int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t));
		int bl = clamp((int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
		int al = clamp((int) Math.round(a.getAlpha() + (b.getAlpha() - a.getAlpha()) * t));
		return new Color(r, g, bl, al);
	}

	private static int clamp(int v)
	{
		return Math.max(0, Math.min(255, v));
	}
}
