package com.battlemage;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayPriority;

/**
 * The oath flow: a compact pop-up over the game view.
 *
 * <ul>
 *   <li>{@code GODS} - the four gods in quadrants, as on the plugin icon. Clicking a god
 *       highlights it; <b>Lock-in</b> commits, naming the doctrine rather than the god - you are
 *       choosing an alignment, and the god is who embodies it. Lock-in swears the oath.</li>
 *   <li>{@code TIP} - shown once ever, after the first Lock-in: a short note pointing at the side
 *       panel for the rulebook, the Wise Old Man for changing faction, and his BMM option. <b>Got it</b> closes the flow. Every later
 *       Lock-in closes the flow straight away. Either way the reveal callback fires on close.</li>
 * </ul>
 *
 * <p>Opened only by {@link WiseOldMan}, after the player rings the Cowbell amulet beside him and
 * chooses <i>Begin Battle-Mage Mode</i>. Nothing here is permanent - denounce from the side panel,
 * then return to him to choose again.
 */
@Singleton
public class OnboardingOverlay extends Overlay
{
	private static final int PAD = 14;
	private static final int CARD_W = 104;
	/** Crest, name, epithet - nothing more. */
	private static final int CARD_H = 82;
	/** The gap between the four quadrants, across and down. */
	private static final int QUAD_GAP = 10;
	private static final int BTN_H = 26;

	private static final Color SCRIM = new Color(6, 8, 11, 216);
	private static final Color PANEL = new Color(24, 27, 33, 250);
	private static final Color PANEL_LINE = new Color(70, 78, 90);
	private static final Color CARD = new Color(32, 36, 43);
	private static final Color EDGE = new Color(62, 69, 80);
	private static final Color INK = new Color(232, 236, 242);
	private static final Color INK_FAINT = new Color(104, 113, 126);

