package com.battlemage;

import java.awt.Color;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import javax.inject.Inject;
import javax.inject.Singleton;
import net.runelite.api.Client;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.input.MouseAdapter;
import net.runelite.client.input.MouseManager;

/**
 * Every visual setting the overlays read, with a draft layer on top for the side panel's
 * appearance editor.
 *
 * <p>The values are stored as hidden items in {@link BattleMageConfig}, so they persist like any
 * other setting but never appear in RuneLite's configuration panel. While the editor is open,
 * {@link #set} writes into a draft that the overlays read straight away - the change is visible on
 * screen - but nothing reaches the config until {@link #apply()}. {@link #cancel()} throws the
 * draft away.
 *
 * <p>The editor can also ask the overlays to show a <b>sample</b> of something that is not
 * currently happening - a state text, the effect badges, a low or overcharged bar - so every
 * setting can be judged by eye. While a state text is sampled it can be dragged with the mouse to
 * place it.
 */
@Singleton
public class Appearance
{
	/** Which state the overlays should pretend is active, for the preview. */
	enum Sample
	{
		NONE, DEPLETED, OVERLOAD, CRITICAL
	}

	/** Defaults, in one place, for the editor's "Reset to defaults". Match {@link BattleMageConfig}. */
	static final Map<String, Object> DEFAULTS = new LinkedHashMap<>();


	/**
	 * Where the in-game profile starts out different from the HUD one. Anything not named here (the
	 * colours, the texts, ...) starts as whatever the HUD profile has, until it is changed in-game.
	 */
	static final Map<String, Object> IN_GAME_DEFAULTS = new LinkedHashMap<>();

	/** A state-text position of -1 means "not placed by hand": the text sits centred above the PKP bar. */
	static final double ANCHORED = -1.0;

	/** The words for the three PKP states: on the HUD bar, and floating off your character in-game. */
	static final String DEPLETED_WORD = "DEPLETED";
	static final String OVERLOADED_WORD = "OVERLOADED";
	static final String CRITICAL_WORD = "CRITICAL OVERLOAD";


	/** Gap, in pixels, between the bottom of the state text and the top of the PKP bar. */
	static final int ANCHOR_GAP_PX = 50;

	static
	{
		DEFAULTS.put("showBar", true);
		DEFAULTS.put("barLabel", "PKP");
		DEFAULTS.put("showPkpValue", true);
		DEFAULTS.put("barWidth", 220);
		DEFAULTS.put("barHeight", 24);
		DEFAULTS.put("barBorderThickness", 2);
		DEFAULTS.put("barGlow", 0);
		DEFAULTS.put("barPulse", true);
		DEFAULTS.put("showCostTicks", true);
		DEFAULTS.put("barExhaust", true);
		DEFAULTS.put("barColorFull", new Color(0x46C8FF));
		DEFAULTS.put("barColorLow", new Color(0xFF4040));
		DEFAULTS.put("overchargeColor", new Color(0x9CFF57));
		DEFAULTS.put("showEffectTimers", true);
		DEFAULTS.put("effectIconSize", 34);
		DEFAULTS.put("effectBorderEnabled", true);
		DEFAULTS.put("desaturateScreen", true);
		DEFAULTS.put("desaturationStrength", 58);
		DEFAULTS.put("depletedTextScalePercent", 100);
		DEFAULTS.put("overloadTextScalePercent", 100);
		DEFAULTS.put("criticalTextScalePercent", 100);
		DEFAULTS.put("depletedText", "PKP DEPLETED");
		DEFAULTS.put("overloadText", "PKP OVERLOAD");
		DEFAULTS.put("criticalText", "CRITICAL OVERLOAD");
		DEFAULTS.put("depletedColor", new Color(0xFF2A2A));
		DEFAULTS.put("overloadColor", new Color(0xC04AFF));
		DEFAULTS.put("criticalColor", new Color(0xFFB300));
		// -1 = not placed by hand: sit centred, 50px above the PKP bar (see PkpStateOverlay)
		DEFAULTS.put("stateTextXPercent", ANCHORED);
		DEFAULTS.put("stateTextYPercent", ANCHORED);
		DEFAULTS.put("criticalTextXPercent", ANCHORED);
		DEFAULTS.put("criticalTextYPercent", ANCHORED);
		DEFAULTS.put("pkpPopupsEnabled", true);
		DEFAULTS.put("pkpPopupSeconds", 3);
		DEFAULTS.put("inventoryTooltips", true);
		DEFAULTS.put("spellTooltips", true);
		DEFAULTS.put("partyHeadBars", true);
		DEFAULTS.put("partyAuras", true);
		DEFAULTS.put("partyExpand", false);
		DEFAULTS.put("partyVirtualLevels", false);
		DEFAULTS.put("partyWorlds", true);
		DEFAULTS.put("partyShowPassphrase", true);
		DEFAULTS.put("partyDeathCards", true);
		DEFAULTS.put("partyPictures", true);
		DEFAULTS.put("castCardsEnabled", true);
		DEFAULTS.put("levelUpCards", true);
		// where the cards land, in percent across and down the game view (0 = left/top edge)
		DEFAULTS.put("castCardsX", 0);
		DEFAULTS.put("castCardsY", 0);
		DEFAULTS.put("levelCardX", 100);
		DEFAULTS.put("levelCardY", 0);
		DEFAULTS.put("meleeColor", new Color(0xF2F2F2));
		DEFAULTS.put("combatSpellColor", new Color(0x46C8FF));
		DEFAULTS.put("curseSpellColor", new Color(0xFF4FD8));
		DEFAULTS.put("illegalInventoryShade", new Color(0xFFB300));
		DEFAULTS.put("illegalExemptOutline", new Color(0x39FF14));
		DEFAULTS.put("auraMode", AuraMode.SOUL);
		DEFAULTS.put("showOwnAura", true);
		// the in-game style's pieces: off in the HUD profile, on in the in-game one (IN_GAME_DEFAULTS)
		DEFAULTS.put("selfGlow", false);
		DEFAULTS.put("pkpOrb", false);
		DEFAULTS.put("effectParticles", false);
		DEFAULTS.put("floatTextEnabled", true);
		DEFAULTS.put("floatTextScalePercent", 100);
		DEFAULTS.put("floatTextSeconds", 2);
		DEFAULTS.put("floatTextRise", 60);
		DEFAULTS.put("pkpOrbFlipped", false);
		DEFAULTS.put("pkpOrbScale", 125);
		DEFAULTS.put("pkpOrbPopupsSideways", false);
		DEFAULTS.put("pkpBarPopupsAtBar", true);
		DEFAULTS.put("pkpBarPopupsRight", false);
		DEFAULTS.put("pkpBarPopupsBelow", false);

		IN_GAME_DEFAULTS.put("showBar", false);
		IN_GAME_DEFAULTS.put("showEffectTimers", false);
		IN_GAME_DEFAULTS.put("selfGlow", true);
		IN_GAME_DEFAULTS.put("pkpOrb", true);
		IN_GAME_DEFAULTS.put("castCardsEnabled", false);
		IN_GAME_DEFAULTS.put("levelUpCards", false);
		IN_GAME_DEFAULTS.put("effectParticles", true);
	}


	/** The in-game profile's settings are stored under their HUD names with this in front. */
	private static final String IN_GAME_PREFIX = "ingame_";

	/** The colour settings each faction's look sets. Everything else comes from {@link #DEFAULTS}. */
	static final String[] PALETTE_KEYS = {
		"barColorFull", "barColorLow", "overchargeColor", "depletedColor", "overloadColor",
		"criticalColor", "meleeColor", "combatSpellColor", "curseSpellColor",
		"illegalInventoryShade", "illegalExemptOutline"};