	private static final Font TITLE_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 19);
	private static final Font NAME_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 13);
	private static final Font BODY_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
	private static final Font LABEL_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 9);
	private static final Font BTN_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 12);


	/** Stored beside the oath, so it never shows up as a setting. */
	private static final String KEY_TIP_SHOWN = "sidePanelTipShown";
	private static final String TIP_TITLE = "Your oath is sworn";
	private static final String[] TIP_COPY = {
		"Open the Battle-Mage Mode side panel to read the rulebook, which explains how this game mode works.",
		"",
		"To change factions, denounce yours in the side panel, then ring the Cowbell Amulet in front of the Wise Old Man again.",
		"",
		"Questions? Right-click the Wise Old Man and choose BMM.",
	};

	private enum Screen
	{
		GODS, TIP
	}

	private final Client client;
	private final Oath oath;
	private final Rules rules;
	private final MouseManager mouseManager;
	private final ConfigManager configManager;
	private final net.runelite.client.ui.overlay.tooltip.TooltipManager tooltipManager;

	/** Fired when the flow finishes - the plugin starts the PKP bar's reveal. */
	private Runnable onComplete = () ->
	{
	};

	private Screen screen = Screen.GODS;
	private Faction selected;
	private boolean active;
	private final CombatGate gate;
	/** Past the combat lock: the one faction this player may swear back to, else null. */
	private Faction locked;

	private final Map<Faction, Rectangle> factionHits = new LinkedHashMap<>();
	private Rectangle lockHit;
	private Rectangle gotItHit;

	private final MouseAdapter mouseAdapter = new MouseAdapter()
	{
		@Override
		public MouseEvent mousePressed(MouseEvent e)
		{
			if (!active || e.getButton() != MouseEvent.BUTTON1)
			{
				return e;
			}
			if (handleClick(e.getX(), e.getY()))
			{
				e.consume();
			}
			return e;
		}
	};

	@Inject
	private OnboardingOverlay(Client client, Oath oath, Rules rules, MouseManager mouseManager,
		ConfigManager configManager, CombatGate gate,
		net.runelite.client.ui.overlay.tooltip.TooltipManager tooltipManager)
	{
		this.tooltipManager = tooltipManager;
		this.client = client;
		this.gate = gate;
		this.oath = oath;
		this.rules = rules;
		this.mouseManager = mouseManager;
		this.configManager = configManager;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPriority(OverlayPriority.HIGHEST);
	}

	void setOnComplete(Runnable onComplete)
	{
		this.onComplete = onComplete == null ? () ->
		{
		} : onComplete;
	}

	/** The faction hover wraps its lines at about this many characters, so it stays on screen. */
	private static final int TIP_WRAP = 46;

	/**
	 * Wraps a RuneLite tooltip ({@code </br>} lines, {@code <col=...>} colours) at word boundaries so no
	 * line runs past {@code width} visible characters. A colour open at a break is closed and reopened
	 * on the next line.
	 */
	static String wrapTip(String tip, int width)
	{
		final StringBuilder out = new StringBuilder();
		final String[] lines = tip.split("</br>", -1);
		for (int li = 0; li < lines.length; li++)
		{
			if (li > 0)
			{
				out.append("</br>");
			}
			String colour = null;
			int used = 0;
			// split into tags and words, keeping the spaces with the words
			final java.util.regex.Matcher m = java.util.regex.Pattern.compile("<[^>]*>|[^<\\s]+|\\s+").matcher(lines[li]);
			boolean pendingSpace = false;
			while (m.find())
			{
				final String t = m.group();
				if (t.startsWith("<"))
				{
					if (t.startsWith("<col="))
					{
						colour = t;
					}
					else if (t.equals("</col>"))
					{
						colour = null;
					}
					out.append(t);
				}
				else if (t.trim().isEmpty())
				{
					pendingSpace = used > 0;
				}
				else
				{
					final int need = t.length() + (pendingSpace ? 1 : 0);
					if (used > 0 && used + need > width)
					{
						if (colour != null)
						{
							out.append("</col>");
						}
						out.append("</br>");
						if (colour != null)
						{
							out.append(colour);
						}
						used = 0;
					}
					else if (pendingSpace)
					{
						out.append(' ');
						used++;
					}
					out.append(t);
					used += t.length();
					pendingSpace = false;
				}
			}
		}
		return out.toString();
	}

	/** Set by {@link #openLockedTo}: the only god the next opening allows. */
	private Faction forcedLock;
	/** Hovering a god shows what it brings (its bonds and passive): only when opened at the Wise Old Man. */
	private boolean hoverTips;

	/** Whether the next opening shows each god's effects on hover (the Wise Old Man's, not the side panel's). */
	void setHoverTips(boolean on)
	{
		hoverTips = on;
	}

	/** Shows the oath flow with only {@code god} choosable: the rest are greyed and marked LOCKED. */
	public void openLockedTo(Faction god)
	{
		forcedLock = god;
		open();
		forcedLock = null;
	}

	/** Shows the oath flow from its first screen. */
	public void open()
	{
		if (active)
		{
			return;
		}
		active = true;
		screen = Screen.GODS;
		// Start on whatever god is already in force, so changing your mind is a one-click edit
		// rather than starting from a blank screen.
		Faction current = oath.getFaction();
		selected = current != null && current.isGod() ? current : null;
		locked = forcedLock != null ? forcedLock : gate.lockedTo();
		if (locked != null && locked.isGod())
		{
			selected = locked;
		}
		mouseManager.registerMouseListener(mouseAdapter);
	}

	/** Whether the oath pop-up is on screen. */
	boolean isActive()
	{
		return active;
	}

	public void close()
	{
		if (!active)
		{
			return;
		}
		active = false;
		mouseManager.unregisterMouseListener(mouseAdapter);
	}

	// ------------------------------------------------------------------ input

	private boolean handleClick(int mx, int my)
	{
		if (screen == Screen.GODS)
		{
			for (Map.Entry<Faction, Rectangle> e : factionHits.entrySet())
			{
				if (e.getValue().contains(mx, my))
				{
					pickGod(e.getKey());
					return true;
				}
			}
			if (lockHit != null && lockHit.contains(mx, my) && selected != null)
			{
				lockIn();
				return true;
			}
			return false;
		}

		// TIP
		if (gotItHit != null && gotItHit.contains(mx, my))
		{
			configManager.setConfiguration(Oath.GROUP, KEY_TIP_SHOWN, true);
			finish();
		}
		// Swallow every click on this screen so it never reaches the game behind the pop-up.
		return true;
	}

	/** Closes the flow and starts the PKP bar's reveal. */
	private void finish()
	{
		close();
		onComplete.run();
	}

	private void pickGod(Faction f)
	{
		if (locked != null && f != locked)
		{
			return;
		}
		selected = f;
	}

	/** Swears to the highlighted god, then shows the one-time tip or closes the flow. */
	private void lockIn()
	{
		oath.swear(selected);
		Boolean shown = configManager.getConfiguration(Oath.GROUP, KEY_TIP_SHOWN, Boolean.class);
		if (shown == null || !shown)
		{
			screen = Screen.TIP;
			return;
		}
		finish();
	}

	// ----------------------------------------------------------------- render

	@Override
	public Dimension render(Graphics2D g)
	{
		if (!active)
		{
			return null;
		}
		Rectangle view = viewportBounds();
		if (view == null || view.width < 80 || view.height < 80)
		{
			return null;
		}

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

		g.setColor(SCRIM);
		g.fillRect(view.x, view.y, view.width, view.height);

		clearHits();
		if (screen == Screen.GODS)
		{
			renderGods(g, view);
			// hover a god: what they bring a group (their Bond and Pact) - at the Wise Old Man only
			final net.runelite.api.Point mouse = client.getMouseCanvasPosition();
			if (mouse != null && hoverTips)
			{
				for (Map.Entry<Faction, Rectangle> e : factionHits.entrySet())
				{
					String tip = GodBonds.choiceTooltip(e.getKey());
					// the Dwarf Multicannon window, for a god whose followers have one (Zaros)
					if (tip != null && rules.enforceCannonLevel() && rules.cannonWindowFor(e.getKey()))
					{
						tip += "</br><col=ff9f40>Dwarf Multicannon: can only be set up while your Ranged is under "
							+ rules.cannonMaxRangedLevel(e.getKey()) + ".</col>";
					}
					if (tip != null && e.getValue().contains(mouse.getX(), mouse.getY()))
					{
						tooltipManager.add(new net.runelite.client.ui.overlay.tooltip.Tooltip(wrapTip(tip, TIP_WRAP)));
						break;
					}
				}
			}
		}
		else
		{
			renderTextScreen(g, view);
		}
		return new Dimension(view.width, view.height);
	}

	private void clearHits()
	{
		factionHits.clear();
		lockHit = null;
		gotItHit = null;
	}

	/**
	 * The god screen.
	 *
	 * <p>The gods each hold a quadrant, matching the four sparkles around the cone on the plugin
	 * icon: Saradomin top left, Zamorak top right, Guthix bottom left, Zaros bottom right.
	 *
	 * <p>The panel is measured before it is drawn, walking the same arithmetic the draw pass walks,
	 * so the frame always closes below Lock-in rather than running off the bottom of the viewport.
	 */
	private void renderGods(Graphics2D g, Rectangle view)
	{
		int gridW = CARD_W * 2 + QUAD_GAP;
		int panelW = gridW + PAD * 2;
		int innerW = panelW - PAD * 2;

		int cardBlock = CARD_H;
		int gapBeforeButton = 6;

		int panelH = PAD
			+ 24                                  // title
			+ 6
			+ cardBlock                           // Saradomin and Zamorak
			+ QUAD_GAP + cardBlock                // Guthix and Zaros
			+ gapBeforeButton
			+ BTN_H                               // Lock in
			+ PAD;

		int px = view.x + (view.width - panelW) / 2;
		int py = view.y + Math.max(4, (view.height - panelH) / 2);
		drawPanel(g, px, py, panelW, panelH);

		int left = px + PAD;
		int right = left + CARD_W + QUAD_GAP;
		int y = py + PAD;

		g.setFont(TITLE_FONT);
		FontMetrics tfm = g.getFontMetrics();
		g.setColor(INK);
		g.drawString("Swear an oath", left + (innerW - tfm.stringWidth("Swear an oath")) / 2, y + 15);
		y += 24;

		y += 6;

		drawGodCard(g, Faction.SARADOMIN, left, y);
		drawGodCard(g, Faction.ZAMORAK, right, y);
		y += cardBlock + QUAD_GAP;

		drawGodCard(g, Faction.GUTHIX, left, y);
		drawGodCard(g, Faction.ZAROS, right, y);
		y += cardBlock;

		y += gapBeforeButton;

		lockHit = new Rectangle(left, y, innerW, BTN_H);
		boolean ready = selected != null;
		drawButton(g, lockHit,
			ready ? "Lock-in " + rules.lore(selected).epithet : "Choose Your Alignment",
			ready ? selected.getPrimary() : null, ready);
	}

	private void renderTextScreen(Graphics2D g, Rectangle view)
	{
		String title = TIP_TITLE;
		String[] copy = TIP_COPY;
		Faction f = oath.getFaction();
		Color accent = f != null ? f.getPrimary() : new Color(0x7FA8D8);

		// the same width as the god screen, so the two screens share one frame
		int panelW = CARD_W * 2 + QUAD_GAP + PAD * 2;
		int innerW = panelW - PAD * 2;

		// Drop lines off the end until the panel fits the viewport rather than letting the button
		// slide off the bottom of the screen where it can't be clicked.
		int chrome = PAD + 26 + 14 + BTN_H + PAD;
		int bodyBudget = Math.max(Briefing.LINE, view.height - 8 - chrome);
		String[] shown = copy;
		int bodyH = Briefing.height(g, shown, innerW);
		while (bodyH > bodyBudget && shown.length > 1)
		{
			shown = java.util.Arrays.copyOf(shown, shown.length - 1);
			bodyH = Briefing.height(g, shown, innerW);
		}
		int panelH = chrome + bodyH;

		int px = view.x + (view.width - panelW) / 2;
		int py = view.y + Math.max(4, (view.height - panelH) / 2);
		drawPanel(g, px, py, panelW, panelH);

		int left = px + PAD;
		int y = py + PAD;

		// Centred, matching the god screen, so both screens share one masthead.
		g.setFont(TITLE_FONT);
		FontMetrics tfm = g.getFontMetrics();
		g.setColor(INK);
		g.drawString(title, left + (innerW - tfm.stringWidth(title)) / 2, y + 15);
		y += 26;

		y = Briefing.draw(g, left, y, innerW, shown, accent);
		y += 14;

		gotItHit = new Rectangle(left, y, innerW, BTN_H);
		drawButton(g, gotItHit, "Got it", accent, true);
	}

	// ------------------------------------------------------------- pieces

	private void drawPanel(Graphics2D g, int px, int py, int w, int h)
	{
		g.setColor(PANEL);
		g.fill(new RoundRectangle2D.Double(px, py, w, h, 10, 10));
		g.setColor(PANEL_LINE);
		g.setStroke(new BasicStroke(1f));
		g.draw(new RoundRectangle2D.Double(px, py, w - 1, h - 1, 10, 10));
	}

	private void drawGodCard(Graphics2D g, Faction faction, int x, int y)
	{
		Rectangle card = new Rectangle(x, y, CARD_W, CARD_H);
		factionHits.put(faction, card);
		drawFactionCard(g, faction, card);
	}

	private void drawButton(Graphics2D g, Rectangle r, String label, Color fill, boolean enabled)
	{
		Color bg = fill != null ? fill : CARD;
		g.setColor(enabled ? bg : new Color(40, 44, 51));
		g.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 6, 6));
		g.setColor(enabled ? (fill != null ? fill : EDGE) : EDGE);
		g.setStroke(new BasicStroke(1f));
		g.draw(new RoundRectangle2D.Double(r.x + 1, r.y + 1, r.width - 2, r.height - 2, 6, 6));

		g.setFont(BTN_FONT);
		FontMetrics fm = g.getFontMetrics();
		g.setColor(!enabled ? INK_FAINT : (fill != null ? contrastOn(fill) : INK));
		g.drawString(label, r.x + (r.width - fm.stringWidth(label)) / 2, r.y + r.height / 2 + 5);
	}

	private void drawFactionCard(Graphics2D g, Faction faction, Rectangle r)
	{
		boolean isSelected = faction == selected;
		Color accent = faction.getPrimary();

		g.setColor(CARD);
		g.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 8, 8));
		if (isSelected)
		{
			g.setColor(FactionSigils.alpha(accent, 46));
			g.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 8, 8));
		}
		g.setColor(isSelected ? accent : EDGE);
		g.setStroke(new BasicStroke(isSelected ? 2f : 1f));
		g.draw(new RoundRectangle2D.Double(r.x + 1, r.y + 1, r.width - 2, r.height - 2, 8, 8));

		ContentPack.Lore lore = rules.lore(faction);

		FactionSigils.drawFaction(g, faction, r.x + (r.width - 38) / 2, r.y + 5, 38);

		g.setFont(NAME_FONT);
		FontMetrics fm = g.getFontMetrics();
		g.setColor(INK);
		centre(g, fm, lore.displayName, r, r.y + 58);

		// The one word of doctrine, and nothing else - the card is a choice, not a briefing.
		boolean barred = locked != null && faction != locked;
		if (barred)
		{
			// past the combat lock only the denounced faction can be chosen again
			g.setColor(new Color(10, 12, 16, 150));
			g.fill(new RoundRectangle2D.Double(r.x, r.y, r.width, r.height, 8, 8));
		}
		g.setFont(LABEL_FONT);
		fm = g.getFontMetrics();
		g.setColor(barred ? INK_FAINT : FactionSigils.alpha(accent, 235));
		centre(g, fm, barred ? "LOCKED" : lore.epithet.toUpperCase(), r, r.y + 72);
	}

	// ------------------------------------------------------------------ util

	/**
	 * The 3D game view, in canvas coordinates - the same resolution IllegalBehaviorOverlay uses, so
	 * both full-view overlays land in exactly the same place in fixed and resizable modes.
	 */
	private Rectangle viewportBounds()
	{
		int vx = client.getViewportXOffset();
		int vy = client.getViewportYOffset();
		int vw = client.getViewportWidth();
		int vh = client.getViewportHeight();
		if (vw <= 0 || vh <= 0)
		{
			vx = 0;
			vy = 0;
			vw = client.getCanvasWidth();
			vh = client.getCanvasHeight();
		}
		return (vw <= 0 || vh <= 0) ? null : new Rectangle(vx, vy, vw, vh);
	}

	private static void centre(Graphics2D g, FontMetrics fm, String text, Rectangle r, int baseline)
	{
		g.drawString(text, r.x + (r.width - fm.stringWidth(text)) / 2, baseline);
	}

	private static Color contrastOn(Color bg)
	{
		int luma = (int) (bg.getRed() * 0.299 + bg.getGreen() * 0.587 + bg.getBlue() * 0.114);
		return luma > 150 ? new Color(16, 18, 22) : Color.WHITE;
	}
}