	/**
	 * The default look for a sworn faction, or the plain defaults when there is none.
	 *
	 * <p>Every colour is worked out from the god's own colour by its place on the colour wheel, so
	 * the four looks follow one logic:
	 * <ul>
	 *   <li>the faction hue itself: the full bar; a near-white tint of it for melee</li>
	 *   <li>its neighbours (30 degrees either side): combat spells and curses</li>
	 *   <li>its complement (opposite, 180 degrees): the low end of the bar and the DEPLETED text,
	 *       so running dry always reads as the opposite of your god</li>
	 *   <li>its triad (120 and 240 degrees): the overcharge, the exempt-item outline and the
	 *       OVERLOAD text</li>
	 *   <li>its split complement (150 and 210 degrees): CRITICAL OVERLOAD and the lockdown wash</li>
	 * </ul>
	 */
	static Map<String, Object> defaultsFor(Faction f)
	{
		Map<String, Object> out = new LinkedHashMap<>(DEFAULTS);
		if (f == null)
		{
			return out;
		}
		float[] hsb = Color.RGBtoHSB(f.getPrimary().getRed(), f.getPrimary().getGreen(), f.getPrimary().getBlue(), null);
		float h = hsb[0];
		out.put("barColorFull", wheel(h, 0, 0.72f, 1.00f));
		out.put("meleeColor", wheel(h, 0, 0.08f, 0.96f));
		out.put("combatSpellColor", wheel(h, 30, 0.70f, 1.00f));
		out.put("curseSpellColor", wheel(h, -30, 0.70f, 1.00f));
		out.put("barColorLow", wheel(h, 180, 0.75f, 1.00f));
		out.put("depletedColor", wheel(h, 180, 0.88f, 1.00f));
		out.put("overchargeColor", wheel(h, 120, 0.65f, 1.00f));
		out.put("illegalExemptOutline", wheel(h, 120, 0.92f, 1.00f));
		out.put("overloadColor", wheel(h, 240, 0.72f, 1.00f));
		out.put("criticalColor", wheel(h, 150, 0.90f, 1.00f));
		out.put("illegalInventoryShade", wheel(h, 210, 0.90f, 1.00f));
		return out;
	}

	/** A colour the given number of degrees round the wheel from hue h (0..1). */
	private static Color wheel(float h, int degrees, float sat, float bright)
	{
		float hue = h + degrees / 360f;
		hue -= (float) Math.floor(hue);
		return new Color(Color.HSBtoRGB(hue, sat, bright));
	}

	private final BattleMageConfig config;
	private final ConfigManager configManager;
	private final MouseManager mouseManager;
	private final Client client;
	private final Oath oath;

	/**
	 * The faction whose look the stored colours were last switched to. Starts empty, so the first
	 * {@link #followFaction()} gives a sworn player who never touched the colours their god's look.
	 */
	private Faction lookFaction;

	private final Map<String, Object> draft = new ConcurrentHashMap<>();
	private volatile boolean editing;
	private volatile Sample sample = Sample.NONE;
	/** Bar fill to show instead of the real one, 0..1, or negative for the real value. */
	private volatile double sampleFill = -1;
	private volatile boolean sampleOvercharge;
	private volatile boolean sampleEffects;

	/** Where the state text was last drawn, in canvas pixels - what a drag has to land on. */
	private volatile Rectangle stateTextBounds;
	private volatile boolean dragging;
	private int dragDx;
	private int dragDy;
	private Runnable onDraftChange = () ->
	{
	};

	private final MouseAdapter dragHandler = new MouseAdapter()
	{
		@Override
		public MouseEvent mousePressed(MouseEvent e)
		{
			Rectangle b = stateTextBounds;
			if (editing && draggableSample() && b != null && b.contains(e.getPoint()))
			{
				dragging = true;
				dragDx = e.getX() - (int) b.getCenterX();
				dragDy = e.getY() - (int) b.getCenterY();
				e.consume();
			}
			return e;
		}

		@Override
		public MouseEvent mouseDragged(MouseEvent e)
		{
			if (dragging)
			{
				moveStateText(e.getX() - dragDx, e.getY() - dragDy);
				e.consume();
			}
			return e;
		}

		@Override
		public MouseEvent mouseReleased(MouseEvent e)
		{
			if (dragging)
			{
				dragging = false;
				e.consume();
			}
			return e;
		}
	};

	@Inject
	Appearance(BattleMageConfig config, ConfigManager configManager, MouseManager mouseManager, Client client, Oath oath)
	{
		this.config = config;
		this.configManager = configManager;
		this.mouseManager = mouseManager;
		this.client = client;
		this.oath = oath;
	}

	/**
	 * Follows a change of god: every colour still at the old faction's look (or the plain defaults)
	 * moves to the new faction's look. A colour the player picked themselves is left alone.
	 */
	void followFaction()
	{
		Faction next = oath.getFaction();
		if (next == lookFaction)
		{
			return;
		}
		Map<String, Object> was = defaultsFor(lookFaction);
		Map<String, Object> now = defaultsFor(next);
		for (String key : PALETTE_KEYS)
		{
			Color stored = configManager.getConfiguration(BattleMageConfig.GROUP, key, Color.class);
			if (stored == null || sameRgb(stored, was.get(key)) || sameRgb(stored, DEFAULTS.get(key)))
			{
				configManager.setConfiguration(BattleMageConfig.GROUP, key, now.get(key));
			}
			// the in-game profile only has its own colour once one was picked there; it follows too
			Color mine = configManager.getConfiguration(BattleMageConfig.GROUP, IN_GAME_PREFIX + key, Color.class);
			if (mine != null && (sameRgb(mine, was.get(key)) || sameRgb(mine, DEFAULTS.get(key))))
			{
				configManager.setConfiguration(BattleMageConfig.GROUP, IN_GAME_PREFIX + key, now.get(key));
			}
		}
		lookFaction = next;
	}

	private static boolean sameRgb(Color c, Object o)
	{
		return o instanceof Color && ((Color) o).getRGB() == c.getRGB();
	}

	// ------------------------------------------------------------------ editing

	/** Opens a draft (or keeps the open one). Nothing changes until something is {@link #set}. */
	void begin(Runnable onDraftChange)
	{
		this.onDraftChange = onDraftChange == null ? () ->
		{
		} : onDraftChange;
		if (editing)
		{
			return;
		}
		draft.clear();
		editing = true;
		mouseManager.registerMouseListener(dragHandler);
	}

	boolean isEditing()
	{
		return editing;
	}

	/** Puts a value in the draft; the overlays show it at once. */
	void set(String key, Object value)
	{
		if (editing && value != null)
		{
			draft.put(key, value);
		}
	}

	/** Writes the draft to the config and closes the editor. */
	void apply()
	{
		for (Map.Entry<String, Object> e : draft.entrySet())
		{
			configManager.setConfiguration(BattleMageConfig.GROUP, storedKey(e.getKey()), e.getValue());
		}
		end();
	}

	/** Throws the draft away and closes the editor. */
	void cancel()
	{
		end();
	}

	/**
	 * Puts every default into the draft - the sworn faction's look, with the X-Ray aura. Still
	 * needs {@link #apply()} to stick.
	 */
	void resetDraftToDefaults()
	{
		if (editing)
		{
			draft.putAll(defaultsFor(oath.getFaction()));
			if (pkpStyle() == PkpStyle.IN_GAME)
			{
				draft.putAll(IN_GAME_DEFAULTS);
			}
		}
	}

	private void end()
	{
		if (!editing)
		{
			return;
		}
		editing = false;
		dragging = false;
		draft.clear();
		clearSamples();
		mouseManager.unregisterMouseListener(dragHandler);
	}

	// ------------------------------------------------------------------ samples

	void showSample(Sample s)
	{
		sample = s == null ? Sample.NONE : s;
	}

	void showSampleFill(double fill, boolean overcharge)
	{
		sampleFill = fill;
		sampleOvercharge = overcharge;
	}

	void showSampleEffects(boolean on)
	{
		sampleEffects = on;
	}

	void clearSamples()
	{
		sample = Sample.NONE;
		sampleFill = -1;
		sampleOvercharge = false;
		sampleEffects = false;
	}

	/** The state the overlays should draw for the preview, or NONE for the real one. */
	Sample sample()
	{
		return editing ? sample : Sample.NONE;
	}

	/** A bar fill to preview (0..1), or negative to draw the real fill. */
	double sampleFill()
	{
		return editing ? sampleFill : -1;
	}

	boolean sampleOvercharge()
	{
		return editing && sampleOvercharge;
	}

	boolean sampleEffects()
	{
		return editing && sampleEffects;
	}

	// ---------------------------------------------------------------- dragging

	void setStateTextBounds(Rectangle bounds)
	{
		stateTextBounds = bounds;
	}

	private boolean draggableSample()
	{
		return sample != Sample.NONE;
	}

	/** The config keys that hold where the given state's text sits. Critical has its own pair. */
	static String[] positionKeys(Sample s)
	{
		return s == Sample.CRITICAL
			? new String[]{"criticalTextXPercent", "criticalTextYPercent"}
			: new String[]{"stateTextXPercent", "stateTextYPercent"};
	}

	/** The default position for the given state's text, in percent of the canvas. */
	static double[] defaultPosition(Sample s)
	{
		return new double[]{ANCHORED, ANCHORED};
	}

	private void moveStateText(int cx, int cy)
	{
		int cw = client.getCanvasWidth();
		int ch = client.getCanvasHeight();
		if (cw <= 0 || ch <= 0)
		{
			return;
		}
		double x = Math.max(0, Math.min(100, cx * 100.0 / cw));
		double y = Math.max(0, Math.min(100, cy * 100.0 / ch));
		String[] keys = positionKeys(sample);
		draft.put(keys[0], Math.round(x * 10) / 10.0);
		draft.put(keys[1], Math.round(y * 10) / 10.0);
		onDraftChange.run();
	}

	// ------------------------------------------------------------------ reading

	@SuppressWarnings("unchecked")
	private <T> T get(String key, Supplier<T> stored)
	{
		if (editing)
		{
			Object v = draft.get(key);
			if (v != null)
			{
				return (T) v;
			}
		}
		if (inGameProfile(key))
		{
			Object v = inGameValue(key);
			if (v != null)
			{
				return (T) v;
			}
		}
		return stored.get();
	}

	/**
	 * A setting with no getter on {@link BattleMageConfig}: the draft, then the current profile,
	 * then the stored HUD value, then the default.
	 */
	@SuppressWarnings("unchecked")
	private <T> T value(String key)
	{
		return get(key, () ->
		{
			Object d = DEFAULTS.get(key);
			Object v = configManager.getConfiguration(BattleMageConfig.GROUP, key, d.getClass());
			return (T) (v != null ? v : d);
		});
	}

	/** Whether this setting is read from the in-game profile right now. Party settings are shared. */
	private boolean inGameProfile(String key)
	{
		return pkpStyle() == PkpStyle.IN_GAME && DEFAULTS.containsKey(key) && !key.startsWith("party");
	}

	/** The in-game profile's own value, or its starting value, or null to fall back to the HUD's. */
	private Object inGameValue(String key)
	{
		Object d = DEFAULTS.get(key);
		Object v = configManager.getConfiguration(BattleMageConfig.GROUP, IN_GAME_PREFIX + key, d.getClass());
		return v != null ? v : IN_GAME_DEFAULTS.get(key);
	}

	/** The config key a setting is saved under for the current profile. */
	private String storedKey(String key)
	{
		return inGameProfile(key) ? IN_GAME_PREFIX + key : key;
	}

	// ------------------------------------------------------------------ PKP style

	/** HUD or in-game: which look (and which profile of settings) is in use. Shared, not per profile. */
	PkpStyle pkpStyle()
	{
		PkpStyle s = style;
		if (s == null)
		{
			s = configManager.getConfiguration(BattleMageConfig.GROUP, "pkpStyle", PkpStyle.class);
			// in-game is the default look until the player picks one
			s = s == null ? PkpStyle.IN_GAME : s;
			style = s;
		}
		return s;
	}

	/** Read once, then kept: every setting asks which profile it comes from, many times a frame. */
	private volatile PkpStyle style;

	/** The side panel's PKP Style slider: saved straight away. */
	void setPkpStyle(PkpStyle next)
	{
		style = next;
		configManager.setConfiguration(BattleMageConfig.GROUP, "pkpStyle", next);
	}

	boolean inGameStyle()
	{
		return pkpStyle() == PkpStyle.IN_GAME;
	}

	/** Your own character glows with your PKP state, like party members do. */
	boolean selfGlow()
	{
		return value("selfGlow");
	}

	/** The small PKP orb by the minimap. */
	boolean pkpOrb()
	{
		return value("pkpOrb");
	}

	/** Particles round your aura while a positive PKP effect is running. */
	boolean effectParticles()
	{
		return value("effectParticles");
	}

	/** State words that float off the PKP orb (in-game) or out of the PKP bar (HUD) as a state starts. */
	boolean floatTextEnabled()
	{
		return value("floatTextEnabled");
	}

	int floatTextScalePercent()
	{
		return value("floatTextScalePercent");
	}

	int floatTextSeconds()
	{
		return value("floatTextSeconds");
	}

	/** How far the floating text rises over its life, in pixels. */
	int floatTextRise()
	{
		return value("floatTextRise");
	}

	/** The PKP orb's number sits right of the orb instead of left. Set from the orb's right-click menu. */
	boolean pkpOrbFlipped()
	{
		return value("pkpOrbFlipped");
	}

	/**
	 * With the PKP orb showing, the PKP gain/loss numbers scroll sideways from it (away from the
	 * nearer screen edge) instead of up or down. Set from the orb's right-click menu.
	 */
	boolean pkpOrbPopupsSideways()
	{
		return value("pkpOrbPopupsSideways");
	}

	/**
	 * The PKP gain/loss numbers come off the PKP bar, at one of its corners (above-left unless another
	 * is picked from the bar's Shift + right-click menu).
	 */
	boolean pkpBarPopupsAtBar()
	{
		return value("pkpBarPopupsAtBar");
	}

	/** At the bar: the numbers line up with its right end rather than its left. */
	boolean pkpBarPopupsRight()
	{
		return value("pkpBarPopupsRight");
	}

	/** At the bar: the numbers scroll down from under it rather than up from above it. */
	boolean pkpBarPopupsBelow()
	{
		return value("pkpBarPopupsBelow");
	}

	/** The PKP orb's size, 100-175%. Set from the orb's right-click menu. */
	int pkpOrbScale()
	{
		return value("pkpOrbScale");
	}

	/** Saves one setting straight away, to the current style's profile (the orb's right-click menu). */
	void setNow(String key, Object v)
	{
		configManager.setConfiguration(BattleMageConfig.GROUP, storedKey(key), v);
	}

	/** The aura under your character. Set straight from the side panel's slider, not the editor. */
	AuraMode auraMode()
	{
		AuraMode m = get("auraMode", config::auraMode);
		// Soul is the default until the player picks one; "None" is no longer a choice on the slider
		// (hiding your aura is a setting now): it reads as the default too
		return m == null || m == AuraMode.NONE ? AuraMode.SOUL : m;
	}

	/**
	 * Whether your own aura is drawn (and shown to the party) at all. Off for anyone who had picked
	 * "None" on the old slider, until they change it.
	 */
	boolean showOwnAura()
	{
		return get("showOwnAura", () ->
		{
			Boolean v = configManager.getConfiguration(BattleMageConfig.GROUP, "showOwnAura", Boolean.class);
			return v != null ? v : config.auraMode() != AuraMode.NONE;
		});
	}

	/** The aura actually under you: your choice, or NONE while your aura is switched off. */
	AuraMode shownAura()
	{
		return showOwnAura() ? auraMode() : AuraMode.NONE;
	}

	/** The side panel's "show teammates' PKP in game" box: saved straight away. */
	void setPartyHeadBars(boolean on)
	{
		configManager.setConfiguration(BattleMageConfig.GROUP, "partyHeadBars", on);
	}

	void setAuraMode(AuraMode mode)
	{
		configManager.setConfiguration(BattleMageConfig.GROUP, storedKey("auraMode"), mode);
	}

	boolean showBar()
	{
		return get("showBar", config::showBar);
	}

	String barLabel()
	{
		return get("barLabel", config::barLabel);
	}

	boolean showPkpValue()
	{
		return get("showPkpValue", config::showPkpValue);
	}

	int barWidth()
	{
		return get("barWidth", config::barWidth);
	}

	int barHeight()
	{
		return get("barHeight", config::barHeight);
	}

	int barBorderThickness()
	{
		return get("barBorderThickness", config::barBorderThickness);
	}

	int barGlow()
	{
		return get("barGlow", config::barGlow);
	}

	boolean barPulse()
	{
		return get("barPulse", config::barPulse);
	}

	boolean barExhaust()
	{
		return get("barExhaust", config::barExhaust);
	}

	boolean showCostTicks()
	{
		return get("showCostTicks", config::showCostTicks);
	}

	Color barColorFull()
	{
		return get("barColorFull", config::barColorFull);
	}

	Color barColorLow()
	{
		return get("barColorLow", config::barColorLow);
	}

	Color overchargeColor()
	{
		return get("overchargeColor", config::overchargeColor);
	}

	boolean showEffectTimers()
	{
		return get("showEffectTimers", config::showEffectTimers);
	}

	int effectIconSize()
	{
		return get("effectIconSize", config::effectIconSize);
	}

	boolean effectBorderEnabled()
	{
		return get("effectBorderEnabled", config::effectBorderEnabled);
	}

	boolean desaturateScreen()
	{
		return get("desaturateScreen", config::desaturateScreen);
	}

	int desaturationStrength()
	{
		return get("desaturationStrength", config::desaturationStrength);
	}

	int depletedTextScalePercent()
	{
		return get("depletedTextScalePercent", config::depletedTextScalePercent);
	}

	int overloadTextScalePercent()
	{
		return get("overloadTextScalePercent", config::overloadTextScalePercent);
	}

	int criticalTextScalePercent()
	{
		return get("criticalTextScalePercent", config::criticalTextScalePercent);
	}

	String depletedText()
	{
		return get("depletedText", config::depletedText);
	}

	String overloadText()
	{
		return get("overloadText", config::overloadText);
	}

	String criticalText()
	{
		return get("criticalText", config::criticalText);
	}

	Color depletedColor()
	{
		return get("depletedColor", config::depletedColor);
	}

	Color overloadColor()
	{
		return get("overloadColor", config::overloadColor);
	}

	Color criticalColor()
	{
		return get("criticalColor", config::criticalColor);
	}

	double stateTextXPercent()
	{
		return get("stateTextXPercent", config::stateTextXPercent);
	}

	double stateTextYPercent()
	{
		return get("stateTextYPercent", config::stateTextYPercent);
	}

	double criticalTextXPercent()
	{
		return get("criticalTextXPercent", config::criticalTextXPercent);
	}

	double criticalTextYPercent()
	{
		return get("criticalTextYPercent", config::criticalTextYPercent);
	}

	boolean pkpPopupsEnabled()
	{
		return get("pkpPopupsEnabled", config::pkpPopupsEnabled);
	}

	int pkpPopupSeconds()
	{
		return get("pkpPopupSeconds", config::pkpPopupSeconds);
	}

	boolean inventoryTooltips()
	{
		return get("inventoryTooltips", config::inventoryTooltips);
	}

	boolean spellTooltips()
	{
		return get("spellTooltips", config::spellTooltips);
	}

	/** Where the cast cards land: percent across the game view (0 left edge, 100 right edge). */
	int castCardsX()
	{
		return value("castCardsX");
	}

	/** Where the cast cards land: percent down the game view (0 top, 100 bottom). */
	int castCardsY()
	{
		return value("castCardsY");
	}

	/** Where the level-up card lands: percent across the game view. */
	int levelCardX()
	{
		return value("levelCardX");
	}

	/** Where the level-up card lands: percent down the game view. */
	int levelCardY()
	{
		return value("levelCardY");
	}

	boolean castCardsEnabled()
	{
		return get("castCardsEnabled", config::castCardsEnabled);
	}

	boolean partyHeadBars()
	{
		return get("partyHeadBars", config::partyHeadBars);
	}

	boolean partyAuras()
	{
		return get("partyAuras", config::partyAuras);
	}

	boolean partyExpand()
	{
		return get("partyExpand", config::partyExpand);
	}

	boolean partyVirtualLevels()
	{
		return get("partyVirtualLevels", config::partyVirtualLevels);
	}

	boolean partyWorlds()
	{
		return get("partyWorlds", config::partyWorlds);
	}

	boolean partyPictures()
	{
		return get("partyPictures", config::partyPictures);
	}

	boolean partyDeathCards()
	{
		return get("partyDeathCards", config::partyDeathCards);
	}

	boolean partyShowPassphrase()
	{
		return get("partyShowPassphrase", config::partyShowPassphrase);
	}

	boolean levelUpCards()
	{
		return get("levelUpCards", config::levelUpCards);
	}

	Color meleeColor()
	{
		return get("meleeColor", config::meleeColor);
	}

	Color combatSpellColor()
	{
		return get("combatSpellColor", config::combatSpellColor);
	}

	Color curseSpellColor()
	{
		return get("curseSpellColor", config::curseSpellColor);
	}

	/** Wash over the inventory and worn equipment during CRITICAL OVERLOAD. */
	Color illegalInventoryShade()
	{
		return get("illegalInventoryShade", config::illegalInventoryShade);
	}

	/** Outline around the item that stays usable during CRITICAL OVERLOAD. */
	Color illegalExemptOutline()
	{
		return get("illegalExemptOutline", config::illegalExemptOutline);
	}
}
