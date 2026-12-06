package com.battlemage;

import com.google.inject.Provides;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.EquipmentInventorySlot;
import net.runelite.api.GameState;
import net.runelite.api.Hitsplat;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.NPC;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.StatChanged;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.game.ItemEquipmentStats;
import net.runelite.client.game.ItemStats;
import net.runelite.client.util.Text;
import java.awt.Rectangle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.runelite.api.HitsplatID;
import net.runelite.api.PlayerComposition;
import net.runelite.api.Point;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.kit.KitType;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.party.PartyDataService;
import net.runelite.client.party.PartyDataType;
import net.runelite.client.task.Schedule;

@Slf4j
@PluginDescriptor(
	name = "Battle-Mage Mode",
	// Explicit so the enabled/disabled key stays put even if the class is renamed again.
	configName = "battlemagemode",
	description = "Magic-attack gear restrictions and the PKP melee/ranged/magic resource system",
	tags = {"battle", "mage", "battlemage", "hcim", "ironman", "pkp", "magic", "melee", "ranged", "restriction", "challenge"}
)
public class BattleMagePlugin extends Plugin
{
	private static final int WEAPON_SLOT = EquipmentInventorySlot.WEAPON.getSlotIdx();
	private static final int SPELLBOOK_GROUP = 218;
	private static final long COMBAT_GRACE_MS = 3000L;
	/** CRITICAL OVERLOAD holds on this much longer than the usual out-of-combat grace. */
	private static final long CRITICAL_EXTRA_GRACE_MS = 2000L;
	/** CRITICAL OVERLOAD runs for 10 game ticks. Every further restoring attack restarts it. */
	private static final long CRITICAL_OVERLOAD_MS = 6000L;
	private static final long OVERLOAD_FOOD_MS = 3000L;
	private static final long PENDING_CAST_WINDOW_MS = 6000L;
	private static final double TICK_SECONDS = 0.6;
	private static final long TICK_MS_L = 600L;
	/** Volume (0-100) of the sting played once when the PKP bar first appears. */
	private static final int OATH_SOUND_VOLUME = 70;
	private static final int TITHES_SOUND_VOLUME = 25;
	private static final int TITHES_CLICK_VOLUME = 35;
	/** How far below full volume the swell starts, in dB. */
	private static final double TITHES_SWELL_START_DB = -18.0;
	/** How long the TITHES choir takes to swell from a whisper to full volume. */
	private static final long TITHES_SWELL_MS = 9000L;

	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private ScheduledExecutorService executor;
	@Inject private ConfigManager configManager;
	@Inject private Appearance look;
	@Inject private Rules rules;
	@Inject private Oath oath;
	@Inject private OnboardingOverlay onboardingOverlay;
	@Inject private ClientToolbar clientToolbar;
	@Inject private ItemManager itemManager;
	@Inject private SpriteManager spriteManager;
	@Inject private Sfx sfx;
	@Inject private OverlayManager overlayManager;
	@Inject private PkpBarOverlay barOverlay;
	@Inject private EffectTimerOverlay effectTimerOverlay;
	@Inject private PkpStateOverlay stateOverlay;
	@Inject private PkpTooltipOverlay tooltipOverlay;
	@Inject private PkpPopupOverlay popupOverlay;
	@Inject private IllegalBehaviorOverlay illegalOverlay;
	@Inject private CastCardOverlay castCardOverlay;
	@Inject private LevelUpCardOverlay levelUpCardOverlay;
	@Inject private DeathSignposts deathSignposts;
	@Inject private FactionlessBlackoutOverlay factionlessBlackout;
	@Inject private CriticalBlackoutOverlay criticalBlackout;
	@Inject private LunarBlessings lunarBlessings;
	@Inject private OffLimitItemOverlay offLimitOverlay;
	@Inject private SpellBlockOverlay spellBlockOverlay;
	@Inject private WiseOldMan wiseOldMan;
	@Inject private BeginHintOverlay beginHintOverlay;
	@Inject private FactionAuraOverlay factionAuraOverlay;
	@Inject private SoulAura soulAura;
	@Inject private DemonicBrutus demonicBrutus;
	@Inject private ClownRespawn clownRespawn;
	@Inject private CombatGate combatGate;
	@Inject private CombatNoticeOverlay combatNotice;
	@Inject private PartySync partySync;
	@Inject private MoonsOfPeril moons;
	@Inject private CowbellRing cowbellRing;
	@Inject private PartyAvatar partyAvatar;
	@Inject private PartyPkpOverlay partyPkpOverlay;
	@Inject private FloatingStateTextOverlay floatingStateText;
	@Inject private BaldBubbleOverlay baldBubble;
	@Inject private PkpOrbOverlay pkpOrbOverlay;
	@Inject private RespectsOverlay respectsOverlay;
	@Inject private PartyDataService partyDataService;
	/** Combat level as last seen, so a level-up across the warning levels is caught once. */
	private int lastCombatLevel;
	/** Ranged xp as last seen (-1 until the login reading), for the first-xp cannon reminder. */
	private int lastRangedXp = -1;
	/**
	 * Saved once the first-Ranged-xp cannon reminder has been shown. (Renamed when the cannon rules
	 * changed to 75 for everyone and 82 for Zaros, so everyone sees it once more.)
	 */
	private static final String KEY_CANNON_FIRST = "cannonFirstXpShown75";
	/** Saved once the Combat Level 99 renewal notice has been shown. */
	private static final String KEY_RENEW_SEEN = "renewNoticeShown";
	/** Saved when "Don't remind me again" is ticked on the renewal notice. */
	private static final String KEY_RENEW_OFF = "renewNoticeOff";
	/** Saved when "Don't remind me again" is ticked on the cannon reminder (renamed with the rule change too). */
	private static final String KEY_CANNON_OFF = "cannonReminderOff75";

	/** Hitpoints as last seen, so the drop to 0 is caught once. */
	private int lastBoostedHp = -1;
	@Inject private ChatDialogue chatDialogue;
	@Inject private EventBus eventBus;

	/** Side panel and its toolbar button, built in startUp so the panel can reach the plugin. */
	private BattleMagePanel panel;
	private NavigationButton navButton;

	private final Map<PsiAction, String> lastSpell = new EnumMap<>(PsiAction.class);

	// gear caches
	private final Set<String> magicExceptionNames = new HashSet<>();
	private final Set<Integer> magicExceptionIds = new HashSet<>();
	private final Set<String> magicForceNames = new HashSet<>();
	private final Set<Integer> magicForceIds = new HashSet<>();
	private final Set<String> weaponExceptionNames = new HashSet<>();
	private final Set<Integer> weaponExceptionIds = new HashSet<>();
	private final Set<String> rangedNames = new HashSet<>();
	private final Set<Integer> rangedIds = new HashSet<>();
	/** Per-weapon ranged PKP amounts, overriding the base ranged restore. */
	private final Map<String, Integer> rangedAdvNames = new HashMap<>();
	private final Map<Integer, Integer> rangedAdvIds = new HashMap<>();
	/** Shields, and the PKP a block earns with each one that has its own amount. */
	private final Set<String> shieldNames = new HashSet<>();
	private final Set<Integer> shieldIds = new HashSet<>();
	private final Map<String, Integer> shieldPkpNames = new HashMap<>();
	private final Map<Integer, Integer> shieldPkpIds = new HashMap<>();
	/** Off-hand items (the god books) that earn nothing from blocking. */
	private final Set<String> noBlockPkpNames = new HashSet<>();
	private final Set<Integer> noBlockPkpIds = new HashSet<>();
	/** Off-hand items (books, the Antler guard) that cost PKP on a block. */
	private final Map<String, Integer> blockPenaltyNames = new HashMap<>();
	private final Map<Integer, Integer> blockPenaltyIds = new HashMap<>();
	private static final int SHIELD_SLOT = EquipmentInventorySlot.SHIELD.getSlotIdx();
	private final Set<Integer> rangedAnimations = new HashSet<>();

	// special attacks
	private final Map<String, Integer> specDeltaNames = new HashMap<>();
	private final Map<Integer, Integer> specDeltaIds = new HashMap<>();
	private final Map<String, SpecEffect> specEffectNames = new HashMap<>();
	private final Map<Integer, SpecEffect> specEffectIds = new HashMap<>();
	private final Map<String, Integer> consumableDeltaNames = new HashMap<>();
	private final Map<Integer, Integer> consumableDeltaIds = new HashMap<>();
	private final Map<String, SpecEffect> consumableEffectNames = new HashMap<>();
	private final Map<Integer, SpecEffect> consumableEffectIds = new HashMap<>();

	// pacifist items (attack + offensive casting disabled while worn)
	private final Set<String> pacifistNames = new HashSet<>();
	private final Set<Integer> pacifistIds = new HashSet<>();

	// overcharge sources
	private final Set<String> overchargeNames = new HashSet<>();
	private final Set<Integer> overchargeIds = new HashSet<>();

	// sustained-freeze pairings: weapon -> the spells that keep its freeze alive
	private final Map<String, Set<String>> sustainSpellsByName = new HashMap<>();
	private final Map<Integer, Set<String>> sustainSpellsById = new HashMap<>();

	// equipment that raises the ceiling while worn (the god books), and the total it is worth now
	private final Map<String, Integer> maxPkpItemNames = new HashMap<>();
	private final Map<Integer, Integer> maxPkpItemIds = new HashMap<>();
	private int wornMaxPkpBonus;
	/** Spells with their own flat cost, by lower-case name. */
	private final Map<String, Integer> spellCostByName = new HashMap<>();
	/** Spells that get cheaper from a Magic level up, by lower-case name: {level, cost}. */
	private final Map<String, int[]> spellLevelCostByName = new HashMap<>();
	/** PKP buffer equipment, by lower-case name: {overload side, depletion side}. */
	private final Map<String, int[]> pkpBufferByName = new HashMap<>();
	/** The worn PKP buffer on each side, summed over everything equipped. Refreshed on the tick. */
	private volatile int wornBufferOverload;
	private volatile int wornBufferDepletion;
	/** Save-from-a-state equipment, by lower-case name: {percent chance, spot-anim id, sides}. */
	private final Map<String, int[]> stateSaveByName = new HashMap<>();
	/** Which state a save is for, as bits in a save's sides. */
	private static final int SAVE_OVERLOAD = 1;
	private static final int SAVE_DEPLETION = 2;
	private static final int SAVE_CRITICAL = 4;
	/** Every worn save item's {chance, spot-anim, sides}. Refreshed on the tick. */
	private volatile List<int[]> wornSaves = new ArrayList<>();
	/** Worn bonuses, by lower-case name: {melee gain, block gain, regen %, restore %}. */
	private final Map<String, int[]> wornBonusByName = new HashMap<>();
	private volatile int wornMeleeBonus;
	private volatile int wornBlockBonus;
	private volatile double wornRegenFactor = 1.0;
	private volatile double wornRestoreFactor = 1.0;
	/** The extra buffer from set bonuses with enough pieces on. Refreshed with the spell costs. */
	private volatile int setBufferOverload;
	private volatile int setBufferDepletion;
	/** A worn set (Guthan's, Torag's) stops CRITICAL OVERLOAD from starting at all. */
	private volatile boolean setNoCritical;
	/** The best worn set chance (Verac's) to stop a fresh overload. */
	private volatile int setSaveOverload;
	/** {@code weapon name -> PKP} won or lost on every hit (Ham joint). */
	private final Map<String, Integer> hitGambleByName = new HashMap<>();

	/** Worn chance items, by lower-case name: {free cast %, no gain %}. */
	private final Map<String, int[]> chanceByName = new HashMap<>();
	private volatile int wornFreeCastChance;
	private volatile int wornNoGainChance;
	/** Items that make you immune to Depletion in the Wilderness, and whether one is worn. */
	private final Set<String> wildernessImmuneNames = new HashSet<>();
	/** Worn items that make you look bald, helmet hidden (the Pink skirt), lower-case. */
	private final Set<String> baldNames = new HashSet<>();
	/** While bald: what the head and hair slots really held, put back if the plugin stops. */
	private int baldSavedHead = -1;
	private int baldSavedHair = -1;
	/** Was a bald item worn last client tick? (Putting one on pops the "faux is bald" bubble.) */
	private boolean baldWorn;
	/** Teammates shown bald on this screen (their Pink skirt): name -> their real head and hair slots. */
	private final Map<String, int[]> baldMatesSaved = new HashMap<>();
	/** Worn items that make a fresh first sip of alcohol count as several (Bear feet), lower-case. */
	private final Map<String, Integer> firstSipByName = new HashMap<>();
	private volatile boolean wornWildernessImmune;
	/** In the Wilderness, as of the last tick - read off the client thread by the immunity check. */
	private volatile boolean wildernessNow;
	/** Non-consumed item options: item -> option -> {delta, effect}, and the tick each last fired. */
	private final Map<String, Map<String, Object[]>> optionEffectsByName = new HashMap<>();
	private final Map<String, Integer> optionEffectLastTick = new HashMap<>();
	private final Random stateSaveRng = new Random();
	/** Spell name (lower-case) -> the spell groups it belongs to. */
	private final Map<String, Set<String>> spellGroupsBySpell = new HashMap<>();
	/** Item (lower-case) -> (target -> cost) for spell costs while worn. */
	private final Map<String, Map<String, Integer>> wornSpellCostByItem = new HashMap<>();
	/** The basic god staves and the god spell each casts, for the cape line on the staff's tooltip. */
	private static final Map<String, String> GOD_STAFF_SPELL = Map.of(
		"saradomin staff", "saradomin strike",
		"guthix staff", "claws of guthix",
		"zamorak staff", "flames of zamorak");
	/** {@code item name -> (target -> PKP off the cost)} while worn (the elemental staves). */
	private final Map<String, Map<String, Integer>> wornSpellDiscountByItem = new HashMap<>();
	/**
	 * Items that may make a cast cheaper: lower-case name -> {chance percent, target -> PKP off,
	 * targets made free}. Carried ones roll from the inventory, worn ones from the equipment.
	 */
	private final Map<String, Object[]> carriedChanceByItem = new HashMap<>();
	private final Map<String, Object[]> wornChanceByItem = new HashMap<>();
	/**
	 * Set chances: {chance, target -> PKP off, targets made free, List of Set of lower-case names per
	 * piece, min pieces, Set of factions}.
	 */
	private final List<Object[]> setChances = new ArrayList<>();
	/** Set attack chances: {chance, effect, pieces, min pieces, factions, display name, amount, max pieces}. */
	private final List<Object[]> setActionChances = new ArrayList<>();
	// ---- thrall beads and the element swap
	/** The style of the thrall you have out ("magic", "melee", "ranged"), or null, and when it goes. */
	private String thrallKind;
	private long thrallUntilMs;
	private final Set<String> thrallBeadNames = new HashSet<>();
	private int beadMagicPercent = 100;
	private int beadMeleePercent = 100;
	private int beadRangedPercent = 100;
	private final Set<String> elementSwapNames = new HashSet<>();
	private int elementSwapBuffer;
	/** The element of the last spell cast (null after a non-elemental one), and whether it was free. */
	private String lastCastElement;
	private boolean lastCastSwapFree;
	/** Extra depletion room for the cast now being paid (the Elemental tiara). */
	private int castBufferExtra;

	/** Powered staves whose own attack costs PKP: lower-case name -> cost, and the attack animations. */
	private final Map<String, Integer> poweredAttackCost = new HashMap<>();
	private final Set<Integer> poweredAttackAnimations = new HashSet<>();
	/** Powered staves allowed to autocast (every version of Thammaron's and the Accursed sceptre), lower-case. */
	private final Set<String> poweredAutocastNames = new HashSet<>();
	/** Eating and drinking: never an attack, even mid-fight with a powered staff in hand. */
	private static final Set<Integer> NOT_ATTACK_ANIMATIONS = new HashSet<>(Arrays.asList(829, 830, 1652));
	/** Worn items that swing PKP at random: lower-case name -> {amount, every ms}. */
	private final Map<String, int[]> randomPkpByItem = new HashMap<>();
	/** When each random swing last fired, by item name. */
	private final Map<String, Long> randomPkpLastMs = new HashMap<>();
	/** Set bonuses: pieces (lower-case), minimum worn, target -> percent. */
	private final List<Object[]> setBonusList = new ArrayList<>();
	/** What is worn right now: target -> cheapest cost, and target -> combined percent. Tick-refreshed. */
	private volatile Map<String, Integer> wornCostOverride = new HashMap<>();
	private volatile Map<String, Integer> wornCostPercent = new HashMap<>();
	private volatile Map<String, Integer> wornCostMinus = new HashMap<>();
	/** Critical-save items (lower-case) -> cooldown in seconds, and when each next becomes ready. */
	private final Map<String, Integer> criticalSaveByName = new HashMap<>();
	private final Map<String, Long> criticalSaveReadyAt = new HashMap<>();
	/** Game-message triggers: lower-case text -> parsed effect. */
	private final Map<String, SpecEffect> chatTriggerEffects = new LinkedHashMap<>();
	/** Decaying ranged weapons (lower-case) -> {first, factor, reset seconds, never overload}. */
	private final Map<String, ContentPack.Decay> decayByName = new HashMap<>();
	/** The running throw chain: which weapon, the last throw's PKP, and when it landed. */
	private int decayWeaponId = -1;
	private double decayLastGain;
	private long decayLastMs;

	/** Spot-anim key for the save effect, clear of the game's own and the ordination's. */
	private static final int STATE_SAVE_SPOTANIM_KEY = 0x0BB1;

	// detection caches
	private final Set<Integer> meleeAnimations = new HashSet<>();
	private final Set<Integer> selfCastAnimations = new HashSet<>();
	private final Set<Integer> targetCastAnimations = new HashSet<>();
	/** Cast animations specific to curse / debuff spells; falls back to targetCastAnimations when empty. */
	private final Set<Integer> curseCastAnimations = new HashSet<>();
	private final Set<Integer> sitAnimations = new HashSet<>();
	private final Set<Integer> blockAnimations = new HashSet<>();
	/** Lower-cased spell names owned by the other gods; off-limits while this oath is in force. */
	private final Set<String> blockedGodSpells = new HashSet<>();
	/** Quest equipment with no quests named: exempt for the whole run. */
	private final Set<String> questItemNames = new HashSet<>();
	private final Set<Integer> questItemIds = new HashSet<>();
	/**
	 * Quest equipment that is only exempt while one of its quests is running, keyed by lower-cased
	 * item name and by item id. The value is the quests that unlock it; any one in progress is
	 * enough, which is how one item covers several quests without being listed twice.
	 */
	private final Map<String, List<Quest>> questGatedNames = new HashMap<>();
	private final Map<Integer, List<Quest>> questGatedIds = new HashMap<>();
	/** Quest names in the pack that this client does not know; logged once each, then ignored. */
	private final Set<String> unknownQuests = new HashSet<>();
	/**
	 * Which of the gating quests are in progress right now, refreshed on the game tick.
	 *
	 * <p>Cached rather than asked per lookup because the off-limit overlay walks the whole inventory
	 * every frame, and each {@code Quest.getState} is a varbit read. Only the quests actually named
	 * in the pack are polled, so this is a handful of reads a tick, not a hundred and sixty.
	 */
	private final Set<Quest> questsInProgress = new HashSet<>();
	/** Weapons the god in force bars outright, beating every allow-list. */
	private final Set<String> blockedWeaponNames = new HashSet<>();
	/** Only the sworn god's own weapon bans (a subset of blockedWeapon*), so the tooltip can name the reason. */
	private final Set<String> godBlockedWeaponNames = new HashSet<>();
	private final Set<Integer> godBlockedWeaponIds = new HashSet<>();
	private final Set<Integer> blockedWeaponIds = new HashSet<>();
	/** Lower-cased spell names from the curse-spell config list; these are charged the PK Flash cost. */
	private final Set<String> curseSpells = new HashSet<>();

	// PKP item caches
	private final Map<String, Integer> restoreNames = new HashMap<>();
	private final Map<Integer, Integer> restoreIds = new HashMap<>();
	private final Set<String> consumableExceptionNames = new HashSet<>();
	private final Set<Integer> consumableExceptionIds = new HashSet<>();
	private final Map<String, Integer> weaponAdvNames = new HashMap<>();
	private final Map<Integer, Integer> weaponAdvIds = new HashMap<>();

	// items exempt from the illegal-state restrictions (e.g. the Cowbell amulet - the one-click teleport)
	private final Set<String> restrictionExemptNames = new HashSet<>();
	private final Set<Integer> restrictionExemptIds = new HashSet<>();
	/** Menu options that count as a teleport, lower-cased. Stripped during CRITICAL OVERLOAD. */
	private final Set<String> teleportActions = new HashSet<>();

	/** Menu options that place a Dwarf multicannon, lower-cased. */
	private final Set<String> cannonSetupActions = new HashSet<>();

	/** The substring that identifies a cannon piece by name, lower-cased. */
	private String cannonKeyword = "";

	/** The worn-equipment interface group; entries from it are locked (except the exempt item) while illegal. */
	private static final int EQUIPMENT_GROUP = 387;

	// PKP state
	private double pkp;
	private boolean depletedLatch;
	private boolean overloadActive;
	private long overloadFoodUnlockMs;
	private long lastCombatMs;
	/** The Moon of Peril whose chamber you are in, checked once a game tick. */
	private MoonsOfPeril.Moon moon = MoonsOfPeril.Moon.NONE;
	private long lastManualCastMs;
	private long lastCastMs;

	// ---- god bonds (party members of the same god playing together; see GodBonds)
	/** Who counts toward each god's bond right now (read by the party box and the on-screen icons). */
	private volatile GodBonds.Snapshot bonds = GodBonds.Snapshot.EMPTY;
	private long shieldReadyMs;
	private long furyReadyMs;
	private long accordReadyMs;
	private long equilibriumNextMs;
	/** Each teammate's state flags last client tick, to see a Depletion or Overload start. */
	private final Map<Long, Integer> mateStatesSeen = new HashMap<>();
	// Equal Arms (Guthix's Pact): your last attack styles, and attacks still frozen
	private final ArrayDeque<String> equalArmsStyles = new ArrayDeque<>();
	private int equalArmsLeft;
	private long equalArmsReadyMs;
	private long inCombatUntilMs;
	private int tickCounter;
	private int lastSpecPercent = Integer.MIN_VALUE;
	/** Weapon equipped on the previous tick - the spec energy drop is often only visible after a switch. */
	private int prevWeaponId = -1;
	/** Weapon held at the moment the spec was armed (spec-enabled varp went non-zero), and when. */
	private int armedSpecWeaponId = -1;
	private long armedSpecMs;
	/**
	 * The gamble's coin. A field rather than a fresh Random per roll so a run cannot be reseeded into
	 * the same sequence by firing specs at a fixed rate, and package-private so a test can replace it.
	 */
	Random rng = new Random();
	private String lastDetectedSpellName;
	private boolean wasInCombat;
	private PsiAction pendingCastFamily;
	private String pendingCastSpell;
	private long pendingCastMs;
	private int pendingTeaItemId = -1;
	/** Eat/Drink clicks awaiting a real bite or sip: item id -> {count held at the click, click time}. */
	private final Map<Integer, long[]> pendingConsumes = new HashMap<>();
	private static final long CONSUME_CONFIRM_MS = 3000L;
	private long pendingTeaMs;
	private long poisonAnimAccumMs;
	private long poisonAnimLastMs;
	private boolean poisonAnimInit;
	private final List<PkpPopup> pkpPopups = new ArrayList<>();
	private final List<CastCard> castCards = new ArrayList<>();
	private final List<LevelCard> levelCards = new ArrayList<>();
	private final Map<Skill, Integer> lastRealLevel = new HashMap<>();
	private final Map<PsiAction, Integer> lastSprite = new HashMap<>();
	private int pendingCastSprite = -1;
	private int lastDetectedSpriteId = -1;
	private boolean illegalActive;
	/**
	 * When the PKP bar began its one-time pop-in. 0 means it is still hidden -
	 * the oath has not been sworn, or it has been reset.
	 */
	private long revealStartMs;

	/** Wall-clock deadline for CRITICAL OVERLOAD; 0 when the state is not running. */
	private long criticalUntilMs;
	/** The Poison chalice's chaos: until when, how often, and the next roll. */
	private long chaosUntilMs;
	private long chaosEveryMs;
	private long chaosNextMs;
	/** A timed scale on PKP gained / spent (the G and S effect codes), and when each ends. */
	private double gainScale = 1.0;
	private long gainScaleUntilMs;
	private double spendScale = 1.0;
	private long spendScaleUntilMs;
	/** Alcohol: sips stacked so far and when the last one wears off. */
	private int drunkSips;
	private long drunkUntilMs;
	/** Bear feet: the extra sips a first sip counted for, while worn, and until when (half the usual time). */
	private int bearSips;
	/** Overload and depletion prevention (per attack) each stack up to this many; new charges add on top. */
	static final int MAX_PREVENTION_STACKS = 5;
	private long bearSipsUntilMs;
	private final Set<String> alcoholNames = new HashSet<>();
	private final Set<Integer> alcoholIds = new HashSet<>();
	private final Map<String, Integer> spellCostItemNames = new HashMap<>();
	private final Map<Integer, Integer> spellCostItemIds = new HashMap<>();

	/** A floating +/- PKP change notification. */
	static final class PkpPopup
	{
		final int delta;
		final long spawnMs;
		final Color color;
		/** Words to show instead of a number ("OVERLOAD AVERTED"), or null for a plain PKP change. */
		final String label;
		/** Where it came from, for the picture beside it, or null for none. */
		final PopupSrc src;

		PkpPopup(int delta, long spawnMs, Color color)
		{
			this(delta, spawnMs, color, null, null);
		}

		PkpPopup(int delta, long spawnMs, Color color, String label)
		{
			this(delta, spawnMs, color, label, null);
		}

		PkpPopup(int delta, long spawnMs, Color color, String label, PopupSrc src)
		{
			this.delta = delta;
			this.spawnMs = spawnMs;
			this.color = color;
			this.label = label;
			this.src = src;
		}
	}

	/**
	 * Where a PKP change, an averted state or a saved charge came from: an attack style (one picture
	 * each for Magic, Ranged and Melee), a god's Pact or Bond (that god's crest), or an item (a
	 * special attack's weapon, a consumable, worn gear).
	 */
	static final class PopupSrc
	{
		static final PopupSrc MAGIC = new PopupSrc(Skill.MAGIC, null, -1);
		static final PopupSrc RANGED = new PopupSrc(Skill.RANGED, null, -1);
		static final PopupSrc MELEE = new PopupSrc(Skill.ATTACK, null, -1);
		static final PopupSrc CONSUMABLE = new PopupSrc(Skill.HITPOINTS, null, -1);
		static final PopupSrc BLOCK = new PopupSrc(Skill.DEFENCE, null, -1);
		/** Special attacks: the combat tab's crossed swords. */
		static final PopupSrc SPECIAL = sprite(SpriteID.SideIcons._0);

		final Skill skill;
		final Faction god;
		final int itemId;
		int spriteId = -1;
		/** The plain icon shown instead when exact indicators are off, or null to keep this one. */
		PopupSrc generic;

		/** This, with a plain stand-in for when exact indicators are off. */
		PopupSrc or(PopupSrc plain)
		{
			generic = plain;
			return this;
		}

		static PopupSrc item(int itemId, PopupSrc plain)
		{
			final PopupSrc p = item(itemId);
			return p != null ? p.or(plain) : plain;
		}

		private PopupSrc(Skill skill, Faction god, int itemId)
		{
			this.skill = skill;
			this.god = god;
			this.itemId = itemId;
		}

		static PopupSrc god(Faction f)
		{
			return f == null ? null : new PopupSrc(null, f, -1);
		}

		static PopupSrc item(int itemId)
		{
			return itemId > 0 ? new PopupSrc(null, null, itemId) : null;
		}

		/** A spell's icon, by its sprite id. */
		static PopupSrc sprite(int spriteId)
		{
			final PopupSrc p = new PopupSrc(null, null, -1);
			p.spriteId = spriteId;
			return p;
		}

		/** "melee", "ranged" or "magic", as the attack code names them. */
		static PopupSrc style(String kind)
		{
			return "ranged".equals(kind) ? RANGED : "magic".equals(kind) ? MAGIC : MELEE;
		}

		String key()
		{
			return spriteId > 0 ? "p:" + spriteId : skill != null ? "s:" + skill : god != null ? "g:" + god : "i:" + itemId;
		}
	}

	/** Which state something just stopped, for the text popup. */
	private static final int AVERTED_OVERLOAD = 0;
	private static final int AVERTED_DEPLETION = 1;
	private static final int AVERTED_CRITICAL = 2;
	/** A god bond stopped it outright. */
	private static final int PREVENTED_OVERLOAD = 3;
	private static final int PREVENTED_DEPLETION = 4;

	/**
	 * Floats "OVERLOAD AVERTED" (or depletion, or critical) up the PKP popup column, in that
	 * state's own colour, when a buffer, a save item or the Ring of life stops it.
	 */
	private void noteAverted(int which, PopupSrc src)
	{
		noteCause(src);
		if (which == AVERTED_OVERLOAD || which == AVERTED_DEPLETION)
		{
			// the X-Ray motes in the averted state's own colour, like a saved charge's shards
			bondFx(BondFx.AVERTED, which == AVERTED_OVERLOAD ? look.overloadColor() : look.depletedColor());
		}
		if (!look.pkpPopupsEnabled())
		{
			return;
		}
		String text;
		Color c;
		switch (which)
		{
			case AVERTED_OVERLOAD:
				text = "OVERLOAD AVERTED";
				c = look.overloadColor();
				break;
			case AVERTED_DEPLETION:
				text = "DEPLETION AVERTED";
				c = look.depletedColor();
				break;
			case PREVENTED_OVERLOAD:
				text = "OVERLOAD AVERTED";
				c = look.overloadColor();
				break;
			case PREVENTED_DEPLETION:
				text = "DEPLETION AVERTED";
				c = look.depletedColor();
				break;
			default:
				text = "CRITICAL AVERTED";
				c = look.criticalColor();
				break;
		}
		addPopup(new PkpPopup(0, System.currentTimeMillis(), c, text, src));
		if (pkpPopups.size() > 12)
		{
			pkpPopups.remove(0);
		}
	}

	/** A single dissolving cast card (used by the "Cast cards" menu mode). */
	static final class CastCard
	{
		final PsiAction family;
		final String label;
		final int spriteId;
		final long spawnMs;
		final float scale;

		CastCard(PsiAction family, String label, int spriteId, long spawnMs, float scale)
		{
			this.family = family;
			this.label = label;
			this.spriteId = spriteId;
			this.spawnMs = spawnMs;
			this.scale = scale;
		}
	}
	/** A level-up notification card (themed to the skill that levelled). Shown one at a time, in order. */
	static final class LevelCard
	{
		final String skill;
		final int level;
		final Color color;
		long startMs; // 0 until this card reaches the front of the queue and starts animating

		LevelCard(String skill, int level, Color color)
		{
			this.skill = skill;
			this.level = level;
			this.color = color;
		}
	}
	/** The icy frame colour used while the PKP bar is frozen (bar frame, border segment and chip all share it). */
	private static final Color FROZEN_FRAME = new Color(150, 220, 255, 235);

	/** The three timed PKP effects, each with its own badge symbol and border-segment colour. */
	enum EffectKind
	{
		/** Snowflake: the PKP bar is frozen in place. */
		FREEZE,
		/** Shield + up chevron: immune to being pushed into the overloaded state. */
		OVERLOAD_IMMUNE,
		/** Shield + down chevron: immune to being pushed into the depleted state. */
		DEPLETION_IMMUNE,
		/** Gold beer mug with the sip count above it: alcohol is cutting PKP gain. */
		DRUNK,
		/** A multiplier such as "x2": a drink is scaling PKP gained and/or spent. */
		SURGE
	}

	/**
	 * A timed effect currently riding on the PKP bar - a freeze, or overload / depletion immunity. Each may
	 * have a seconds component, an attack-count component, or both (they are tracked independently). The bar
	 * border draws one segment colour per active effect and the timer overlay draws one badge per active
	 * effect, both straight off this list, so the two always agree.
	 */
	static final class ActiveEffect
	{
		final EffectKind kind;
		final Color color;
		final long remainingMs; // 0 when this effect has no timed component
		final int attacks;      // 0 when this effect has no attack-count component
		/** Armed but not started - a freeze waiting for the next attack or cast to trigger it. */
		final boolean pending;
		/** DRUNK: sips stacked. SURGE: unused. */
		final int stacks;
		/** SURGE: the multiplier as drawn, e.g. "x2". Empty otherwise. */
		final String label;

		ActiveEffect(EffectKind kind, Color color, long remainingMs, int attacks, boolean pending)
		{
			this(kind, color, remainingMs, attacks, pending, 0, "");
		}

		ActiveEffect(EffectKind kind, Color color, long remainingMs, int attacks, boolean pending, int stacks,
			String label)
		{
			this.kind = kind;
			this.color = color;
			this.remainingMs = remainingMs;
			this.attacks = attacks;
			this.pending = pending;
			this.stacks = stacks;
			this.label = label == null ? "" : label;
		}

		/** e.g. "4.2s", or "" when this effect has no timed component. */
		String secondsText()
		{
			return remainingMs > 0 ? String.format(Locale.ROOT, "%.1fs", remainingMs / 1000.0) : "";
		}

		/** e.g. "3a", or "" when this effect has no attack-count component. */
		String attacksText()
		{
			return attacks > 0 ? attacks + "a" : "";
		}
	}

	/** True while the player's current NPC intent is to attack (Attack option / combat cast), not pickpocket etc. */
	private boolean attackMode = true;
	private long freezeUntilMs;

	// spills: a move that would carry the bar past full or below empty without tipping it into
	// overload or depletion vents out of that end, and what spilled is caught in the Cowbell amulet
	static final int SPILL_STORE_MAX = 75;
	private int swellSide;
	private double swellFraction;
	private long swellStartMs;
	/** PKP caught spilling past full, and past empty (kept as a positive amount). */
	private double storedOver;
	private double storedUnder;
	/** After a release, that side catches nothing for this long. */
	static final long COWBELL_COOLDOWN_MS = 15000L;
	private long overCooldownUntilMs;
	private long underCooldownUntilMs;
	/** The latest release: when, and which side (1 replenish, -1 exhume). */
	private long zapStartMs;
	private int zapSide;
	/** The latest release went off on its own (a worn amulet stopping a state): the bolt leaves the player. */
	private boolean zapFromPlayer;
	/** Where the PKP bar was last drawn, for the release bolt to aim at. */
	private Rectangle barScreenBounds;
	private int freezeAttacks;
	/** Freeze granted but not started yet - it begins on the next attack or cast, not when it was granted. */
	private int pendingFreezeSeconds;
	private int pendingFreezeAttacks;
	/**
	 * The sustained freeze: no clock, held up by continuing to use one weapon the way it is paired.
	 *
	 * <p>{@code pendingSustainWeaponId} is the armed stage, mirroring the pending fields above - the
	 * freeze begins on the next attack or cast rather than the instant the spec fires, which is what
	 * keeps the spec's own PKP delta from being swallowed by its own freeze.
	 * {@code sustainFreezeWeaponId} is the weapon currently holding it up, and
	 * {@code sustainFreezeActionMs} the last time a sustaining action renewed it.
	 */
	private int pendingSustainWeaponId = -1;
	private int sustainFreezeWeaponId = -1;
	private long sustainFreezeActionMs;
	private long overloadImmuneUntilMs;
	private int overloadImmuneAttacks;
	private long depletionImmuneUntilMs;
	private int depletionImmuneAttacks;
	/**
	 * Attack-count overload and depletion immunity lapse on their own this long after they were
	 * granted or last used up an attack; every use starts the clock over.
	 */
	static final long IMMUNITY_ATTACKS_IDLE_MS = 30000L;
	private long immunityAttacksExpireMs;

	@Provides
	BattleMageConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(BattleMageConfig.class);
	}

	@Override
	protected void startUp()
	{
		// Changing god swaps the whole ruleset, so the caches and the panel both follow it.
		oath.setChangeListener(() ->
		{
			rules.refresh();
			// the colours follow the god, unless the player picked their own
			look.followFaction();
			// Standing down hides the bar again, so choosing a god later gets the pop-in a
			// second time.
			if (!oath.isSworn())
			{
				clearReveal();
			}
			clientThread.invoke(this::rebuildCaches);
			if (panel != null)
			{
				panel.rebuild();
			}
			refreshNavButton();
		});
		rules.refresh();
		look.followFaction();
		loadShieldPkpOff();
		rebuildCaches();
		// startUp does NOT run on the client thread, and the starting pool is read off the player's
		// Magic level, which does. Asking here would either throw - taking the plugin down with it -
		// or quietly answer "level 1" and start the bar at the unscaled maximum. So the caches are
		// rebuilt again and the bar filled on the first client tick, where both questions can
		// actually be answered.
		pkp = rules.maxPkp();
		clientThread.invoke(() ->
		{
			rebuildCaches();
			pkp = effectiveMax();
		});
		depletedLatch = false;
		overloadActive = false;
		overloadFoodUnlockMs = 0L;
		lastSpecPercent = Integer.MIN_VALUE;
		prevWeaponId = -1;
		armedSpecWeaponId = -1;
		armedSpecMs = 0L;
		lastCombatMs = System.currentTimeMillis();
		lastSpell.clear();
		wasInCombat = false;
		pendingCastFamily = null;
		pendingCastSpell = null;
		pendingTeaItemId = -1;
		swellSide = 0;
		swellStartMs = 0L;
		storedOver = 0;
		storedUnder = 0;
		overCooldownUntilMs = 0L;
		underCooldownUntilMs = 0L;
		zapStartMs = 0L;
		poisonAnimAccumMs = 0L;
		poisonAnimInit = false;
		pkpPopups.clear();
		castCards.clear();
		levelCards.clear();
		lastRealLevel.clear();
		lastSprite.clear();
		illegalActive = false;
		criticalUntilMs = 0L;
		chaosUntilMs = 0L;
		pendingConsumes.clear();
		gainScale = 1.0;
		gainScaleUntilMs = 0L;
		spendScale = 1.0;
		spendScaleUntilMs = 0L;
		drunkSips = 0;
		drunkUntilMs = 0L;
		bearSips = 0;
		bearSipsUntilMs = 0L;
		// An oath already sworn means the reveal happened in some earlier session; show the bar
		// straight away rather than replaying the animation on every login.
		revealStartMs = oath.isSworn() ? 1L : 0L;
		lastCastMs = 0L;
		accordStreak = 0;
		attackMode = true;
		freezeUntilMs = 0L;
		freezeAttacks = 0;
		pendingFreezeSeconds = 0;
		pendingFreezeAttacks = 0;
		pendingSustainWeaponId = -1;
		sustainFreezeWeaponId = -1;
		sustainFreezeActionMs = 0L;
		wornMaxPkpBonus = 0;
		wornBufferOverload = 0;
		wornBufferDepletion = 0;
		overloadImmuneUntilMs = 0L;
		overloadImmuneAttacks = 0;
		depletionImmuneUntilMs = 0L;
		depletionImmuneAttacks = 0;
		overlayManager.add(factionAuraOverlay);
		overlayManager.add(barOverlay);
		demonicBrutus.start();
		overlayManager.add(combatNotice);
		combatNotice.start();
		overlayManager.add(effectTimerOverlay);
		overlayManager.add(stateOverlay);
		overlayManager.add(tooltipOverlay);
		overlayManager.add(popupOverlay);
		overlayManager.add(illegalOverlay);
		overlayManager.add(castCardOverlay);
		overlayManager.add(levelUpCardOverlay);
		overlayManager.add(offLimitOverlay);
		overlayManager.add(spellBlockOverlay);
		overlayManager.add(onboardingOverlay);
		overlayManager.add(factionlessBlackout);
		overlayManager.add(criticalBlackout);
		overlayManager.add(beginHintOverlay);
		beginHintOverlay.start();
		log.info(Txt.t("q1h"), FactionSigils.crestReport());

		// Finishing the oath flow (Lock-in, plus the one-time side-panel tip) makes the bar appear,
		// and the player is ordained into the god's service with that god's emote and effect.
		onboardingOverlay.setOnComplete(() ->
		{
			beginReveal();
			final Faction sworn = oath.getFaction();
			clientThread.invoke(() -> vengeanceOrdain(null, sworn));
		});
		// The faction pop-up is reached only through the Wise Old Man: ring the Cowbell amulet beside
		// him and choose Begin Battle-Mage Mode.
		wiseOldMan.setOnBegin(() -> openOnboarding(true));
		wiseOldMan.setOnDenounce(this::denounceCeremony);
		wiseOldMan.setOnFactionless(this::factionlessCeremony);
		eventBus.register(wiseOldMan);
		partyAvatar.load();
		partySync.start();
		eventBus.register(partySync);
		eventBus.register(deathSignposts);
		eventBus.register(lunarBlessings);
		lunarBlessings.setOnBlessed(this::blessed);
		lunarBlessings.setMixFromSaradomin(this::isSaradominMate);
		lunarBlessings.setWearsBearhead(this::wearsBearhead);
		lunarBlessings.setOnFury(this::mateFury);
		partySync.setOnOrdain(this::ordainOn);
		eventBus.register(cowbellRing);
		// RuneLite's own party data: names, stats, spec, run energy, inventory, gear, prayers, rune
		// pouch and quiver, for the side panel's member views. Asking for it is also what makes this
		// client share yours with the party.
		partyDataService.subscribe(this, PARTY_DATA);
		partyDataService.subscribe(this, Skill.values());
		overlayManager.add(partyPkpOverlay);
		overlayManager.add(floatingStateText);
		overlayManager.add(baldBubble);
		overlayManager.add(pkpOrbOverlay);
		overlayManager.add(respectsOverlay);
		beginHintShown = false;
		panel = new BattleMagePanel(oath, rules, combatGate, look,
			new AppearanceEditor.Previews()
			{
				@Override
				public void popups()
				{
					clientThread.invoke(BattleMagePlugin.this::previewPopups);
				}

				@Override
				public void castCard(PsiAction family)
				{
					clientThread.invoke(() -> previewCastCard(family));
				}

				@Override
				public void levelUp()
				{
					clientThread.invoke(() -> noteLevelUp("Magic", 88, skillColor(Skill.MAGIC)));
				}
			}, partyBoxWithBonds());
		panel.setOpenRenewal(() -> clientThread.invoke(this::openRenewal));
		panel.setOnTithesHover(this::tithesChoir);
		panel.setOnTithesClick(this::tithesClicked);
		refreshNavButton();

		// No god chosen yet: point the way to the Wise Old Man, who is the only route to the chooser.
		clientThread.invoke(this::showBeginHint);
	}

	/** Keys the ordination effects take in the player's spot-anim table; clear of the game's own. */
	private static final int[] ORDAIN_SPOTANIM_KEYS = {0x0BA7, 0x0BA8, 0x0BA9, 0x0BAA, 0x0BAB};
	/** How long Zamorak's flame burns, in client cycles (20ms each); the finale starts as it ends. */
	private static final int FLAME_CYCLES = 70;
	/** When Excalibur's glow rises on Saradomin's ordination: as the head slap ends. */
	private static final int SARADOMIN_GLOW_DELAY_CYCLES = 75;
	/** The gap between the two gold glows on the faction-less ordination, in client cycles. */
	private static final int FACTIONLESS_GLOW_GAP_CYCLES = 45;
	/** QUEST_LUNAR_PUSHING_MAGIC_ANIMATION: the Wise Old Man casting Vengeance Other. */
	private static final int VENGEANCE_OTHER_CAST_ANIM = 4411;
	/** From his cast to the ordination starting on the player, in milliseconds. */
	private static final long VENGEANCE_LAND_MS = 600L;
	/** How far away the Wise Old Man can be and still seal the oath, in tiles. */
	private static final int WISE_OLD_MAN_REACH = 12;

	/**
	 * Seals an oath: the Wise Old Man casts Vengeance Other at the player, and the god's ordination
	 * plays as it lands. If he cannot be found nearby the ordination simply plays on its own.
	 * Client thread only.
	 */
	private void vengeanceOrdain(NPC man, Faction faction)
	{
		NPC caster = man != null ? man : nearbyWiseOldMan();
		if (caster == null)
		{
			ordain(faction);
			return;
		}
		caster.setAnimation(VENGEANCE_OTHER_CAST_ANIM);
		caster.setAnimationFrame(0);
		executor.schedule(() -> clientThread.invoke(() -> ordain(faction)),
			VENGEANCE_LAND_MS, TimeUnit.MILLISECONDS);
	}

	/** The nearest Wise Old Man within reach of the player, or null. */
	private NPC nearbyWiseOldMan()
	{
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return null;
		}
		WorldPoint at = me.getWorldLocation();
		NPC best = null;
		int bestDist = Integer.MAX_VALUE;
		for (NPC npc : client.getNpcs())
		{
			if (npc == null || !WiseOldMan.NAME.equalsIgnoreCase(npc.getName()))
			{
				continue;
			}
			int d = npc.getWorldLocation().distanceTo(at);
			if (d <= WISE_OLD_MAN_REACH && d < bestDist)
			{
				best = npc;
				bestDist = d;
			}
		}
		return best;
	}

	/** The gap between Guthix's Earth Blast impacts, in client cycles (20ms each). */
	private static final int EARTH_BLAST_GAP_CYCLES = 30;

	/**
	 * The ordination: the moment a god is sworn, the player performs that god's emote inside that
	 * god's effects, drawn from the game's own animations. Only emotes are used - nothing borrowed
	 * from a weapon's attack, and nothing (like a teleport cast) that hides the player - so whatever is
	 * held stays as it is. Drawn by each client; party members playing Battle Mage Mode see it on you too. Nothing is sent to the game.
	 * Client thread only.
	 *
	 * <ul>
	 *   <li>Saradomin - a slap of the head, crowned by the Saradomin sword's special-attack light,
	 *       ending in Excalibur's blue glow.</li>
	 *   <li>Zamorak - beckons in a pillar of Zamorak's flame and a swirl of Blood Barrage, then bursts
	 *       into a Fire Blast impact and the dragon battleaxe special's red glow.</li>
	 *   <li>Guthix - kneels in a druidic bloom and the green burst of Earth's Fury while Earth Blast
	 *       strikes three times.</li>
	 *   <li>Zaros - arms raised, swallowed by the Mark of Darkness and a burst of shadow.</li>
	 *   <li>Faction-less - jumps for joy in the gold special-attack glow, twice over.</li>
	 * </ul>
	 *
	 * <p>Every oath is sealed by the Wise Old Man, so this is normally reached through
	 * {@link #vengeanceOrdain}, which has him cast Vengeance Other at the player first.
	 */
	private void ordain(Faction faction)
	{
		final Player me = client.getLocalPlayer();
		if (faction == null || me == null)
		{
			return;
		}
		ordainOn(me, faction);
		// party members playing Battle Mage Mode see it on you too
		partySync.announceOrdain(faction);
		customizeTips();
	}

	/** How far apart the customisation tips arrive after an oath, in milliseconds. */
	private static final long TIP_GAP_MS = 3000L;

	/**
	 * A few chat lines after an oath is sealed, once the ordination has had its moment: how to move
	 * and set up the PKP bar and orb.
	 */
	private void customizeTips()
	{
		// by the level an oath can be renewed from the side panel, they've heard it all before
		if (combatGate.combatLevel() >= CombatGate.RENEW_COMBAT)
		{
			return;
		}
		final String[] tips = {
			Txt.t("q1i"),
			Txt.t("q1j"),
			Txt.t("q1k"),
		};
		for (int i = 0; i < tips.length; i++)
		{
			final String tip = tips[i];
			executor.schedule(() -> clientThread.invoke(() ->
			{
				if (oath.isSworn() && client.getGameState() == GameState.LOGGED_IN)
				{
					client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q1l") + tip, null);
				}
			}), TIP_GAP_MS * (i + 2), TimeUnit.MILLISECONDS);
		}
	}

	/** The ordination for {@code faction}, played on {@code who} (you, or a party member). Client thread. */
	private void ordainOn(Player who, Faction faction)
	{
		if (faction == null || who == null)
		{
			return;
		}
		switch (faction)
		{
			case SARADOMIN:
				// EMOTE_SLAP_HEAD; Saradomin sword special attack, then Excalibur's blue glow as it ends
				ordainBeat(who, 4275, new int[][]{{1213, 0}, {247, SARADOMIN_GLOW_DELAY_CYCLES}});
				break;
			case ZAMORAK:
				// EMOTE_BECKON in one pillar of ZAMORAK_FLAME and a SPELL_BLOOD_BARRAGE_IMPACT swirl of red;
				// as the flame ends, a FIREBLAST_IMPACT and the dragon battleaxe special's red glow
				// (SP_ATTACKGLOW_RED - the effect only, no shout)
				ordainBeat(who, 864, new int[][]{
					{78, 0},
					{377, 0},
					{131, FLAME_CYCLES},
					{246, FLAME_CYCLES}});
				break;
			case GUTHIX:
				// HUMAN_PRAY; DRUIDICSPIRIT_BLOOM_PLAYER_SPOTANIM, XBOWS_EARTHS_FURY_SPOT_ANIM, and
				// EARTHBLAST_IMPACT three times over
				ordainBeat(who, 645, new int[][]{
					{264, 0},
					{755, 0},
					{140, 0},
					{140, EARTH_BLAST_GAP_CYCLES},
					{140, EARTH_BLAST_GAP_CYCLES * 2}});
				break;
			case ZAROS:
				// EMOTE_CHEER (arms raised) - an emote, NOT the teleport cast, which ends by hiding the
				// player model; MARK_OF_DARKNESS_CAST_SPOTANIM, SHADOW_BARRAGE_IMPACT
				ordainBeat(who, 862, new int[][]{{1852, 0}, {383, 0}});
				break;
			case FACTIONLESS:
				// EMOTE_JUMP_WITH_JOY in SP_ATTACKGLOW_YELLOW, rising again as the jump lands
				ordainBeat(who, 2109, new int[][]{{2112, 0}, {2112, FACTIONLESS_GLOW_GAP_CYCLES}});
				break;
			default:
				break;
		}
	}

	/**
	 * Plays one emote on the local player with effects on top, each given as {spot-anim id, delay in
	 * client cycles}. Clears any effect left from an earlier ordination first. Client thread only.
	 */
	private void ordainBeat(Player me, int anim, int[][] spots)
	{
		if (me == null)
		{
			return;
		}
		me.setAnimation(anim);
		me.setAnimationFrame(0);
		for (int i = 0; i < ORDAIN_SPOTANIM_KEYS.length; i++)
		{
			me.removeSpotAnim(ORDAIN_SPOTANIM_KEYS[i]);
			if (i < spots.length)
			{
				me.createSpotAnim(ORDAIN_SPOTANIM_KEYS[i], spots[i][0], 0, spots[i][1]);
			}
		}
	}

	/** How long the denouncing plays before the faction is actually left, in milliseconds. */
	private static final long DENOUNCE_AFTER_MS = 2600L;
	/** When the curse lands on the player after he starts casting, in client cycles (20ms each). */
	private static final int DENOUNCE_HIT_DELAY_CYCLES = 50;
	/** The key the denouncing effect takes in the Wise Old Man's spot-anim table. */
	private static final int DENOUNCE_NPC_SPOTANIM_KEY = 0x0BAC;

	/**
	 * The denouncing, from the Wise Old Man's Change of Heart menu: he casts Curse at the player,
	 * who reels as it lands and the oath's power leaves them in a puff of smoke. Then the faction is
	 * actually denounced - exactly as the side panel's Denounce button does. Client-side only;
	 * nobody else sees it. Client thread only.
	 */
	private void denounceCeremony(NPC man)
	{
		denounceCeremony(man, null);
	}

	/** The denouncing, then {@code after} (if any) on the client thread once the faction is left. */
	private void denounceCeremony(NPC man, Runnable after)
	{
		Player me = client.getLocalPlayer();
		if (man != null)
		{
			man.setAnimation(718);                     // HUMAN_CASTCURSE
			man.setAnimationFrame(0);
			man.removeSpotAnim(DENOUNCE_NPC_SPOTANIM_KEY);
			man.createSpotAnim(DENOUNCE_NPC_SPOTANIM_KEY, 108, 92, 0);   // CURSE_CASTING
		}
		if (me != null)
		{
			// EMOTE_CRY; CURSE_IMPACT then SMOKE_BARRAGE_IMPACT, both as the curse arrives
			me.setAnimation(860);
			me.setAnimationFrame(0);
			for (int key : ORDAIN_SPOTANIM_KEYS)
			{
				me.removeSpotAnim(key);
			}
			me.createSpotAnim(ORDAIN_SPOTANIM_KEYS[0], 110, 0, DENOUNCE_HIT_DELAY_CYCLES);
			me.createSpotAnim(ORDAIN_SPOTANIM_KEYS[1], 391, 0, DENOUNCE_HIT_DELAY_CYCLES);
		}
		executor.schedule(() -> clientThread.invoke(() ->
		{
			// denouncing a god leaves you Faction-less
			if (oath.isSworn() && oath.getFaction().isGod())
			{
				oath.denounce();
			}
			if (after != null)
			{
				after.run();
			}
		}), DENOUNCE_AFTER_MS, TimeUnit.MILLISECONDS);
	}

	/** Pause after the denouncing before he raises his hands again, in milliseconds. */
	private static final long VENGEANCE_PAUSE_MS = 700L;
	/** From the cast to the new PKP bar popping in, in milliseconds. */
	private static final long VENGEANCE_AFTER_MS = 1800L;

	/**
	 * The Wise Old Man's answer to "Can I try the PKP System without a faction?": the denouncing,
	 * then he casts Vengeance Other on the player and the faction-less ordination plays in gold,
	 * and the PKP bar pops back in. Client-side only; nobody else sees it. Client thread only.
	 */
	private void factionlessCeremony(NPC man)
	{
		oath.setCeremony(true);
		denounceCeremony(man, () -> executor.schedule(() -> clientThread.invoke(() ->
		{
			if (man != null)
			{
				man.removeSpotAnim(DENOUNCE_NPC_SPOTANIM_KEY);
			}
			vengeanceOrdain(man, Faction.FACTIONLESS);
			executor.schedule(() -> clientThread.invoke(() ->
			{
				oath.setCeremony(false);
				oath.swear(Faction.FACTIONLESS);
				beginReveal();
			}), VENGEANCE_AFTER_MS, TimeUnit.MILLISECONDS);
		}), VENGEANCE_PAUSE_MS, TimeUnit.MILLISECONDS));
	}

	/** Set once the "how to begin" chat line has been shown this session. */
	private boolean beginHintShown;

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			showBeginHint();
			partySync.onLoggedIn();
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			partySync.onLoggedOut();
			cowbellRing.clear();
			deathSignposts.clear();
		}
	}

	/** Every 10 seconds: leaves the party after half an hour at the login screen. */
	@Schedule(period = 10, unit = ChronoUnit.SECONDS)
	public void checkPartyIdle()
	{
		partySync.checkIdle(client.getGameState());
	}

	/** One chat line per session telling an unsworn player how to begin. Client thread only. */
	private void showBeginHint()
	{
		if (beginHintShown || oath.isSworn() || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		beginHintShown = true;
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
			Txt.t("q1m"), null);
	}

	/** Opens the oath screen over the game view. */
	void openOnboarding(boolean atWiseOldMan)
	{
		onboardingOverlay.setHoverTips(atWiseOldMan);
		// A restart, not a nudge. Anything else drawing over the game view steps aside first, the
		// oath screen is closed before it is reopened so it always begins at the gods rather than
		// wherever it was left, and the bar is hidden again so Lock-in ends with the same pop-in a
		// first run gets. Reselecting a faction should feel identical to choosing one.
		onboardingOverlay.close();
		clearReveal();
		// past the combat lock, a player who left the faction-less path can only walk it again
		if (combatGate.lockedTo() == Faction.FACTIONLESS)
		{
			oath.swear(Faction.FACTIONLESS);
			beginReveal();
			return;
		}
		onboardingOverlay.open();
	}

	/**
	 * Combat Level 99: the side panel's Select faction opens the oath screen with only your own god
	 * choosable, to renew the oath without visiting the Wise Old Man.
	 */
	void openRenewal()
	{
		if (!combatGate.canRenewFromPanel())
		{
			return;
		}
		onboardingOverlay.close();
		clearReveal();
		onboardingOverlay.setHoverTips(false);
		onboardingOverlay.openLockedTo(oath.getFaction());
	}

	/** The god whose crest the toolbar icon shows, so it is only rebuilt when the god changes. */
	private Faction navIconFaction;

	/**
	 * Puts the sworn god's crest on the toolbar button. RuneLite fixes a button's icon when it is
	 * built, so changing it means swapping the button. If the side panel was open at the time it is
	 * reopened, so denouncing from the panel does not close it.
	 */
	private void refreshNavButton()
	{
		SwingUtilities.invokeLater(() ->
		{
			if (panel == null)
			{
				return;
			}
			Faction f = oath.getFaction();
			if (navButton != null && f == navIconFaction)
			{
				return;
			}
			boolean wasOpen = panel.isShowing();
			if (navButton != null)
			{
				clientToolbar.removeNavigation(navButton);
			}
			navIconFaction = f;
			navButton = NavigationButton.builder()
				.tooltip(f == null ? "Battle-Mage Mode" : Txt.t("q1n") + rules.lore(f).displayName)
				.icon(BattleMagePanel.navIcon(f))
				.priority(7)
				.panel(panel)
				.build();
			clientToolbar.addNavigation(navButton);
			if (wasOpen)
			{
				reopenPanel(navButton);
			}
		});
	}

	/** Selects the button so its panel shows again. */
	private void reopenPanel(NavigationButton button)
	{
		clientToolbar.openPanel(button);
	}

	private volatile ScheduledFuture<?> tithesChoirTask;
	private volatile long tithesChoirStartMs;
	private int tithesGrain;

	/**
	 * Starts or stops the TITHES choir. While the mouse is on the button, overlapping slices of the
	 * pad are played back to back, each a little louder, so the sound swells over TITHES_SWELL_MS and
	 * then holds for as long as the mouse stays. Leaving stops the slices at once; the last one fades
	 * out by itself in a fraction of a second.
	 */
	private synchronized void tithesChoir(boolean on)
	{
		if (tithesChoirTask != null)
		{
			tithesChoirTask.cancel(false);
			tithesChoirTask = null;
		}
		if (!on)
		{
			return;
		}
		tithesChoirStartMs = System.currentTimeMillis();
		tithesChoirTask = executor.scheduleAtFixedRate(this::playTithesGrain, 0, Sfx.TITHES_GRAIN_MS,
			TimeUnit.MILLISECONDS);
	}

	private void playTithesGrain()
	{
		double x = Math.min(1.0, (System.currentTimeMillis() - tithesChoirStartMs) / (double) TITHES_SWELL_MS);
		// The swell rises evenly in loudness (linear in dB) from a soft start to the set volume, then
		// holds. Linear in dB, not in amplitude, so it is audible from the first second instead of
		// spending half the swell too quiet to hear.
		double db = TITHES_SWELL_START_DB * (1.0 - x) + 20.0 * Math.log10(TITHES_SOUND_VOLUME / 100.0);
		// swell slices while it builds, then the loop (same pad plus shimmer) holds
		String[] set = x < 1.0 ? Sfx.TITHES_SWELL : Sfx.TITHES_LOOP;
		sfx.playGain(set[tithesGrain++ % set.length], (float) db);
	}

	/** TITHES was clicked: the choir stops (its last slice fades under the new sound) and the chime plays. */
	private void tithesClicked()
	{
		tithesChoir(false);
		executor.execute(() -> sfx.play(Sfx.TITHES_CLICK, TITHES_CLICK_VOLUME));
	}

	@Override
	protected void shutDown()
	{
		tithesChoir(false);
		clientThread.invoke(() ->
		{
			final Player me = client.getLocalPlayer();
			restoreLook(me == null ? null : me.getPlayerComposition());
			// teammates we showed bald get their real look back too
			for (Player p : client.getPlayers())
			{
				final String key = p == null || p.getName() == null ? null
					: Text.standardize(p.getName());
				if (key != null && baldMatesSaved.containsKey(key))
				{
					unBald(p.getPlayerComposition(), baldMatesSaved.get(key));
				}
			}
			baldMatesSaved.clear();
		});
		// an editor left open must not leave its preview (or its mouse listener) behind
		look.cancel();
		overlayManager.remove(factionAuraOverlay);
		overlayManager.remove(partyPkpOverlay);
		overlayManager.remove(floatingStateText);
		overlayManager.remove(baldBubble);
		overlayManager.remove(pkpOrbOverlay);
		overlayManager.remove(respectsOverlay);
		eventBus.unregister(partySync);
		eventBus.unregister(cowbellRing);
		eventBus.unregister(deathSignposts);
		eventBus.unregister(lunarBlessings);
		lunarBlessings.setOnBlessed(null);
		lunarBlessings.setMixFromSaradomin(null);
		lunarBlessings.setWearsBearhead(null);
		lunarBlessings.setOnFury(null);
		partySync.setOnOrdain(null);
		clientThread.invoke(deathSignposts::clear);
		overlayManager.remove(factionlessBlackout);
		overlayManager.remove(criticalBlackout);
		factionlessBarred = Collections.emptyList();
		clientThread.invoke(cowbellRing::clear);
		partySync.setOnChange(null);
		partySync.stop();
		partyDataService.unsubscribe(this, PARTY_DATA);
		partyDataService.unsubscribe(this, Skill.values());
		clientThread.invoke(soulAura::remove);
		clientThread.invoke(demonicBrutus::stop);
		clientThread.invoke(clownRespawn::stop);
		combatNotice.stop();
		overlayManager.remove(combatNotice);
		overlayManager.remove(barOverlay);
		overlayManager.remove(effectTimerOverlay);
		overlayManager.remove(stateOverlay);
		overlayManager.remove(tooltipOverlay);
		overlayManager.remove(popupOverlay);
		overlayManager.remove(illegalOverlay);
		overlayManager.remove(castCardOverlay);
		overlayManager.remove(levelUpCardOverlay);
		overlayManager.remove(offLimitOverlay);
		overlayManager.remove(spellBlockOverlay);
		onboardingOverlay.close();
		overlayManager.remove(onboardingOverlay);
		beginHintOverlay.stop();
		overlayManager.remove(beginHintOverlay);
		eventBus.unregister(wiseOldMan);
		wiseOldMan.setOnBegin(null);
		wiseOldMan.setOnDenounce(null);
		wiseOldMan.setOnFactionless(null);
		chatDialogue.closeIfOpen();
		oath.setChangeListener(null);
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		navIconFaction = null;
		panel = null;
	}

	// ============================================================ menu filtering

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{

		final String option = event.getOption();
		final MenuEntry me = event.getMenuEntry();

		// a shield that moves PKP on a block can have that switched off (and back on)
		if (oath.isSworn() && "Examine".equalsIgnoreCase(option))
		{
			int shield = resolveItemId(event);
			if (shield > 0 && isShieldSlotItem(shield)
				&& (blockAmountForItem(shield) != 0 || (rules.blockSwing() > 0 && !isNoBlockPkpItem(shield))))
			{
				client.getMenu().createMenuEntry(-2)
					.setOption(TOGGLE_SHIELD_PKP)
					.setTarget(event.getTarget())
					.setType(MenuAction.RUNELITE)
					.onClick(e -> toggleShieldPkp(shield));
			}
		}

		// the Cowbell amulet holds what spilled past either end of the bar
		if (oath.isSworn() && "Examine".equalsIgnoreCase(option))
		{
			int bell = resolveItemId(event);
			if (isCowbell(bell))
			{
				if (storedUnder >= 1 && !isPkpFrozen())
				{
					client.getMenu().createMenuEntry(-2)
						.setOption("Exhume PKP")
						.setTarget(event.getTarget())
						.setType(MenuAction.RUNELITE)
						.onClick(e -> exhumePkp());
				}
				if (storedOver >= 1 && !isPkpFrozen())
				{
					client.getMenu().createMenuEntry(-2)
						.setOption("Replenish PKP")
						.setTarget(event.getTarget())
						.setType(MenuAction.RUNELITE)
						.onClick(e -> replenishPkp());
				}
			}
		}

		// 1. gear / weapon equip block
		if (isEquipOption(option))
		{
			int itemId = resolveItemId(event);
			if (itemId > 0 && shouldBlockEquip(itemId))
			{
				removeEntry(me);
			}
			return;
		}

		// 1a. the Dwarf multicannon window: it may be placed only while Ranged is still under the
		//     authored level. Sits with the equip block rather than below, because like that block it
		//     is a restriction on what you may do with an item and has nothing to do with the bar.
		if (isCannonSetupEntry(event, option) && cannonWindowClosed())
		{
			removeEntry(me);
			return;
		}

		// 1b. ILLEGAL: lock ALL interaction with worn equipment (Remove/Operate/Rub/Teleport/etc.) except
		//     the exempt item (the Cowbell amulet stays usable from its worn slot).
		if (illegalBehaviorActive() && isWornEquipmentEntry(me))
		{
			if (!isExemptEquipmentEntry(event, me))
			{
				removeEntry(me);
			}
			return;
		}


		final boolean attack = option != null && option.equalsIgnoreCase("Attack");

		// 1c. wearing gear your faction doesn't allow: no spells (from the book or cast on anything)
		//     and no attacking, until it comes off
		if (barredGearWorn() && (attack || isSpellEntry(me) || (option != null && option.equalsIgnoreCase("Cast"))))
		{
			removeEntry(me);
			return;
		}

		// Both the ILLEGAL BEHAVIOR warning and CRITICAL OVERLOAD strip the same options.
		final boolean illegal = lockdownActive();

		// 2. spell blocking. While depleted OR in the ILLEGAL state, EVERY spell is disabled (combat,
		//    teleports, utility - any "Cast"). Otherwise only the combat-spell allow-list restriction applies.
		if ((isDepleted() || illegal) && isSpellEntry(me))
		{
			removeEntry(me);
			return;
		}
		// 2b. seated: the sit pose suppresses the cast animation, so block any PKP-costing cast while seated.
		if (rules.blockCastWhileSeated() && isSitting() && isPkpCostingSpellEntry(me))
		{
			removeEntry(me);
			return;
		}
		// 2b-ii. seated: the same for swinging at something. The sit pose eats the attack animation
		//        exactly as it eats the cast one, so a seated attack was a way to fight without the
		//        plugin ever seeing the animation it keys its restores off - the half of this rule
		//        that was missing. Unlike the overload block below there is no autocast escape: that
		//        exists because a selected spell is a cast rather than a swing, and casting is the
		//        thing sitting already forbids.
		if (rules.blockAttackWhileSeated() && attack && isSitting())
		{
			removeEntry(me);
			return;
		}
		// 2c. god spells: the three you did not swear to are not yours to cast. Checked before the
		//     allow-list because it applies whether or not that restriction is switched on.
		if (godSpellBlockedEntry(me))
		{
			removeEntry(me);
			return;
		}

		// 2d. CRITICAL OVERLOAD: every teleport option is removed, in the inventory and on worn
		//     equipment alike, leaving the exempt item (the Cowbell amulet) as the only way out.
		//     A worn slot doesn't always say which item is in it, so the bell is also known by name:
		//     worn or carried, its teleport stays.
		if (criticalOverloadActive() && isTeleportActionEntry(option))
		{
			final int teleItemId = resolveItemId(event);
			final boolean bell = isRestrictionExemptItem(teleItemId) || isCowbell(teleItemId)
				|| exemptNameMatches(me.getTarget());
			if (!bell && (teleItemId > 0 || isWornEquipmentEntry(me)))
			{
				removeEntry(me);
				return;
			}
		}

		// 2c. pacifist gear: while any pacifist item is worn, the Attack option is removed from all
		//     enemies and every offensive (combat) cast is blocked, like during depletion.
		if (pacifistWorn() && (attack || isCombatSpellEntry(me)))
		{
			removeEntry(me);
			return;
		}

		// 4. overload (or ILLEGAL): hide NPC Attack unless a spell is selected (autocasting is disabled)
		if (rules.overloadBlocksAttack() && (isOverloaded() || illegal) && attack && !spellSelected())
		{
			removeEntry(me);
			return;
		}

		// 5. overload (or ILLEGAL): hide food (eat) while overloaded/illegal, and for a few seconds after overload clears
		if (rules.blockFoodWhenOverloaded() && (foodLockedByOverload() || illegal)
			&& option != null && (option.equalsIgnoreCase("Eat") || option.equalsIgnoreCase("Guzzle"))
			&& (illegal || !isConsumableException(resolveItemId(event))))
		{
			removeEntry(me);
			return;
		}

		// 6. depletion (or ILLEGAL): hide potions (drink) while depleted/illegal
		// The always-allowed consumables (the Tea flask) beat Overloaded and Depleted, never a lockdown:
		// clearing the overload under CRITICAL OVERLOAD would end it without the Cowbell amulet.
		if (rules.blockPotionsWhenDepleted() && (isDepleted() || illegal)
			&& option != null && option.equalsIgnoreCase("Drink")
			&& (illegal || !isConsumableException(resolveItemId(event))))
		{
			removeEntry(me);
		}
	}

	/**
	 * While ILLEGAL BEHAVIOR is showing, make "Use" the default (left-click) action for every item so no
	 * item can be one-click eaten/drunk/teleported/etc. The exempt item(s) (the Cowbell amulet) instead get
	 * their Teleport promoted to the left-click, so it's the only one-click teleport. Options are only
	 * reordered, never removed - everything is still available on right-click.
	 */
	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		if (!rules.illegalDefaultUse() || !lockdownActive())
		{
			return;
		}
		MenuEntry[] entries = client.getMenuEntries();
		if (entries == null || entries.length < 2)
		{
			return;
		}
		// the default action is the last entry; find the item it belongs to
		int topItem = -1;
		for (int i = entries.length - 1; i >= 0; i--)
		{
			int id = menuItemId(entries[i]);
			if (id > 0)
			{
				topItem = id;
				break;
			}
		}
		if (topItem <= 0)
		{
			return;
		}
		final boolean exempt = isRestrictionExemptItem(topItem);
		// find the entry (for this item) we want to become the left-click default
		int promote = -1;
		for (int i = 0; i < entries.length; i++)
		{
			if (menuItemId(entries[i]) != topItem)
			{
				continue;
			}
			String opt = entries[i].getOption();
			opt = opt == null ? "" : opt.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
			boolean match = exempt ? opt.startsWith("teleport") : opt.equals("use");
			if (match)
			{
				promote = i;
				break;
			}
		}
		// move the chosen entry to the end (highest priority => left-click)
		if (promote >= 0 && promote != entries.length - 1)
		{
			MenuEntry chosen = entries[promote];
			MenuEntry[] reordered = new MenuEntry[entries.length];
			int j = 0;
			for (int i = 0; i < entries.length; i++)
			{
				if (i != promote)
				{
					reordered[j++] = entries[i];
				}
			}
			reordered[j] = chosen;
			client.setMenuEntries(reordered);
		}
	}

	/** Is the menu entry for an item in the worn-equipment interface? */
	private boolean isWornEquipmentEntry(MenuEntry me)
	{
		Widget w = me == null ? null : me.getWidget();
		return w != null && (w.getId() >>> 16) == EQUIPMENT_GROUP;
	}

	/**
	 * Is this worn-equipment entry for the exempt item? Worn "Operate/Teleport/Rub" entries often don't
	 * carry an item id, so we also match on the entry's target name (e.g. "Cowbell amulet").
	 */
	private boolean isExemptEquipmentEntry(MenuEntryAdded event, MenuEntry me)
	{
		if (isRestrictionExemptItem(resolveItemId(event)))
		{
			return true;
		}
		return me != null && exemptNameMatches(me.getTarget());
	}

	/** Does a (possibly colour-tagged) name equal or contain a configured exempt-item name? */
	private boolean exemptNameMatches(String raw)
	{
		if (raw == null)
		{
			return false;
		}
		String name = raw.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
		if (name.isEmpty())
		{
			return false;
		}
		if (restrictionExemptNames.contains(name))
		{
			return true;
		}
		for (String ex : restrictionExemptNames)
		{
			if (!ex.isEmpty() && name.contains(ex))
			{
				return true;
			}
		}
		return false;
	}

	/** The inventory/equipment item id behind a menu entry, or -1 if it isn't an item entry. */
	private static int menuItemId(MenuEntry entry)
	{
		if (entry == null)
		{
			return -1;
		}
		int id = entry.getItemId();
		if (id > 0)
		{
			return id;
		}
		Widget w = entry.getWidget();
		return w != null && w.getItemId() > 0 ? w.getItemId() : -1;
	}

	private List<String> spellCandidates(MenuEntry me)
	{
		List<String> candidates = new ArrayList<>();
		if (me.getWidget() != null)
		{
			addCandidate(candidates, me.getWidget().getName());
		}
		addCandidate(candidates, me.getTarget());
		addCandidate(candidates, me.getOption());
		return candidates;
	}

	/** Does this menu entry point at a known combat spell (regardless of allow-list)? */
	private boolean isCombatSpellEntry(MenuEntry me)
	{
		for (String c : spellCandidates(me))
		{
			if (PsiAction.isKnownCombatSpell(c))
			{
				return true;
			}
		}
		return false;
	}

	/** Any spell cast - combat, teleport or utility. "Cast" is the option for every spellbook spell. */
	private boolean isSpellEntry(MenuEntry me)
	{
		String opt = me.getOption();
		if (opt != null && opt.equalsIgnoreCase("Cast"))
		{
			return true;
		}
		return isCombatSpellEntry(me);
	}

	/** Does this spell entry cost PKP to cast (i.e. a PK combat spell, the only thing blocked while seated)? */
	private boolean isPkpCostingSpellEntry(MenuEntry me)
	{
		if (!isSpellEntry(me))
		{
			return false;
		}
		for (String c : spellCandidates(me))
		{
			if (costForSpell(c) > 0)
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isEquipOption(String option)
	{
		return option != null &&
			(option.equalsIgnoreCase("Wear")
				|| option.equalsIgnoreCase("Wield")
				|| option.equalsIgnoreCase("Equip"));
	}

	/** Off-limit gear/weapon (gets the slashed red circle). Food is handled by isDisabledFood. */
	boolean isOffLimitItem(int itemId)
	{
		return itemId > 0 && shouldBlockEquip(itemId);
	}

	/** Food (eat only - never drinks) that's currently disabled by the overload lockout. */
	boolean isDisabledFood(int itemId)
	{
		if (itemId <= 0 || !isEatFood(itemId) || isConsumableException(itemId))
		{
			return false;
		}
		return foodLockedByOverload();
	}

	/** Remaining fraction (1..0) of the disabled-food circle: counts down during the overload eat-timer. */
	float foodCircleFraction()
	{
		long now = System.currentTimeMillis();
		if (!isOverloaded() && now < overloadFoodUnlockMs)
		{
			float f = (overloadFoodUnlockMs - now) / (float) OVERLOAD_FOOD_MS;
			return Math.max(0f, Math.min(1f, f));
		}
		return 1f;
	}

	/** Potions/drinks that are currently disabled because PSI is depleted. */
	boolean isDisabledPotion(int itemId)
	{
		return itemId > 0 && isDepleted() && isDrinkItem(itemId) && !isConsumableException(itemId);
	}

	/** Only items you EAT count as food here - potions/other drinks are never restricted. */
	private boolean isEatFood(int itemId)
	{
		ItemComposition comp = itemManager.getItemComposition(itemId);
		if (comp == null)
		{
			return false;
		}
		for (String a : comp.getInventoryActions())
		{
			if (a != null && a.equalsIgnoreCase("Eat"))
			{
				return true;
			}
		}
		return false;
	}

	private boolean isDrinkItem(int itemId)
	{
		ItemComposition comp = itemManager.getItemComposition(itemId);
		if (comp == null)
		{
			return false;
		}
		for (String a : comp.getInventoryActions())
		{
			if (a != null && a.equalsIgnoreCase("Drink"))
			{
				return true;
			}
		}
		return false;
	}

	/** Items the player has whitelisted to always be consumable, even while overloaded or depleted. */
	private boolean isConsumableException(int itemId)
	{
		if (itemId <= 0)
		{
			return false;
		}
		return consumableExceptionIds.contains(itemId) || consumableExceptionNames.contains(itemName(itemId));
	}

	/**
	 * The single item (e.g. the Cowbell amulet) that keeps all its use-options under the universal
	 * lockdown. Matched by id, or by name equalling/containing a configured exempt name.
	 */
	boolean isRestrictionExemptItem(int itemId)
	{
		if (itemId <= 0)
		{
			return false;
		}
		if (restrictionExemptIds.contains(itemId))
		{
			return true;
		}
		String name = itemName(itemId);
		if (name.isEmpty())
		{
			return false;
		}
		if (restrictionExemptNames.contains(name))
		{
			return true;
		}
		for (String exempt : restrictionExemptNames)
		{
			if (!exempt.isEmpty() && name.contains(exempt))
			{
				return true;
			}
		}
		return false;
	}

	/** The blue X colour for individually off-limit spells (normal & overload states). */
	private static final Color SPELL_BLOCK_BLUE = new Color(60, 140, 255, 235);
	/** The orange X colour used for every spell while the ILLEGAL state is active. */
	private static final Color SPELL_BLOCK_ORANGE = new Color(0xFF, 0xB3, 0x00, 235);

	/**
	 * The "whole-book" colour for the ILLEGAL and DEPLETED states: every spell gets X'd and the spellbook
	 * gets a matching shade. Returns null in the normal and overload states (those only get the blue X on
	 * individually off-limit spells, via {@link #spellBlockColor}).
	 * <ul>
	 *   <li>ILLEGAL: orange (reverts when the state clears).</li>
	 *   <li>DEPLETED: the depletion-alert colour ({@code depletedColor}).</li>
	 * </ul>
	 */
	Color spellbookStateColor()
	{
		if (lockdownActive())
		{
			return SPELL_BLOCK_ORANGE;
		}
		if (isDepleted())
		{
			return look.depletedColor();
		}
		return null;
	}

	/**
	 * Overlay helper for the normal / overload states: the blue X colour for an individually off-limit
	 * spell, or null. (The ILLEGAL and DEPLETED states are handled wholesale by {@link #spellbookStateColor}.)
	 *
	 * @param rawName  the widget name (may carry colour tags), or null/empty for an unnamed spell icon
	 * @param castable whether the widget exposes a "Cast" action
	 */
	Color spellBlockColor(String rawName, boolean castable)
	{
		String c = rawName == null ? "" : rawName.replaceAll("<[^>]*>", "").trim();

		// seated: even an allowed PK (PKP-costing) spell can't be cast while sitting
		if (rules.blockCastWhileSeated() && isSitting() && !c.isEmpty() && costForSpell(c) > 0)
		{
			return SPELL_BLOCK_BLUE;
		}
		// pacifist gear: every combat spell is off-limits while a pacifist item is worn
		if (pacifistWorn() && !c.isEmpty() && PsiAction.isKnownCombatSpell(c))
		{
			return SPELL_BLOCK_BLUE;
		}
		// another god's spell: X'd for the whole run, not just while some state is active
		if (isBlockedGodSpell(c))
		{
			return SPELL_BLOCK_BLUE;
		}
		return null;
	}

	/** True when a menu option is one of the configured teleport actions (Rub, Break, Teleport...). */
	private boolean isTeleportActionEntry(String option)
	{
		if (option == null || teleportActions.isEmpty())
		{
			return false;
		}
		return teleportActions.contains(option.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT));
	}

	/**
	 * Is this the menu option that places a Dwarf multicannon?
	 *
	 * <p>Two conditions, and both are needed. The option alone is not enough - "Set-up" is a generic
	 * enough word that another item could carry it - and the item alone is not enough either, because
	 * every other thing you can do with a cannon hangs off the same item: Fire, Pick-up, Repair,
	 * Empty. Only the pairing is the act of placing one.
	 *
	 * <p>The item is matched by a substring of its name rather than by id. The cannon comes as four
	 * separate pieces, as a packed set, and in at least one ornamental re-skin, and all of them carry
	 * "cannon" in the name; an id list would have to be right about every one of them, and a missing
	 * id is a rule that silently never fires - which is the failure mode this pack has been bitten by
	 * before.
	 */
	private boolean isCannonSetupEntry(MenuEntryAdded event, String option)
	{
		if (option == null || cannonSetupActions.isEmpty() || cannonKeyword.isEmpty())
		{
			return false;
		}
		if (!cannonSetupActions.contains(option.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT)))
		{
			return false;
		}
		// The target is the item name the client already put on the entry; the inventory id is the
		// fallback for the cases where it is blank.
		String target = event.getTarget();
		if (target != null
			&& target.replaceAll("<[^>]*>", "").toLowerCase(Locale.ROOT).contains(cannonKeyword))
		{
			return true;
		}
		int itemId = resolveItemId(event);
		return itemId > 0 && itemName(itemId).contains(cannonKeyword);
	}

	/**
	 * Has the cannon window shut? True once Ranged has reached the authored level.
	 *
	 * <p>The <b>real</b> level, not the boosted one: this is a line in the progression, and a dose of
	 * ranging potion is not supposed to close a door permanently - nor should letting it wear off
	 * open one back up.
	 */
	private boolean cannonWindowClosed()
	{
		final Faction f = oath.isSworn() ? oath.getFaction() : null;
		return rules.enforceCannonLevel() && rules.cannonWindowFor(f) && rangedLevel() >= rules.cannonMaxRangedLevel(f);
	}

	private int rangedLevel()
	{
		if (!onClientThread())
		{
			return 0;
		}
		try
		{
			return client.getRealSkillLevel(Skill.RANGED);
		}
		catch (Exception | LinkageError | AssertionError e)
		{
			// Unknown level: leave the option alone. A rule that cannot read the level has no
			// business taking an action away.
			return 0;
		}
	}

	private int resolveItemId(MenuEntryAdded event)
	{
		MenuEntry entry = event.getMenuEntry();
		int id = entry.getItemId();
		if (id > 0)
		{
			return id;
		}
		Widget w = entry.getWidget();
		if (w != null && w.getItemId() > 0)
		{
			return w.getItemId();
		}
		return -1;
	}

	/**
	 * Why an item can't be equipped. Each one is a different rule and the tooltip names it:
	 * FACTION_* is the sworn god's own ban, POWERED_STAFF the shared ban on powered staves and
	 * sceptres, and WEAPON / ARMOR the magic-attack gate.
	 */
	private enum BlockKind { NONE, FACTION_WEAPON, FACTION_GEAR, POWERED_STAFF, WEAPON, ARMOR }

	private boolean shouldBlockEquip(int itemId)
	{
		return blockKind(itemId) != BlockKind.NONE;
	}

	/**
	 * Mirrors {@link #shouldBlockEquip} but reports <em>why</em> an item is blocked, classified by slot:
	 * the god's own ban, the powered-staff ban, or the magic-attack gate (weapon minimum / armour floor).
	 */
	private BlockKind blockKind(int itemId)
	{
		final ItemComposition comp = itemManager.getItemComposition(itemId);
		final String name = ornamentAsBase(comp == null ? "" : comp.getName().toLowerCase(Locale.ROOT));

		final ItemStats stats = itemManager.getItemStats(itemId);
		final ItemEquipmentStats eq = stats != null ? stats.getEquipment() : null;
		final boolean weaponSlot = eq != null && eq.getSlot() == WEAPON_SLOT;

		// Quest equipment first, ahead of every rule including the force-blocks below. A quest item is
		// equippable under every god, whatever else it is also listed as - the point of the list is that
		// no ruleset can leave a quest unfinishable.
		if (isQuestItem(itemId, name))
		{
			return BlockKind.NONE;
		}

		// The basic god staves: every faction may wield one in Kolodion's arena, and anywhere in the
		// Wilderness during Mage Arena II with the enchanted symbol.
		if (isMageArenaStaff(name))
		{
			return BlockKind.NONE;
		}

		// This god's own weapon ban. Above the allow-lists, because it is a denial and they are
		// permissions: naming a weapon here bars it even if it is also a listed exception.
		if (weaponSlot && (blockedWeaponIds.contains(itemId) || blockedWeaponNames.contains(name)))
		{
			// Both lists feed blockedWeapon*: say which one it came from.
			return (godBlockedWeaponIds.contains(itemId) || godBlockedWeaponNames.contains(name))
				? BlockKind.FACTION_WEAPON : BlockKind.POWERED_STAFF;
		}

		if (magicForceIds.contains(itemId) || magicForceNames.contains(name))
		{
			return weaponSlot ? BlockKind.FACTION_WEAPON : BlockKind.FACTION_GEAR;
		}

		// Allow-listed equipment is never blocked. This must sit above BOTH the blanket weapon block and
		// the magic-attack rules: a weapon exception is a general "this weapon is legal" statement, not an
		// exception to one specific rule, so e.g. a listed Rune spear stays wieldable even though its
		// magic bonus falls under the weapon minimum.
		//
		// The spec table is deliberately NOT consulted here. Being in it says what the weapon's special
		// attack does to the PKP bar, which is a different statement from being allowed to hold it: the
		// table is shared by all four gods, so reading it as a permission would have made every spec
		// weapon legal under every god and quietly cancelled the per-god weapon lists. A spec weapon
		// still has to earn its place on an allow-list, or clear the gate, like anything else.
		if (isRangedWeapon(itemId)
			|| weaponExceptionIds.contains(itemId) || weaponExceptionNames.contains(name)
			|| pacifistIds.contains(itemId) || pacifistNames.contains(name)
			|| magicExceptionIds.contains(itemId) || magicExceptionNames.contains(name))
		{
			return BlockKind.NONE;
		}

		if (stats == null || !stats.isEquipable() || eq == null)
		{
			return BlockKind.NONE;
		}

		// Weapons and armour are judged by different magic-attack rules. A weapon must MEET a minimum
		// (default +1, so anything with a positive magic bonus is fine); armour only has to stay ABOVE a
		// floor (default -10), which keeps mildly negative pieces wearable. Either way the
		// allow-lists above have already short-circuited this.
		if (rules.enforceMagicAttack())
		{
			final int amagic = eq.getAmagic();
			if (weaponSlot)
			{
				if (amagic < rules.magicAttackMinimum())
				{
					return BlockKind.WEAPON;
				}
			}
			else if (amagic <= rules.magicAttackThreshold())
			{
				return BlockKind.ARMOR;
			}
		}

		return BlockKind.NONE;
	}

	/**
	 * An ornament ("(or)") version that no rule names itself is judged as its plain version, so the
	 * codex never has to list both. One that is named keeps its own entry.
	 */
	private String ornamentAsBase(String name)
	{
		if (!name.endsWith(" (or)"))
		{
			return name;
		}
		boolean named = blockedWeaponNames.contains(name) || magicForceNames.contains(name)
			|| weaponExceptionNames.contains(name) || pacifistNames.contains(name)
			|| magicExceptionNames.contains(name) || rangedNames.contains(name);
		return named ? name : name.substring(0, name.length() - " (or)".length());
	}

		private void removeEntry(MenuEntry target)
	{
		MenuEntry[] kept = Arrays.stream(client.getMenuEntries())
			.filter(e -> e != target)
			.toArray(MenuEntry[]::new);
		client.setMenuEntries(kept);
	}

	/**
	 * A sip of alcohol: one more stack of the gain penalty, up to the cap, and the timer starts over.
	 * A sip at the cap only restarts the timer. A lapsed timer starts the count again from one.
	 */
	private void noteAlcohol(int itemId)
	{
		ContentPack.Alcohol booze = rules.alcohol();
		if (booze == null || itemId <= 0
			|| !(alcoholIds.contains(itemId) || alcoholNames.contains(itemName(itemId))))
		{
			return;
		}
		long now = System.currentTimeMillis();
		int sips = now < drunkUntilMs ? drunkSips : 0;
		// The bear set (Bearhead, Bear feet): wearing either makes a fresh first sip count as several -
		// the extra sips only while a bear piece stays on - but every sip then lasts half as long.
		// Wearing the whole set keeps the full time.
		final Set<String> worn = wornNames();
		int bearWorn = 0;
		int firstSipCount = 1;
		for (Map.Entry<String, Integer> e : firstSipByName.entrySet())
		{
			if (worn.contains(e.getKey()))
			{
				bearWorn++;
				firstSipCount = Math.max(firstSipCount, e.getValue());
			}
		}
		final boolean fullSet = bearWorn > 0 && bearWorn == firstSipByName.size();
		final long lastsMs = Math.max(1, booze.seconds) * (bearWorn > 0 && !fullSet ? 500L : 1000L);
		if (sips == 0 && firstSipCount > 1)
		{
			bearSips = firstSipCount - 1;
			bearSipsUntilMs = now + lastsMs;
		}
		else if (bearSips > 0 && now < bearSipsUntilMs)
		{
			// a later sip restarts the timer for the bonus sips too
			bearSipsUntilMs = now + lastsMs;
		}
		drunkSips = Math.min(Math.max(1, booze.maxSips), sips + 1);
		drunkUntilMs = now + lastsMs;
	}

	/** Is any of these items worn right now? */
	private boolean wearingAny(Collection<String> names)
	{
		final Set<String> worn = wornNames();
		for (String n : names)
		{
			if (worn.contains(n))
			{
				return true;
			}
		}
		return false;
	}

	/** Is this drink on the alcohol list? */
	private boolean isAlcohol(int itemId)
	{
		return itemId > 0 && (alcoholIds.contains(itemId) || alcoholNames.contains(itemName(itemId)));
	}

	/** Ends any depletion immunity, timed or counted. */
	/**
	 * Guthix's balance: for a follower of Guthix, everything that ends an overload or a depletion
	 * (Heal Other, a clearing effect, or prevention gained while already in that state) leaves PKP at
	 * half the maximum.
	 */
	private boolean guthixBalance()
	{
		return oath.isSworn() && oath.getFaction() == Faction.GUTHIX;
	}

	private void clearDepletionImmunity()
	{
		depletionImmuneUntilMs = 0L;
		depletionImmuneAttacks = 0;
	}

	/** The PKP a sip of this drink costs or gives under the alcohol rule, or null when it is not alcohol. */
	private Integer alcoholPkp(int itemId)
	{
		ContentPack.Alcohol booze = rules.alcohol();
		if (booze == null || booze.pkpPerSip == 0 || itemId <= 0
			|| !(alcoholIds.contains(itemId) || alcoholNames.contains(itemName(itemId))))
		{
			return null;
		}
		return booze.pkpPerSip;
	}

	/** Sips of alcohol still in effect, or 0. */
	int drunkSipsActive()
	{
		final long now = System.currentTimeMillis();
		if (now >= drunkUntilMs)
		{
			return 0;
		}
		int extra = 0;
		if (bearSips > 0 && now < bearSipsUntilMs && wearingAny(firstSipByName.keySet()))
		{
			extra = bearSips;
		}
		final ContentPack.Alcohol booze = rules.alcohol();
		final int cap = booze == null ? 5 : Math.max(1, booze.maxSips);
		return Math.min(cap, drunkSips + extra);
	}

	/**
	 * What PKP gained from melee, ranged and blocking is multiplied by right now: alcohol's stacked
	 * penalty, times any timed gain scale from a drink.
	 */
	double gainMultiplier()
	{
		long now = System.currentTimeMillis();
		double m = now < gainScaleUntilMs ? gainScale : 1.0;
		ContentPack.Alcohol booze = rules.alcohol();
		int sips = drunkSipsActive();
		if (booze != null && sips > 0)
		{
			m *= Math.max(0.0, 1.0 - sips * booze.perSipPercent / 100.0);
		}
		return m;
	}

	/**
	 * What a spell's PKP cost is multiplied by right now: any timed spend scale from a drink, times
	 * every worn spell-cost item (the Cursed amulet of magic).
	 */
	double spendMultiplier()
	{
		double m = System.currentTimeMillis() < spendScaleUntilMs ? spendScale : 1.0;
		if (spellCostItemIds.isEmpty() && spellCostItemNames.isEmpty())
		{
			return m;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return m;
		}
		for (Item it : eq.getItems())
		{
			if (it == null || it.getId() <= 0)
			{
				continue;
			}
			Integer pct = spellCostItemIds.get(it.getId());
			if (pct == null)
			{
				pct = spellCostItemNames.get(itemName(it.getId()));
			}
			if (pct != null && pct > 0)
			{
				m *= pct / 100.0;
			}
		}
		return m;
	}

	/** Applies a consumable's PKP restore + configured delta/effects (poison-adjusted). */
	private void applyConsumable(int itemId)
	{
		noteCause(PopupSrc.item(itemId, PopupSrc.CONSUMABLE));
		noteAlcohol(itemId);
		if (isSnowyKnightMix(itemId))
		{
			snowyKnightMixDrunk();
		}
		else if (isSnowyKnight(itemId))
		{
			snowyKnightReleased();
		}
		Integer amount = restoreAmount(itemId);
		if (amount == null)
		{
			amount = alcoholPkp(itemId);
		}
		SpecEffect preFx = consumableEffectFor(itemId);
		boolean forcesDepletion = preFx != null && preFx.forceDepletion;
		if (amount != null)
		{
			double beforeFood = pkp;
			double restore = poisonAdjust(amount);
			// worn food bonus (Healer hat) scales a gain, never a cost
			if (restore > 0)
			{
				restore *= wornRestoreFactor;
			}
			restore = moonScale(restore);
			// Beer overrides depletion immunity: a sip that would take the bar below 0 (or the Keg,
			// which always depletes) strips the immunity first, so the drink lands in full.
			if (forcesDepletion || (restore < 0 && pkp + restore < 0 && isAlcohol(itemId)))
			{
				clearDepletionImmunity();
			}
			if (rules.overchargeEnabled() && isOverchargeSource(itemId))
			{
				addPkpOver(restore);
			}
			else
			{
				addPkp(restore);
			}
			notePkpChange(pkp - beforeFood, PopupSrc.item(itemId, PopupSrc.CONSUMABLE));
		}

		// configurable consumable effects (same machinery as spec weapons: PKP delta + freeze/immunity/gamble)
		Integer cDelta = consumableDeltaFor(itemId);
		SpecEffect cFx = consumableEffectFor(itemId);
		if (cDelta != null || cFx != null)
		{
			// The delta is handed to activateSpecEffect rather than applied here, so that a CO/CD
			// clear resets the pool BEFORE the gain lands on top of it. Applied first, the gain was
			// simply overwritten by the reset.
			Double landed = cDelta == null ? null : poisonAdjust(cDelta);
			if (landed != null && landed > 0)
			{
				landed *= wornRestoreFactor;
			}
			activateSpecEffect(cFx, System.currentTimeMillis(), landed,
				cDelta != null && cDelta >= 0, itemId);
		}
	}

	/** How many of this item the inventory holds (stack sizes counted). */
	private int inventoryCount(int itemId)
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INVENTORY);
		if (inv == null)
		{
			return 0;
		}
		int n = 0;
		for (Item it : inv.getItems())
		{
			if (it != null && it.getId() == itemId)
			{
				n += Math.max(1, it.getQuantity());
			}
		}
		return n;
	}

	/**
	 * A clicked bite or sip is confirmed when the inventory next changes with one fewer of that item:
	 * the food is gone, the potion dropped a dose, the beer became an empty glass. Only then does the
	 * consumable's effect apply, once per real consumption however many times it was clicked.
	 */
	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.INVENTORY.getId() || pendingConsumes.isEmpty())
		{
			return;
		}
		long now = System.currentTimeMillis();
		List<Integer> eaten = new ArrayList<>();
		for (Map.Entry<Integer, long[]> e : pendingConsumes.entrySet())
		{
			if (now - e.getValue()[1] <= CONSUME_CONFIRM_MS && inventoryCount(e.getKey()) < e.getValue()[0])
			{
				eaten.add(e.getKey());
			}
		}
		for (int id : eaten)
		{
			pendingConsumes.remove(id);
			applyConsumable(id);
		}
	}

	/** Inventory options that use a supply up without being called Eat or Drink. */
	private static boolean isUseUpOption(String option)
	{
		return option.equalsIgnoreCase("Apply") || option.equalsIgnoreCase("Crack")
			|| option.equalsIgnoreCase("Crush") || option.equalsIgnoreCase("Heal");
	}

	/** Does the codex say anything about using this item: a PKP amount, a delta or an effect? */
	private boolean hasConsumableRule(int itemId)
	{
		return itemId > 0 && (restoreAmount(itemId) != null || consumableDeltaFor(itemId) != null
			|| consumableEffectFor(itemId) != null);
	}

	private boolean isTeaFlask(int itemId)
	{
		String n = itemName(itemId);
		return n != null && n.toLowerCase(Locale.ROOT).contains("tea flask");
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		// your thrall leaving ends the Beads of the dead effect
		if (thrallKind != null && event.getMessage() != null
			&& event.getMessage().toLowerCase(Locale.ROOT).contains(Txt.t("q1o")))
		{
			thrallKind = null;
		}
		// game messages that set off effects (a Phoenix necklace saving you clears both states)
		if (!chatTriggerEffects.isEmpty() && rules.isActive()
			&& (event.getType() == ChatMessageType.GAMEMESSAGE || event.getType() == ChatMessageType.SPAM)
			&& event.getMessage() != null)
		{
			String text = event.getMessage().replaceAll("<[^>]*>", "").toLowerCase(Locale.ROOT);
			for (Map.Entry<String, SpecEffect> t : chatTriggerEffects.entrySet())
			{
				if (text.contains(t.getKey()))
				{
					activateSpecEffect(t.getValue(), System.currentTimeMillis());
					break;
				}
			}
		}
		if (pendingTeaItemId <= 0)
		{
			return;
		}
		// The sip line is "said" by the player who drank, so it arrives as a chat message from you (or,
		// depending on the client, with no sender). Anything from ANOTHER player is someone typing the
		// words, never a real sip.
		if (!fromLocalPlayerOrGame(event.getName()))
		{
			return;
		}
		String msg = event.getMessage();
		if (msg == null)
		{
			return;
		}
		String plain = msg.replaceAll("<[^>]*>", "");
		// confirm a real sip; an empty Tea flask gives a different message and so never applies the effect
		if (plain.toLowerCase(Locale.ROOT).contains(Txt.t("q1p"))
			&& System.currentTimeMillis() - pendingTeaMs < 4000L)
		{
			int id = pendingTeaItemId;
			pendingTeaItemId = -1;
			applyConsumable(id);
		}
	}

	/** True when a chat line has no sender (a game message) or was sent by the logged-in player. */
	private boolean fromLocalPlayerOrGame(String sender)
	{
		if (sender == null || sender.isEmpty())
		{
			return true;
		}
		Player me = client.getLocalPlayer();
		String myName = me == null ? null : me.getName();
		return myName != null && Text.sanitize(sender).equalsIgnoreCase(Text.sanitize(myName));
	}

	// ============================================================ click handling

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		clownRespawn.onMenuAction(event.getMenuAction());

		final MenuEntry entry = event.getMenuEntry();
		final String option = entry.getOption();

		// autocast lock: while a spell is set to autocast (and the weapon isn't one of the sceptres that may
		// autocast), every item click and every attack is refused until autocasting is switched off in the
		// combat tab or the weapon is taken off.
		if (autocastLocked() && blockedWhileAutocasting(entry, option))
		{
			event.consume();
			long now = System.currentTimeMillis();
			if (now - autocastLockWarnMs > 3000L)
			{
				autocastLockWarnMs = now;
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
					Txt.t("q1q"), null);
			}
			return;
		}

		// items that are not used up but do something each time an option is used (the Dwarven rock
		// cake, the Locator orb): applied on the click, once per game tick per item
		{
			int optItem = entry.getItemId();
			if (optItem <= 0 && entry.getWidget() != null)
			{
				optItem = entry.getWidget().getItemId();
			}
			Map<String, Object[]> opts = optItem > 0 && option != null && rules.isActive()
				? optionEffectsByName.get(itemName(optItem)) : null;
			Object[] oe = opts == null ? null : opts.get(Text.removeTags(option).trim().toLowerCase(Locale.ROOT));
			if (oe != null)
			{
				String key = itemName(optItem) + "|" + option.toLowerCase(Locale.ROOT);
				int tick = client.getTickCount();
				Integer last = optionEffectLastTick.get(key);
				if (last == null || last != tick)
				{
					optionEffectLastTick.put(key, tick);
					int d = (Integer) oe[0];
					activateSpecEffect((SpecEffect) oe[1], System.currentTimeMillis(),
						d == 0 ? null : Double.valueOf(poisonAdjust(d)), d > 0, optItem);
				}
			}
		}

		// consumable restore: Eat and Drink, plus the other ways a raid supply is used up (Apply a
		// silk dressing, Crack a scarab, Crush smelling salts) when the codex gives that item an effect
		int clickedItemId = entry.getItemId();
		if (clickedItemId <= 0 && entry.getWidget() != null)
		{
			clickedItemId = entry.getWidget().getItemId();
		}
		if (option != null
			&& (option.equalsIgnoreCase("Eat") || option.equalsIgnoreCase("Drink")
				|| (isUseUpOption(option) && hasConsumableRule(clickedItemId))
				|| (option.equalsIgnoreCase("Release") && isSnowyKnight(clickedItemId))))
		{
			int itemId = clickedItemId;
			// Nothing applies on the click itself: spam-clicking a drink must not stack its effect. The
			// click is remembered with how many of the item were held, and the effect lands only once the
			// inventory shows one was really eaten or drunk (see onItemContainerChanged).
			// The Tea flask always offers "Drink" even when empty, so applying its effect on the click would
			// let an empty flask reset overload/depletion. Defer it and only apply once the game confirms a
			// real sip with the "Ahhh, tea is so refreshing." message (see onChatMessage).
			if (isTeaFlask(itemId))
			{
				pendingTeaItemId = itemId;
				pendingTeaMs = System.currentTimeMillis();
			}
			else if (itemId > 0)
			{
				pendingConsumes.put(itemId, new long[]{inventoryCount(itemId), System.currentTimeMillis()});
			}
		}

		// track whether the player's current NPC intent is to attack (vs pickpocket / talk / steal etc.),
		// so the overload/depletion ILLEGAL warnings only fire when an attack option is actually chosen
		MenuAction act = event.getMenuAction();
		boolean npcOption = act == MenuAction.NPC_FIRST_OPTION || act == MenuAction.NPC_SECOND_OPTION
			|| act == MenuAction.NPC_THIRD_OPTION || act == MenuAction.NPC_FOURTH_OPTION
			|| act == MenuAction.NPC_FIFTH_OPTION;
		if (npcOption)
		{
			attackMode = option != null && option.equalsIgnoreCase("Attack");
		}

		// manual spell cast: record intent now; PKP is spent only when the spell actually casts
		PsiAction fam = detectCast(event);
		if (fam != null)
		{
			// seated: the sit pose suppresses the cast animation, so a PKP-costing cast would either fail
			// to animate or spend PKP with no visible cast. Consume the click outright instead.
			if (rules.blockCastWhileSeated() && isSitting() && costForSpell(lastDetectedSpellName) > 0)
			{
				event.consume();
				return;
			}
			attackMode = true;
			pendingCastFamily = fam;
			pendingCastSpell = lastDetectedSpellName;
			pendingCastSprite = lastDetectedSpriteId;
			pendingCastMs = System.currentTimeMillis();
		}
	}

	/** Combat tab, equipment tab, and the worn-equipment screen: always usable, so autocasting can be turned off. */
	private static final int COMBAT_TAB_GROUP = 593;
	private static final int EQUIPMENT_TAB_GROUP = 387;
	private static final int EQUIPMENT_SCREEN_GROUP = 84;
	private long autocastLockWarnMs;

	/** A spell is set to autocast and the weapon isn't a sceptre that may autocast. */
	private boolean autocastLocked()
	{
		return rules.isActive() && oath.isSworn()
			&& client.getVarbitValue(VarbitID.AUTOCAST_SPELL) != 0
			&& !poweredAutocastAllowed();
	}

	/** Is this click an item use or an attack (refused while the autocast lock is on)? */
	private boolean blockedWhileAutocasting(MenuEntry entry, String option)
	{
		final MenuAction a = entry.getType();
		final int group = entry.getParam1() >>> 16;
		final boolean widgetClick = a == MenuAction.CC_OP || a == MenuAction.CC_OP_LOW_PRIORITY
			|| a == MenuAction.WIDGET_TYPE_1 || a == MenuAction.WIDGET_TARGET;
		if (widgetClick && (group == COMBAT_TAB_GROUP || group == EQUIPMENT_TAB_GROUP
			|| group == EQUIPMENT_SCREEN_GROUP))
		{
			return false;
		}
		// any item: inventory options, using an item on something, or a spell on a target
		int itemId = entry.getItemId();
		if (itemId <= 0 && entry.getWidget() != null)
		{
			itemId = entry.getWidget().getItemId();
		}
		if (itemId > 0 || a == MenuAction.WIDGET_TARGET
			|| a == MenuAction.WIDGET_TARGET_ON_NPC || a == MenuAction.WIDGET_TARGET_ON_PLAYER
			|| a == MenuAction.WIDGET_TARGET_ON_GAME_OBJECT || a == MenuAction.WIDGET_TARGET_ON_GROUND_ITEM
			|| a == MenuAction.WIDGET_TARGET_ON_WIDGET)
		{
			return true;
		}
		// attacking an NPC or a player
		String opt = option == null ? "" : Text.removeTags(option).trim();
		return opt.equalsIgnoreCase("Attack") || opt.equalsIgnoreCase("Fight");
	}

	/** Wielding a powered staff that may autocast (every version of Thammaron's and the Accursed sceptre)? */
	private boolean poweredAutocastAllowed()
	{
		final int weapon = equippedWeaponId();
		return weapon > 0 && poweredAutocastNames.contains(itemName(weapon));
	}

	/** Identifies a *cast* (not a mere spell selection) and returns its PK family, or null. */
	private PsiAction detectCast(MenuOptionClicked event)
	{
		final MenuAction a = event.getMenuAction();
		final MenuEntry entry = event.getMenuEntry();

		final boolean opponentCast =
			a == MenuAction.WIDGET_TARGET_ON_NPC || a == MenuAction.WIDGET_TARGET_ON_PLAYER;

		final boolean targetCast =
			opponentCast
				|| a == MenuAction.WIDGET_TARGET_ON_GAME_OBJECT
				|| a == MenuAction.WIDGET_TARGET_ON_GROUND_ITEM
				|| a == MenuAction.WIDGET_TARGET_ON_WIDGET;

		final boolean directCast =
			(a == MenuAction.CC_OP || a == MenuAction.CC_OP_LOW_PRIORITY)
				&& entry.getWidget() != null
				&& (entry.getWidget().getId() >>> 16) == SPELLBOOK_GROUP;

		if (!targetCast && !directCast)
		{
			return null;
		}

		List<String> candidates = new ArrayList<>();
		if (targetCast)
		{
			Widget sel = client.getSelectedWidget();
			addCandidate(candidates, sel != null ? sel.getName() : null);
			addCandidate(candidates, entry.getTarget());
		}
		else
		{
			addCandidate(candidates, entry.getWidget().getName());
			addCandidate(candidates, entry.getTarget());
			addCandidate(candidates, entry.getOption());
		}

		for (String c : candidates)
		{
			PsiAction t = familyForSpell(c);
			if (t != null)
			{
				lastDetectedSpellName = c;
				lastSpell.put(t, c);
				Widget spellWidget = directCast ? entry.getWidget() : client.getSelectedWidget();
				lastDetectedSpriteId = spellWidget != null ? spellWidget.getSpriteId() : -1;
				return t;
			}
		}

		return null;
	}

	// ============================================================ animation

	@Subscribe
	public void onAnimationChanged(AnimationChanged event)
	{
		Player local = client.getLocalPlayer();
		if (local == null || event.getActor() != local)
		{
			return;
		}
		int anim = local.getAnimation();
		if (anim <= 0)
		{
			return;
		}

		// blocking a hit: only gods with a block restore (Saradomin and Zamorak) reward it
		if (blockAnimations.contains(anim))
		{
			handleBlockRestore();
			return;
		}

		// an attack with a powered staff (its built-in spell, or an autocast with Thammaron's or the Accursed sceptre):
		// it costs PKP like a cast. A special attack is paid by its own spec rule instead.
		final int poweredWeapon = equippedWeaponId();
		final Integer poweredCost = poweredWeapon > 0 ? poweredAttackCost.get(itemName(poweredWeapon)) : null;
		if (poweredCost != null && pendingCastFamily == null && attackingNow() && !specEnabled()
			&& !NOT_ATTACK_ANIMATIONS.contains(anim))
		{
			Integer cost = poweredCost;
			if (cost != null)
			{
				double before = pkp;
				if ("magic".equals(beadThrall()))
				{
					cost = (int) Math.round(cost * beadMagicPercent / 100.0);
				}
				castSrc = PopupSrc.MAGIC;
				applyCast(withPoison(cost));
				notePkpChange(pkp - before, castSrc);
				lastCombatMs = System.currentTimeMillis();
				return;
			}
		}

		if (meleeAnimations.contains(anim))
		{
			if (isRangedEquipped())
			{
				return;
			}
			// pickpocket / thieving and similar share melee-like animations but aren't attacks; an
			// auto-retaliate swing is one, though no Attack option was clicked for it
			if (!attackingNow())
			{
				return;
			}
			handleMeleeRestore();
			return;
		}

		// a ranged shot with a weapon that has a PKP amount. Some ranged animation IDs overlap with
		// non-combat ones, so this needs both a matching animation and an actual ranged weapon in hand.
		if (rangedAnimations.contains(anim) && rules.rangedRestoreEnabled())
		{
			if (!attackingNow())
			{
				return;
			}
			int weapon = equippedWeaponId();
			ContentPack.Decay decay = weapon > 0 ? decayByName.get(itemName(weapon)) : null;
			if (decay != null)
			{
				handleAttackRestore(setGainMinus("rangedGainMinus", beadRanged(nextDecayGain(weapon, decay))), "ranged", decay.neverOverload);
				return;
			}
			Integer gain = rangedRestoreAmount(weapon);
			if (gain != null)
			{
				handleRangedRestore(gain);
				return;
			}
			// not a listed ranged weapon: fall through, the animation may mean something else
		}

		// a self-targeted PSI spell (e.g. Charge, which hits no NPC) - charge on its own animation
		if (pendingCastFamily != null && selfCastAnimations.contains(anim)
			&& System.currentTimeMillis() - pendingCastMs < PENDING_CAST_WINDOW_MS)
		{
			chargePendingCast();
			return;
		}

		// a manually clicked target spell has now actually cast (its animation fired) -> spend PKP here
		if (pendingCastFamily != null && inCombat()
			&& System.currentTimeMillis() - pendingCastMs < PENDING_CAST_WINDOW_MS)
		{
			// Only a real spell-cast animation should charge. If the user has listed cast anim IDs,
			// require a match so block/defend/etc. animations (e.g. 424, 4117, 1156) that play between
			// targeting and the cast don't falsely spend PKP. With no list, fall back to the legacy
			// "any animation while engaged" behaviour.
			if (castAnimationsFor(pendingCastFamily).isEmpty()
				|| castAnimationsFor(pendingCastFamily).contains(anim))
			{
				chargePendingCast();
			}
			// Otherwise it's not a recognised cast animation: ignore it and keep the pending intent so
			// the spell still charges when its real cast animation fires (within the window).
			return;
		}
		// stale intent (walked off / cancelled): drop it once the window passes
		if (pendingCastFamily != null
			&& System.currentTimeMillis() - pendingCastMs >= PENDING_CAST_WINDOW_MS)
		{
			pendingCastFamily = null;
			pendingCastSpell = null;
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged event)
	{
		if (event.getSkill() == null)
		{
			return;
		}
		Skill skill = event.getSkill();
		if (skill == Skill.HITPOINTS)
		{
			int hp = event.getBoostedLevel();
			if (hp <= 0 && lastBoostedHp > 0)
			{
				brutusOnDeath();
				thrallKind = null;
			}
			// back to 10 or more after dying: respawned. The ring stops, and the clown routine starts.
			else if (hp >= RESPAWN_HP && lastBoostedHp < RESPAWN_HP)
			{
				demonicBrutus.cancel();
				clownRespawn.respawned();
			}
			lastBoostedHp = hp;
		}
		int level = event.getLevel();
		if (skill == Skill.RANGED)
		{
			cannonReminder(event.getXp(), level, lastRealLevel.get(skill));
		}
		Integer prev = lastRealLevel.put(skill, level);
		// only fire on a genuine level increase, and never on the initial login population
		if (prev == null || level <= prev || level <= 1)
		{
			return;
		}
		noteLevelUp(skill.getName(), level, skillColor(skill));
	}

	/**
	 * Hitpoints just hit 0. Beside Brutus, with no Cowbell amulet worn or carried, Brutus turns into a
	 * ring of Demonic Brutuses around the spot. Client thread (StatChanged).
	 */
	private void brutusOnDeath()
	{
		Player me = client.getLocalPlayer();
		if (me == null || me.getWorldLocation() == null || carriesCowbell())
		{
			return;
		}
		boolean near = false;
		for (NPC npc : client.getNpcs())
		{
			if (DemonicBrutus.isBrutus(npc) && npc.getWorldLocation() != null
				&& npc.getWorldLocation().distanceTo(me.getWorldLocation()) <= BRUTUS_RANGE_TILES)
			{
				near = true;
				break;
			}
		}
		if (near)
		{
			demonicBrutus.trigger(me.getLocalLocation(), client.getTopLevelWorldView().getPlane());
			clownRespawn.arm();
		}
	}

	/**
	 * The Dwarf Multicannon reminder, while the window is still open (Ranged under its limit, for a
	 * god whose rules have the window): the first Ranged xp ever gained, then every Ranged level
	 * gained below the limit. Client thread (StatChanged).
	 */
	private void cannonReminder(int xp, int level, Integer prevLevel)
	{
		int before = lastRangedXp;
		lastRangedXp = xp;
		// the first reading after login only sets the baseline
		if (before < 0 || !oath.isSworn() || !rules.enforceCannonLevel()
			|| !rules.cannonWindowFor(oath.getFaction()) || level >= rules.cannonMaxRangedLevel(oath.getFaction()))
		{
			return;
		}
		boolean firstXp = xp > before
			&& !Boolean.TRUE.equals(configManager.getConfiguration(Oath.GROUP, KEY_CANNON_FIRST, Boolean.class));
		boolean levelUp = prevLevel != null && level > prevLevel;
		if (!firstXp && !levelUp)
		{
			return;
		}
		if (firstXp)
		{
			configManager.setConfiguration(Oath.GROUP, KEY_CANNON_FIRST, true);
		}
		combatNotice.remind(Txt.t("q1r")
			+ rules.cannonMaxRangedLevel(oath.getFaction()) + Txt.t("q1s"), KEY_CANNON_OFF);
	}

	/** Hitpoints at or above this after a death mean the player has respawned. */
	private static final int RESPAWN_HP = 10;

	/** How close Brutus has to be, in tiles, when the player dies. */
	private static final int BRUTUS_RANGE_TILES = 15;

	/** A Cowbell amulet in the inventory or the neck slot. */
	private boolean carriesCowbell()
	{
		for (InventoryID where : new InventoryID[]{InventoryID.INVENTORY, InventoryID.EQUIPMENT})
		{
			ItemContainer c = client.getItemContainer(where);
			if (c == null)
			{
				continue;
			}
			for (Item item : c.getItems())
			{
				if (item != null && isCowbell(item.getId()))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Keeps the combat level the oath limits read, warns on reaching combat 85, 86 and 87 while
	 * sworn, and rebuilds the side panel when the denounce lock switches on or off. Client thread.
	 */
	private void trackCombatLevel()
	{
		Player me = client.getLocalPlayer();
		if (me == null || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		int level = me.getCombatLevel();
		if (level <= 0 || level == lastCombatLevel)
		{
			return;
		}
		int before = lastCombatLevel;
		lastCombatLevel = level;
		combatGate.setCombatLevel(level);
		// a real level-up (not the first reading after login) onto 85, 86 or 87
		if (before > 0 && level > before && level >= CombatGate.WARN_FROM && level < CombatGate.LOCK_COMBAT
			&& oath.isSworn())
		{
			combatNotice.warn(CombatGate.warning(level));
		}
		renewalNotice(before, level);
		boolean lockedNow = level >= CombatGate.LOCK_COMBAT;
		boolean renewNow = level >= CombatGate.RENEW_COMBAT;
		if (panel != null && (before <= 0 || lockedNow != (before >= CombatGate.LOCK_COMBAT)
			|| renewNow != (before >= CombatGate.RENEW_COMBAT)))
		{
			SwingUtilities.invokeLater(panel::rebuild);
		}
	}

	/**
	 * Reaching Combat Level 99 (or first logging in at 99+ with the notice never seen): a notice like
	 * the cannon one, saying the oath can now be renewed from the side panel.
	 */
	private void renewalNotice(int before, int level)
	{
		if (level < CombatGate.RENEW_COMBAT || !combatGate.canRenewFromPanel())
		{
			return;
		}
		boolean reached = before > 0 && before < CombatGate.RENEW_COMBAT;
		boolean neverSeen = !Boolean.TRUE.equals(configManager.getConfiguration(Oath.GROUP, KEY_RENEW_SEEN, Boolean.class));
		if (!reached && !(before <= 0 && neverSeen))
		{
			return;
		}
		configManager.setConfiguration(Oath.GROUP, KEY_RENEW_SEEN, true);
		combatNotice.remind("Combat Level " + CombatGate.RENEW_COMBAT + Txt.t("q1t") + oath.getFaction().getDisplayName()
			+ Txt.t("q1u"), KEY_RENEW_OFF);
	}

	/** Queues a level-up card (themed to the skill); cards display one at a time from the top-right. */
	void noteLevelUp(String skillName, int level, Color color)
	{
		levelCards.add(new LevelCard(skillName, level, color));
		if (levelCards.size() > 12)
		{
			levelCards.remove(0);
		}
	}

	List<LevelCard> getLevelCards()
	{
		return levelCards;
	}

	/** Themed colour for each skill's level-up card. */
	Color skillColor(Skill skill)
	{
		switch (skill)
		{
			case ATTACK:       return new Color(0xE0322E);
			case STRENGTH:     return new Color(0x3FAA4D);
			case DEFENCE:      return new Color(0x4A78C0);
			case RANGED:       return new Color(0x6FA825);
			case PRAYER:       return new Color(0xE8C44A);
			case MAGIC:        return new Color(0x46C8FF);
			case RUNECRAFT:    return new Color(0xD9C24A);
			case CONSTRUCTION: return new Color(0xB08D57);
			case HITPOINTS:    return new Color(0xE05656);
			case AGILITY:      return new Color(0x4A9BE0);
			case HERBLORE:     return new Color(0x4CA64C);
			case THIEVING:     return new Color(0x9A5CB4);
			case CRAFTING:     return new Color(0x9A6B3F);
			case FLETCHING:    return new Color(0x3FA08A);
			case SLAYER:       return new Color(0x7A4FA0);
			case HUNTER:       return new Color(0x8F7A3F);
			case MINING:       return new Color(0x6E7A8A);
			case SMITHING:     return new Color(0x9A9A9A);
			case FISHING:      return new Color(0x5FB6C8);
			case COOKING:      return new Color(0xC85A8A);
			case FIREMAKING:   return new Color(0xE8853A);
			case WOODCUTTING:  return new Color(0x6B8E23);
			case FARMING:      return new Color(0x5AAE5A);
			default:           return Color.WHITE;
		}
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		Hitsplat h = event.getHitsplat();
		if (h == null)
		{
			return;
		}

		// any hitsplat involving the local player - dealt by you OR landing on you - means you are still in
		// combat, even if you are not fighting back (so the out-of-combat timers do not start prematurely)
		Player local = client.getLocalPlayer();
		if (h.isMine() || (local != null && event.getActor() == local))
		{
			long now = System.currentTimeMillis();
			lastCombatMs = now;
			inCombatUntilMs = now + COMBAT_GRACE_MS;
		}

		// a worn Shaman mask: taking damage has a chance to restore PKP, toward the maximum only (like a
		// block: it never overloads you)
		if (local != null && event.getActor() == local && h.getAmount() > 0
			&& h.getHitsplatType() != HitsplatID.HEAL && rules.isActive() && oath.isSworn())
		{
			int hitChance = setActionChance("hitRestore");
			if (hitChance > 0 && stateSaveRng.nextInt(100) < hitChance && pkp < effectiveMax() && !isPkpFrozen())
			{
				double before = pkp;
				addPkp(Math.min(moonScale(setActionAmount("hitRestore")), effectiveMax() - pkp));
				notePkpChange(pkp - before, null);
			}
		}

		// in the Blood Moon's chamber, damage you take also takes that much PKP (down to empty, never
		// into depletion)
		if (local != null && event.getActor() == local && moon == MoonsOfPeril.Moon.BLOOD
			&& h.getAmount() > 0 && h.getHitsplatType() != HitsplatID.HEAL
			&& pkp > 0 && !isPkpFrozen())
		{
			double before = pkp;
			setPkp(Math.max(0, pkp - h.getAmount()), true, false);
			notePkpChange(pkp - before, null);
		}
	}

	/**
	 * Which animation IDs count as "this spell actually cast". Curses animate differently from damage
	 * spells, so they get their own list; an empty curse list falls back to the damage-spell one.
	 */
	private Set<Integer> castAnimationsFor(PsiAction fam)
	{
		if (fam == PsiAction.CURSE && !curseCastAnimations.isEmpty())
		{
			return curseCastAnimations;
		}
		return targetCastAnimations;
	}

	/** Spends PKP for the pending manual/self cast and fires the cast card. */
	private void chargePendingCast()
	{
		PsiAction fam = pendingCastFamily;
		String spell = pendingCastSpell;
		pendingCastFamily = null;
		pendingCastSpell = null;
		long now = System.currentTimeMillis();
		lastManualCastMs = now;
		if (spell != null)
		{
		}
		lastSprite.put(fam, pendingCastSprite);
		noteCast(fam, spell, pendingCastSprite);
		// every cast shows the Magic icon
		castSrc = PopupSrc.MAGIC;
		double before = pkp;
		int cost = costForSpell(spell);
		// the Elemental tiara: an elemental spell of a different element from the last cast is free,
		// but never two free casts in a row; elemental spells also get its depletion buffer
		String element = elementOf(spell);
		boolean swapFree = false;
		if (element != null && hasAny(elementSwapNames, false))
		{
			swapFree = lastCastElement != null && !element.equals(lastCastElement) && !lastCastSwapFree;
			castBufferExtra = elementSwapBuffer;
		}
		lastCastElement = element;
		lastCastSwapFree = swapFree;
		if (swapFree)
		{
			freeCastRolled = true;
			cost = 0;
		}
		else
		{
			cost = carriedChanceDiscount(spell, cost);
		}
		// Beads of the dead with a ghost thrall out: spells cost less
		if (cost > 0 && "magic".equals(beadThrall()))
		{
			cost = (int) Math.round(cost * beadMagicPercent / 100.0);
		}
		// Zaros's Empty Lord's Will: Ancient Magicks cost 25% less
		if (cost > 0 && bonds.active(Faction.ZAROS, 2) && spell != null)
		{
			Set<String> groups = spellGroupsBySpell.get(lc(spell));
			if (groups != null && groups.contains("ancient"))
			{
				cost = (int) Math.round(cost * 0.75);
			}
		}
		// Guthix's Equal Arms: frozen for the 2 attacks after a magic, ranged and melee attack in a row
		if (equalArms("magic"))
		{
			cost = 0;
		}
		// a set (Demon feet + a demonbane weapon) may cancel the cast's PKP change entirely
		int noChange = cost != 0 ? setActionChance("noPkpChange") : 0;
		if (noChange > 0 && stateSaveRng.nextInt(100) < noChange)
		{
			cost = 0;
		}
		applyCast(withPoison(cost), spell);
		castBufferExtra = 0;
		noteThrallCast(spell);
		notePkpChange(pkp - before, castSrc);
		lastCombatMs = now;
	}

	/**
	 * A block animation played. Gods with a block restore gain it, up to the maximum: blocking never
	 * overcharges, never causes an overload or depletion, and does not count as an attack.
	 */
	private void handleBlockRestore()
	{
		handleBlockRestore(equippedShieldId());
	}

	/**
	 * The block PKP with this off-hand item, first rule that matches: an empty shield slot or a two-handed weapon earns nothing; a penalty item (books, the
	 * Antler guard) LOSES its amount; a no-block item (god d'hide shields, defenders) earns nothing; a
	 * shield with its own codex amount earns that under EVERY god; anything else earns the god's
	 * usual amount (0 for gods that do not reward blocking). Negative = PKP lost.
	 */
	private int blockGain(int shieldId)
	{
		// nothing in the shield slot, or a two-handed weapon in hand: a block earns nothing
		if (shieldId <= 0 || twoHandedEquipped() || isShieldPkpOff(shieldId))
		{
			return 0;
		}
		int amount = blockAmountForItem(shieldId);
		// a god with a block swing (Guthix): each block also gains or loses that much on a coin flip
		int swing = isNoBlockPkpItem(shieldId) ? 0 : rules.blockSwing();
		if (swing > 0)
		{
			amount += stateSaveRng.nextBoolean() ? swing : -swing;
		}
		// worn block bonus (Runner hat) adds to a block that earns PKP, never to one that costs it
		return amount > 0 ? amount + wornBlockBonus : amount;
	}

	private static final String TOGGLE_SHIELD_PKP = "Toggle PKP";
	private static final String SHIELD_PKP_OFF_KEY = "shieldPkpOff";

	/** Shields (canonical item ids) the player has switched to earn and cost nothing on a block. */
	private final Set<Integer> shieldPkpOff = ConcurrentHashMap.newKeySet();

	/** Has the player switched this shield's block PKP off? */
	private boolean isShieldPkpOff(int itemId)
	{
		return itemId > 0 && shieldPkpOff.contains(itemManager.canonicalize(itemId));
	}

	/** Switches a shield's block PKP off or back on, saves it, and says which in the chatbox. */
	private void toggleShieldPkp(int itemId)
	{
		int id = itemManager.canonicalize(itemId);
		boolean off = !shieldPkpOff.remove(id);
		if (off)
		{
			shieldPkpOff.add(id);
		}
		configManager.setConfiguration(BattleMageConfig.GROUP, SHIELD_PKP_OFF_KEY,
			shieldPkpOff.stream().map(String::valueOf).collect(Collectors.joining(",")));
		ItemComposition comp = itemManager.getItemComposition(id);
		String name = comp == null ? "Shield" : comp.getName();
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
			Txt.t("q1v") + name + " blocks "
				+ (off ? Txt.t("q1w") : Txt.t("q1x")), null);
	}

	/** Reads the switched-off shields back from the config. */
	private void loadShieldPkpOff()
	{
		shieldPkpOff.clear();
		String raw = configManager.getConfiguration(BattleMageConfig.GROUP, SHIELD_PKP_OFF_KEY);
		if (raw == null)
		{
			return;
		}
		for (String part : raw.split(","))
		{
			try
			{
				shieldPkpOff.add(Integer.parseInt(part.trim()));
			}
			catch (NumberFormatException ignored)
			{
				// a hand-edited or damaged entry is skipped rather than losing the rest
			}
		}
	}

	private Integer blockPenaltyAmount(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Integer byId = blockPenaltyIds.get(itemId);
		return byId != null ? byId : blockPenaltyNames.get(itemName(itemId));
	}

	/** True when the weapon really worn is two-handed (by its item stats). */
	private boolean twoHandedEquipped()
	{
		int weapon = equippedWeaponId();
		if (weapon <= 0)
		{
			return false;
		}
		ItemStats stats = itemManager.getItemStats(weapon);
		ItemEquipmentStats eq = stats == null ? null : stats.getEquipment();
		return eq != null && eq.isTwoHanded();
	}

	/** An item the codex names here, in the shield slot, earns nothing from a block. */
	private boolean isNoBlockPkpItem(int itemId)
	{
		return itemId > 0 && (noBlockPkpIds.contains(itemId) || noBlockPkpNames.contains(itemName(itemId)));
	}

	private Integer shieldBlockAmount(int shieldId)
	{
		if (shieldId <= 0)
		{
			return null;
		}
		Integer byId = shieldPkpIds.get(shieldId);
		return byId != null ? byId : shieldPkpNames.get(itemName(shieldId));
	}

	private int equippedShieldId()
	{
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return -1;
		}
		Item shield = eq.getItem(SHIELD_SLOT);
		return (shield != null && shield.getId() > 0) ? shield.getId() : -1;
	}

	/**
	 * Blocking only ever fills toward the maximum: it never overcharges, never sets OVERLOAD and never
	 * escalates one to CRITICAL OVERLOAD (that is handleAttackRestore's job, and blocks never reach it).
	 * At or above the maximum a block simply earns nothing. A penalty item's block costs PKP instead,
	 * but only down to zero: blocking never causes depletion either.
	 */
	private void handleBlockRestore(int shieldId)
	{
		int gain = blockGain(shieldId);
		if (gain > 0)
		{
			gain = (int) Math.round(gain * gainMultiplier());
		}
		if (gain == 0 || !rules.isActive())
		{
			return;
		}
		// a worn item (the Steel ring) may double what this block gives or takes
		int dbl = setActionChance("doubleBlock");
		if (dbl > 0 && stateSaveRng.nextInt(100) < dbl)
		{
			gain *= 2;
		}
		// a worn item (the Bearhead) scales every block, gain or loss, by its percent
		if (setActionChance("blockPercent") > 0)
		{
			gain = (int) Math.round(gain * setActionAmount("blockPercent") / 100.0);
		}
		gain = (int) Math.round(moonScale(gain));
		lastCombatMs = System.currentTimeMillis();
		double before = pkp;
		if (gain < 0)
		{
			// a penalty drains only down to zero: blocking never causes depletion
			if (pkp > 0)
			{
				addPkp(-Math.min(-gain, pkp));
			}
		}
		else if (pkp < effectiveMax())
		{
			addPkp(Math.min(gain, effectiveMax() - pkp));
		}
		notePkpChange(pkp - before, PopupSrc.BLOCK);
	}

	/**
	 * True when the swing now playing is an attack: the player's last NPC click was Attack, or they are
	 * fighting back against something attacking them (auto-retaliate) - their target is a combatant
	 * whose own target is them. Pickpocketing and other non-attack clicks are neither.
	 */
	private boolean attackingNow()
	{
		if (attackMode)
		{
			return true;
		}
		Player local = client.getLocalPlayer();
		Actor target = local == null ? null : local.getInteracting();
		return target != null && target.getCombatLevel() > 0 && target.getInteracting() == local;
	}

	private void handleMeleeRestore()
	{
		int gain = restoreForEquippedWeapon();
		// a gamble weapon (Ham joint): each hit wins or loses its amount on a coin flip
		int weapon = equippedWeaponId();
		Integer gamble = weapon > 0 ? hitGambleByName.get(itemName(weapon)) : null;
		if (gamble != null)
		{
			gain = stateSaveRng.nextBoolean() ? gamble : -gamble;
		}
		// worn melee bonus adds to (or, negative like the Fighter torso's, takes from) a hit that earns
		// PKP, never one that costs it, and never turns a gain into a loss
		if (gain > 0)
		{
			gain = Math.max(0, gain + wornMeleeBonus);
		}
		// a set (Void melee with the Void knight mace) may double a hit's gain
		int dbl = gain > 0 ? setActionChance("doubleMeleeGain") : 0;
		if (dbl > 0 && stateSaveRng.nextInt(100) < dbl)
		{
			gain *= 2;
		}
		// a set (Void melee with the Void knight mace): every hit is a coin flip, its PKP gain or
		// loss doubled or halved
		if (gain != 0 && setActionChance("doubleOrHalfMelee") > 0)
		{
			gain = stateSaveRng.nextBoolean() ? gain * 2 : (int) Math.round(gain / 2.0);
		}
		// Beads of the dead with a zombie thrall out: melee hits earn less
		if (gain > 0 && "melee".equals(beadThrall()))
		{
			gain = (int) Math.round(gain * beadMeleePercent / 100.0);
		}
		// a set (rock-shell) may take PKP off a hit's gain
		gain = setGainMinus("meleeGainMinus", gain);
		handleAttackRestore(gain, "melee");
	}

	private void handleRangedRestore(int gain)
	{
		// a set (spined) may take PKP off a shot's gain
		handleAttackRestore(setGainMinus("rangedGainMinus", beadRanged(gain)), "ranged");
	}

	/** Beads of the dead with a skeleton thrall out: ranged hits earn less. */
	private int beadRanged(int gain)
	{
		return gain > 0 && "ranged".equals(beadThrall()) ? (int) Math.round(gain * beadRangedPercent / 100.0) : gain;
	}

	/**
	 * The next throw in a decaying chain: the full amount after a pause, then each throw earns the
	 * set fraction of the one before (50, 25, 12, 6, 3, 1, 0...). A gap longer than the reset, or a
	 * different weapon, starts the chain over.
	 */
	private int nextDecayGain(int weapon, ContentPack.Decay decay)
	{
		long now = System.currentTimeMillis();
		boolean chained = weapon == decayWeaponId && now - decayLastMs <= decay.resetSeconds * 1000L;
		double gain = chained ? decayLastGain * decay.factor : decay.first;
		decayWeaponId = weapon;
		decayLastGain = gain;
		decayLastMs = now;
		return (int) Math.floor(gain);
	}

	/**
	 * A PKP-restoring attack landed (melee swing or ranged shot). Both routes share the overload check,
	 * the overcharge burn, the armed-freeze trigger and the immunity countdown, so a ranged build hits
	 * exactly the same rules as a melee one.
	 */
	private void handleAttackRestore(int gain, String kind)
	{
		handleAttackRestore(gain, kind, false);
	}

	/** @param neverOverload this gain fills the bar to the top at most and cannot overload */
	private void handleAttackRestore(int gain, String kind, boolean neverOverload)
	{
		// alcohol and drinks scale what an attack earns (a negative per-weapon amount is a cost, not a gain)
		if (gain > 0)
		{
			gain = (int) Math.round(gain * gainMultiplier());
		}
		// the Eclipse Moon shrinks gains and losses
		gain = (int) Math.round(moonScale(gain));
		// a worn chance item (Bracelet of slaughter) may stop this gain landing at all; for a ranged
		// hit, a set's no-gain chance (the ranger kit) adds to it in the same roll
		int noGain = gain > 0 ? wornNoGainChance + ("ranged".equals(kind) ? setActionChance("noRangedGain")
			: "melee".equals(kind) ? setActionChance("noMeleeGain") : 0) : 0;
		if (noGain > 0 && stateSaveRng.nextInt(100) < Math.min(100, noGain))
		{
			gain = 0;
		}
		// a set (the full ranger kit) may cancel a ranged hit's PKP change entirely, gain or cost
		int noPkp = gain != 0 && "ranged".equals(kind) ? setActionChance("noRangedPkp") : 0;
		if (noPkp > 0 && stateSaveRng.nextInt(100) < noPkp)
		{
			gain = 0;
		}
		// a set (Demon feet + a demonbane weapon) may cancel any attack's PKP change, gain or cost
		int noChange = gain != 0 ? setActionChance("noPkpChange") : 0;
		if (noChange > 0 && stateSaveRng.nextInt(100) < noChange)
		{
			gain = 0;
		}
		// Zaros's Empty Lord's Will: a ranged hit may gain nothing
		if (gain > 0 && "ranged".equals(kind) && bonds.active(Faction.ZAROS, 2) && stateSaveRng.nextInt(100) < 25)
		{
			gain = 0;
			bondFx(BondFx.EMPTY_LORDS_WILL);
		}
		// Guthix's Equal Arms: frozen for the 2 attacks after a magic, ranged and melee attack in a row
		if (equalArms(kind))
		{
			gain = 0;
		}
		// a melee or ranged attack breaks Zaros's run of casts
		accordStreak = 0;
		// another restoring attack while still overloaded, before resolving by casting (the resolution condition)
		// any restoring attack while overloaded escalates - one the player clicked, or one auto-retaliate
		// threw for them
		if (rules.illegalRepeatActions() && attackingNow() && isOverloaded() && !neverOverload)
		{
			fireCriticalOverload(kind + Txt.t("q1y"));
		}
		double beforeAttack = pkp;
		// an armed freeze starts here, before any PKP moves, so this attack's gain is the one it cancels
		startPendingFreeze();
		// ...and then this attack either renews a sustained freeze or breaks it. A ranged shot always
		// breaks one, because it cannot have come from the staff holding the freeze up.
		noteSustainAction(false, null, equippedWeaponId());

		// overload if already at/above max, or if the gain is more than twice the PKP you were missing
		// Only a gain can overload. A ranged weapon with a NEGATIVE per-weapon amount costs PKP to
		// fire, and firing one at a full bar must drain it, not punish you for filling what you just
		// spent - without this guard `atMax` is true on the way down and the attack overloads instead.
		// The depletion side needs no guard: addPkp already latches DEPLETED when the pool goes under.
		boolean atMax = gain > 0 && pkp >= effectiveMax();
		// A worn PKP buffer counts as PKP you are still missing for this check. Like the depletion
		// side it only widens the "twice" rule: a gain onto an already full bar still overloads.
		boolean bigGain = rules.bigMoveTriggers()
			&& gain > 2 * (Math.max(0, effectiveMax() - pkp) + wornBufferOverload + setBufferOverload);
		boolean nowOverloaded = !isPkpFrozen() && !overloadImmune() && (atMax || bigGain);
		// the buffer was what kept this gain from overloading: say so
		if (!nowOverloaded && !neverOverload && wornBufferOverload + setBufferOverload > 0 && !isPkpFrozen() && !overloadImmune()
			&& !overloadActive && rules.bigMoveTriggers() && gain > 2 * Math.max(0, effectiveMax() - pkp))
		{
			noteAverted(AVERTED_OVERLOAD, attackSrc(kind));
		}
		if (neverOverload)
		{
			nowOverloaded = false;
		}
		// a worn save item may catch a fresh overload: the gain fills the bar to the top and stops
		if (nowOverloaded && !overloadActive && rollStateSave(SAVE_OVERLOAD))
		{
			nowOverloaded = false;
			noteAverted(AVERTED_OVERLOAD, attackSrc(kind));
		}
		// Zamorak's Bloodlust: a fresh overload has a 25% chance not to happen
		if (nowOverloaded && !overloadActive && bonds.active(Faction.ZAMORAK, 1) && stateSaveRng.nextInt(100) < 25)
		{
			nowOverloaded = false;
			noteAverted(PREVENTED_OVERLOAD, PopupSrc.god(Faction.ZAMORAK));
			bondSay(Txt.t("q1z"));
			bondFx(BondFx.BLOODLUST);
		}
		// a worn Cowbell amulet with PKP in its empty-side store Exhumes it to stop the overload
		if (nowOverloaded && !overloadActive && cowbellAutoSave(1))
		{
			nowOverloaded = false;
		}
		double spill = gain > 0 && !isPkpFrozen() ? pkp + gain - effectiveMax() : 0;
		if (nowOverloaded)
		{
			overloadActive = true;
		}
		addPkp(gain);
		if (gain > 0 && !isPkpFrozen())
		{
			noteSpill(spill > 0 && !nowOverloaded, 1, spill);
		}
		// Entering the overloaded state voids any overcharge: the pool snaps straight back down to its
		// normal max. Overcharge is otherwise permanent, so overloading is the one thing that burns it.
		if (nowOverloaded)
		{
			setPkp(effectiveMax(), false);
		}
		notePkpChange(pkp - beforeAttack, attackSrc(kind));
		consumeImmunityAttacks();
		lastCombatMs = System.currentTimeMillis();
	}

	/**
	 * Enter (or restart) CRITICAL OVERLOAD: a restoring attack landed while already overloaded.
	 *
	 * <p>Runs for 10 ticks and is restarted in full by every further restoring attack, so a player
	 * who keeps swinging never leaves it. While it is up the overload AND depletion punishments both
	 * apply and teleport options are stripped, leaving the exempt item as the only way out.
	 */
	private void fireCriticalOverload(String reason)
	{
		// a worn set that rules it out (Guthan's, Torag's): it never starts
		if (setNoCritical)
		{
			return;
		}
		// a worn critical-save item (Ring of life) cancels it as it starts, then rests
		if (criticalOverloadSaved())
		{
			return;
		}
		long now = System.currentTimeMillis();
		criticalUntilMs = now + CRITICAL_OVERLOAD_MS;
		lastCombatMs = now;
		inCombatUntilMs = Math.max(inCombatUntilMs, now + COMBAT_GRACE_MS);
	}

	/**
	 * Uses a worn critical-save item if one is ready: CRITICAL OVERLOAD does not start, the item
	 * goes on its cooldown, and the chatbox says so. Client thread only.
	 */
	private boolean criticalOverloadSaved()
	{
		boolean saved = criticalOverloadSavedQuiet();
		if (saved)
		{
			noteAverted(AVERTED_CRITICAL, PopupSrc.item(criticalSaveItemId));
		}
		return saved;
	}

	/** The worn item that last spared you Critical Overload, for its popup's picture. */
	private int criticalSaveItemId = -1;

	private boolean criticalOverloadSavedQuiet()
	{
		if ((criticalSaveByName.isEmpty() && wornSaves.isEmpty()) || criticalUntilMs > System.currentTimeMillis())
		{
			return false;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return false;
		}
		long now = System.currentTimeMillis();
		for (Item item : eq.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			String name = itemName(item.getId());
			Integer cooldown = criticalSaveByName.get(name);
			if (cooldown == null || now < criticalSaveReadyAt.getOrDefault(name, 0L))
			{
				continue;
			}
			criticalSaveReadyAt.put(name, now + cooldown * 1000L);
			criticalSaveItemId = item.getId();
			announceCriticalSave(item.getId());
			return true;
		}
		// then any worn chance to be saved from it (Tyrannical ring)
		if (rollStateSave(SAVE_CRITICAL))
		{
			int savedBy = -1;
			for (Item item : eq.getItems())
			{
				int[] sv = item == null || item.getId() <= 0 ? null : stateSaveByName.get(itemName(item.getId()));
				if (sv != null && (sv[2] & SAVE_CRITICAL) != 0)
				{
					savedBy = item.getId();
					break;
				}
			}
			if (savedBy > 0)
			{
				announceCriticalSave(savedBy);
			}
			return true;
		}
		return false;
	}

	/** One chat line naming the item that cancelled CRITICAL OVERLOAD. */
	private void announceCriticalSave(int itemId)
	{
		ItemComposition comp = itemManager.getItemComposition(itemId);
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
			Txt.t("q20") + (comp == null ? "ring" : comp.getName())
				+ Txt.t("q21"), null);
	}

	/** Raise the ILLEGAL BEHAVIOR warning and keep it pinned while in combat. */
	private void fireIllegal(String reason)
	{
		illegalActive = true;
		lastCombatMs = System.currentTimeMillis();
	}

	/** True for an item worn in the weapon slot (by its item stats); used only for the tooltip. */
	private boolean isMeleeWieldable(int itemId)
	{
		ItemStats stats = itemManager.getItemStats(itemId);
		ItemEquipmentStats eq = stats == null ? null : stats.getEquipment();
		return stats != null && stats.isEquipable() && eq != null && eq.getSlot() == WEAPON_SLOT;
	}

	/** True for an item worn in the shield slot (by its item stats); used only for the tooltip. */
	private boolean isShieldSlotItem(int itemId)
	{
		ItemStats stats = itemManager.getItemStats(itemId);
		ItemEquipmentStats eq = stats == null ? null : stats.getEquipment();
		return stats != null && stats.isEquipable() && eq != null && eq.getSlot() == SHIELD_SLOT;
	}

	/** Block PKP this off-hand item would give, by the same rules as blockGain. Negative = lost. */
	private int blockAmountForItem(int itemId)
	{
		if (isNoBlockPkpItem(itemId))
		{
			return 0;
		}
		// The god's own block amount (+15 Saradomin, -15 Zamorak, 0 Guthix and Zaros) is the base, and
		// a shield's own amount adds to it: a +10 book blocks for +25 under Saradomin and -5 under
		// Zamorak, a -10 defender for +5 and -25. Toggling a shield's PKP off stops the whole sum.
		int base = rules.blockRestore();
		Integer penalty = blockPenaltyAmount(itemId);
		if (penalty != null)
		{
			return base - Math.abs(penalty);
		}
		Integer own = shieldBlockAmount(itemId);
		return own != null ? base + own : base;
	}

	/** The sworn god's name for tooltips, e.g. "Saradomin". */
	private String godName()
	{
		Faction f = oath.getFaction();
		return f == null ? "your god" : f.getDisplayName();
	}

	private int restoreForEquippedWeapon()
	{
		int wId = equippedWeaponId();
		if (wId > 0)
		{
			Integer amount = weaponAdvAmount(wId);
			if (amount != null)
			{
				return amount;
			}
		}
		return rules.meleeRestore();
	}

	private boolean isRangedEquipped()
	{
		return isRangedWeapon(equippedWeaponId());
	}

	/** A weapon counts as ranged if it is in the allowed list or has its own ranged PKP amount. */
	private boolean isRangedWeapon(int itemId)
	{
		if (itemId <= 0)
		{
			return false;
		}
		String name = itemName(itemId);
		return rangedIds.contains(itemId) || rangedNames.contains(name)
			|| rangedAdvIds.containsKey(itemId) || rangedAdvNames.containsKey(name);
	}

	/**
	 * PKP a ranged hit with this weapon restores, or null if it is not a ranged weapon at all. A weapon
	 * with its own listed amount uses that; any other allowed ranged weapon uses the base ranged restore.
	 */
	private Integer rangedRestoreAmount(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		String name = itemName(itemId);
		Integer amount = rangedAdvIds.get(itemId);
		if (amount == null)
		{
			amount = rangedAdvNames.get(name);
		}
		if (amount != null)
		{
			return amount;
		}
		return (rangedIds.contains(itemId) || rangedNames.contains(name)) ? rules.rangedRestore() : null;
	}

	// ============================================================ per-tick upkeep

	/** Every client tick, so the Soul aura glides with the character rather than stepping per tile. */
	@Subscribe
	public void onClientTick(ClientTick event)
	{
		soulAura.update();
		demonicBrutus.update();
		clownRespawn.update();
		cowbellRing.update();
		deathSignposts.update();
		randomPkpSwings();
		baldLook();
		godBondsTick();
		noteStateAlerts();
	}

	// ============================================================ god bonds

	private void bondSay(String text)
	{
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q1l") + text, null);
	}

	/** Every client tick: who's bonded, and each god's bonus that runs on its own. Client thread. */
	private void godBondsTick()
	{
		final long now = System.currentTimeMillis();
		// bonds apply alone too (your own god's Bond); only an unsworn player has none
		if (!oath.isSworn())
		{
			bonds = GodBonds.Snapshot.EMPTY;
			noteBondTiers(bonds);
			mateStatesSeen.clear();
			return;
		}
		final long myId = partySync.myMemberId();
		final GodBonds.Snapshot snap = GodBonds.compute(client, partySync, oath.getFaction(), myId);
		bonds = snap;
		noteBondTiers(snap);

		// someone in the group (within range) just Depleted or Overloaded
		for (Map.Entry<Long, Integer> e : snap.states.entrySet())
		{
			final Integer before = mateStatesSeen.put(e.getKey(), e.getValue());
			if (before == null)
			{
				continue;
			}
			final int st = e.getValue();
			if ((st & BattleMagePartyUpdate.DEPLETED) != 0 && (before & BattleMagePartyUpdate.DEPLETED) == 0
				&& snap.active(Faction.SARADOMIN, 2))
			{
				sanctuary(now);
			}
			// Chain Fury always reaches a follower of Zamorak; anyone else only within CHAIN_FURY_REACH
			// tiles of the teammate who overloaded
			if ((st & BattleMagePartyUpdate.OVERLOADED) != 0 && (before & BattleMagePartyUpdate.OVERLOADED) == 0
				&& snap.active(Faction.ZAMORAK, 2)
				&& (oath.getFaction() == Faction.ZAMORAK || withinOf(snap, e.getKey(), CHAIN_FURY_REACH)))
			{
				chainFury(now);
			}
		}
		mateStatesSeen.keySet().retainAll(snap.states.keySet());

		// Guthix's Equilibrium: every 6 seconds PKP drifts 15% toward the middle, 25% with two Guthix
		// followers, or 33% with three (see equilibriumSources)
		if (snap.active(Faction.GUTHIX, 1) && now >= equilibriumNextMs)
		{
			equilibriumNextMs = now + 6000L;
			final int sources = equilibriumSources(snap);
			if (!isPkpFrozen() && sources > 0)
			{
				final double mid = effectiveMax() * 0.5;
				final double step = effectiveMax() * (sources >= 3 ? 0.33 : sources == 2 ? 0.25 : 0.15);
				final double to = pkp < mid ? Math.min(mid, pkp + step) : Math.max(mid, pkp - step);
				if (to != pkp)
				{
					final double before = pkp;
					setPkp(to, false, false);
					notePkpChange(pkp - before, PopupSrc.god(Faction.GUTHIX));
					bondFx(BondFx.EQUILIBRIUM);
				}
			}
		}
	}

	/** How close (tiles) someone not sworn to Zamorak must be to the teammate whose overload sets off Chain Fury. */
	private static final int CHAIN_FURY_REACH = 6;

	/** Is this party member (as the snapshot last placed them) within {@code reach} tiles of you? */
	private boolean withinOf(GodBonds.Snapshot snap, long memberId, int reach)
	{
		final Player me = client.getLocalPlayer();
		final WorldPoint here = me == null ? null : me.getWorldLocation();
		final WorldPoint there = snap.where.get(memberId);
		return here != null && there != null && here.getPlane() == there.getPlane()
			&& here.distanceTo2D(there) <= reach;
	}

	/** How close (tiles) someone not sworn to Guthix must stand to a Guthix follower to share Equilibrium. */
	private static final int EQUILIBRIUM_REACH = 7;

	/**
	 * How many Guthix followers Equilibrium draws on for you (capped at 3). A follower of Guthix counts
	 * every Guthix follower in the group, however far apart. Anyone else counts only the Guthix
	 * followers within {@link #EQUILIBRIUM_REACH} tiles of them.
	 */
	private int equilibriumSources(GodBonds.Snapshot snap)
	{
		if (oath.getFaction() == Faction.GUTHIX)
		{
			int n = 1;
			for (PartySync.Mate m : partySync.inParty() ? partySync.mates() : Collections.<PartySync.Mate>emptyList())
			{
				if (!m.self && m.loggedIn && m.faction == Faction.GUTHIX)
				{
					n++;
				}
			}
			return Math.min(3, n);
		}
		final Player me = client.getLocalPlayer();
		final WorldPoint here = me == null ? null : me.getWorldLocation();
		if (here == null)
		{
			return 0;
		}
		int n = 0;
		for (long id : snap.of(Faction.GUTHIX))
		{
			final WorldPoint p = snap.where.get(id);
			if (p != null && p.getPlane() == here.getPlane() && p.distanceTo2D(here) <= EQUILIBRIUM_REACH)
			{
				n++;
			}
		}
		return Math.min(3, n);
	}

	/** Who counts toward each god's bond right now. Any thread. */
	GodBonds.Snapshot godBonds()
	{
		return bonds;
	}

	private PartyBox partyBoxWithBonds()
	{
		final PartyBox box = new PartyBox(partySync, look, spriteManager, itemManager, partyAvatar);
		box.setBonds(this::godBonds);
		return box;
	}

	/** Saradomin's Shield of Faith: true (and the 15 second cooldown starts) when it stops a depletion. */
	private boolean shieldOfFaith()
	{
		final long now = System.currentTimeMillis();
		if (!bonds.active(Faction.SARADOMIN, 1) || now < shieldReadyMs)
		{
			return false;
		}
		shieldReadyMs = now + 12000L;
		noteAverted(PREVENTED_DEPLETION, PopupSrc.god(Faction.SARADOMIN));
		bondSay(Txt.t("q22"));
		bondFx(BondFx.SHIELD_OF_FAITH);
		return true;
	}

	/** When Bloodlust last saved an overload [0] or depletion [1] prevention charge (ms), for the sticker text. */
	private final long[] chargeSavedMs = new long[2];

	/** How long "CHARGE SAVED" shows above a prevention sticker (ms). */
	static final long CHARGE_SAVED_MS = 1600L;

	/** When an overload [0] or depletion [1] prevention charge was last used up (ms), for the "-1". */
	private final long[] chargeUsedMs = new long[2];

	/** When this kind of prevention sticker last lost a charge (0 if never). */
	long chargeUsedAt(EffectKind kind)
	{
		return kind == EffectKind.OVERLOAD_IMMUNE ? chargeUsedMs[0]
			: kind == EffectKind.DEPLETION_IMMUNE ? chargeUsedMs[1] : 0L;
	}

	/** When this kind of prevention sticker last had a charge saved (0 if never). */
	long chargeSavedAt(EffectKind kind)
	{
		return kind == EffectKind.OVERLOAD_IMMUNE ? chargeSavedMs[0]
			: kind == EffectKind.DEPLETION_IMMUNE ? chargeSavedMs[1] : 0L;
	}

	/** Bond procs still playing on your X-Ray ring. */
	private final ConcurrentLinkedDeque<BondFx.Fired> bondFxFired =
		new ConcurrentLinkedDeque<>();

	/** A bond or pact just fired: flash it on your X-Ray aura. */
	private void bondFx(BondFx fx)
	{
		bondFx(fx, null);
	}

	private void bondFx(BondFx fx, Color colour)
	{
		final long now = System.currentTimeMillis();
		bondFxFired.removeIf(f -> now - f.atMs > BondFx.LIFE_MS);
		if (bondFxFired.size() < 12)
		{
			bondFxFired.add(new BondFx.Fired(fx, now, colour));
		}
	}

	/**
	 * Bloodlust kept a prevention charge: the X-Ray aura's shards in that charge's colour. The words
	 * "CHARGE SAVED" go over the charge's own badge only (EffectTimerOverlay), never by the bar or orb.
	 */
	private void chargeSaved(boolean overload)
	{
		bondFx(BondFx.CHARGE_SAVED, overload ? look.overloadColor() : look.depletedColor());
	}

	/** The bond procs still playing (read by the aura overlay). */
	List<BondFx.Fired> bondFxPlaying()
	{
		final long now = System.currentTimeMillis();
		final List<BondFx.Fired> out = new ArrayList<>();
		for (BondFx.Fired f : bondFxFired)
		{
			if (now - f.atMs <= BondFx.LIFE_MS)
			{
				out.add(f);
			}
		}
		return out;
	}

	/** Casts in a row (no melee or ranged attack between), for Zaros's Ancient Accord. */
	private int accordStreak;

	/**
	 * Zaros's Ancient Accord (Bond): the third cast in a row freezes PKP for 4 seconds (12 second
	 * cooldown). Called after the cast's own PKP has been paid. Client thread.
	 */
	private void ancientAccord()
	{
		accordStreak++;
		final long now = System.currentTimeMillis();
		if (accordStreak >= 3 && bonds.active(Faction.ZAROS, 1) && now >= accordReadyMs)
		{
			accordStreak = 0;
			accordReadyMs = now + 12000L;
			freezeUntilMs = Math.max(freezeUntilMs, now + 4000L);
			bondSay(Txt.t("q23"));
			bondFx(BondFx.ANCIENT_ACCORD);
		}
	}

	/** The bond tiers last shown in the side panel, so it only redraws when one changes. */
	private int shownBondTiers = -1;

	/** The side panel is the only place bonds show: redraw it when any god's tier changes. */
	private void noteBondTiers(GodBonds.Snapshot s)
	{
		int sig = 0;
		for (Faction f : Faction.values())
		{
			sig = sig * 3 + (f.isGod() ? s.tier(f) : 0);
		}
		if (sig != shownBondTiers)
		{
			shownBondTiers = sig;
			partySync.notifyChange();
		}
	}

	/** Saradomin's Sanctuary: someone in the group Depleted, so your next spell can't deplete you. */
	private void sanctuary(long now)
	{
		lapseIdleImmunityAttacks(now);
		depletionImmuneAttacks = Math.min(depletionImmuneAttacks + 1, MAX_PREVENTION_STACKS);
		immunityAttacksExpireMs = now + IMMUNITY_ATTACKS_IDLE_MS;
		bondSay(Txt.t("q24"));
		bondFx(BondFx.SANCTUARY);
	}

	/** Zamorak's Chain Fury: an ally overloaded, so you lose 33 PKP (never into depletion). */
	private void chainFury(long now)
	{
		if (now < furyReadyMs || isPkpFrozen() || pkp <= 0)
		{
			return;
		}
		furyReadyMs = now + 12000L;
		final double before = pkp;
		setPkp(Math.max(0, pkp - 33), false, false);
		notePkpChange(pkp - before, PopupSrc.god(Faction.ZAMORAK));
		bondFx(BondFx.CHAIN_FURY);
		if (oath.getFaction() == Faction.ZAMORAK && partySync.inParty())
		{
			lunarBlessings.sendFury();
		}
	}

	/** Seconds taken off your Chain Fury cooldown when another follower of Zamorak's goes off. */
	private static final long FURY_SHARED_MS = 2_000L;

	/** Another follower of Zamorak in your group had Chain Fury go off: yours comes back 2 s sooner. */
	private void mateFury(long memberId)
	{
		if (!oath.isSworn() || !rules.isActive() || oath.getFaction() != Faction.ZAMORAK || !isFactionMate(memberId, Faction.ZAMORAK))
		{
			return;
		}
		furyReadyMs -= FURY_SHARED_MS;
	}

	/**
	 * Guthix's Equal Arms: true when this attack's PKP change is frozen (one of the 2 after a magic,
	 * ranged and melee attack in a row). Each attack's style is then noted toward the next trio.
	 */
	private boolean equalArms(String style)
	{
		final boolean frozen = equalArmsLeft > 0;
		if (frozen)
		{
			equalArmsLeft--;
		}
		if (!bonds.active(Faction.GUTHIX, 2))
		{
			equalArmsStyles.clear();
			return frozen;
		}
		equalArmsStyles.addLast(style);
		while (equalArmsStyles.size() > 3)
		{
			equalArmsStyles.removeFirst();
		}
		final long now = System.currentTimeMillis();
		if (!frozen && equalArmsStyles.size() == 3 && new HashSet<>(equalArmsStyles).size() == 3 && now >= equalArmsReadyMs)
		{
			equalArmsStyles.clear();
			equalArmsLeft = 2;
			equalArmsReadyMs = now + 12000L;
			bondSay(Txt.t("q25"));
			bondFx(BondFx.EQUAL_ARMS);
		}
		return frozen;
	}

	/** Male (body type A) and female (body type B) bald hairstyles. */
	private static final int BALD_KIT_A = 0;
	private static final int BALD_KIT_B = 45;

	/**
	 * A worn Pink skirt: your own character shows bald, any helmet hidden, until it comes off. Only you
	 * see it (it changes your client's copy of your look, nothing is sent). Taking the skirt off makes
	 * the game send your real look again; if the plugin stops first, the real look is put back here.
	 */
	private void baldLook()
	{
		final Player me = client.getLocalPlayer();
		final PlayerComposition comp = me == null ? null : me.getPlayerComposition();
		if (comp == null)
		{
			return;
		}
		boolean bald = false;
		if (!baldNames.isEmpty())
		{
			for (String n : wornNames())
			{
				if (baldNames.contains(n))
				{
					bald = true;
					break;
				}
			}
		}
		if (bald && !baldWorn)
		{
			baldBubble.show();
		}
		baldWorn = bald;
		baldMates();
		final int[] ids = comp.getEquipmentIds();
		final int head = KitType.HEAD.getIndex();
		final int hair = KitType.HAIR.getIndex();
		if (ids == null || ids.length <= Math.max(head, hair))
		{
			return;
		}
		if (!bald)
		{
			restoreLook(comp);
			return;
		}
		final int baldHair = PlayerComposition.KIT_OFFSET
			+ (comp.getGender() == 1 ? BALD_KIT_B : BALD_KIT_A);
		if (ids[head] == 0 && ids[hair] == baldHair)
		{
			return;
		}
		// the game sent a fresh look (or this is the first tick): remember it, then go bald
		baldSavedHead = ids[head];
		baldSavedHair = ids[hair];
		ids[head] = 0;
		ids[hair] = baldHair;
		comp.setHash();
	}

	/**
	 * Teammates wearing a Pink skirt show bald, helmet hidden, on your screen too (from their shared
	 * party state). When they take it off the game sends their real look again; if they leave the
	 * party or the plugin stops first, their real look is put back here.
	 */
	private void baldMates()
	{
		final Map<String, PartySync.Mate> mates = partySync.matesByName();
		final Set<String> seen = new HashSet<>();
		final Player me = client.getLocalPlayer();
		for (Player p : client.getPlayers())
		{
			if (p == null || p == me || p.getName() == null)
			{
				continue;
			}
			final String key = Text.standardize(p.getName());
			final PartySync.Mate m = mates.get(key);
			final PlayerComposition comp = p.getPlayerComposition();
			if (comp == null)
			{
				continue;
			}
			if (m != null && m.has(BattleMagePartyUpdate.BALD))
			{
				seen.add(key);
				final int[] saved = makeBald(comp);
				if (saved != null)
				{
					baldMatesSaved.put(key, saved);
				}
			}
			else if (baldMatesSaved.containsKey(key))
			{
				unBald(comp, baldMatesSaved.remove(key));
			}
		}
		// someone we made bald who's gone from view: forget them (their look reloads when seen again)
		baldMatesSaved.keySet().removeIf(k -> !seen.contains(k) && mates.get(k) == null);
	}

	/** Makes a look bald with no helmet; returns its real head and hair slots, or null if already bald. */
	private static int[] makeBald(PlayerComposition comp)
	{
		final int[] ids = comp.getEquipmentIds();
		final int head = KitType.HEAD.getIndex();
		final int hair = KitType.HAIR.getIndex();
		if (ids == null || ids.length <= Math.max(head, hair))
		{
			return null;
		}
		final int baldHair = PlayerComposition.KIT_OFFSET
			+ (comp.getGender() == 1 ? BALD_KIT_B : BALD_KIT_A);
		if (ids[head] == 0 && ids[hair] == baldHair)
		{
			return null;
		}
		final int[] saved = {ids[head], ids[hair]};
		ids[head] = 0;
		ids[hair] = baldHair;
		comp.setHash();
		return saved;
	}

	/** Puts a look's real head and hair back, if it's still the bald one we made. */
	private static void unBald(PlayerComposition comp, int[] saved)
	{
		if (comp == null || saved == null)
		{
			return;
		}
		final int[] ids = comp.getEquipmentIds();
		final int head = KitType.HEAD.getIndex();
		final int hair = KitType.HAIR.getIndex();
		final int baldHair = PlayerComposition.KIT_OFFSET
			+ (comp.getGender() == 1 ? BALD_KIT_B : BALD_KIT_A);
		if (ids != null && ids.length > Math.max(head, hair) && ids[head] == 0 && ids[hair] == baldHair)
		{
			ids[head] = saved[0];
			ids[hair] = saved[1];
			comp.setHash();
		}
	}

	/** Puts back the real head and hair slots after a bald look, if they are still ours. */
	private void restoreLook(PlayerComposition comp)
	{
		if (baldSavedHead < 0 || comp == null)
		{
			return;
		}
		final int[] ids = comp.getEquipmentIds();
		final int head = KitType.HEAD.getIndex();
		final int hair = KitType.HAIR.getIndex();
		final int baldHair = PlayerComposition.KIT_OFFSET
			+ (comp.getGender() == 1 ? BALD_KIT_B : BALD_KIT_A);
		if (ids != null && ids.length > Math.max(head, hair) && ids[head] == 0 && ids[hair] == baldHair)
		{
			ids[head] = baldSavedHead;
			ids[hair] = baldSavedHair;
			comp.setHash();
		}
		baldSavedHead = -1;
		baldSavedHair = -1;
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		trackCombatLevel();
		combatGate.setInCombat(inCombat());
		checkFactionlessGear();
		clownRespawn.onGameTick();
		moonTick();
		shareWithParty();
		final long now = System.currentTimeMillis();
		tickCounter++;

		// What the player is wearing can change at any moment, and the ceiling moves with it.
		recomputeWornMaxPkpBonus();
		recomputeWornBuffers();

		// A sustained freeze lapses when nothing has renewed it for the combat grace period. Applied
		// here rather than inside the isPkpFrozen() query, which the overlays call every frame.
		if (sustainFreezeWeaponId > 0 && !sustainHeld())
		{
			endSustainFreeze(Txt.t("q26") + rules.oocThresholdTicks() + " ticks");
		}
		// ...and once the authored ceiling runs out there is nothing left to sustain.
		if (sustainFreezeWeaponId > 0 && !isPkpFrozen())
		{
			sustainFreezeWeaponId = -1;
			sustainFreezeActionMs = 0L;
		}

		// Quest state can only be read on the client thread, and a quest can finish mid-fight, so the
		// gated quest items are re-checked every tick rather than only when the caches rebuild.
		refreshQuestProgress();
		refreshMageArena2();

		Player local = client.getLocalPlayer();
		if (local != null && local.getInteracting() != null)
		{
			inCombatUntilMs = now + COMBAT_GRACE_MS;
			lastCombatMs = now;
		}

		// the ILLEGAL warning clears only after the configured time out of combat
		if (illegalActive && now - lastCombatMs >= rules.illegalClearSeconds() * 1000L)
		{
			illegalActive = false;
		}
		// CRITICAL OVERLOAD drops back to plain overload when its 10 ticks run out, the moment combat
		// ends, or if the overload it sits on top of is cleared (by a spec/consumable CO token).
		// Out of combat it holds on 2 seconds past the usual grace.
		if (criticalUntilMs > 0L && (now >= criticalUntilMs || !inCombat(CRITICAL_EXTRA_GRACE_MS) || !isOverloaded()))
		{
			criticalUntilMs = 0L;
		}
		// the Poison chalice's chaos: a new random PKP every few seconds, until it runs out or the
		// player overloads or depletes
		if (chaosUntilMs > 0L)
		{
			if (now >= chaosUntilMs || overloadActive || depletedLatch)
			{
				chaosUntilMs = 0L;
			}
			else if (now >= chaosNextMs)
			{
				rollChaos(now);
			}
		}
		// an Eat/Drink click that never turned into a real bite or sip is forgotten
		pendingConsumes.values().removeIf(p -> now - p[1] > CONSUME_CONFIRM_MS);
		// the PSI overload lockout ends 3 seconds after combat ends
		// (never while CRITICAL OVERLOAD still sits on it - that would end it early)
		if (overloadActive && criticalUntilMs == 0L && now - lastCombatMs >= rules.overloadClearMs())
		{
			overloadActive = false;
		}
		// drop faded PKP change popups
		if (!pkpPopups.isEmpty())
		{
			long life = look.pkpPopupSeconds() * 1000L;
			pkpPopups.removeIf(p -> now - p.spawnMs > life);
		}
		// drop dissolved cast cards
		if (!castCards.isEmpty())
		{
			castCards.removeIf(c -> now - c.spawnMs > 2600L);
		}
		// level-up cards play one at a time: start the front card, drop it once it has fully faded
		if (!levelCards.isEmpty())
		{
			LevelCard head = levelCards.get(0);
			if (head.startMs == 0L)
			{
				head.startMs = now;
			}
			else if (now - head.startMs >= 3800L)
			{
				levelCards.remove(0);
			}
		}

		// Remember which weapon was in hand while the spec was armed. The energy drop is only observed on
		// the tick AFTER the spec fires, by which point a switch may already have happened - without this,
		// equippedWeaponId() returns the new weapon, specDeltaFor() misses, and the whole effect (PKP delta
		// AND the overload/depletion immunity) is silently dropped.
		final int weaponNow = equippedWeaponId();
		if (weaponNow > 0 && specEnabled())
		{
			armedSpecWeaponId = weaponNow;
			armedSpecMs = now;
		}

		// special attack detection (energy drop while a spec weapon is equipped)
		int specPct = varp(rules.specPercentVarpId());
		if (lastSpecPercent != Integer.MIN_VALUE && specPct < lastSpecPercent)
		{
			int wId = resolveSpecWeaponId(now);
			Integer delta = specDeltaFor(wId);
			if (delta != null)
			{
				// Specs may overcharge (above max) but never trigger overload or depletion; the
				// overload punishment only fires on a regular melee swing at/above max.
				//
				// Overcharging is NOT gated on the overchargeItems list. That list names the few
				// sources whose ordinary use is allowed to push past the cap - a consumable, mostly -
				// and requiring membership here meant that of every spec weapon in the codex only the
				// two that happen to be on it could overcharge. Every other spec landed on a full bar
				// and had its gain silently clamped away, which reads as the special attack doing
				// nothing. A spec is a deliberate, once-per-bar act: it earns the headroom.
				boolean over = delta >= 0 && rules.overchargeEnabled();
				// The delta goes THROUGH activateSpecEffect, not before it: a weapon that clears an
				// overload and also pays PKP has to pay it after the reset to 50%, or the reset eats
				// the payment. activateSpecEffect owns the whole ordering - clear, then delta, then
				// gamble - so the two call sites cannot disagree about it.
				specActivation = true;
				try
				{
					activateSpecEffect(specEffectFor(wId), now, poisonAdjust(delta), over, wId);
				}
				finally
				{
					specActivation = false;
				}
				lastCombatMs = now;
			}
			armedSpecWeaponId = -1; // consumed; never credit the same armed weapon to a later drop
		}
		lastSpecPercent = specPct;
		prevWeaponId = weaponNow;

		// drop the spell symbol / glow tint once combat ends
		boolean nowCombat = inCombat();
		if (wasInCombat && !nowCombat)
		{
		}
		wasInCombat = nowCombat;

		if (rules.oocRegenEnabled() && pkp < effectiveMax())
		{
			long threshold = rules.oocThresholdMs();
			if (now - lastCombatMs > threshold)
			{
				double perTick = (double) effectiveMax() / rules.oocRestoreSeconds() * TICK_SECONDS;
				if (rules.sitDoublesRegen() && isSitting())
				{
					perTick *= 2.0;
				}
				// worn regen speed (Runner boots)
				perTick *= wornRegenFactor;
				addPkp(moonScale(perTick));
			}
		}

		// NOTE: overcharge does not decay on a timer. Once PKP is pushed above its max it stays there
		// until it is spent on casts, or until entering the overloaded state voids it (see
		// handleMeleeRestore) - out-of-combat time alone no longer drains it back down to max.
	}

	/**
	 * Which weapon fired the special attack whose energy drop we just observed. Prefers what is in hand,
	 * then the weapon the spec was armed with, then the weapon held on the previous tick - so speccing and
	 * immediately switching still applies that weapon's PKP delta and its freeze / immunity effects. Only
	 * candidates that are actually configured as spec weapons are accepted, and the armed weapon is only
	 * trusted briefly so a stale arm can't be credited to an unrelated later spec.
	 */
	private int resolveSpecWeaponId(long now)
	{
		int cur = equippedWeaponId();
		if (cur > 0 && specDeltaFor(cur) != null)
		{
			return cur;
		}
		if (armedSpecWeaponId > 0 && now - armedSpecMs < 5000L && specDeltaFor(armedSpecWeaponId) != null)
		{
			return armedSpecWeaponId;
		}
		if (prevWeaponId > 0 && specDeltaFor(prevWeaponId) != null)
		{
			return prevWeaponId;
		}
		return cur;
	}

	private boolean inCombat()
	{
		return inCombat(0L);
	}

	/** In combat, counting {@code extraMs} more grace after the last fight. */
	private boolean inCombat(long extraMs)
	{
		if (System.currentTimeMillis() < inCombatUntilMs + extraMs)
		{
			return true;
		}
		Player local = client.getLocalPlayer();
		return local != null && local.getInteracting() != null;
	}

	private boolean isSitting()
	{
		if (sitAnimations.isEmpty())
		{
			return false;
		}
		Player local = client.getLocalPlayer();
		if (local == null)
		{
			return false;
		}
		return sitAnimations.contains(local.getAnimation()) || sitAnimations.contains(local.getPoseAnimation());
	}

	Color colorFor(PsiAction action)
	{
		switch (action)
		{
			case CURSE:
				return look.curseSpellColor();
			case COMBAT:
				return look.combatSpellColor();
			case MELEE:
			default:
				return look.meleeColor();
		}
	}

	// ============================================================ spec varps

	private int varp(int id)
	{
		if (id <= 0)
		{
			return 0;
		}
		try
		{
			return client.getVarpValue(id);
		}
		catch (Exception | LinkageError | AssertionError e)
		{
			// AssertionError included deliberately: the client's own thread assertion is an Error,
			// and one escaping from here would take the whole plugin down with it.
			return 0;
		}
	}

	private boolean specEnabled()
	{
		return varp(rules.specEnabledVarpId()) != 0;
	}

	private boolean spellSelected()
	{
		Widget sel = client.getSelectedWidget();
		return sel != null && (sel.getId() >>> 16) == SPELLBOOK_GROUP;
	}

	/**
	 * Is this quest equipment - the shared list that overrides every other equipment rule?
	 *
	 * <p>Takes the name as well as the id so the hot path in {@link #blockKind} does not look the
	 * composition up twice; {@link #isQuestItem(int)} is the convenience form for everywhere else.
	 */
	private boolean isQuestItem(int itemId, String lowerName)
	{
		if (itemId <= 0)
		{
			return false;
		}
		final String name = lowerName == null ? "" : lowerName;
		// Unconditional entries first: no quest state to consult, and the common case.
		if (questItemIds.contains(itemId) || (!name.isEmpty() && questItemNames.contains(name)))
		{
			return true;
		}
		return anyInProgress(questGatedIds.get(itemId))
			|| (!name.isEmpty() && anyInProgress(questGatedNames.get(name)));
	}

	/**
	 * Is any of these quests started and not yet finished?
	 *
	 * <p>Any one is enough, deliberately: an item listed against several quests is wanted by each of
	 * them, and requiring all of them at once would mean it was never available.
	 */
	private boolean anyInProgress(List<Quest> quests)
	{
		if (quests == null || quests.isEmpty())
		{
			return false;
		}
		for (Quest q : quests)
		{
			if (questsInProgress.contains(q))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Re-reads which of the pack's gating quests are in progress.
	 *
	 * <p>Called on the game tick, on the client thread, which is where {@code Quest.getState} has to
	 * be read from. Logged out there is no quest state to read, so the set is emptied rather than
	 * left stale - a conditional item goes back to the ordinary rules, which is the safe direction.
	 */
	private void refreshQuestProgress()
	{
		if (questGatedNames.isEmpty() && questGatedIds.isEmpty())
		{
			questsInProgress.clear();
			return;
		}
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			questsInProgress.clear();
			return;
		}
		Set<Quest> gating = new HashSet<>();
		for (List<Quest> qs : questGatedNames.values())
		{
			gating.addAll(qs);
		}
		for (List<Quest> qs : questGatedIds.values())
		{
			gating.addAll(qs);
		}
		questsInProgress.clear();
		for (Quest q : gating)
		{
			try
			{
				if (q.getState(client) == QuestState.IN_PROGRESS)
				{
					questsInProgress.add(q);
				}
			}
			catch (Exception | LinkageError | AssertionError e)
			{
				// A varbit that is not loaded yet reads as absent rather than as "started".
			}
		}
	}

	/** The {@link Quest} constant whose name matches, or null. Matched the way the game spells it. */
	private Quest questByName(String name)
	{
		if (name == null || name.trim().isEmpty())
		{
			return null;
		}
		String want = name.trim();
		for (Quest q : Quest.values())
		{
			if (q.getName() != null && q.getName().equalsIgnoreCase(want))
			{
				return q;
			}
		}
		return null;
	}

	boolean isQuestItem(int itemId)
	{
		return isQuestItem(itemId, itemId > 0 ? itemName(itemId) : "");
	}

	/**
	 * Is this item in the configured pacifist item class?
	 *
	 * <p>Quest equipment never is, however it is listed. A quest item you cannot fight while holding
	 * is a quest item you cannot use, which is the thing the quest list exists to prevent.
	 */
	boolean isPacifistItem(int itemId)
	{
		return itemId > 0 && !isQuestItem(itemId)
			&& (pacifistIds.contains(itemId) || pacifistNames.contains(itemName(itemId)));
	}

	/** Is any pacifist item currently worn (any equipment slot)? */
	boolean pacifistWorn()
	{
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return false;
		}
		for (Item worn : eq.getItems())
		{
			if (worn != null && isPacifistItem(worn.getId()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Sums the PKP buffer of everything equipped, each side on its own. Client thread only, for the
	 * same reason as {@link #recomputeWornMaxPkpBonus}; a missing container keeps the last total.
	 */
	private void recomputeWornBuffers()
	{
		if (!onClientThread())
		{
			return;
		}
		recomputeWornSpellCosts();
		if (pkpBufferByName.isEmpty() && stateSaveByName.isEmpty() && chanceByName.isEmpty()
			&& wildernessImmuneNames.isEmpty() && wornBonusByName.isEmpty())
		{
			wornMeleeBonus = 0;
			wornBlockBonus = 0;
			wornRegenFactor = 1.0;
			wornRestoreFactor = 1.0;
			wornBufferOverload = 0;
			wornBufferDepletion = 0;
			wornSaves = new ArrayList<>();
			wornFreeCastChance = 0;
			wornNoGainChance = 0;
			wornWildernessImmune = false;
			return;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return;
		}
		int over = 0;
		int under = 0;
		List<int[]> saves = new ArrayList<>();
		int freeCast = 0;
		int noGain = 0;
		boolean wildImmune = false;
		int meleeBonus = 0;
		int blockBonus = 0;
		double regenFactor = 1.0;
		double restoreFactor = 1.0;
		for (Item item : eq.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			String name = itemName(item.getId());
			int[] b = pkpBufferByName.get(name);
			if (b != null)
			{
				over += b[0];
				under += b[1];
			}
			int[] sv = stateSaveByName.get(name);
			if (sv != null)
			{
				saves.add(sv);
			}
			int[] ch = chanceByName.get(name);
			if (ch != null)
			{
				freeCast = Math.max(freeCast, ch[0]);
				noGain = Math.max(noGain, ch[1]);
			}
			wildImmune |= wildernessImmuneNames.contains(name);
			int[] wb = wornBonusByName.get(name);
			if (wb != null)
			{
				meleeBonus += wb[0];
				blockBonus += wb[1];
				regenFactor *= wb[2] / 100.0;
				restoreFactor *= wb[3] / 100.0;
			}
		}
		wornBufferOverload = over;
		wornBufferDepletion = under;
		wornSaves = saves;
		wornFreeCastChance = freeCast;
		wornNoGainChance = noGain;
		wornWildernessImmune = wildImmune;
		wornMeleeBonus = meleeBonus;
		wornBlockBonus = blockBonus;
		wornRegenFactor = regenFactor;
		wornRestoreFactor = restoreFactor;
	}

	/**
	 * Rolls the worn save chance for a state that is about to trip. On a save the effect plays on
	 * the player. Client thread only.
	 */
	private boolean rollStateSave(int side)
	{
		// Every worn save for this state rolls on its own, and any one landing saves you - so the
		// chances combine multiplicatively: a 50% ring and a 33% blessing miss together only
		// 50% x 67% of the time, a 66.5% save in all. The first to land shows its effect.
		boolean saved = false;
		int fx = 0;
		for (int[] sv : wornSaves)
		{
			if ((sv[2] & side) != 0 && sv[0] > 0 && stateSaveRng.nextInt(100) < sv[0])
			{
				saved = true;
				fx = sv[1];
				break;
			}
		}
		// a worn set's own overload chance (Verac's), with no effect of its own
		if (!saved && (side & SAVE_OVERLOAD) != 0 && setSaveOverload > 0
			&& stateSaveRng.nextInt(100) < setSaveOverload)
		{
			saved = true;
		}
		if (!saved)
		{
			return false;
		}
		Player me = client.getLocalPlayer();
		if (me != null && fx > 0)
		{
			me.removeSpotAnim(STATE_SAVE_SPOTANIM_KEY);
			me.createSpotAnim(STATE_SAVE_SPOTANIM_KEY, fx, 0, 0);
		}
		return true;
	}

	/**
	 * What worn equipment does to spell costs right now: the cheapest worn cost per target, and the
	 * combined percent from every set bonus that has enough pieces on. Client thread only.
	 */
	private void recomputeWornSpellCosts()
	{
		if (wornSpellCostByItem.isEmpty() && wornSpellDiscountByItem.isEmpty() && setBonusList.isEmpty())
		{
			wornCostOverride = new HashMap<>();
			wornCostPercent = new HashMap<>();
			wornCostMinus = new HashMap<>();
			setBufferOverload = 0;
			setBufferDepletion = 0;
			setNoCritical = false;
			setSaveOverload = 0;
			return;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return;
		}
		Map<String, Integer> override = new HashMap<>();
		List<String> worn = new ArrayList<>();
		for (Item item : eq.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			String name = itemName(item.getId());
			worn.add(name);
			Map<String, Integer> targets = wornSpellCostByItem.get(name);
			if (targets != null)
			{
				for (Map.Entry<String, Integer> t : targets.entrySet())
				{
					override.merge(t.getKey(), t.getValue(), Math::min);
				}
			}
		}
		Map<String, Integer> percent = new HashMap<>();
		Map<String, Integer> minusTotal = new HashMap<>();
		// worn discounts (the elemental staves) take their PKP off, like a set's
		for (String name : worn)
		{
			Map<String, Integer> off = wornSpellDiscountByItem.get(name);
			if (off != null)
			{
				for (Map.Entry<String, Integer> t : off.entrySet())
				{
					minusTotal.merge(t.getKey(), t.getValue(), Integer::sum);
				}
			}
		}
		int setOver = 0;
		int setUnder = 0;
		boolean noCrit = false;
		int saveOver = 0;
		for (Object[] set : setBonusList)
		{
			@SuppressWarnings("unchecked") Set<String> pieces = (Set<String>) set[1];
			int count = 0;
			for (String name : worn)
			{
				if (pieces.contains(name))
				{
					count++;
				}
			}
			if (count >= (Integer) set[2] && ((Integer) set[9] <= 0 || count <= (Integer) set[9]))
			{
				@SuppressWarnings("unchecked") Map<String, Integer> pct = (Map<String, Integer>) set[3];
				for (Map.Entry<String, Integer> t : pct.entrySet())
				{
					percent.merge(t.getKey(), t.getValue(), (a, b) -> a * b / 100);
				}
				@SuppressWarnings("unchecked") Map<String, Integer> minus = (Map<String, Integer>) set[4];
				for (Map.Entry<String, Integer> t : minus.entrySet())
				{
					minusTotal.merge(t.getKey(), t.getValue(), Integer::sum);
				}
				setOver += (Integer) set[5];
				setUnder += (Integer) set[6];
				noCrit |= (Boolean) set[7];
				// several sets' overload saves combine like the worn ones: each would have to miss
				saveOver = 100 - (100 - saveOver) * (100 - (Integer) set[8]) / 100;
			}
		}
		wornCostOverride = override;
		wornCostPercent = percent;
		wornCostMinus = minusTotal;
		setBufferOverload = setOver;
		setBufferDepletion = setUnder;
		setNoCritical = noCrit;
		setSaveOverload = saveOver;
	}

	/** The targets a spell answers to: its own name, its family ("curse"/"combat"), its groups. */
	private List<String> costTargets(String key, PsiAction fam)
	{
		List<String> out = new ArrayList<>();
		out.add(key);
		out.add(fam == PsiAction.CURSE ? "curse" : "combat");
		out.add("all");
		Set<String> groups = spellGroupsBySpell.get(key);
		if (groups != null)
		{
			out.addAll(groups);
		}
		return out;
	}

	// ---------------------------------------------------------------- tooltip cost wording
	// Every tooltip line about a spell's cost reads the same way: "-10 cost for curse spells",
	// "-50% cost for ancient spells", or "0 PKP for fire spells" when it makes a spell free.

	/** "curse spells", "fire spells", "all spells", or a spell's own name. */
	private String spellLabel(String target)
	{
		switch (target)
		{
			case "curse":
				return "curse spells";
			case "combat":
				return "combat spells";
			case "all":
				return "all spells";
			case "arceuus":
				return "Arceuus spells";
			case "zamorak":
				return "Zamorak spells";
			default:
				boolean isGroup = spellGroupsBySpell.values().stream().anyMatch(g -> g.contains(target));
				return isGroup ? target + " spells" : costTargetLabel(target);
		}
	}

	/** "0 PKP for X": the spell is free. */
	private String freeChange(String target)
	{
		return "0 PKP for " + spellLabel(target);
	}

	/** "-N cost for X": a flat amount off. */
	private String minusChange(String target, int minus)
	{
		return "-" + minus + " cost for " + spellLabel(target);
	}

	/** {@code percent} of the normal cost: "-50% cost for X", "+50% cost for X", or free at 0. */
	private String percentChange(String target, int percent)
	{
		if (percent <= 0)
		{
			return freeChange(target);
		}
		int d = percent - 100;
		return (d > 0 ? "+" : "") + d + "% cost for " + spellLabel(target);
	}

	/**
	 * A worn item that sets a spell's cost (the Dramen staff makes curses 15): told as the change from
	 * what it costs without the item, "-10 cost for curse spells", or "0 PKP" when it makes it free.
	 */
	private String overrideChange(String target, int cost)
	{
		if (cost <= 0)
		{
			return freeChange(target);
		}
		Integer base = baseCostForTarget(target);
		if (base == null || base <= cost)
		{
			return cost + " PKP for " + spellLabel(target);
		}
		return minusChange(target, base - cost);
	}

	/** What a cost target costs before any worn item: a family, a group (its dearest spell) or one spell. */
	private Integer baseCostForTarget(String target)
	{
		if ("curse".equals(target))
		{
			return rules.curseSpellCost();
		}
		if ("combat".equals(target) || "all".equals(target))
		{
			return manualCost(PsiAction.COMBAT);
		}
		Integer best = null;
		for (Map.Entry<String, Set<String>> e : spellGroupsBySpell.entrySet())
		{
			if (e.getValue().contains(target))
			{
				PsiAction fam = familyForSpell(e.getKey());
				if (fam != null)
				{
					int c = baseCostForSpell(e.getKey(), fam);
					best = best == null ? c : Math.max(best, c);
				}
			}
		}
		if (best != null)
		{
			return best;
		}
		PsiAction fam = familyForSpell(target);
		return fam == null ? null : baseCostForSpell(target, fam);
	}

	/** "Curses", "Ancient spells", "Crumble Undead" - a cost target as a title would say it. */
	private String costTargetLabel(String target)
	{
		if ("curse".equals(target))
		{
			return "Curses";
		}
		if ("combat".equals(target))
		{
			return "Combat spells";
		}
		if ("all".equals(target))
		{
			return "Spells";
		}
		StringBuilder sb = new StringBuilder();
		for (String w : target.split(" "))
		{
			if (!w.isEmpty())
			{
				boolean small = sb.length() > 0 && (w.equals("of") || w.equals("the"));
				sb.append(sb.length() == 0 ? "" : " ").append(small ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
			}
		}
		boolean isGroup = spellGroupsBySpell.values().stream().anyMatch(g -> g.contains(target));
		return isGroup ? sb + " spells" : sb.toString();
	}

	/** An item's PKP buffer {overload, depletion}, or null when it has none. For the tooltip. */
	private int[] pkpBufferFor(int itemId)
	{
		return itemId > 0 ? pkpBufferByName.get(itemName(itemId)) : null;
	}

	/**
	 * Re-add up what the player's equipment is worth to the ceiling.
	 *
	 * <p>Every slot is scanned rather than just the shield slot the god books occupy, so the list
	 * stays a general "equipment that raises the maximum" rather than a book-shaped special case.
	 * Items are matched by id when the codex gives a number and by lower-cased name otherwise, the
	 * same way every other list is.
	 *
	 * <p>The ceiling moves on its own; PKP does not follow it <b>up</b>. Equipping a book takes
	 * 100/100 to 100/150 - a bigger pool to fill, not fifty free points. Taking it off is the exact
	 * inverse: the ceiling drops and anything left above it comes off with it, so 150/150 goes to
	 * 100/100 rather than sitting at 150/100 and reading as OVERLOADED. The clamp never reaches
	 * below the new maximum, so a player at 80/150 lands on 80/100 and loses nothing at all -
	 * un-equipping can only ever cost you PKP the smaller pool could not have held anyway.
	 */
	private void recomputeWornMaxPkpBonus()
	{
		// Reading the equipment container is a client-thread-only call: RuneLite asserts on it, and
		// an AssertionError is an Error, not an Exception, so it sails through every defensive catch
		// in this file and out of whatever lifecycle method is running - which RuneLite answers by
		// switching the plugin straight back off. rebuildCaches() runs from startUp and from the
		// config listener, neither of which is the client thread, so the check is here rather than at
		// the call sites. Nothing is lost by skipping: the game tick recomputes a moment later.
		if (!onClientThread())
		{
			return;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null && (!maxPkpItemNames.isEmpty() || !maxPkpItemIds.isEmpty()))
		{
			// No container to read: on a world hop or a loading screen it is briefly absent, and
			// reading that as "wearing nothing" would drop the ceiling, clamp the bar, and hand the
			// points back one tick later as a silent loss on every hop. The cached total stands.
			return;
		}
		int total = 0;
		if (eq != null && (!maxPkpItemNames.isEmpty() || !maxPkpItemIds.isEmpty()))
		{
			for (Item item : eq.getItems())
			{
				if (item == null || item.getId() <= 0)
				{
					continue;
				}
				Integer byId = maxPkpItemIds.get(item.getId());
				if (byId != null)
				{
					total += byId;
					continue;
				}
				Integer byName = maxPkpItemNames.get(itemName(item.getId()));
				if (byName != null)
				{
					total += byName;
				}
			}
		}
		if (total == wornMaxPkpBonus)
		{
			return;
		}
		boolean fell = total < wornMaxPkpBonus;
		wornMaxPkpBonus = total;
		if (fell)
		{
			clampToCeiling();
		}
	}

	/**
	 * Brings PKP back inside the maximum after the ceiling itself dropped.
	 *
	 * <p>Deliberately not routed through {@link #setPkp}, which is the path for PKP <i>transactions</i>
	 * - a cost, a restore, a spec - and is blocked by a freeze. This is not
	 * a transaction: the points are not being spent or lost, the pool that held them has shrunk, and a
	 * frozen player who took off a book would otherwise be left permanently above a ceiling
	 * they can no longer reach. It is also silent: no popup and no gain/loss note, because the bar's
	 * fill does not move - 150/150 and 100/100 are both a full bar - so announcing "-50" would
	 * describe something the player cannot see and did not do.
	 *
	 * <p>Depletion cannot be triggered from here either: the clamp only ever moves PKP down to the
	 * maximum, never below zero, so there is nothing for the punishment to fire on.
	 */
	private void clampToCeiling()
	{
		int max = effectiveMax();
		if (pkp > max)
		{
			pkp = max;
			updateLatches(false);
		}
	}

	private int equippedWeaponId()
	{
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return -1;
		}
		Item weapon = eq.getItem(WEAPON_SLOT);
		return (weapon != null && weapon.getId() > 0) ? weapon.getId() : -1;
	}

	// ============================================================ costs / scaling

	private int manualCost(PsiAction f)
	{
		switch (f)
		{
			case CURSE:
				return rules.curseSpellCost();
			case COMBAT:
				return rules.combatSpellCost();
			default:
				return 0;
		}
	}

	/**
	 * Which PSI family charges for a spell, layering the user's curse-spell list on top of the built-in
	 * table. Returns null for anything that is not a recognised combat spell.
	 *
	 * <p>The curse list wins outright, so a spell can be moved into the PK Flash group (and onto its flat
	 * curse cost) purely from the config - including ones that would otherwise be a damage family, such as
	 * the rooting Ice spells.</p>
	 */
	PsiAction familyForSpell(String name)
	{
		if (name == null)
		{
			return null;
		}
		String key = name.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
		if (key.isEmpty())
		{
			return null;
		}
		if (curseSpells.contains(key))
		{
			return PsiAction.CURSE;
		}
		return PsiAction.isKnownCombatSpell(key) ? PsiAction.COMBAT : null;
	}

	/**
	 * Is this spell one of the other gods' - sworn away by the oath in force?
	 *
	 * <p>Independent of the combat-spell allow-list. A god's own spells are its own whatever else is
	 * switched on, and the other three gods' are off-limits whatever else is switched off.
	 */
	private boolean isBlockedGodSpell(String name)
	{
		if (name == null || blockedGodSpells.isEmpty())
		{
			return false;
		}
		String c = name.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
		if (c.isEmpty() || !blockedGodSpells.contains(c))
		{
			return false;
		}
		// Mage Arena: the three god spells are open to every faction in Kolodion's arena, and in the
		// rest of the Wilderness while Mage Arena II is under way with its enchanted symbol in hand.
		return !(MAGE_ARENA_GOD_SPELLS.contains(c) && mageArenaAllows());
	}

	// ============================================================ Mage Arena

	/** The god spells the Mage Arena teaches and Mage Arena II asks for. */
	private static final Set<String> MAGE_ARENA_GOD_SPELLS = new HashSet<>(Arrays.asList(
		"saradomin strike", "claws of guthix", "flames of zamorak"));
	/** The staves those spells are cast with, sold by the Chamber Guardian under the arena. */
	private static final Set<String> MAGE_ARENA_STAVES = new HashSet<>(Arrays.asList(
		"saradomin staff", "guthix staff", "zamorak staff"));
	/** Kolodion's arena on the surface, with a little room around its walls. */
	private static final int MAGE_ARENA_MIN_X = 3088;
	private static final int MAGE_ARENA_MAX_X = 3122;
	private static final int MAGE_ARENA_MIN_Y = 3916;
	private static final int MAGE_ARENA_MAX_Y = 3952;
	/** The enchanted symbol Mage Arena II hands out to track down the three demons. */
	private static final int[] MA2_SYMBOL_IDS = {21800, 21801};

	/** Mage Arena II in progress with the enchanted symbol carried. Refreshed on the game tick. */
	private volatile boolean mageArena2Armed;

	/** In the Wilderness, by the game's own flag (the one that shows the level). Client thread only. */
	private boolean inWilderness()
	{
		return client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 1;
	}

	/** Inside Kolodion's arena. Client thread only. */
	private boolean inKolodionsArena()
	{
		Player me = client.getLocalPlayer();
		if (me == null)
		{
			return false;
		}
		WorldPoint at = WorldPoint.fromLocalInstance(client, me.getLocalLocation());
		return at != null && at.getPlane() == 0
			&& at.getX() >= MAGE_ARENA_MIN_X && at.getX() <= MAGE_ARENA_MAX_X
			&& at.getY() >= MAGE_ARENA_MIN_Y && at.getY() <= MAGE_ARENA_MAX_Y;
	}

	/**
	 * Where the god spells and the basic god staves are open to every faction: Kolodion's arena at
	 * any time, and the whole Wilderness while Mage Arena II is in progress and its enchanted symbol
	 * is in the inventory. Client thread only.
	 */
	private boolean mageArenaAllows()
	{
		return inKolodionsArena() || (mageArena2Armed && inWilderness());
	}

	/** Re-reads whether Mage Arena II is under way with the enchanted symbol carried. Game tick only. */
	private void refreshMageArena2()
	{
		wildernessNow = client.getGameState() == GameState.LOGGED_IN && inWilderness();
		boolean armed = false;
		if (client.getGameState() == GameState.LOGGED_IN)
		{
			ItemContainer inv = client.getItemContainer(InventoryID.INVENTORY);
			boolean symbol = false;
			if (inv != null)
			{
				for (int id : MA2_SYMBOL_IDS)
				{
					symbol |= inv.contains(id);
				}
			}
			if (symbol)
			{
				try
				{
					armed = Quest.MAGE_ARENA_II.getState(client) == QuestState.IN_PROGRESS;
				}
				catch (Exception | LinkageError | AssertionError e)
				{
					// quest state not readable yet: stay closed, the safe direction
				}
			}
		}
		mageArena2Armed = armed;
	}

	/** A basic god staff where the Mage Arena rules open it to every faction. */
	private boolean isMageArenaStaff(String lowerName)
	{
		return MAGE_ARENA_STAVES.contains(lowerName) && mageArenaAllows();
	}

	/** Does this menu entry cast one of the other gods' spells? */
	private boolean godSpellBlockedEntry(MenuEntry me)
	{
		if (blockedGodSpells.isEmpty() || !isSpellEntry(me))
		{
			return false;
		}
		for (String c : spellCandidates(me))
		{
			if (isBlockedGodSpell(c))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Per-spell cost. In order: a cheaper cost the spell earns from a Magic level, a cost of its own
	 * (Crumble Undead, the binds), then the flat family cost (curses have their own).
	 */
	private int costForSpell(String name)
	{
		PsiAction fam = familyForSpell(name);
		if (fam == null)
		{
			return 0;
		}
		int base = baseCostForSpell(name, fam);
		String key = name.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
		// worn equipment can only make a spell cheaper: the lowest worn cost that applies wins,
		// then any set bonus percent with enough pieces on
		Map<String, Integer> override = wornCostOverride;
		Map<String, Integer> percent = wornCostPercent;
		List<String> targets = costTargets(key, fam);
		for (String t : targets)
		{
			Integer c = override.get(t);
			if (c != null)
			{
				base = Math.min(base, c);
			}
		}
		for (String t : targets)
		{
			Integer pct = percent.get(t);
			if (pct != null)
			{
				base = (int) Math.round(base * pct / 100.0);
			}
		}
		Map<String, Integer> minus = wornCostMinus;
		for (String t : targets)
		{
			Integer m = minus.get(t);
			if (m != null)
			{
				base -= m;
			}
		}
		return Math.max(0, base);
	}

	/**
	 * Worn random-swing items (the Jester cape): each on its own timer, PKP goes up or down by its
	 * amount, a coin flip each time. A gain stops at the maximum; a loss can deplete, unless the item is
	 * marked safe, which stops at empty too. Client thread.
	 */
	private void randomPkpSwings()
	{
		if (randomPkpByItem.isEmpty() || !oath.isSworn() || client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return;
		}
		long now = System.currentTimeMillis();
		Set<String> worn = new HashSet<>();
		for (Item item : eq.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			String name = itemName(item.getId());
			int[] r = randomPkpByItem.get(name);
			if (r == null || !worn.add(name))
			{
				continue;
			}
			Long last = randomPkpLastMs.get(name);
			if (last == null)
			{
				// just put on: the first swing comes one interval later
				randomPkpLastMs.put(name, now);
				continue;
			}
			if (now - last < r[1])
			{
				continue;
			}
			randomPkpLastMs.put(name, now);
			double before = pkp;
			final boolean up = stateSaveRng.nextBoolean();
			final double swing = moonScale(r[0]);
			if (r[2] == 1)
			{
				// a safe swing (the Jester cape) stops at the maximum and at empty: no overload, no depletion
				final double step = up ? Math.min(swing, effectiveMax() - pkp) : -Math.min(swing, pkp);
				if ((up && step > 0) || (!up && step < 0))
				{
					setPkp(pkp + step, false, false);
				}
			}
			else
			{
				addPkp(up ? swing : -swing);
			}
			notePkpChange(pkp - before, null);
		}
		// taken off: forget the timer, so putting it back on waits a full interval again
		randomPkpLastMs.keySet().retainAll(worn);
	}

	/** Reads a codex chance table into {chance, target -> PKP off, targets made free}, keyed by lower-case name. */
	private static void parseSpellChances(Map<String, ContentPack.CarriedSpellChance> from, Map<String, Object[]> into)
	{
		into.clear();
		for (Map.Entry<String, ContentPack.CarriedSpellChance> e : from.entrySet())
		{
			ContentPack.CarriedSpellChance c = e.getValue();
			if (e.getKey() == null || c == null || c.chance <= 0)
			{
				continue;
			}
			Map<String, Integer> targets = new HashMap<>();
			if (c.discount != null)
			{
				for (Map.Entry<String, Integer> t : c.discount.entrySet())
				{
					if (t.getKey() != null && t.getValue() != null && t.getValue() > 0)
					{
						targets.put(lc(t.getKey()), t.getValue());
					}
				}
			}
			Set<String> free = new HashSet<>();
			if (c.free != null)
			{
				for (String t : c.free)
				{
					if (t != null && !t.trim().isEmpty())
					{
						free.add(lc(t));
					}
				}
			}
			if (!targets.isEmpty() || !free.isEmpty())
			{
				into.put(lc(e.getKey()),
					new Object[]{Math.min(100, c.chance), targets, free, c.whenPoisoned});
			}
		}
	}

	/**
	 * The chance items for this cast: carried ones (the Airtight pot) from the inventory, worn ones
	 * (the ancient sceptres) from the equipment, and whole sets (the monk robes, Virtus). Each kind of
	 * item, and each set, counts once.
	 *
	 * <p>Every chance of a FREE cast adds up into one roll, the Expeditious bracelet's included: a
	 * 25% set and a 50% sceptre make a 75% chance, capped at 100. A discount (so much PKP off) still
	 * rolls on its own. Sets {@link #freeCastRolled}, so applyCast does not roll the bracelet again.
	 */
	private int carriedChanceDiscount(String spell, int cost)
	{
		freeCastRolled = true;
		if (cost <= 0 || spell == null)
		{
			return cost;
		}
		PsiAction fam = familyForSpell(spell);
		if (fam == null)
		{
			return cost;
		}
		List<String> targets = costTargets(spell.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT), fam);
		int[] pool = {Math.max(0, wornFreeCastChance)};
		cost = rollChances(client.getItemContainer(InventoryID.INVENTORY), carriedChanceByItem, targets, cost, pool);
		cost = rollChances(client.getItemContainer(InventoryID.EQUIPMENT), wornChanceByItem, targets, cost, pool);
		Set<String> worn = wornNames();
		for (Object[] c : setChances)
		{
			if (setWorn(c[3], c[4], c[5], worn) && withinMax(c[3], c[6], worn))
			{
				cost = rollOne(c, targets, cost, pool);
			}
		}
		if (cost > 0 && pool[0] > 0 && stateSaveRng.nextInt(100) < Math.min(100, pool[0]))
		{
			cost = 0;
		}
		return Math.max(0, cost);
	}

	/** True while a cast's free chances have already been rolled, so applyCast skips the bracelet. */
	private boolean freeCastRolled;

	private static void addLowerNames(Set<String> into, List<String> from)
	{
		if (from != null)
		{
			for (String n : from)
			{
				if (n != null && !n.trim().isEmpty())
				{
					into.add(lc(n));
				}
			}
		}
	}

	/** True when any of these items is worn, or carried in the inventory too when {@code carried}. */
	private boolean hasAny(Set<String> names, boolean carried)
	{
		if (names.isEmpty())
		{
			return false;
		}
		for (InventoryID where : carried ? new InventoryID[]{InventoryID.EQUIPMENT, InventoryID.INVENTORY}
			: new InventoryID[]{InventoryID.EQUIPMENT})
		{
			ItemContainer c = client.getItemContainer(where);
			if (c == null)
			{
				continue;
			}
			for (Item item : c.getItems())
			{
				if (item != null && item.getId() > 0 && names.contains(itemName(item.getId())))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The style of the thrall out right now, when its beads are worn or carried; else null. */
	private String beadThrall()
	{
		if (thrallKind == null || System.currentTimeMillis() >= thrallUntilMs)
		{
			thrallKind = null;
			return null;
		}
		return hasAny(thrallBeadNames, true) ? thrallKind : null;
	}

	/** A Resurrect spell was just paid for: that thrall is out for one tick per Magic level. */
	private void noteThrallCast(String spell)
	{
		String s = spell == null ? "" : spell.toLowerCase(Locale.ROOT);
		if (!s.startsWith("resurrect"))
		{
			return;
		}
		thrallKind = s.endsWith("ghost") ? "magic" : s.endsWith("skeleton") ? "ranged" : s.endsWith("zombie") ? "melee" : null;
		thrallUntilMs = System.currentTimeMillis() + Math.max(1, magicLevel()) * 600L;
	}

	/** "air", "water", "earth" or "fire" for an elemental spell, else null. */
	private String elementOf(String spell)
	{
		Set<String> groups = spell == null ? null
			: spellGroupsBySpell.get(spell.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT));
		if (groups == null)
		{
			return null;
		}
		for (String e : new String[]{"air", "water", "earth", "fire"})
		{
			if (groups.contains(e))
			{
				return e;
			}
		}
		return null;
	}

	/** A codex set's pieces: one set of lower-case names per piece, empty pieces dropped. */
	private static List<Set<String>> parsePieces(List<List<String>> from)
	{
		List<Set<String>> pieces = new ArrayList<>();
		if (from == null)
		{
			return pieces;
		}
		for (List<String> piece : from)
		{
			Set<String> names = new HashSet<>();
			if (piece != null)
			{
				for (String n : piece)
				{
					if (n != null && !n.trim().isEmpty())
					{
						names.add(lc(n));
					}
				}
			}
			if (!names.isEmpty())
			{
				pieces.add(names);
			}
		}
		return pieces;
	}

	/** Codex faction names to factions; unknown names are skipped. */
	private static Set<Faction> parseFactions(List<String> from)
	{
		Set<Faction> out = new HashSet<>();
		if (from != null)
		{
			for (String f : from)
			{
				try
				{
					out.add(Faction.valueOf(f.trim().toUpperCase(Locale.ROOT)));
				}
				catch (RuntimeException ignored)
				{
					// not a faction
				}
			}
		}
		return out;
	}

	/** The summed chance, capped at 100, of every worn set with this attack effect. */
	private int setActionChance(String effect)
	{
		if (setActionChances.isEmpty())
		{
			return 0;
		}
		Set<String> worn = wornNames();
		int total = 0;
		for (Object[] a : setActionChances)
		{
			if (effect.equals(a[1]) && setWorn(a[2], a[3], a[4], worn) && withinMax(a[2], a[7], worn))
			{
				total += (Integer) a[0];
			}
		}
		return Math.min(100, total);
	}

	/** "Full set: ", "Any 2 pieces: ", with "(Zaros) " in front when only some gods get it. */
	@SuppressWarnings("unchecked")
	private static String setLabel(List<Set<String>> pieces, int min, Object factions, int max)
	{
		Set<Faction> only = (Set<Faction>) factions;
		String who = "";
		if (only != null && !only.isEmpty())
		{
			List<String> names = new ArrayList<>();
			for (Faction f : only)
			{
				names.add(f.getDisplayName());
			}
			Collections.sort(names);
			who = "(" + String.join("/", names) + ") ";
		}
		if (pieces.size() == 1)
		{
			// a single item, not really a set: "50% chance ..." on its own
			return who;
		}
		if (min <= 0 || min >= pieces.size())
		{
			// a Barrows set that also needs the Amulet of the Damned: told apart from the plain set's
			// own "(full set)" bonus
			final boolean ammy = pieces.stream().anyMatch(p -> p.contains(Txt.t("q27")));
			return who + (ammy ? Txt.t("q28") : "Full set: ");
		}
		return who + (max == min ? "Exactly " + min + " pieces: " : "Any " + min + " pieces: ");
	}

	/** The largest amount among the worn sets with this attack effect (for the "...GainMinus" ones). */
	private int setActionAmount(String effect)
	{
		Set<String> worn = wornNames();
		int best = 0;
		for (Object[] a : setActionChances)
		{
			if (effect.equals(a[1]) && setWorn(a[2], a[3], a[4], worn) && withinMax(a[2], a[7], worn))
			{
				best = Math.max(best, (Integer) a[6]);
			}
		}
		return best;
	}

	/** A set's chance to take PKP off an attack's gain: rolls once, never below 0. */
	private int setGainMinus(String effect, int gain)
	{
		if (gain <= 0)
		{
			return gain;
		}
		int chance = setActionChance(effect);
		if (chance > 0 && stateSaveRng.nextInt(100) < chance)
		{
			return Math.max(0, gain - setActionAmount(effect));
		}
		return gain;
	}

	/** Lower-case names of everything worn right now. */
	private Set<String> wornNames()
	{
		Set<String> worn = new HashSet<>();
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq != null)
		{
			for (Item item : eq.getItems())
			{
				if (item != null && item.getId() > 0)
				{
					worn.add(itemName(item.getId()));
				}
			}
		}
		return worn;
	}

	/**
	 * Is this set worn? {@code pieces} is one name set per piece; {@code min} pieces must be on (0 or
	 * less means all of them); {@code factions}, when not empty, lists the only gods it works for.
	 */
	@SuppressWarnings("unchecked")
	private boolean setWorn(Object pieces, Object min, Object factions, Set<String> worn)
	{
		Set<Faction> only = (Set<Faction>) factions;
		if (only != null && !only.isEmpty() && !only.contains(oath.getFaction()))
		{
			return false;
		}
		List<Set<String>> list = (List<Set<String>>) pieces;
		int need = (Integer) min <= 0 ? list.size() : (Integer) min;
		int have = 0;
		for (Set<String> piece : list)
		{
			if (!Collections.disjoint(piece, worn))
			{
				have++;
			}
		}
		return have >= need;
	}

	/** True unless more than {@code max} pieces are worn (0 = no limit), so a bigger tier takes over. */
	@SuppressWarnings("unchecked")
	private static boolean withinMax(Object pieces, Object max, Set<String> worn)
	{
		if ((Integer) max <= 0)
		{
			return true;
		}
		int have = 0;
		for (Set<String> piece : (List<Set<String>>) pieces)
		{
			if (!Collections.disjoint(piece, worn))
			{
				have++;
			}
		}
		return have <= (Integer) max;
	}

	/** One chance entry against this spell: a free chance joins the pool, a discount rolls now. */
	private int rollOne(Object[] c, List<String> targets, int cost, int[] pool)
	{
		// a poisoned-only chance (the Frog mask) sits out while the player is not poisoned
		int flag = c.length > 7 ? 7 : 3;
		if (c.length > flag && Boolean.TRUE.equals(c[flag]) && !isPoisoned())
		{
			return cost;
		}
		@SuppressWarnings("unchecked") Map<String, Integer> off = (Map<String, Integer>) c[1];
		@SuppressWarnings("unchecked") Set<String> free = (Set<String>) c[2];
		int best = 0;
		boolean makesFree = false;
		for (String t : targets)
		{
			best = Math.max(best, off.getOrDefault(t, 0));
			makesFree |= free.contains(t);
		}
		if (makesFree)
		{
			pool[0] += (Integer) c[0];
		}
		else if (best > 0 && stateSaveRng.nextInt(100) < (Integer) c[0])
		{
			cost -= best;
		}
		return Math.max(0, cost);
	}

	private int rollChances(ItemContainer where, Map<String, Object[]> table, List<String> targets, int cost, int[] pool)
	{
		if (where == null || table.isEmpty())
		{
			return cost;
		}
		Set<String> rolled = new HashSet<>();
		for (Item item : where.getItems())
		{
			if (item == null || item.getId() <= 0)
			{
				continue;
			}
			String name = itemName(item.getId());
			Object[] c = table.get(name);
			if (c != null && rolled.add(name))
			{
				cost = rollOne(c, targets, cost, pool);
			}
		}
		return cost;
	}

	/** The cost before worn equipment: Magic-level cost, then the spell's own, then its family's. */
	private int baseCostForSpell(String name, PsiAction fam)
	{
		String key = name.replaceAll("<[^>]*>", "").trim().toLowerCase(Locale.ROOT);
		int[] byLevel = spellLevelCostByName.get(key);
		if (byLevel != null && magicLevel() >= byLevel[0])
		{
			return byLevel[1];
		}
		Integer own = spellCostByName.get(key);
		if (own != null)
		{
			return own;
		}
		if (fam == PsiAction.CURSE)
		{
			return rules.curseSpellCost();
		}
		return manualCost(fam);
	}

	/** Records a discrete PKP change so it can float up as a popup (ignores tiny/zero changes). */
	/** A sample +25 / -25 pair for the appearance editor's popup preview. Client thread only. */
	void previewPopups()
	{
		long now = System.currentTimeMillis();
		pkpPopups.add(new PkpPopup(25, now, new Color(120, 240, 120), null, PopupSrc.MELEE));
		pkpPopups.add(new PkpPopup(-25, now, new Color(255, 95, 95), null, PopupSrc.MAGIC));
		pkpPopups.add(new PkpPopup(0, now, look.overloadColor(), "OVERLOAD AVERTED", PopupSrc.god(Faction.ZAMORAK)));
		pkpPopups.add(new PkpPopup(0, now, look.depletedColor(), "DEPLETION CLEARED", PopupSrc.RANGED));
	}

	/**
	 * A special attack's crossed swords, or a consumable's own picture (plain: Hitpoints).
	 */
	private PopupSrc effectSrc(int itemId)
	{
		if (specActivation)
		{
			// a special attack: the combat tab's crossed swords, whatever the weapon
			return PopupSrc.SPECIAL;
		}
		return PopupSrc.item(itemId, PopupSrc.CONSUMABLE);
	}

	/** The picture for the cast being charged: always the Magic icon. */
	private PopupSrc castSrc = PopupSrc.MAGIC;

	/** A melee or ranged attack's picture: that style's icon. */
	private PopupSrc attackSrc(String kind)
	{
		return PopupSrc.style(kind);
	}

	/** The newest popup's source and when, so a state it set off can carry the same picture. */
	private PopupSrc lastPopupSrc;
	private long lastPopupMs;

	private void addPopup(PkpPopup p)
	{
		pkpPopups.add(p);
		// a popup with no picture (a random swing, say) leaves the last cause standing
		if (p.src != null)
		{
			lastPopupSrc = p.src;
			lastPopupMs = p.spawnMs;
		}
	}

	/** States last frame, so entering one can be called out once. Unprimed until the first look. */
	private boolean stateAlertsPrimed;
	private boolean wasOverloaded;
	private boolean wasDepleted;
	private boolean wasCritical;
	private boolean wasOn;
	private int wasOverAtk;
	private int wasDepAtk;
	private long wasOverUntil;
	private long wasDepUntil;

	/** Something is about to act on your PKP state: later alerts in this moment carry its picture. */
	private void noteCause(PopupSrc src)
	{
		if (src != null)
		{
			lastPopupSrc = src;
			lastPopupMs = System.currentTimeMillis();
		}
	}

	/**
	 * "OVERLOADED", "DEPLETED" and "CRITICALLY OVERLOADED" up the popup column the moment you enter
	 * that state, with the picture of whatever just moved your PKP into it. Client thread.
	 */
	private void noteStateAlerts()
	{
		final boolean on = oath.isSworn() && rules.isActive();
		final boolean o = on && isOverloaded();
		final boolean d = on && isDepleted();
		final boolean c = on && criticalOverloadActive();
		// swearing, breaking an oath or the rules switching on/off isn't a state change worth calling out
		if (stateAlertsPrimed && on && wasOn && look.pkpPopupsEnabled())
		{
			final long now = System.currentTimeMillis();
			final PopupSrc src = now - lastPopupMs <= 1200L ? lastPopupSrc : null;
			// entering Overloaded, Depleted or Critical Overload is told on your character (glow and
			// floating words), not by the bar or the orb
			// cleared, however it happened: a consumable, a special attack, a bond, or wearing off
			if (wasCritical && !c)
			{
				stateAlert(Txt.t("q29"), look.criticalColor(), src, now);
			}
			if (wasOverloaded && !o)
			{
				stateAlert("OVERLOAD CLEARED", look.overloadColor(), src, now);
			}
			if (wasDepleted && !d)
			{
				stateAlert("DEPLETION CLEARED", look.depletedColor(), src, now);
			}
			// resistance gained: more prevention charges ("+2"), or a longer prevention timer ("+9s")
			final String overGain = gained(overloadImmuneAttacks, wasOverAtk, overloadImmuneUntilMs, wasOverUntil, now);
			if (overGain != null)
			{
				stateAlert(Txt.t("q2a") + overGain, look.overloadColor(), src, now);
			}
			final String depGain = gained(depletionImmuneAttacks, wasDepAtk, depletionImmuneUntilMs, wasDepUntil, now);
			if (depGain != null)
			{
				stateAlert(Txt.t("q2b") + depGain, look.depletedColor(), src, now);
			}
			// PKP frozen: for how long, or for how many attacks
			final boolean moreAttacks = freezeAttacks > wasFreezeAtk;
			final boolean longer = freezeUntilMs - Math.max(wasFreezeUntil, now) > 500L;
			if (moreAttacks || longer)
			{
				final String forHow = moreAttacks
					? freezeAttacks + (freezeAttacks == 1 ? " attack" : " attacks")
					: Math.round((freezeUntilMs - now) / 1000.0) + "s";
				stateAlert("PKP FROZEN " + forHow, FROZEN_COLOR, src, now);
			}
		}
		wasFreezeAtk = freezeAttacks;
		wasFreezeUntil = freezeUntilMs;
		wasOn = on;
		wasOverAtk = overloadImmuneAttacks;
		wasDepAtk = depletionImmuneAttacks;
		wasOverUntil = overloadImmuneUntilMs;
		wasDepUntil = depletionImmuneUntilMs;
		stateAlertsPrimed = client.getGameState() == GameState.LOGGED_IN;
		wasOverloaded = o;
		wasDepleted = d;
		wasCritical = c;
	}

	private static final Color FROZEN_COLOR = new Color(150, 220, 255);
	private int wasFreezeAtk;
	private long wasFreezeUntil;

	/**
	 * What was gained since last frame, as popup text: "+2" for charges (or attacks), "+9s" for a timer
	 * made longer (both: "+2, +9s"), or null for nothing gained.
	 */
	private static String gained(int count, int wasCount, long until, long wasUntil, long now)
	{
		final String n = count > wasCount ? "+" + (count - wasCount) : null;
		final long extra = until - Math.max(wasUntil, now);
		final String t = extra > 500L ? "+" + Math.round(extra / 1000.0) + "s" : null;
		return n != null && t != null ? n + ", " + t : n != null ? n : t;
	}

	private void stateAlert(String text, Color c, PopupSrc src, long now)
	{
		pkpPopups.add(new PkpPopup(0, now, c, text, src));
		if (pkpPopups.size() > 12)
		{
			pkpPopups.remove(0);
		}
	}

	private void notePkpChange(double delta, PopupSrc src)
	{
		// even a change that rounds to nothing (already at the cap) is what tipped a state, so the
		// OVERLOADED / DEPLETED alert that follows still gets this weapon or spell
		noteCause(src);
		if (!look.pkpPopupsEnabled())
		{
			return;
		}
		int d = (int) Math.round(delta);
		if (d == 0)
		{
			return;
		}
		Color c;
		if (isOvercharged() || isDepleted())
		{
			c = barFrameColor();
		}
		else
		{
			c = d > 0 ? new Color(120, 240, 120) : new Color(255, 95, 95);
		}
		addPopup(new PkpPopup(d, System.currentTimeMillis(), c, null, src));
		if (pkpPopups.size() > 12)
		{
			pkpPopups.remove(0);
		}
	}

	List<PkpPopup> pkpPopups()
	{
		return pkpPopups;
	}

	/** A sample cast card for the appearance editor. Client thread only. */
	void previewCastCard(PsiAction fam)
	{
		String name = fam == PsiAction.CURSE ? "Confuse" : fam == PsiAction.COMBAT ? "Wind Wave" : "Melee";
		castCards.add(new CastCard(fam, name, -1, System.currentTimeMillis(), 1f));
		if (castCards.size() > 8)
		{
			castCards.remove(0);
		}
	}

	/** Records a cast so the "Cast cards" mode can drop a dissolving card for it. */
	private void noteCast(PsiAction fam, String spellName, int spriteId)
	{
		if (fam == null || !look.castCardsEnabled())
		{
			return;
		}
		// the card is always labelled with the spell's own spellbook name
		if (spellName == null || spellName.isEmpty())
		{
			return;
		}
		// fire strike is the weakest spell, so its card is rendered at half size
		float scale = spellName.toLowerCase(Locale.ROOT).contains("fire strike") ? 0.5f : 1f;
		castCards.add(new CastCard(fam, spellName, spriteId, System.currentTimeMillis(), scale));
		if (castCards.size() > 8)
		{
			castCards.remove(0);
		}
	}

	List<CastCard> castCards()
	{
		return castCards;
	}

	boolean illegalBehaviorActive()
	{
		return illegalActive;
	}

	/** True while the CRITICAL OVERLOAD punishment is running. */
	/**
	 * Starts the one-time pop-in for the PKP bar.
	 *
	 * <p>A no-op once they are already on screen, so changing god later does not replay the
	 * animation for something the player is already looking at.
	 */
	void beginReveal()
	{
		if (revealStartMs <= 0L)
		{
			revealStartMs = System.currentTimeMillis();
			// The sting rides the same guard as the animation, so it plays exactly when the bar
			// first appears and never again for a god swapped later - the player is already looking
			// at the bar by then, and a sound with nothing to announce is just noise.
			sfx.play(Sfx.OATH_REVEAL, OATH_SOUND_VOLUME);
		}
	}

	/** Hides the bar again, so a reset oath gets the full reveal a second time. */
	void clearReveal()
	{
		revealStartMs = 0L;
	}

	/**
	 * 0 while the bar is hidden, climbing to 1 across the pop-in, then staying at 1.
	 * Overlays treat 0 as "draw nothing".
	 */
	double revealProgress()
	{
		if (revealStartMs <= 0L)
		{
			return 0.0;
		}
		long elapsed = System.currentTimeMillis() - revealStartMs;
		if (elapsed >= RevealAnim.DURATION_MS)
		{
			return 1.0;
		}
		return Math.max(0.0, elapsed / (double) RevealAnim.DURATION_MS);
	}

	boolean criticalOverloadActive()
	{
		return criticalUntilMs > System.currentTimeMillis();
	}

	/**
	 * How much of the 10 ticks is left, 1.0 at the start down to 0.0 at expiry, for the ring drawn
	 * along the PKP bar. Returns 0 when the state is not running.
	 */
	double criticalOverloadRemaining()
	{
		if (!criticalOverloadActive())
		{
			return 0.0;
		}
		long left = criticalUntilMs - System.currentTimeMillis();
		return Math.max(0.0, Math.min(1.0, left / (double) CRITICAL_OVERLOAD_MS));
	}

	/**
	 * The universal lockdown: either the ILLEGAL BEHAVIOR warning or CRITICAL OVERLOAD is up. Both
	 * strip spells, attacks, food and potions and both wear the same yellow treatment; they differ
	 * only in what raised them and what the player sees over the game view.
	 */
	boolean lockdownActive()
	{
		return illegalActive || criticalOverloadActive();
	}

	/** Whether PKP amounts are displayed as raw numbers (true) or percentages of max (false). */
	boolean showPkpNumbers()
	{
		return look.showPkpValue();
	}

	/** A PKP amount as a percentage of max, rounded to the nearest whole number. Display only. */
	int asPercent(double amount)
	{
		int max = effectiveMax();
		return max <= 0 ? 0 : (int) Math.round(amount / max * 100.0);
	}

	/** Formats an unsigned PKP amount for display: raw number, or "N%" of max when values are hidden. */
	String fmtPkp(int amount)
	{
		return showPkpNumbers() ? Integer.toString(amount) : asPercent(amount) + "%";
	}

	/** Formats a signed PKP change for popups: "+N"/"-N", or "+N%"/"-N%" of max when values are hidden. */
	String fmtPkpDelta(int delta)
	{
		if (showPkpNumbers())
		{
			return (delta > 0 ? "+" : "") + delta;
		}
		int pct = asPercent(delta);
		return (pct > 0 ? "+" : "") + pct + "%";
	}

	/**
	 * A monotonically increasing time (ms) for the poison water animation that only advances while the bar is
	 * NOT frozen, so freezing the bar (item/spec) halts the water in place and it resumes on unfreeze. Driven
	 * by the bar overlay, which calls this once per rendered frame.
	 */
	long poisonAnimTime()
	{
		long now = System.currentTimeMillis();
		if (!poisonAnimInit)
		{
			poisonAnimLastMs = now;
			poisonAnimInit = true;
		}
		long elapsed = now - poisonAnimLastMs;
		poisonAnimLastMs = now;
		if (elapsed > 0 && !isPkpFrozen())
		{
			poisonAnimAccumMs += elapsed;
		}
		return poisonAnimAccumMs;
	}

	boolean isPoisoned()
	{
		return rules.poisonCostEnabled() && varp(rules.poisonVarpId()) > 0;
	}

	/** Scales a PKP cost up while poisoned. */
	private int withPoison(int cost)
	{
		if (cost <= 0 || !isPoisoned())
		{
			return cost;
		}
		return (int) Math.round(cost * (1.0 + rules.poisonCostPercent() / 100.0));
	}

	/**
	 * Poison penalty applied to a PKP change from any source (spell, special attack, food/consumable): gains
	 * restore less and losses cost more, by the same poison cost percentage used for spells.
	 */
	private double poisonAdjust(double delta)
	{
		if (delta == 0 || !isPoisoned())
		{
			return delta;
		}
		if (delta > 0)
		{
			// restore less: its own setting, so making poison cost less never quietly changes this
			return delta * Math.max(0.0, 1.0 - rules.poisonRestorePercent() / 100.0);
		}
		return delta * (1.0 + rules.poisonCostPercent() / 100.0); // cost more (delta is negative -> more negative)
	}

	private int magicLevel()
	{
		if (!onClientThread())
		{
			return 1;
		}
		try
		{
			return client.getRealSkillLevel(Skill.MAGIC);
		}
		catch (Exception | LinkageError | AssertionError e)
		{
			return 1;
		}
	}

	/**
	 * Is the current thread the one the client allows its API to be touched from?
	 *
	 * <p>Most of RuneLite's getters assert this, and the assertion throws an {@link AssertionError} -
	 * an Error, not an Exception. A {@code catch (Exception)} does not stop one, so it escapes the
	 * plugin, and RuneLite's answer to a throw out of a lifecycle method is to disable the plugin.
	 * That is exactly what "I turn it on and it turns itself off" looks like.
	 *
	 * <p>The question itself is answered defensively, because asking it before the client exists
	 * must not be the thing that throws.
	 */
	private boolean onClientThread()
	{
		try
		{
			return client != null && client.isClientThread();
		}
		catch (Exception | LinkageError | AssertionError e)
		{
			return false;
		}
	}

	private int effectiveMax()
	{
		// The worn bonus is added to the authored pool before the magic-level scaling, so a god book
		// raises the ceiling by a flat amount whatever the player's Magic level. It is read from a
		// cached total rather than the equipment container, because this is called from the overlays
		// every frame and from the tick loop.
		int base = rules.maxPkp() + wornMaxPkpBonus;
		if (rules.magicScalingEnabled())
		{
			int lvl = magicLevel();
			if (lvl >= 50)
			{
				base += rules.magicBonus50();
			}
			if (lvl >= 75)
			{
				base += rules.magicBonus75();
			}
			if (lvl >= 85)
			{
				base += rules.magicBonus85();
			}
			if (lvl >= 88)
			{
				base += rules.magicBonus88();
			}
			if (lvl >= 90)
			{
				base += rules.magicBonus90();
			}
			if (lvl >= 95)
			{
				base += rules.magicBonus95();
			}
			if (lvl >= 99)
			{
				base += rules.magicBonus99();
			}
		}
		return Math.max(1, base);
	}

	private int overchargeCap()
	{
		return rules.overchargeEnabled() ? effectiveMax() + rules.overchargeHeadroom() : effectiveMax();
	}

	/**
	 * The RuneLite party data the side panel's member views show. Not location (COORD) or vengeance:
	 * nothing here shows them, and location would be sent every tick you walk.
	 */
	private static final PartyDataType[] PARTY_DATA = {
		PartyDataType.CHARACTER_NAME,
		PartyDataType.ENERGY,
		PartyDataType.SPEC,
		PartyDataType.INV,
		PartyDataType.WORN,
		PartyDataType.ACTIVE_PRAYERS,
		PartyDataType.RUNE_POUCH,
		PartyDataType.QUIVER,
	};

	// ============================================================ overlay menus

	/**
	 * RuneLite adds an "Overlay Origin" choice to the Shift + right-click menu of every overlay. The
	 * PKP bar and orb have their own menus and no use for it, so it is taken off theirs. Runs after
	 * RuneLite has added it.
	 */
	@Subscribe(priority = -1)
	public void onMenuOpened(MenuOpened e)
	{
		final Point mouse = client.getMouseCanvasPosition();
		if (mouse == null)
		{
			return;
		}
		final Rectangle orbAt = pkpOrbOverlay.shownBounds();
		final Rectangle barAt = pkpBarShownBounds();
		final boolean over = (orbAt != null && orbAt.contains(mouse.getX(), mouse.getY()))
			|| (barAt != null && barAt.contains(mouse.getX(), mouse.getY()));
		if (!over)
		{
			return;
		}
		for (MenuEntry entry : client.getMenu().getMenuEntries())
		{
			if ("Overlay Origin".equals(entry.getOption()))
			{
				client.getMenu().removeMenuEntry(entry);
			}
		}
	}

	// ============================================================ lunar blessings

	/** Attacks of protection a Lunar blessing gives. */
	private static final int BLESSING_ATTACKS = 2;

	/**
	 * A party member's Lunar spell landed on you. Heal Other: overload and depletion cleared, PKP to 0,
	 * and no depletion for your next 2 attacks. Vengeance Other: no overload for your next 2 attacks.
	 * Client thread.
	 */
	private void blessed(int kind, String from)
	{
		if (!oath.isSworn() || !rules.isActive())
		{
			return;
		}
		if (kind == BattleMagePartyBlessing.MIX || kind == BattleMagePartyBlessing.MIX_BEAR)
		{
			mixCleanse(from, kind == BattleMagePartyBlessing.MIX_BEAR);
			return;
		}
		final long now = System.currentTimeMillis();
		lapseIdleImmunityAttacks(now);
		immunityAttacksExpireMs = now + IMMUNITY_ATTACKS_IDLE_MS;
		final String text;
		if (kind == BattleMagePartyBlessing.HEAL)
		{
			final double before = pkp;
			overloadActive = false;
			overloadFoodUnlockMs = 0L;
			criticalUntilMs = 0L;
			depletedLatch = false;
			// Guthix's balance: anything that ends an overload or depletion leaves you at half
			final boolean half = guthixBalance();
			setPkp(half ? effectiveMax() * 0.5 : 0, false);
			notePkpChange(pkp - before, PopupSrc.MAGIC);
			depletionImmuneAttacks = Math.min(depletionImmuneAttacks + BLESSING_ATTACKS, MAX_PREVENTION_STACKS);
			text = from + Txt.t("q2c") + (half ? "half" : "0")
				+ Txt.t("q2d") + BLESSING_ATTACKS + " attacks.";
		}
		else
		{
			overloadImmuneAttacks = Math.min(overloadImmuneAttacks + BLESSING_ATTACKS, MAX_PREVENTION_STACKS);
			text = from + Txt.t("q2e") + BLESSING_ATTACKS + " attacks.";
		}
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q1l") + text, null);
		// an ally's buff landed: Heal Other rises as embers, Vengeance Other bursts as sparks
		bondFx(kind == BattleMagePartyBlessing.VENGEANCE ? BondFx.SPEC_EFFECT : BondFx.EFFECT_GAINED);
	}

	// ============================================================ snowy knight mix

	/** Least time between two Snowy knight mix messages to the party (a dose takes 3 ticks). */
	private static final long MIX_SEND_GAP_MS = 1_500L;
	private long mixSentMs;

	private boolean isSnowyKnightMix(int itemId)
	{
		final String n = itemName(itemId);
		return n != null && n.toLowerCase(Locale.ROOT).startsWith("snowy knight mix");
	}

	/**
	 * A follower of Saradomin drank a Snowy knight mix: their own overload and depletion are cleared,
	 * and in a multi-combat area the party is told, so anyone the mix also healed (within 2 tiles) is
	 * cleared too. Client thread.
	 */
	private void snowyKnightMixDrunk()
	{
		if (!oath.isSworn() || !rules.isActive() || oath.getFaction() != Faction.SARADOMIN)
		{
			return;
		}
		final Player me = client.getLocalPlayer();
		mixCleanse(null, me != null && wearsBearhead(me));
		final long now = System.currentTimeMillis();
		if (partySync.inParty() && client.getVarbitValue(VarbitID.MULTIWAY_INDICATOR) == 1
			&& now - mixSentMs >= MIX_SEND_GAP_MS)
		{
			mixSentMs = now;
			lunarBlessings.sendMix();
		}
	}

	/** A jarred Snowy knight (released to heal you), not the mix. */
	private boolean isSnowyKnight(int itemId)
	{
		final String n = itemName(itemId);
		return n != null && n.equalsIgnoreCase("snowy knight");
	}

	/** A follower of Saradomin released a Snowy knight: their depletion ends, at 0. Client thread. */
	private void snowyKnightReleased()
	{
		if (!oath.isSworn() || !rules.isActive() || oath.getFaction() != Faction.SARADOMIN || !depletedLatch)
		{
			return;
		}
		final double before = pkp;
		depletedLatch = false;
		setPkp(0, false);
		notePkpChange(pkp - before, PopupSrc.item(ItemID.BUTTERFLY_JAR_SNOWY, PopupSrc.CONSUMABLE));
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q2f"), null);
		bondFx(BondFx.EFFECT_GAINED);
	}

	/** Is this party member a follower of Saradomin in your group? */
	private boolean isSaradominMate(long memberId)
	{
		return isFactionMate(memberId, Faction.SARADOMIN);
	}

	/** Is this party member, in your group and logged in, sworn to this god? */
	private boolean isFactionMate(long memberId, Faction f)
	{
		for (PartySync.Mate m : partySync.mates())
		{
			if (m.memberId == memberId)
			{
				return m.loggedIn && m.faction == f;
			}
		}
		return false;
	}

	/** Followers of Guthix in your group, you included. */
	private int guthixInTeam()
	{
		int n = oath.isSworn() && oath.getFaction() == Faction.GUTHIX ? 1 : 0;
		if (partySync.inParty())
		{
			for (PartySync.Mate m : partySync.mates())
			{
				if (m.loggedIn && m.faction == Faction.GUTHIX)
				{
					n++;
				}
			}
		}
		return n;
	}

	/**
	 * A Snowy knight mix healed you (your own, or a follower of Saradomin's beside you; from is null
	 * for your own): an overload (critical overload included) ends at the full maximum and a
	 * depletion at 0. A follower of Zamorak only has their depletion cleared. Hidden: a follower of
	 * Guthix, or anyone in a group with three followers of Guthix, is left at half instead.
	 */
	/** Seconds of depletion prevention a Snowy knight mix gives when its drinker wears the Bearhead. */
	private static final long MIX_BEAR_PREVENTION_MS = 9_000L;

	/** Is this player wearing the Bearhead? (Its Snowy knight mix bonus is never told in a tooltip.) */
	private boolean wearsBearhead(Player p)
	{
		final PlayerComposition comp = p == null ? null : p.getPlayerComposition();
		if (comp == null)
		{
			return false;
		}
		final int head = comp.getEquipmentId(KitType.HEAD);
		final String n = head > 0 ? itemName(head) : null;
		return n != null && n.equalsIgnoreCase("bearhead");
	}

	private void mixCleanse(String from, boolean bear)
	{
		if (bear)
		{
			// the drinker's Bearhead: 9 s of depletion prevention for everyone the mix reached (the longer timer stands)
			noteCause(PopupSrc.item(ItemID.HUNTER_MIX_SNOWY_1DOSE, PopupSrc.CONSUMABLE));
			depletionImmuneUntilMs = Math.max(depletionImmuneUntilMs, System.currentTimeMillis() + MIX_BEAR_PREVENTION_MS);
		}
		// Saradomin's mix won't lift a follower of Zamorak's overload (or critical overload): only their depletion
		final boolean clearOver = overloadActive && oath.getFaction() != Faction.ZAMORAK;
		if (!clearOver && !depletedLatch)
		{
			return;
		}
		final String over = criticalOverloadActive() ? "critical overload" : "overload";
		final String what = clearOver && depletedLatch ? over + " and depletion"
			: clearOver ? over : "depletion";
		final boolean half = guthixBalance() || guthixInTeam() >= 3;
		final double before = pkp;
		double to = pkp;
		if (clearOver)
		{
			overloadActive = false;
			overloadFoodUnlockMs = 0L;
			criticalUntilMs = 0L;
			to = effectiveMax();
		}
		if (depletedLatch)
		{
			depletedLatch = false;
			to = 0;
		}
		setPkp(half ? effectiveMax() * 0.5 : to, false);
		notePkpChange(pkp - before, PopupSrc.item(ItemID.HUNTER_MIX_SNOWY_1DOSE, PopupSrc.CONSUMABLE));
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q1l")
			+ (from == null ? "Your" : from + "'s") + Txt.t("q2g") + what + ".", null);
		bondFx(BondFx.EFFECT_GAINED);
	}

	// ============================================================ faction-less gear

	/** Worn items the Faction-less may not use, by name; empty when there are none (or not Faction-less). */
	private volatile List<String> factionlessBarred = Collections.emptyList();

	/** Worn items your faction doesn't allow, by name; empty when there are none. Any faction. */
	private volatile List<String> barredWorn = Collections.emptyList();

	/**
	 * Once a game tick: what you are wearing that your faction doesn't allow (gear put on before an
	 * oath, or kept on through a change of faction). While any of it is on, no spell can be cast and
	 * nothing attacked, and party members see you crossed out. The Faction-less also get the blackout.
	 */
	private void checkFactionlessGear()
	{
		final List<String> was = barredWorn;
		if (!oath.isSworn() || !rules.isActive() || oath.inCeremony())
		{
			factionlessBarred = Collections.emptyList();
			barredWorn = Collections.emptyList();
			return;
		}
		final ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			factionlessBarred = Collections.emptyList();
			barredWorn = Collections.emptyList();
			return;
		}
		final List<String> out = new ArrayList<>();
		for (Item item : eq.getItems())
		{
			if (item == null || item.getId() <= 0 || !shouldBlockEquip(item.getId()))
			{
				continue;
			}
			final ItemComposition comp = itemManager.getItemComposition(item.getId());
			out.add(comp == null ? "Item " + item.getId() : comp.getName());
		}
		barredWorn = out.isEmpty() ? Collections.emptyList() : out;
		factionlessBarred = oath.getFaction() == Faction.FACTIONLESS ? barredWorn : Collections.emptyList();
		if (was.isEmpty() && !out.isEmpty())
		{
			client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", Txt.t("q1l")
				+ oath.getFaction().getDisplayName() + Txt.t("q2h") + String.join(", ", out)
				+ Txt.t("q2i"), null);
		}
	}

	/** Whether you are wearing anything your faction doesn't allow. */
	boolean barredGearWorn()
	{
		return !barredWorn.isEmpty();
	}

	/** For the blackout: what has to come off. */
	List<String> factionlessBarredGear()
	{
		return factionlessBarred;
	}

	// ============================================================ moons of peril

	/** Once a game tick: which Moon's chamber you are in (which counts as combat), and the Blood Moon's drain. */
	private void moonTick()
	{
		moon = oath.isSworn() && rules.isActive() ? moons.detect() : MoonsOfPeril.Moon.NONE;
		if (moon != MoonsOfPeril.Moon.NONE)
		{
			// a Moon's chamber always counts as combat, fighting or not: no out-of-combat regen, and
			// nothing that waits for time out of combat (an overload, the ILLEGAL warning) runs down
			long now = System.currentTimeMillis();
			lastCombatMs = now;
			inCombatUntilMs = Math.max(inCombatUntilMs, now + COMBAT_GRACE_MS);
		}
		if (moon == MoonsOfPeril.Moon.BLOOD && pkp > 0 && !isPkpFrozen())
		{
			// drains to empty and stops there: it never depletes you (no popups: it is a steady bleed)
			setPkp(Math.max(0, pkp - MoonsOfPeril.BLOOD_DRAIN_PER_SECOND * TICK_SECONDS), true, false);
		}
	}

	/**
	 * A PKP change as it lands in the Eclipse Moon's chamber: gains shrink to a fifth, other losses to
	 * a quarter. Spell costs are not passed through here: they are paid in full.
	 */
	private double moonScale(double delta)
	{
		if (moon != MoonsOfPeril.Moon.ECLIPSE)
		{
			return delta;
		}
		return delta * (delta > 0 ? MoonsOfPeril.ECLIPSE_GAIN_SCALE : MoonsOfPeril.ECLIPSE_LOSS_SCALE);
	}

	/** The Moon whose chamber you are in, for the bar's border. */
	MoonsOfPeril.Moon activeMoon()
	{
		return moon;
	}

	// ============================================================ party

	/** Your party picture goes out even when you're not logged in (game ticks only run in game). */
	@Schedule(period = 1, unit = ChronoUnit.SECONDS, asynchronous = true)
	public void partyPictureTick()
	{
		partySync.tickAvatar();
		partySync.idleRefresh();
	}

	/** Once a game tick: tells the RuneLite party where your PKP stands (when sharing is on). */
	private void shareWithParty()
	{
		partySync.tickExtras(client.getTickCount());
		if (!partySync.inParty())
		{
			return;
		}
		int state = 0;
		if (isDepleted())
		{
			state |= BattleMagePartyUpdate.DEPLETED;
		}
		if (isOverloaded())
		{
			state |= BattleMagePartyUpdate.OVERLOADED;
		}
		if (criticalOverloadActive())
		{
			state |= BattleMagePartyUpdate.CRITICAL;
		}
		if (barredGearWorn())
		{
			state |= BattleMagePartyUpdate.BARRED_GEAR;
		}
		// for teammates' screens: effect particles on, and which positive effects are running (their
		// particles show on you only when you and they both have particles on and the X-Ray aura, in
		// either style; the bit keeps its old name so older versions still read it)
		if (look.effectParticles() && look.shownAura() == AuraMode.XRAY)
		{
			state |= BattleMagePartyUpdate.IN_GAME;
			// (not the appearance editor's samples)
			for (ActiveEffect fx : look.sampleEffects() ? Collections.<ActiveEffect>emptyList() : activeEffects())
			{
				if (fx.pending)
				{
					continue;
				}
				switch (fx.kind)
				{
					case FREEZE:
						state |= BattleMagePartyUpdate.FX_FREEZE;
						break;
					case OVERLOAD_IMMUNE:
						state |= BattleMagePartyUpdate.FX_OVERLOAD_PROOF;
						break;
					case DEPLETION_IMMUNE:
						state |= BattleMagePartyUpdate.FX_DEPLETION_PROOF;
						break;
					default:
						break;
				}
			}
			if (!look.sampleEffects())
			{
				final double gain = gainScaleNow();
				final double spend = spendScaleNow();
				state |= gain > 1.0 ? BattleMagePartyUpdate.FX_GAIN_MORE : gain < 1.0 ? BattleMagePartyUpdate.FX_GAIN_LESS : 0;
				state |= spend < 1.0 ? BattleMagePartyUpdate.FX_SPEND_LESS : spend > 1.0 ? BattleMagePartyUpdate.FX_SPEND_MORE : 0;
			}
		}
		if (baldWorn)
		{
			state |= BattleMagePartyUpdate.BALD;
		}
		if (lastCastMs > 0 && System.currentTimeMillis() - lastCastMs <= 4000L)
		{
			state |= BattleMagePartyUpdate.CAST_RECENT;
		}
		// always shared while sworn: each player decides for themselves what of the party they see
		boolean share = oath.isSworn();
		Player me = client.getLocalPlayer();
		partySync.tick(share, me == null ? null : me.getName(), oath.getFaction(), state,
			look.shownAura());
	}

	// ============================================================ state queries (overlays)

	/** Where the PKP bar is on screen right now, or null while it isn't showing. */
	Rectangle pkpBarShownBounds()
	{
		return barOverlay.shownBounds();
	}

	int getMaxPkp()
	{
		return effectiveMax();
	}

	int getCurrentPkp()
	{
		return (int) Math.round(pkp);
	}

	int minSpellCost()
	{
		return Math.min(rules.combatSpellCost(), rules.curseSpellCost());
	}

	// Immunity no longer hides a state that is already running: gaining an immunity while overloaded
	// or depleted ends that state outright (see activateSpecEffect), and while an immunity is up the
	// matching state can never be entered. So the latches are the whole answer.
	boolean isDepleted()
	{
		return depletedLatch;
	}

	boolean isOverloaded()
	{
		return overloadActive;
	}

	/** Eating is locked while overloaded, and for a short tail after the overload clears (e.g. via casting). */
	private boolean foodLockedByOverload()
	{
		return (isOverloaded() || System.currentTimeMillis() < overloadFoodUnlockMs);
	}

	boolean isOvercharged()
	{
		return pkp > effectiveMax();
	}

	/**
	 * Every timed effect currently active on the PKP bar, in a stable order (freeze, overload immunity,
	 * depletion immunity). Empty when nothing is running. Immunity and freeze state is held on the player,
	 * not the weapon, so these survive weapon switches, logouts of the interface, and gear swaps - only
	 * elapsed time and attacks spent tick them down.
	 */
	List<ActiveEffect> activeEffects()
	{
		List<ActiveEffect> out = new ArrayList<>();
		final long now = System.currentTimeMillis();

		// A sample set for the appearance editor, so badge size and the border segments can be
		// judged without having to trigger the effects.
		if (look.sampleEffects())
		{
			out.add(new ActiveEffect(EffectKind.FREEZE, FROZEN_FRAME, 4200L, 0, false));
			out.add(new ActiveEffect(EffectKind.OVERLOAD_IMMUNE, look.overloadColor(), 0L, 3, false));
			out.add(new ActiveEffect(EffectKind.DEPLETION_IMMUNE, look.depletedColor(), 6000L, 2, false));
			out.add(new ActiveEffect(EffectKind.DRUNK, DRUNK_GOLD, 21000L, 0, false, 3, ""));
			out.add(new ActiveEffect(EffectKind.SURGE, SURGE_RED, 4800L, 0, false, 0, "x2"));
			return out;
		}

		long freezeMs = Math.max(0L, freezeUntilMs - now);
		if (freezeMs > 0 || freezeAttacks > 0)
		{
			out.add(new ActiveEffect(EffectKind.FREEZE, FROZEN_FRAME, freezeMs, freezeAttacks, false));
		}
		else if (freezePending())
		{
			// armed by a spec or consumable, waiting for the next attack or cast to start it
			out.add(new ActiveEffect(EffectKind.FREEZE, FROZEN_FRAME,
				pendingFreezeSeconds * 1000L, pendingFreezeAttacks, true));
		}

		// attack-count immunity counts down its idle clock alongside its attacks
		long idleMs = Math.max(0L, immunityAttacksExpireMs - now);
		int overAtk = idleMs > 0 ? overloadImmuneAttacks : 0;
		int depAtk = idleMs > 0 ? depletionImmuneAttacks : 0;
		long overMs = Math.max(Math.max(0L, overloadImmuneUntilMs - now), overAtk > 0 ? idleMs : 0L);
		if (overMs > 0 || overAtk > 0)
		{
			out.add(new ActiveEffect(EffectKind.OVERLOAD_IMMUNE, look.overloadColor(), overMs, overAtk, false));
		}

		long depMs = Math.max(Math.max(0L, depletionImmuneUntilMs - now), depAtk > 0 ? idleMs : 0L);
		if (depMs > 0 || depAtk > 0)
		{
			out.add(new ActiveEffect(EffectKind.DEPLETION_IMMUNE, look.depletedColor(), depMs, depAtk, false));
		}

		int sips = drunkSipsActive();
		if (sips > 0)
		{
			out.add(new ActiveEffect(EffectKind.DRUNK, DRUNK_GOLD, Math.max(0L, drunkUntilMs - now), 0, false, sips, ""));
		}

		// One SURGE badge for a drink's gain / spend scale, labelled with the gain multiplier when that
		// is running and the spend one otherwise, and timed to whichever lasts longer.
		boolean gainOn = now < gainScaleUntilMs && gainScale != 1.0;
		boolean spendOn = now < spendScaleUntilMs && spendScale != 1.0;
		if (gainOn || spendOn)
		{
			double shown = gainOn ? gainScale : spendScale;
			long left = Math.max(gainOn ? gainScaleUntilMs - now : 0L, spendOn ? spendScaleUntilMs - now : 0L);
			out.add(new ActiveEffect(EffectKind.SURGE, SURGE_RED, left, 0, false, 0, multiplierLabel(shown)));
		}
		return out;
	}

	/** Gold for the alcohol badge and its bar segment. */
	static final Color DRUNK_GOLD = new Color(0xF2, 0xB8, 0x2B);
	/** Red for a drink's gain / spend surge. */
	static final Color SURGE_RED = new Color(0xFF, 0x4A, 0x3A);

	/** A drink's PKP gain scale while it runs (1.0 when none). */
	double gainScaleNow()
	{
		return System.currentTimeMillis() < gainScaleUntilMs ? gainScale : 1.0;
	}

	/** A drink's PKP spend scale while it runs (1.0 when none). */
	double spendScaleNow()
	{
		return System.currentTimeMillis() < spendScaleUntilMs ? spendScale : 1.0;
	}

	/** A positive effect's colour, as its badge and particles use it (for a teammate's effects too). */
	Color effectColor(EffectKind kind)
	{
		switch (kind)
		{
			case FREEZE:
				return FROZEN_FRAME;
			case OVERLOAD_IMMUNE:
				return look.overloadColor();
			case DEPLETION_IMMUNE:
				return look.depletedColor();
			case SURGE:
				return look.overchargeColor();
			default:
				return Color.WHITE;
		}
	}

	/** "x2", "x1.5", "x0.5" - a multiplier without a trailing ".0". */
	private static String multiplierLabel(double m)
	{
		String n = Math.abs(m - Math.round(m)) < 0.001
			? Long.toString(Math.round(m))
			: String.format(Locale.ROOT, "%.2f", m).replaceAll("0+$", "");
		return "x" + n;
	}

	/** True while the bank interface is open - the PKP bar steps out of its way. Client thread. */
	boolean bankOpen()
	{
		Widget bank = client.getWidget(rules.bankWidgetGroup(), rules.bankWidgetChild());
		return bank != null && !bank.isHidden();
	}

	/** The PKP bar's current frame colour, reflecting frozen / depleted / overcharged / overload state. */
	Color barFrameColor()
	{
		// the appearance editor's sample states take the frame with them
		if (look.sampleOvercharge())
		{
			return look.overchargeColor();
		}
		switch (look.sample())
		{
			case DEPLETED:
				return look.depletedColor();
			case OVERLOAD:
			case CRITICAL:
				return look.overloadColor();
			default:
				break;
		}
		if (isPkpFrozen())
		{
			return FROZEN_FRAME;
		}
		if (isDepleted())
		{
			return look.depletedColor();
		}
		if (isOvercharged())
		{
			return look.overchargeColor();
		}
		if (isOverloaded())
		{
			return look.overloadColor();
		}
		return new Color(230, 230, 230, 220);
	}

	private double baseRegenPerTick()
	{
		return (double) effectiveMax() / Math.max(1, rules.oocRestoreSeconds()) * TICK_SECONDS;
	}

	/** Current steady-state PKP regen rate per tick (OOC incl. sit bonus, plus prayer averaged). */
	double currentRegenPerTick()
	{
		if (isPkpFrozen() || pkp >= effectiveMax())
		{
			return 0;
		}
		double rate = 0;
		long now = System.currentTimeMillis();
		if (rules.oocRegenEnabled() && now - lastCombatMs > rules.oocThresholdMs())
		{
			double perTick = baseRegenPerTick();
			if (rules.sitDoublesRegen() && isSitting())
			{
				perTick *= 2.0;
			}
			rate += perTick * wornRegenFactor;
		}
		return rate;
	}

	boolean regenActive()
	{
		return currentRegenPerTick() > 0.001;
	}

	/** Regen rate relative to the base out-of-combat rate (1.0 = base, 2.0 = sit-doubled, ...). */
	double regenIntensity()
	{
		double base = baseRegenPerTick();
		if (base <= 0)
		{
			return 1.0;
		}
		return Math.max(0.3, Math.min(3.5, currentRegenPerTick() / base));
	}

	/**
	 * The hover text for a spell in the spellbook or the autocast list: its PKP cost as a cast would
	 * charge it right now (worn discounts, poison, drinks and the Cursed amulet of magic included).
	 * Null for anything that costs nothing, or before an oath is sworn. The Expeditious bracelet's
	 * chance of a free cast is a roll, so it is left out.
	 */
	String spellTooltipFor(MenuEntry me)
	{
		if (me == null || !rules.isActive())
		{
			return null;
		}
		for (String c : spellCandidates(me))
		{
			if (familyForSpell(c) == null)
			{
				continue;
			}
			int cost = (int) Math.round(withPoison(costForSpell(c)) * spendMultiplier());
			if (cost <= 0)
			{
				return null;
			}
			return Txt.t("q2j") + signedPkp(-cost) + " per cast";
		}
		return null;
	}

	String tooltipFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		final String name = itemName(itemId);

		// Blocked gear: say why it can't be used instead of a PKP value.
		switch (blockKind(itemId))
		{
			// gear the magic-attack gate stops reads the same as the god's own ban
			case FACTION_WEAPON:
			case FACTION_GEAR:
			case WEAPON:
			case ARMOR:
				return oath.getFaction() == Faction.FACTIONLESS
					? Txt.t("q2k")
					: Txt.t("q2l") + godName() + ")</col>";
			case POWERED_STAFF:
				return Txt.t("q2m");
			default:
				break;
		}

		Integer restore = restoreAmount(itemId);
		if (restore == null)
		{
			restore = alcoholPkp(itemId);
		}
		Integer adv = weaponAdvAmount(itemId);
		Integer spec = specDeltaFor(itemId);
		Integer cDelta = consumableDeltaFor(itemId);
		boolean quest = isQuestItem(itemId, name);
		boolean ranged = isRangedWeapon(itemId);
		Integer rangedGain = rangedRestoreAmount(itemId);
		boolean over = isOverchargeSource(itemId);
		boolean staff = isWieldableStaff(itemId);
		boolean weaponException = weaponExceptionIds.contains(itemId) || weaponExceptionNames.contains(name);

		List<String> lines = new ArrayList<>();
		// First, because it is the reason every rule below it does not apply.
		if (quest)
		{
			lines.add(Txt.t("q2n"));
		}
		if (restore != null)
		{
			pk(lines, signedPkp(restore) + " on use"
				+ (over && restore >= 0 ? Txt.t("q2o") : ""));
		}
		// configurable consumable effect: numeric change (a pure 0 shows only its status effect below)
		if (cDelta != null && cDelta != 0)
		{
			pk(lines, signedPkp(cDelta) + " on use"
				+ (over && cDelta >= 0 ? Txt.t("q2o") : ""));
		}
		// PKP per melee auto-attack - same wording for every weapon class. An advantageous value
		// wins; otherwise any wieldable melee weapon (staff, listed exception or one that cleared the
		// gate) shows the base melee restore, which is what it really pays. Listed alongside any spec.
		// (Any weapon that passed the gear check - an Adamant dagger, say - earns the base restore, which
		// is exactly what restoreForEquippedWeapon pays it.)
		Integer perHit = adv != null ? adv
			: staff || weaponException || (isMeleeWieldable(itemId) && !ranged && !isPacifistItem(itemId))
			? Integer.valueOf(rules.meleeRestore()) : null;
		// a powered staff has no melee attack of its own: its line is the cost per attack below
		if (perHit != null && !poweredAttackCost.containsKey(name))
		{
			pk(lines, signedPkp(perHit) + " per melee attack");
		}
		// PKP per block for anything worn in the shield slot. Same rule order as blockGain, minus the
		// "what is equipped right now" checks (empty slot / two-handed weapon), which a tooltip can't know.
		if (isShieldSlotItem(itemId))
		{
			int perBlock = blockAmountForItem(itemId);
			int swing = isNoBlockPkpItem(itemId) ? 0 : rules.blockSwing();
			String amount = swing > 0 ? signedPkp(perBlock - swing) + " or " + signedPkp(perBlock + swing)
				: signedPkp(perBlock);
			pk(lines, amount + " per block"
				+ ((perBlock != 0 || swing > 0) && isShieldPkpOff(itemId) ? Txt.t("q2p") : ""));
		}
		Map<String, Integer> wornCosts = wornSpellCostByItem.get(name);
		if (wornCosts != null)
		{
			for (Map.Entry<String, Integer> t : wornCosts.entrySet())
			{
				pk(lines, overrideChange(t.getKey(), t.getValue()) + " while worn");
			}
		}
		// raised maximum PKP (Magic cape, Kandarin headgear)
		Integer maxUp = maxPkpItemIds.get(itemId);
		if (maxUp == null)
		{
			maxUp = maxPkpItemNames.get(name);
		}
		if (maxUp != null && maxUp != 0)
		{
			pk(lines, (maxUp > 0 ? "+" : "") + maxUp + Txt.t("q2q"));
		}
		// a god staff names what your god's cape does for the spell it casts
		String capeSpell = GOD_STAFF_SPELL.get(name);
		if (capeSpell != null)
		{
			String cape = name.substring(0, name.indexOf(' ')) + " cape";
			Map<String, Integer> capeCosts = wornSpellCostByItem.get(cape);
			Integer capeCost = capeCosts == null ? null : capeCosts.get(capeSpell);
			if (capeCost != null)
			{
				pk(lines, overrideChange(capeSpell.toLowerCase(Locale.ROOT), capeCost)
					+ " with your " + costTargetLabel(cape) + " worn");
			}
		}
		Map<String, Integer> wornOff = wornSpellDiscountByItem.get(name);
		if (wornOff != null)
		{
			for (Map.Entry<String, Integer> t : wornOff.entrySet())
			{
				pk(lines, minusChange(t.getKey(), t.getValue()) + " while worn");
			}
		}
		// an item in three or more sets (the Amulet of the Damned) gets one summary line instead of
		// every set's effects and piece list (see addSetPieceLists)
		final boolean manySets = setListingsWith(name).size() >= 3;
		// set effects are gathered apart and go last, straight above the set's piece list
		final List<String> setLines = new ArrayList<>();
		for (Object[] c : manySets ? Collections.<Object[]>emptyList() : setChances)
		{
			@SuppressWarnings("unchecked") List<Set<String>> pieces = (List<Set<String>>) c[3];
			if (pieces.stream().noneMatch(p -> p.contains(name)))
			{
				continue;
			}
			chanceLines(setLines, setLabel(pieces, (Integer) c[4], c[5], (Integer) c[6]), c, "",
				Boolean.TRUE.equals(c[7]) ? " while poisoned" : "");
		}
		for (Object[] a : manySets ? Collections.<Object[]>emptyList() : setActionChances)
		{
			@SuppressWarnings("unchecked") List<Set<String>> pieces = (List<Set<String>>) a[2];
			if (pieces.stream().noneMatch(p -> p.contains(name)))
			{
				continue;
			}
			final String fx = String.valueOf(a[1]);
			final String key = SET_ACTION_TIPS.get(fx);
			String what = key == null ? fx : fx.equals("blockPercent") ? Txt.t(key) + (Integer) a[6] / 100.0 + "x as much PKP"
				: fx.equals("hitRestore") ? Txt.t(key) + a[6] + Txt.t("q2z")
				: fx.endsWith("GainMinus") ? Txt.t(key) + a[6] + " less PKP" : Txt.t(key);
			boolean always = (Integer) a[0] >= 100 || "doubleOrHalfMelee".equals(a[1]);
			pk(setLines, setLabel(pieces, (Integer) a[3], a[4], (Integer) a[7])
				+ (always ? "" : a[0] + "% chance ") + what);
		}
		if (thrallBeadNames.contains(name))
		{
			if (beadMagicPercent != 100)
			{
				lines.add(Txt.t("q33") + percentChange("all", beadMagicPercent));
			}
			if (beadMeleePercent != 100)
			{
				lines.add(Txt.t("q34") + beadMeleePercent + "% PKP");
			}
			if (beadRangedPercent != 100)
			{
				lines.add(Txt.t("q35") + beadRangedPercent + "% PKP");
			}
		}
		if (elementSwapNames.contains(name))
		{
			lines.add(Txt.t("q36"));
			if (elementSwapBuffer > 0)
			{
				lines.add(Txt.t("q37") + elementSwapBuffer + " vs depletion");
			}
		}
		Integer poweredCost = poweredAttackCost.get(name);
		if (poweredCost != null)
		{
			lines.add(Txt.t("q38") + poweredCost + " per attack");
		}
		int[] swing = randomPkpByItem.get(name);
		if (swing != null)
		{
			String every = swing[1] == 1000 ? "second" : (swing[1] % 1000 == 0 ? (swing[1] / 1000) + " seconds" : swing[1] + " ms");
			lines.add(Txt.t("q39") + swing[0] + " or -" + swing[0] + " at random every " + every + " while worn"
				+ (swing[2] == 1 ? Txt.t("q3a") : ""));
		}
		for (Object[] chance : new Object[][]{carriedChanceByItem.get(name), wornChanceByItem.get(name)})
		{
			if (chance == null)
			{
				continue;
			}
			String when = (chance == carriedChanceByItem.get(name) ? " while carried" : " while worn")
				+ (Boolean.TRUE.equals(chance[3]) ? " and poisoned" : "");
			chanceLines(lines, "", chance, when, when);
		}
		for (Object[] set : manySets ? Collections.<Object[]>emptyList() : setBonusList)
		{
			@SuppressWarnings("unchecked") Set<String> pieces = (Set<String>) set[1];
			if (pieces.contains(name))
			{
				@SuppressWarnings("unchecked") Map<String, Integer> pct = (Map<String, Integer>) set[3];
				for (Map.Entry<String, Integer> t : pct.entrySet())
				{
					pk(setLines, set[0] + ": " + percentChange(t.getKey(), t.getValue()));
				}
				if ((Boolean) set[7])
				{
					pk(setLines, set[0] + Txt.t("q3b"));
				}
				if ((Integer) set[8] > 0)
				{
					pk(setLines, set[0] + ": " + set[8] + Txt.t("q3c"));
				}
				if ((Integer) set[5] > 0 || (Integer) set[6] > 0)
				{
					pk(setLines, set[0] + ": buffer " + bufferText((Integer) set[5], (Integer) set[6]));
				}
				@SuppressWarnings("unchecked") Map<String, Integer> minusTip = (Map<String, Integer>) set[4];
				for (Map.Entry<String, Integer> t : minusTip.entrySet())
				{
					pk(setLines, set[0] + ": " + minusChange(t.getKey(), t.getValue()));
				}
			}
		}
		int[] bonusTip = wornBonusByName.get(name);
		if (bonusTip != null)
		{
			if (bonusTip[0] != 0)
			{
				pk(lines, signedPkp(bonusTip[0]) + Txt.t("q3d"));
			}
			if (bonusTip[1] != 0)
			{
				pk(lines, signedPkp(bonusTip[1]) + Txt.t("q3e"));
			}
			if (bonusTip[2] != 100)
			{
				lines.add(Txt.t("q3f") + signedPct(bonusTip[2]));
			}
			if (bonusTip[3] != 100)
			{
				lines.add(Txt.t("q3g") + signedPct(bonusTip[3]));
			}
		}
		int[] chanceTip = chanceByName.get(name);
		if (chanceTip != null)
		{
			if (chanceTip[0] > 0)
			{
				pk(lines, chanceTip[0] + "% chance: " + freeChange("all") + " while worn");
			}
			if (chanceTip[1] > 0)
			{
				pk(lines, chanceTip[1] + Txt.t("q3h"));
			}
		}
		if (wildernessImmuneNames.contains(name))
		{
			lines.add(Txt.t("q3i"));
		}
		Integer firstSip = firstSipByName.get(name);
		if (firstSip != null)
		{
			setLines.add(Txt.t("q3j") + firstSip + Txt.t("q3k"));
			setLines.add(Txt.t("q3l"));
		}
		Map<String, Object[]> optTip = optionEffectsByName.get(name);
		if (optTip != null)
		{
			for (Map.Entry<String, Object[]> o : optTip.entrySet())
			{
				int d = (Integer) o.getValue()[0];
				if (d != 0)
				{
					pk(lines, signedPkp(d) + " per " + Character.toUpperCase(o.getKey().charAt(0)) + o.getKey().substring(1));
				}
			}
		}
		Integer critCooldown = criticalSaveByName.get(name);
		if (critCooldown != null)
		{
			lines.add(Txt.t("q3m") + (critCooldown / 60) + " min");
		}
		Integer tipGamble = hitGambleByName.get(name);
		if (tipGamble != null)
		{
			lines.add(Txt.t("q3n") + tipGamble + " or -" + tipGamble);
		}
		ContentPack.Decay tipDecay = decayByName.get(name);
		if (tipDecay != null)
		{
			lines.add(Txt.t("q39") + tipDecay.first + Txt.t("q3o") + Math.round(tipDecay.factor * 100)
				+ Txt.t("q3p") + (tipDecay.neverOverload ? "; never overloads" : ""));
		}
		int[] saveChance = stateSaveByName.get(name);
		if (saveChance != null)
		{
			int sides = saveChance[2];
			String what = ((sides & SAVE_OVERLOAD) != 0 && (sides & SAVE_DEPLETION) != 0) ? Txt.t("q3q")
				: (sides & SAVE_OVERLOAD) != 0 ? "overload" : (sides & SAVE_DEPLETION) != 0 ? "depletion" : "";
			if (!what.isEmpty())
			{
				pk(lines, saveChance[0] + Txt.t("q3r") + what);
			}
			if ((sides & SAVE_CRITICAL) != 0)
			{
				pk(lines, saveChance[0] + Txt.t("q3s"));
			}
		}
		// PKP buffer: how much further a cast or a gain may overreach before the state trips
		int[] buffer = pkpBufferFor(itemId);
		if (buffer != null && (buffer[0] > 0 || buffer[1] > 0))
		{
			lines.add(Txt.t("q3t") + (buffer[0] == buffer[1] ? "+" + buffer[0] + Txt.t("q3u") : bufferText(buffer[0], buffer[1])));
		}
		SpecEffect specFx = specEffectFor(itemId);
		boolean gamble = specFx != null && specFx.hasGamble();
		// A gamble weapon's spec is described by its Gamble line alone: a flat "+0" next to it is noise.
		if (spec != null && !(gamble && spec == 0))
		{
			// "(overcharge)" marks only weapons dedicated to overcharging (the codex's overchargeItems),
			// never a gamble weapon, even though any spec gain can overcharge in play.
			pk(lines, signedPkp(spec) + Txt.t("q3v")
				+ (rules.overchargeEnabled() && over && !gamble && spec > 0 ? Txt.t("q2o") : ""));
		}
		// Status effects (freeze / immunity / multiplier / clear) from consumables and spec weapons.
		// Shown even with no numeric PKP change, e.g. the Tea flask (restores 0 but clears states).
		addEffectLines(lines, consumableEffectFor(itemId), itemId, " on use");
		ContentPack.Alcohol booze = rules.alcohol();
		if (booze != null && (alcoholIds.contains(itemId) || alcoholNames.contains(name)))
		{
			lines.add(Txt.t("q3w") + booze.perSipPercent + "% per sip for " + booze.seconds
				+ "s (up to -" + booze.perSipPercent * booze.maxSips + "%)</col>");
		}
		Integer spellCost = spellCostItemIds.get(itemId);
		if (spellCost == null)
		{
			spellCost = spellCostItemNames.get(name);
		}
		if (spellCost != null && spellCost != 100)
		{
			lines.add("<col=ff7a6a>" + percentChange("all", spellCost) + " while worn</col>");
		}
		addEffectLines(lines, specEffectFor(itemId), itemId, Txt.t("q3v"));
		if (isPacifistItem(itemId))
		{
			lines.add(Txt.t("q3x"));
		}
		if (ranged)
		{
			if (rules.rangedRestoreEnabled() && rangedGain != null && rangedGain != 0)
			{
				pk(lines, signedPkp(rangedGain) + " per ranged hit");
			}
			else
			{
				lines.add(Txt.t("q3y"));
			}
		}
		lines.addAll(setLines);
		addSetPieceLists(lines, name);
		if (lines.isEmpty())
		{
			return null;
		}
		return String.join("</br>", lines);
	}

	/** One tooltip line with the blue "PKP" tag in front. */
	private static void pk(List<String> lines, String text)
	{
		pk(lines, text);
	}

	/** A spell-chance entry's lines: its cost cuts ({@code offWhen} after each), then its free casts. */
	private void chanceLines(List<String> into, String set, Object[] c, String offWhen, String freeWhen)
	{
		@SuppressWarnings("unchecked") Map<String, Integer> off = (Map<String, Integer>) c[1];
		@SuppressWarnings("unchecked") Set<String> free = (Set<String>) c[2];
		off.forEach((k, v) -> pk(into, set + c[0] + "% chance: " + minusChange(k, v) + offWhen));
		for (String t : free)
		{
			pk(into, set + c[0] + "% chance: " + freeChange(t) + freeWhen);
		}
	}

	/** "+5 vs overload, +10 vs depletion", leaving out a side that is 0. */
	private static String bufferText(int over, int dep)
	{
		return (over > 0 ? "+" + over + " vs overload" : "") + (over > 0 && dep > 0 ? ", " : "")
			+ (dep > 0 ? "+" + dep + " vs depletion" : "");
	}

	/** A percent-of-normal as a change: 150 is "+50%", 80 is "-20%". */
	private static String signedPct(int pct)
	{
		return (pct - 100 > 0 ? "+" : "") + (pct - 100) + "%";
	}

	/** The set attack effects that read as a fixed phrase (text keys); the rest add an amount. */
	private static final Map<String, String> SET_ACTION_TIPS = new HashMap<>();

	static
	{
		final String[] pairs = {"doubleMeleeGain", "q2r", "noRangedGain", "q2s", "noMeleeGain", "q2t",
			"noRangedPkp", "q2u", "noPkpChange", "q2v", "doubleBlock", "q2w", "blockPercent", "q2x",
			"hitRestore", "q2y", "doubleOrHalfMelee", "q30", "meleeGainMinus", "q31", "rangedGainMinus", "q32"};
		for (int i = 0; i < pairs.length; i += 2)
		{
			SET_ACTION_TIPS.put(pairs[i], pairs[i + 1]);
		}
	}

	// ============================================================ set piece lists (tooltips)

	/** One set as a tooltip lists it: its title and its pieces, each piece's names (first = shown). */
	private static final class SetListing
	{
		String title;
		final List<List<String>> pieces;

		SetListing(String title, List<List<String>> pieces)
		{
			this.title = title;
			this.pieces = pieces;
		}
	}

	/** Every set with two or more pieces, once each however many codex entries share its pieces. */
	private final List<SetListing> setListings = new ArrayList<>();

	private static final String SET_TITLE_COLOUR = "ffd100";
	private static final String SET_WORN_COLOUR = "ffffff";
	private static final String SET_MISSING_COLOUR = "8f8f8f";

	/**
	 * WoW-style, under an item's own lines: for each set it belongs to, the set's name with how many
	 * pieces you wear out of all of them, then every piece - bright if worn, grey if not.
	 */
	private void addSetPieceLists(List<String> lines, String tipName)
	{
		final List<SetListing> mine = setListingsWith(tipName);
		if (mine.isEmpty())
		{
			return;
		}
		if (mine.size() >= 3)
		{
			lines.add("<col=" + SET_TITLE_COLOUR + Txt.t("q3z") + orList(setNamesWithout(mine, tipName))
				+ " set</col>");
			return;
		}
		final Set<String> worn = wornNames();
		for (SetListing set : mine)
		{
			int have = 0;
			final List<String> rows = new ArrayList<>();
			for (List<String> piece : set.pieces)
			{
				boolean on = false;
				for (String n : piece)
				{
					if (worn.contains(n.toLowerCase(Locale.ROOT)))
					{
						on = true;
						break;
					}
				}
				if (on)
				{
					have++;
				}
				rows.add("<col=" + (on ? SET_WORN_COLOUR : SET_MISSING_COLOUR) + ">  " + pieceLabel(piece) + "</col>");
			}
			lines.add("<col=" + SET_TITLE_COLOUR + ">" + set.title + " (" + have + "/" + set.pieces.size() + ")</col>");
			lines.addAll(rows);
		}
	}

	/**
	 * How one piece reads in the list: its first name, with "(or another)" when the piece can be a
	 * different item altogether (any demonbane weapon, Elite void as well as Void), not just a version.
	 */
	private static String pieceLabel(List<String> piece)
	{
		final String stem = pieceStem(piece.get(0));
		for (String n : piece)
		{
			if (!pieceStem(n).equals(stem))
			{
				return piece.get(0) + " (or another)";
			}
		}
		return piece.get(0);
	}

	/** The listed sets this item is a piece of. */
	private List<SetListing> setListingsWith(String tipName)
	{
		final List<SetListing> out = new ArrayList<>();
		if (tipName == null || tipName.isEmpty())
		{
			return out;
		}
		for (SetListing set : setListings)
		{
			boolean mine = false;
			for (List<String> piece : set.pieces)
			{
				for (String n : piece)
				{
					if (n.equalsIgnoreCase(tipName))
					{
						mine = true;
						break;
					}
				}
			}
			if (mine)
			{
				out.add(set);
			}
		}
		return out;
	}

	/**
	 * The sets' names without this item in them: "Dharok's set + Amulet of the Damned" seen from the
	 * amulet is just "Dharok's".
	 */
	private static List<String> setNamesWithout(List<SetListing> sets, String tipName)
	{
		final List<String> out = new ArrayList<>();
		for (SetListing set : sets)
		{
			String t = set.title.replaceAll("(?i)\\s*\\+\\s*" + Pattern.quote(tipName), "");
			t = t.replaceAll("(?i)\\s+(set|armour|robes)$", "").trim();
			if (!t.isEmpty() && !out.contains(t))
			{
				out.add(t);
			}
		}
		return out;
	}

	/** "a", "a or b", "a, b or c". */
	private static String orList(List<String> names)
	{
		if (names.size() <= 1)
		{
			return names.isEmpty() ? "" : names.get(0);
		}
		return String.join(", ", names.subList(0, names.size() - 1)) + " or " + names.get(names.size() - 1);
	}

	/** A name's stem for grouping one piece's versions: no Barrows wear number, no (or)/(l)/(i)..., no Twisted/Light/Dark. */
	private static String pieceStem(String name)
	{
		String n = lc(name);
		n = n.replaceAll("(\\s*\\([^)]*\\))+$", "");
		n = n.replaceAll("\\s+(100|75|50|25|0)$", "");
		n = n.replaceAll(Txt.t("q40"), "");
		return n.trim();
	}

	/** A codex set name tidied for a title: "Ancestral robes (3)" and "Granite (2) melee" lose the count. */
	private static String setTitle(String raw)
	{
		String t = raw == null ? "" : raw.replaceAll(Txt.t("q41"), "").replaceAll("\\s+", " ").trim();
		return t.isEmpty() ? "Set" : t;
	}

	/** Builds {@link #setListings} from the codex's three kinds of set. */
	private void rebuildSetListings()
	{
		setListings.clear();
		final Map<String, SetListing> byPieces = new LinkedHashMap<>();
		// cost sets: a flat list of names, one piece's versions grouped by their stem
		for (Map.Entry<String, ContentPack.SetBonus> e : rules.setBonuses().entrySet())
		{
			final ContentPack.SetBonus b = e.getValue();
			if (b == null || b.pieces == null)
			{
				continue;
			}
			final Map<String, List<String>> groups = new LinkedHashMap<>();
			for (String n : b.pieces)
			{
				if (n != null && !n.trim().isEmpty())
				{
					groups.computeIfAbsent(pieceStem(n), k -> new ArrayList<>()).add(n.trim());
				}
			}
			addListing(byPieces, b.name != null && !b.name.trim().isEmpty() ? b.name : e.getKey(), new ArrayList<>(groups.values()));
		}
		// chance sets: already one list per piece
		for (Map.Entry<String, ContentPack.SetActionChance> e : rules.setActionChances().entrySet())
		{
			if (e.getValue() != null)
			{
				addListing(byPieces, e.getKey(), cleanPieces(e.getValue().pieces));
			}
		}
		for (Map.Entry<String, ContentPack.SetSpellChance> e : rules.setSpellChances().entrySet())
		{
			if (e.getValue() != null)
			{
				addListing(byPieces, e.getKey(), cleanPieces(e.getValue().pieces));
			}
		}
		// the bear set (Bearhead, Bear feet): its pieces are the alcohol first-sip items
		final ContentPack.Alcohol sips = rules.alcohol();
		if (sips != null && sips.firstSipItems != null)
		{
			final List<List<String>> bear = new ArrayList<>();
			for (String n : sips.firstSipItems.keySet())
			{
				if (n != null && !n.trim().isEmpty())
				{
					bear.add(new ArrayList<>(Collections.singletonList(n.trim())));
				}
			}
			addListing(byPieces, "Bear set", bear);
		}
		setListings.addAll(byPieces.values());
	}

	private static List<List<String>> cleanPieces(List<List<String>> from)
	{
		final List<List<String>> out = new ArrayList<>();
		if (from != null)
		{
			for (List<String> piece : from)
			{
				final List<String> names = new ArrayList<>();
				if (piece != null)
				{
					for (String n : piece)
					{
						if (n != null && !n.trim().isEmpty())
						{
							names.add(n.trim());
						}
					}
				}
				if (!names.isEmpty())
				{
					out.add(names);
				}
			}
		}
		return out;
	}

	/**
	 * One set into the listing, unless it is a single item. A set with the same pieces as one already in
	 * (Ancestral robes (2) and (3), Granite melee and ranged) is listed once, under the words their
	 * names share ("Granite").
	 */
	private static void addListing(Map<String, SetListing> byPieces, String rawTitle, List<List<String>> pieces)
	{
		if (pieces.size() < 2)
		{
			return;
		}
		final List<String> stems = new ArrayList<>();
		for (List<String> p : pieces)
		{
			stems.add(pieceStem(p.get(0)));
		}
		Collections.sort(stems);
		final String key = String.join("|", stems);
		final String title = setTitle(rawTitle);
		final SetListing had = byPieces.get(key);
		if (had == null)
		{
			byPieces.put(key, new SetListing(title, pieces));
			return;
		}
		had.title = sharedWords(had.title, title);
	}

	/** The leading words two titles share ("Granite melee", "Granite ranged" -> "Granite"), or the first. */
	private static String sharedWords(String a, String b)
	{
		if (a.equalsIgnoreCase(b))
		{
			return a;
		}
		final String[] x = a.split(" ");
		final String[] y = b.split(" ");
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < Math.min(x.length, y.length) && x[i].equalsIgnoreCase(y[i]); i++)
		{
			out.append(i > 0 ? " " : "").append(x[i]);
		}
		return out.length() > 0 ? out.toString() : a;
	}

	/** "+N"/"-N" (or "+N%/-N%"), with the sign chosen by the value so a negative never prints "+-N". */
	private String signedPkp(int v)
	{
		return (v >= 0 ? "+" : "-") + fmtPkp(Math.abs(v));
	}

	/** Appends human-readable lines for a status effect (used by both consumables and spec weapons). */
	private void addEffectLines(List<String> lines, SpecEffect fx, int sourceItemId, String when)
	{
		if (fx == null || !fx.any())
		{
			return;
		}
		if (fx.freezeSeconds > 0 || fx.freezeAttacks > 0)
		{
			if (fx.freezeSeconds > 0)
			{
				lines.add(Txt.t("q42") + fx.freezeSeconds + "s" + when + "</col>");
			}
			if (fx.freezeAttacks > 0)
			{
				lines.add(Txt.t("q42") + fx.freezeAttacks
					+ plural(fx.freezeAttacks, " attack") + when + "</col>");
			}
			Set<String> paired = sustainSpellsFor(sourceItemId);
			if (paired != null)
			{
				// The duration above is a ceiling on these: say what has to keep happening for the
				// freeze to actually reach it.
				lines.add(paired.isEmpty()
					? Txt.t("q43")
					: Txt.t("q44") + String.join(", ", paired)
						+ Txt.t("q45"));
				lines.add(Txt.t("q46"));
			}
		}
		if (fx.overloadImmuneSeconds > 0)
		{
			lines.add(Txt.t("q47") + fx.overloadImmuneSeconds + "s" + when + "</col>");
		}
		if (fx.overloadImmuneAttacks > 0)
		{
			lines.add(Txt.t("q47") + fx.overloadImmuneAttacks + plural(fx.overloadImmuneAttacks, " attack") + when + "</col>");
		}
		if (fx.depletionImmuneSeconds > 0)
		{
			lines.add(Txt.t("q48") + fx.depletionImmuneSeconds + "s" + when + "</col>");
		}
		if (fx.depletionImmuneAttacks > 0)
		{
			lines.add(Txt.t("q48") + fx.depletionImmuneAttacks + plural(fx.depletionImmuneAttacks, " attack") + when + "</col>");
		}
		if (fx.clearOverload || fx.clearDepletion)
		{
			String what = (fx.clearOverload && fx.clearDepletion) ? Txt.t("q49")
				: fx.clearOverload ? "overload" : "depletion";
			lines.add(Txt.t("q4a") + what + when + Txt.t("q4b"));
		}
		else if (fx.setHalf)
		{
			lines.add(Txt.t("q4c") + when + "</col>");
		}
		if (fx.hasGamble())
		{
			// Plain text only: the overlay does not decode HTML entities, so no &plusmn; here.
			if (fx.randomLoss == 0)
			{
				lines.add(Txt.t("q4d") + fx.randomGain + " PKP / +0 PKP" + when + "</col>");
			}
			else if (fx.randomGain == fx.randomLoss)
			{
				lines.add(Txt.t("q4e") + fx.randomGain + " PKP" + when + "</col>");
			}
			else
			{
				lines.add(Txt.t("q4d") + fx.randomGain + " PKP / -" + fx.randomLoss + " PKP" + when + "</col>");
			}
		}
		if (fx.freezeNowSeconds > 0)
		{
			lines.add(Txt.t("q42") + fx.freezeNowSeconds + "s" + when + "</col>");
		}
		if (fx.gainSeconds > 0)
		{
			lines.add(Txt.t("q4f") + multiplierLabel(fx.gainPercent / 100.0) + " for "
				+ fx.gainSeconds + "s (sips stack)" + when + "</col>");
		}
		if (fx.spendSeconds > 0)
		{
			lines.add(Txt.t("q4g") + multiplierLabel(fx.spendPercent / 100.0) + " for "
				+ fx.spendSeconds + "s (sips stack)" + when + "</col>");
		}
		if (fx.criticalOverload)
		{
			lines.add(Txt.t("q4h") + when + "</col>");
		}
		if (fx.chaosSeconds > 0)
		{
			lines.add(Txt.t("q4i") + fx.chaosEvery + "s for " + fx.chaosSeconds
				+ Txt.t("q4j") + when + "</col>");
		}
		if (fx.forceDepletion)
		{
			lines.add(Txt.t("q4k") + when + "</col>");
		}
	}

	private static String plural(int n, String unit)
	{
		return unit + (n == 1 ? "" : "s");
	}

	/** A wieldable magic staff/wand (used so its tooltip can show the base melee PKP-on-hit gain). */
	private boolean isWieldableStaff(int itemId)
	{
		if (itemId <= 0)
		{
			return false;
		}
		String n = itemName(itemId);
		return n.contains("staff") || n.contains("staves") || n.contains("wand")
			|| n.contains("trident") || n.contains("sceptre") || n.contains("scepter");
	}

	// ============================================================ pkp mutation

	private void applyCast(int cost)
	{
		applyCast(cost, null);
	}

	/**
	 * Spend a cast's cost.
	 *
	 * @param spellName the spell being cast, when it is known; a sustained freeze needs the name to
	 *                  tell a paired god spell from anything else
	 */
	private void applyCast(int cost, String spellName)
	{
		// drinks and the Cursed amulet of magic scale what this cast costs
		cost = (int) Math.round(cost * spendMultiplier());
		// a worn chance item (Expeditious bracelet) may make this cast free - unless this cast's free
		// chances were already pooled and rolled together (carriedChanceDiscount)
		if (!freeCastRolled && cost > 0 && wornFreeCastChance > 0 && stateSaveRng.nextInt(100) < wornFreeCastChance)
		{
			cost = 0;
		}
		freeCastRolled = false;
		// an armed freeze starts here, before any PKP moves, so this cast's cost is the one it cancels
		startPendingFreeze();
		// ...and this cast either renews a sustained freeze or breaks it
		noteSustainAction(true, spellName, equippedWeaponId());

		// another mage attack while still depleted, before recovering to full (the resolution condition)
		if (rules.illegalRepeatActions() && attackMode && isDepleted())
		{
			fireIllegal(Txt.t("q4l"));
		}
		lastCastMs = System.currentTimeMillis();
		double before = pkp;
		boolean wasDepleted = depletedLatch;
		double spill = cost > 0 && !isPkpFrozen() ? cost - pkp : 0;
		if (pkp > 0)
		{
			// a cast costing more than twice your remaining PKP triggers depletion outright. A worn PKP
			// buffer counts as PKP you still have for this check, so it widens how far a cast may
			// overreach. It only helps from a positive bar: casting from empty still depletes.
			boolean bigOverspend = rules.bigMoveTriggers() && !depletionImmune()
				&& cost > 2 * (before + wornBufferDepletion + setBufferDepletion + castBufferExtra);
			// the buffer was what kept this cast from depleting: say so
			if (!bigOverspend && !wasDepleted && wornBufferDepletion + setBufferDepletion + castBufferExtra > 0 && rules.bigMoveTriggers()
				&& !depletionImmune() && cost > 2 * before)
			{
				noteAverted(AVERTED_DEPLETION, castSrc);
			}
			// a worn save item may catch it: the cast still empties the bar, but no depletion
			if (bigOverspend && !wasDepleted && rollStateSave(SAVE_DEPLETION))
			{
				bigOverspend = false;
				noteAverted(AVERTED_DEPLETION, castSrc);
			}
			// a worn Cowbell amulet with PKP in its full-side store Replenishes it to stop the depletion
			if (bigOverspend && !wasDepleted && cowbellAutoSave(-1))
			{
				bigOverspend = false;
				spill = cost - pkp;
			}
			if (bigOverspend && !wasDepleted && shieldOfFaith())
			{
				bigOverspend = false;
			}
			// deduct the cost; a cast from a positive value cannot be driven below 0 (no punishment)
			setPkp(Math.max(0, pkp - cost), false);
			if (bigOverspend && !depletedLatch)
			{
				depletedLatch = true;
			}
		}
		else
		{
			// already empty: the cast goes negative and triggers the depletion punishment - unless a
			// worn save item catches it, in which case the bar simply stays empty
			boolean wouldDeplete = cost > 0 && !wasDepleted && !depletionImmune() && !isPkpFrozen();
			if (wouldDeplete && rollStateSave(SAVE_DEPLETION))
			{
				setPkp(Math.min(0, pkp), false);
				noteAverted(AVERTED_DEPLETION, castSrc);
			}
			else
			{
				setPkp(pkp - cost, false);
			}
		}
		if (cost > 0 && !isPkpFrozen())
		{
			boolean wentUnder = !wasDepleted && depletedLatch;
			noteSpill(spill > 0 && !wentUnder, -1, spill);
		}
		// casting clears the overload lockout instantly, but eating stays locked for a few more seconds
		if (overloadActive)
		{
			overloadActive = false;
			overloadFoodUnlockMs = System.currentTimeMillis() + OVERLOAD_FOOD_MS;
		}
		ancientAccord();
		consumeImmunityAttacks();
	}

	private void addPkp(double delta)
	{
		setPkp(pkp + delta, false);
	}

	private void addPkpOver(double delta)
	{
		setPkp(pkp + delta, true);
	}

	/** True while a special attack's effect is being paid (not a consumable's). */
	private boolean specActivation;

	/**
	 * Special-attack (and consumable) PKP change. May overcharge (above max), never triggers the
	 * depletion punishment. One exception for special attacks: a GAIN while already overcharged
	 * overloads - the overcharge burns off back to the maximum, exactly as a melee overload does.
	 */
	private void addPkpSpec(double delta, boolean canOvercharge)
	{
		delta = moonScale(delta);
		if (specActivation && delta > 0 && pkp > effectiveMax() && !isPkpFrozen() && !overloadImmune()
			&& !cowbellAutoSave(1))
		{
			overloadActive = true;
			setPkp(effectiveMax(), false);
			lastCombatMs = System.currentTimeMillis();
			return;
		}
		setPkp(pkp + delta, canOvercharge, false);
	}

	private void setPkp(double v, boolean allowOver)
	{
		setPkp(v, allowOver, true);
	}

	private void setPkp(double v, boolean allowOver, boolean canDeplete)
	{
		if (isPkpFrozen())
		{
			return;
		}
		// The immunities only keep the player out of the STATES. They are not a freeze: PKP is still spent
		// and still earned while either is up.
		//  - Depletion immunity: costs are paid in full down to empty, but the pool cannot go under 0 and
		//    the DEPLETED latch cannot set.
		//  - Overload immunity: gains still land (clamped at the max as usual, or the overcharge cap where
		//    allowed); the OVERLOADED state is withheld where it is decided - handleAttackRestore and
		//    addPkpSpec - so nothing extra is needed here.
		boolean depImmune = depletionImmune();
		// a worn Cowbell amulet Replenishes to stop a fresh depletion; what it adds lifts the result,
		// which then stops at empty at the lowest
		if (canDeplete && !depImmune && !depletedLatch && v < 0 && v < pkp)
		{
			double was = pkp;
			if (cowbellAutoSave(-1))
			{
				v = Math.max(0, v + (pkp - was));
			}
		}
		// Saradomin's Shield of Faith: the first fresh depletion every 15 seconds stops at empty
		if (canDeplete && !depImmune && !depletedLatch && v < 0 && shieldOfFaith())
		{
			v = 0;
		}
		int max = effectiveMax();
		double hi = allowOver ? overchargeCap() : Math.max(max, pkp);
		double lo = depImmune ? Math.min(0, pkp) : -max;
		pkp = Math.max(lo, Math.min(hi, v));
		updateLatches(canDeplete && !depImmune);
	}

	private void updateLatches(boolean canDeplete)
	{
		boolean was = depletedLatch;
		if (canDeplete && pkp < 0)
		{
			depletedLatch = true;
		}
		if (pkp >= effectiveMax())
		{
			depletedLatch = false;
		}
		if (!was && depletedLatch)
		{
		}
	}

	private Integer restoreAmount(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Integer byId = restoreIds.get(itemId);
		return byId != null ? byId : restoreNames.get(itemName(itemId));
	}

	private Integer weaponAdvAmount(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Integer byId = weaponAdvIds.get(itemId);
		return byId != null ? byId : weaponAdvNames.get(itemName(itemId));
	}

	private Integer specDeltaFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Integer byId = specDeltaIds.get(itemId);
		return byId != null ? byId : specDeltaNames.get(itemName(itemId));
	}

	private SpecEffect specEffectFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		SpecEffect byId = specEffectIds.get(itemId);
		return byId != null ? byId : specEffectNames.get(itemName(itemId));
	}

	private Integer consumableDeltaFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Integer byId = consumableDeltaIds.get(itemId);
		return byId != null ? byId : consumableDeltaNames.get(itemName(itemId));
	}

	private SpecEffect consumableEffectFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		SpecEffect byId = consumableEffectIds.get(itemId);
		return byId != null ? byId : consumableEffectNames.get(itemName(itemId));
	}

	private void activateSpecEffect(SpecEffect fx, long now)
	{
		activateSpecEffect(fx, now, null, false, -1);
	}

	/**
	 * Fire a special attack's or a consumable's whole effect, in the one order that makes sense.
	 *
	 * <p>The PKP movements happen in a fixed sequence, and the sequence is the point of this method:
	 *
	 * <ol>
	 *   <li><b>arm</b> the freeze and immunity timers - no PKP moves - except that an immunity
	 *       gained while overloaded or depleted ends that state instead (overload to max, depletion
	 *       to 0) and is not granted;</li>
	 *   <li><b>clear</b> an active overload or depletion, which RESETS the pool to 50% of max;</li>
	 *   <li><b>pay</b> the flat delta;</li>
	 *   <li><b>roll</b> the gamble.</li>
	 * </ol>
	 *
	 * <p>Steps 3 and 4 come after step 2 because the clear is an assignment, not an adjustment: it
	 * puts the pool AT half, discarding whatever was there. A weapon written {@code CO+CD} with a
	 * +50 delta used to pay the 50 and then have it thrown away by the reset, so the delta was
	 * invisible on exactly the weapons that most wanted it. Now the reset is the floor the gain is
	 * paid onto.
	 *
	 * @param pkpDelta       the flat PKP change (already poison-adjusted, hence a double), or
	 *                       null when there is none
	 * @param canOvercharge  whether that flat change may push the pool past its cap
	 * @param sourceItemId   the weapon or consumable this came from, or -1 when unknown; it decides
	 *                       whether a freeze is the timed kind or the sustained kind
	 */
	private void activateSpecEffect(SpecEffect fx, long now, Double pkpDelta, boolean canOvercharge,
		int sourceItemId)
	{
		noteCause(effectSrc(sourceItemId));
		if (fx == null)
		{
			// No effects, but a delta still has to land.
			if (pkpDelta != null)
			{
				double beforeOnly = pkp;
				addPkpSpec(pkpDelta, canOvercharge);
				notePkpChange(pkp - beforeOnly, effectSrc(sourceItemId));
			}
			return;
		}
		// A timed freeze starts ticking right away, in combat or out of it, so its seconds are never
		// banked for later. A freeze counted in attacks is still armed here and starts at the next
		// attack or cast - see startPendingFreeze() - and that first action is itself frozen.
		// A freeze on a weapon with a sustained-freeze pairing is an ordinary timed freeze with an
		// extra way to die: the authored F number is its CEILING, and breaking the pairing ends it
		// early. So the duration machinery below is shared with every other freeze, and the pairing
		// only adds the early-out - which is why F200s on a god staff means "200 seconds at most,
		// and only while you keep using it properly".
		boolean wantsFreeze = fx.freezeSeconds > 0 || fx.freezeAttacks > 0;
		if (fx.freezeSeconds > 0)
		{
			freezeUntilMs = Math.max(freezeUntilMs, now + fx.freezeSeconds * 1000L);
		}
		if (fx.freezeAttacks > 0)
		{
			pendingFreezeAttacks = Math.max(pendingFreezeAttacks, fx.freezeAttacks);
		}
		if (wantsFreeze && isSustainWeapon(sourceItemId))
		{
			pendingSustainWeaponId = sourceItemId;
		}
		// Any immunity (overload or depletion) gained while already OVERLOADED or DEPLETED is spent ending
		// that state instead of being granted: an overload ends at the full maximum, a depletion ends at
		// exactly 0. This is an assignment, made directly so a running freeze cannot swallow it.
		boolean grantsImmunity = fx.overloadImmuneSeconds > 0 || fx.overloadImmuneAttacks > 0
			|| fx.depletionImmuneSeconds > 0 || fx.depletionImmuneAttacks > 0;
		if (grantsImmunity && (overloadActive || depletedLatch))
		{
			double beforeEnd = pkp;
			if (overloadActive)
			{
				overloadActive = false;
				overloadFoodUnlockMs = 0L;
				pkp = guthixBalance() ? effectiveMax() * 0.5 : effectiveMax();
			}
			else
			{
				depletedLatch = false;
				pkp = guthixBalance() ? effectiveMax() * 0.5 : 0;
			}
			notePkpChange(pkp - beforeEnd, effectSrc(sourceItemId));
		}
		else
		{
			if (fx.overloadImmuneSeconds > 0)
			{
				overloadImmuneUntilMs = Math.max(overloadImmuneUntilMs, now + fx.overloadImmuneSeconds * 1000L);
			}
			if (fx.overloadImmuneAttacks > 0 || fx.depletionImmuneAttacks > 0)
			{
				// anything left over that had already gone idle lapses first, then the clock starts over
				lapseIdleImmunityAttacks(now);
				immunityAttacksExpireMs = now + IMMUNITY_ATTACKS_IDLE_MS;
			}
			if (fx.overloadImmuneAttacks > 0)
			{
				overloadImmuneAttacks = Math.min(overloadImmuneAttacks + fx.overloadImmuneAttacks, MAX_PREVENTION_STACKS);
			}
			if (fx.depletionImmuneSeconds > 0)
			{
				depletionImmuneUntilMs = Math.max(depletionImmuneUntilMs, now + fx.depletionImmuneSeconds * 1000L);
			}
			if (fx.depletionImmuneAttacks > 0)
			{
				depletionImmuneAttacks = Math.min(depletionImmuneAttacks + fx.depletionImmuneAttacks, MAX_PREVENTION_STACKS);
			}
		}
		// clear an active overload and/or depletion, resetting PKP to 50% of max
		boolean doClearO = fx.clearOverload && overloadActive;
		boolean doClearD = fx.clearDepletion && depletedLatch;
		if (doClearO || doClearD)
		{
			double before = pkp;
			if (doClearO)
			{
				overloadActive = false;
				overloadFoodUnlockMs = 0L;
			}
			if (doClearD)
			{
				depletedLatch = false;
			}
			setPkp(effectiveMax() * 0.5, false);
			notePkpChange(pkp - before, effectSrc(sourceItemId));
		}
		else if (fx.setHalf)
		{
			double before = pkp;
			setPkp(effectiveMax() * 0.5, false, false);
			notePkpChange(pkp - before, effectSrc(sourceItemId));
		}

		// ---- and only now does PKP get paid, onto whatever the clear left behind ----

		if (pkpDelta != null)
		{
			double beforeDelta = pkp;
			addPkpSpec(pkpDelta, canOvercharge);
			notePkpChange(pkp - beforeDelta, effectSrc(sourceItemId));
		}

		// The gamble, resolved once per activation and last of all. A win may overcharge, exactly
		// like the flat delta above it; a loss spends from the pool without latching DEPLETED,
		// because that punishment belongs to ordinary attacks and casts, not to a special attack.
		if (fx.hasGamble())
		{
			boolean win = rng.nextBoolean();
			int amount = win ? fx.randomGain : -fx.randomLoss;
			double beforeRoll = pkp;
			// a win past the maximum is an overcharge, always - never clamped away
			addPkpSpec(amount, win);
			notePkpChange(pkp - beforeRoll, effectSrc(sourceItemId));
		}

		applyTimedEffects(fx, now);
		// a PKP effect gained: sparks from a special attack, rising embers from anything else
		if (fx.any())
		{
			bondFx(specActivation ? BondFx.SPEC_EFFECT : BondFx.EFFECT_GAINED);
		}
	}

	/**
	 * The effects that land last, after every PKP movement above: an immediate freeze (so it locks in
	 * the PKP this item just gave), the timed gain / spend scales, and the critical states.
	 */
	private void applyTimedEffects(SpecEffect fx, long now)
	{
		if (fx.freezeNowSeconds > 0)
		{
			freezeUntilMs = Math.max(freezeUntilMs, now + fx.freezeNowSeconds * 1000L);
		}
		// A second dose of the same scale while it is still running adds its time to what is left,
		// rather than restarting the clock. A different scale replaces it.
		if (fx.gainSeconds > 0)
		{
			double scale = fx.gainPercent / 100.0;
			boolean running = now < gainScaleUntilMs && gainScale == scale;
			gainScale = scale;
			gainScaleUntilMs = (running ? gainScaleUntilMs : now) + fx.gainSeconds * 1000L;
		}
		if (fx.spendSeconds > 0)
		{
			double scale = fx.spendPercent / 100.0;
			boolean running = now < spendScaleUntilMs && spendScale == scale;
			spendScale = scale;
			spendScaleUntilMs = (running ? spendScaleUntilMs : now) + fx.spendSeconds * 1000L;
		}
		// CRITICAL OVERLOAD from a drink: straight into overload with the bar full, then the lockdown.
		// Overload immunity keeps the player out of it, exactly as it keeps them out of overload.
		if (fx.criticalOverload && !overloadImmune())
		{
			depletedLatch = false;
			overloadActive = true;
			pkp = Math.max(pkp, effectiveMax());
			fireCriticalOverload("drink");
		}
		// DP (the Keg of beer): straight into ordinary DEPLETION, whatever immunity was up. It lasts
		// exactly as long as any depletion: until the bar recovers to full.
		// X: the chaos starts at once and rolls again every few seconds (see onGameTick)
		if (fx.chaosSeconds > 0)
		{
			chaosUntilMs = now + fx.chaosSeconds * 1000L;
			chaosEveryMs = fx.chaosEvery * 1000L;
			chaosNextMs = now;
			rollChaos(now);
		}
		if (fx.forceDepletion && !isPkpFrozen())
		{
			clearDepletionImmunity();
			overloadActive = false;
			criticalUntilMs = 0L;
			depletedLatch = true;
			lastCombatMs = now;
		}
	}

	/** One roll of the chaos: PKP becomes a random 1-99, and the next roll is booked. */
	private void rollChaos(long now)
	{
		chaosNextMs = now + Math.max(600L, chaosEveryMs);
		if (isPkpFrozen())
		{
			return;
		}
		double before = pkp;
		pkp = 1 + stateSaveRng.nextInt(99);
		notePkpChange(pkp - before, null);
	}

	/**
	 * Starts a freeze that was armed by a spec or consumable. Called at the very top of every attack and
	 * cast, before any PKP is added or spent, so the action that starts the freeze is the first one frozen
	 * and its own gain or loss is cancelled.
	 */
	private void startPendingFreeze()
	{
		if (pendingFreezeSeconds <= 0 && pendingFreezeAttacks <= 0 && pendingSustainWeaponId <= 0)
		{
			return;
		}
		long now = System.currentTimeMillis();
		if (pendingFreezeSeconds > 0)
		{
			freezeUntilMs = Math.max(freezeUntilMs, now + pendingFreezeSeconds * 1000L);
			pendingFreezeSeconds = 0;
		}
		if (pendingFreezeAttacks > 0)
		{
			freezeAttacks = Math.max(freezeAttacks, pendingFreezeAttacks);
			pendingFreezeAttacks = 0;
		}
		if (pendingSustainWeaponId > 0)
		{
			sustainFreezeWeaponId = pendingSustainWeaponId;
			sustainFreezeActionMs = now;
			pendingSustainWeaponId = -1;
		}
	}

	/** True while a freeze is armed but has not been triggered by an attack or cast yet. */
	private boolean freezePending()
	{
		return (pendingFreezeSeconds > 0 || pendingFreezeAttacks > 0 || pendingSustainWeaponId > 0);
	}

	/**
	 * A gain or cost that landed: a clean spill past either end is caught in full by the Cowbell
	 * amulet, if that side is neither full nor cooling down. Only a catch makes the amulet glint.
	 */
	private void noteSpill(boolean spilled, int side, double amount)
	{
		if (!spilled || amount <= 0 || !cowbellCatching(side))
		{
			return;
		}
		swellSide = side;
		swellFraction = Math.min(0.6, amount / Math.max(1.0, effectiveMax()));
		swellStartMs = System.currentTimeMillis();
		// the amulet takes in everything that spilled
		double caught = amount;
		if (side > 0)
		{
			storedOver = Math.min(SPILL_STORE_MAX, storedOver + caught);
		}
		else
		{
			storedUnder = Math.min(SPILL_STORE_MAX, storedUnder + caught);
		}
	}

	/** Can this side of the amulet take in a spill right now? */
	boolean cowbellCatching(int side)
	{
		long now = System.currentTimeMillis();
		return side > 0
			? now >= overCooldownUntilMs && storedOver < SPILL_STORE_MAX
			: now >= underCooldownUntilMs && storedUnder < SPILL_STORE_MAX;
	}

	/** How much of this side's cooldown is left, 0..1 (0 when it is catching again). */
	double cowbellCooldown(int side)
	{
		long until = side > 0 ? overCooldownUntilMs : underCooldownUntilMs;
		long left = until - System.currentTimeMillis();
		return left <= 0 ? 0.0 : Math.min(1.0, left / (double) COWBELL_COOLDOWN_MS);
	}

	/** PKP caught past full, 0..SPILL_STORE_MAX. */
	double storedOver()
	{
		return storedOver;
	}

	/** PKP caught past empty, 0..SPILL_STORE_MAX. */
	double storedUnder()
	{
		return storedUnder;
	}

	/** Whether the Cowbell amulet shows its two spill gauges: only while sworn. */
	boolean showCowbellGauges()
	{
		return oath.isSworn();
	}

	static boolean isCowbell(int itemId)
	{
		return WiseOldMan.isCowbellId(itemId);
	}

	long zapStartMs()
	{
		return zapStartMs;
	}

	int zapSide()
	{
		return zapSide;
	}

	void noteBarBounds(Rectangle r)
	{
		barScreenBounds = r == null ? null : new Rectangle(r);
	}

	Rectangle barScreenBounds()
	{
		return barScreenBounds;
	}

	/** Replenish: the whole full-side store is spent, filling the bar as far as it goes (never past full). */
	private void replenishPkp()
	{
		if (storedOver < 1 || isPkpFrozen())
		{
			return;
		}
		double before = pkp;
		pkp = Math.max(pkp, Math.min(effectiveMax(), pkp + storedOver));
		storedOver = 0;
		overCooldownUntilMs = System.currentTimeMillis() + COWBELL_COOLDOWN_MS;
		cowbellCombatReset();
		zap(1);
		notePkpChange(pkp - before, PopupSrc.item(ItemID.COWBELL_AMULET));
	}

	/** Exhume: the whole empty-side store is spent, draining the bar as far as it goes (never below zero). */
	private void exhumePkp()
	{
		if (storedUnder < 1 || isPkpFrozen())
		{
			return;
		}
		double before = pkp;
		pkp = Math.min(pkp, Math.max(0, pkp - storedUnder));
		storedUnder = 0;
		underCooldownUntilMs = System.currentTimeMillis() + COWBELL_COOLDOWN_MS;
		cowbellCombatReset();
		zap(-1);
		notePkpChange(pkp - before, PopupSrc.item(ItemID.COWBELL_AMULET));
	}

	/**
	 * A Replenish or Exhume (by hand or on its own) counts as combat: every timer that waits on time
	 * out of combat starts over. That holds off out-of-combat regen, keeps an overload, CRITICAL
	 * OVERLOAD and the ILLEGAL warning from clearing, keeps the spell symbol up, and keeps a sustained
	 * freeze and any unused attack-count immunity from going idle. Client thread only.
	 */
	private void cowbellCombatReset()
	{
		long now = System.currentTimeMillis();
		lastCombatMs = now;
		inCombatUntilMs = Math.max(inCombatUntilMs, now + COMBAT_GRACE_MS);
		if (sustainFreezeWeaponId > 0)
		{
			sustainFreezeActionMs = now;
		}
		if ((overloadImmuneAttacks > 0 || depletionImmuneAttacks > 0) && now < immunityAttacksExpireMs)
		{
			immunityAttacksExpireMs = now + IMMUNITY_ATTACKS_IDLE_MS;
		}
	}

	private void zap(int side)
	{
		zap(side, false);
	}

	private void zap(int side, boolean fromPlayer)
	{
		zapSide = side;
		zapFromPlayer = fromPlayer;
		zapStartMs = System.currentTimeMillis();
	}

	boolean zapFromPlayer()
	{
		return zapFromPlayer;
	}

	/** Whether the Cowbell amulet is in the worn neck slot (not just carried). Client thread only. */
	private boolean cowbellWorn()
	{
		ItemContainer eq = client.getItemContainer(InventoryID.EQUIPMENT);
		if (eq == null)
		{
			return false;
		}
		for (Item item : eq.getItems())
		{
			if (item != null && isCowbell(item.getId()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A worn Cowbell amulet releases its store on its own to stop a state from starting: an overload
	 * ({@code state > 0}) is met by an Exhume, a depletion ({@code state < 0}) by a Replenish. Same
	 * store, same cooldown as using it by hand, and the bolt runs from the player to the bar. Only
	 * while sworn and only from the neck slot. Client thread only.
	 */
	private boolean cowbellAutoSave(int state)
	{
		if (!oath.isSworn() || isPkpFrozen())
		{
			return false;
		}
		if (state > 0 ? storedUnder < 1 : storedOver < 1)
		{
			return false;
		}
		if (!cowbellWorn())
		{
			return false;
		}
		long now = System.currentTimeMillis();
		cowbellCombatReset();
		if (state > 0)
		{
			pkp = Math.min(pkp, Math.max(0, pkp - storedUnder));
			storedUnder = 0;
			underCooldownUntilMs = now + COWBELL_COOLDOWN_MS;
			zap(-1, true);
			noteAverted(AVERTED_OVERLOAD, PopupSrc.item(ItemID.COWBELL_AMULET));
		}
		else
		{
			pkp = Math.max(pkp, Math.min(effectiveMax(), pkp + storedOver));
			storedOver = 0;
			overCooldownUntilMs = now + COWBELL_COOLDOWN_MS;
			zap(1, true);
			noteAverted(AVERTED_DEPLETION, PopupSrc.item(ItemID.COWBELL_AMULET));
		}
		return true;
	}

	/** When the latest spill happened (0 for none): the bar overlay watches this for new ones. */
	long spillStartMs()
	{
		return swellStartMs;
	}

	/** Which end the latest spill left by: 1 the full end, -1 the empty end. */
	int spillSide()
	{
		return swellSide;
	}

	/** How far the latest spill went past the end, as a share of the bar. */
	double spillAmount()
	{
		return swellFraction;
	}

	boolean isPkpFrozen()
	{
		return (System.currentTimeMillis() < freezeUntilMs || freezeAttacks > 0)
			|| moon == MoonsOfPeril.Moon.BLUE;
	}

	// ============================================================ sustained freeze

	/** The spells paired with a weapon, or null when the weapon has no sustained freeze at all. */
	private Set<String> sustainSpellsFor(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		Set<String> byId = sustainSpellsById.get(itemId);
		if (byId != null)
		{
			return byId;
		}
		return sustainSpellsByName.get(itemName(itemId));
	}

	private boolean isSustainWeapon(int itemId)
	{
		return sustainSpellsFor(itemId) != null;
	}

	/**
	 * Is the pairing still being kept up?
	 *
	 * <p>Pure: it only reads. The lapse is applied in {@link #onGameTick}, because this is called
	 * from the overlays' render path and a query that mutates state from there is a bug waiting to
	 * happen - the bar would clear the freeze at whatever frame rate the client happens to run.
	 *
	 * <p>This is NOT the same question as "is the pool frozen": the freeze has its own authored
	 * ceiling and can run out while the pairing is still being honoured.
	 */
	private boolean sustainHeld()
	{
		return sustainFreezeWeaponId > 0
			&& System.currentTimeMillis() - sustainFreezeActionMs < sustainIdleMs();
	}

	/** How long a sustained freeze survives with no sustaining action: the authored combat grace. */
	private long sustainIdleMs()
	{
		return Math.max(TICK_MS_L, rules.oocThresholdMs());
	}

	/**
	 * Break a sustained freeze: forget the pairing AND end the freeze it was holding up.
	 *
	 * <p>The freeze is cleared outright rather than reduced, because the two halves are not
	 * separable once merged - a second freeze armed by something else while this one was running has
	 * already been folded into the same {@code freezeUntilMs}. In practice that only costs the
	 * player a freeze they ended themselves by choosing a different action.
	 */
	private void endSustainFreeze(String why)
	{
		if (sustainFreezeWeaponId <= 0)
		{
			return;
		}
		sustainFreezeWeaponId = -1;
		sustainFreezeActionMs = 0L;
		freezeUntilMs = 0L;
		freezeAttacks = 0;
	}

	/**
	 * An attack or a cast happened: renew the sustained freeze, or break it.
	 *
	 * <p>The pairing is the whole rule. A sustaining action is this same weapon's own melee swing, or
	 * a cast of one of the spells named beside it in the codex. Anything else - a different spell, a
	 * ranged shot, a swing from another weapon - ends it on the spot, because the weapon and its
	 * spell are what is holding the freeze up.
	 *
	 * @param isCast     true for a spell, false for a melee or ranged attack
	 * @param spellName  the spell cast, when there is one
	 * @param weaponId   the weapon the action came from
	 */
	private void noteSustainAction(boolean isCast, String spellName, int weaponId)
	{
		if (sustainFreezeWeaponId <= 0)
		{
			return;
		}
		if (weaponId != sustainFreezeWeaponId)
		{
			endSustainFreeze(Txt.t("q4m"));
			return;
		}
		if (!isCast)
		{
			// This weapon's own attack. A ranged shot can only come from a different weapon, so
			// reaching here with the staff still in hand means it was a melee swing.
			sustainFreezeActionMs = System.currentTimeMillis();
			return;
		}
		Set<String> paired = sustainSpellsFor(weaponId);
		String spell = spellName == null ? "" : lc(spellName);
		if (paired != null && paired.contains(spell))
		{
			sustainFreezeActionMs = System.currentTimeMillis();
			return;
		}
		endSustainFreeze("cast '" + spell + Txt.t("q4n"));
	}

	private boolean overloadImmune()
	{
		long now = System.currentTimeMillis();
		return now < overloadImmuneUntilMs || (overloadImmuneAttacks > 0 && now < immunityAttacksExpireMs);
	}

	private boolean depletionImmune()
	{
		long now = System.currentTimeMillis();
		return now < depletionImmuneUntilMs || (depletionImmuneAttacks > 0 && now < immunityAttacksExpireMs)
			|| (wornWildernessImmune && wildernessNow);
	}

	/** Drops attack-count immunity that has sat unused for {@link #IMMUNITY_ATTACKS_IDLE_MS}. */
	private void lapseIdleImmunityAttacks(long now)
	{
		if (now >= immunityAttacksExpireMs)
		{
			overloadImmuneAttacks = 0;
			depletionImmuneAttacks = 0;
		}
	}

	/** Each melee hit / cast spends one attack from any active attack-count immunity or freeze. */
	private void consumeImmunityAttacks()
	{
		if (freezeAttacks > 0)
		{
			freezeAttacks--;
		}
		long now = System.currentTimeMillis();
		lapseIdleImmunityAttacks(now);
		boolean used = overloadImmuneAttacks > 0 || depletionImmuneAttacks > 0;
		// Zamorak's Bloodlust: each charge has a 33% chance not to be used
		final boolean lust = bonds.active(Faction.ZAMORAK, 1);
		if (overloadImmuneAttacks > 0)
		{
			if (lust && stateSaveRng.nextInt(100) < 33)
			{
				bondFx(BondFx.BLOODLUST);
				chargeSaved(true);
				chargeSavedMs[0] = now;
			}
			else
			{
				overloadImmuneAttacks--;
				chargeUsedMs[0] = now;
			}
		}
		if (depletionImmuneAttacks > 0)
		{
			if (lust && stateSaveRng.nextInt(100) < 33)
			{
				bondFx(BondFx.BLOODLUST);
				chargeSaved(false);
				chargeSavedMs[1] = now;
			}
			else
			{
				depletionImmuneAttacks--;
				chargeUsedMs[1] = now;
			}
		}
		// using one starts the idle clock over for whatever is left
		if (used)
		{
			immunityAttacksExpireMs = now + IMMUNITY_ATTACKS_IDLE_MS;
		}
	}

	/** Parsed optional spec effects for one weapon. */
	private static final class SpecEffect
	{
		int freezeSeconds;
		int freezeAttacks;
		int overloadImmuneSeconds;
		int overloadImmuneAttacks;
		int depletionImmuneSeconds;
		int depletionImmuneAttacks;
		boolean clearOverload;
		boolean clearDepletion;
		/** The gamble: on a win the pool gains this much. Zero means there is no gamble. */
		int randomGain;
		/** ...and on a loss it spends this much. Set from the same token as {@link #randomGain}. */
		int randomLoss;
		/** Z: freeze the bar at once, after this item's own PKP has landed. */
		int freezeNowSeconds;
		/** G: PKP gained is scaled to this percent for {@link #gainSeconds}. 0 = no change. */
		int gainPercent;
		int gainSeconds;
		/** S: PKP spent is scaled to this percent for {@link #spendSeconds}. 0 = no change. */
		int spendPercent;
		int spendSeconds;
		/** KO: throws the player into CRITICAL OVERLOAD. */
		boolean criticalOverload;
		/** HALF: PKP is set to 50% whether or not anything was cleared. */
		boolean setHalf;
		/** DP: throws the player into DEPLETION, breaking any depletion immunity. */
		boolean forceDepletion;
		/** X<secs>/<every>: PKP jumps to a random 1-99 every {@link #chaosEvery} seconds for this long. */
		int chaosSeconds;
		int chaosEvery;

		boolean hasGamble()
		{
			return randomGain > 0 || randomLoss > 0;
		}

		boolean any()
		{
			return freezeSeconds > 0 || freezeAttacks > 0 || overloadImmuneSeconds > 0 || overloadImmuneAttacks > 0
				|| depletionImmuneSeconds > 0 || depletionImmuneAttacks > 0
				|| clearOverload || clearDepletion || setHalf || hasGamble()
				|| freezeNowSeconds > 0 || gainSeconds > 0 || spendSeconds > 0
				|| criticalOverload || forceDepletion || chaosSeconds > 0;
		}
	}

	private boolean isOverchargeSource(int itemId)
	{
		return itemId > 0 && (overchargeIds.contains(itemId) || overchargeNames.contains(itemName(itemId)));
	}

	private String itemName(int itemId)
	{
		ItemComposition comp = itemManager.getItemComposition(itemId);
		return comp == null ? "" : comp.getName().toLowerCase(Locale.ROOT);
	}

	private void addCandidate(List<String> out, String raw)
	{
		if (raw == null)
		{
			return;
		}
		String clean = raw.replaceAll("<[^>]*>", "").trim();
		if (clean.isEmpty())
		{
			return;
		}
		out.add(clean);
		for (String part : clean.split("->"))
		{
			String p = part.trim();
			if (!p.isEmpty())
			{
				out.add(p);
			}
		}
	}

	// ============================================================ config parsing

	private void rebuildCaches()
	{
		parseList(rules.magicGearExceptions(), magicExceptionNames, magicExceptionIds);
		parseList(rules.magicGearForceBlock(), magicForceNames, magicForceIds);
		parseQuestItems(rules.questItems());
		parseList(rules.blockedWeapons(), blockedWeaponNames, blockedWeaponIds);
		parseList(rules.godBlockedWeapons(), godBlockedWeaponNames, godBlockedWeaponIds);
		parseList(rules.weaponExceptions(), weaponExceptionNames, weaponExceptionIds);
		parseList(rules.rangedWeapons(), rangedNames, rangedIds);
		parsePairs(rules.pkpRangedWeapons(), rangedAdvNames, rangedAdvIds);
		parseList(rules.shields(), shieldNames, shieldIds);
		parsePairs(rules.shieldBlockPkp(), shieldPkpNames, shieldPkpIds);
		parseList(rules.noBlockPkpItems(), noBlockPkpNames, noBlockPkpIds);
		parsePairs(rules.blockPenaltyItems(), blockPenaltyNames, blockPenaltyIds);
		parseIntSet(rules.rangedAnimationIds(), rangedAnimations);
		parseList(rules.pacifistItems(), pacifistNames, pacifistIds);
		parseList(rules.overchargeItems(), overchargeNames, overchargeIds);

		parseIntSet(rules.meleeAnimationIds(), meleeAnimations);
		parseIntSet(rules.selfCastAnimationIds(), selfCastAnimations);
		parseIntSet(rules.targetCastAnimationIds(), targetCastAnimations);
		parseIntSet(rules.curseCastAnimationIds(), curseCastAnimations);
		parseIntSet(rules.sitAnimationIds(), sitAnimations);
		parseIntSet(rules.blockAnimationIds(), blockAnimations);

		parsePairs(rules.pkpRestoreItems(), restoreNames, restoreIds);
		parseList(rules.consumableExceptions(), consumableExceptionNames, consumableExceptionIds);
		parseList(rules.restrictionExemptItems(), restrictionExemptNames, restrictionExemptIds);
		parseNameSet(rules.teleportActions(), teleportActions);
		parseNameSet(rules.cannonSetupActions(), cannonSetupActions);
		cannonKeyword = rules.cannonItemKeyword();
		parsePairs(rules.pkpWeapons(), weaponAdvNames, weaponAdvIds);
		parseSpecWeapons(rules.specAttackWeapons());
		parseConsumables(rules.consumableEffects());
		parseSustainedFreeze(rules.sustainedFreeze());
		parsePairs(rules.maxPkpItems(), maxPkpItemNames, maxPkpItemIds);
		lowerMap(rules.spellCosts(), spellCostByName, v -> Math.max(0, v));
		lowerMap(rules.spellLevelCosts(), spellLevelCostByName, v -> new int[]{v.level, Math.max(0, v.cost)});
		spellGroupsBySpell.clear();
		rules.spellGroups().forEach((group, spells) ->
		{
			if (group != null && spells != null)
			{
				for (String spell : spells)
				{
					if (spell != null)
					{
						spellGroupsBySpell.computeIfAbsent(lc(spell), k -> new HashSet<>()).add(lc(group));
					}
				}
			}
		});
		lowerMap(rules.wornSpellCosts(), wornSpellCostByItem, BattleMagePlugin::counts);
		lowerMap(rules.wornSpellDiscounts(), wornSpellDiscountByItem, BattleMagePlugin::counts);
		setBonusList.clear();
		for (Map.Entry<String, ContentPack.SetBonus> e : rules.setBonuses().entrySet())
		{
			ContentPack.SetBonus b = e.getValue();
			if (b == null || b.pieces == null || b.costPercent == null)
			{
				continue;
			}
			Set<String> pieces = new HashSet<>();
			for (String piece : b.pieces)
			{
				if (piece != null)
				{
					pieces.add(lc(piece));
				}
			}
			int min = Math.max(1, b.minPieces);
			int max = b.maxPieces > 0 ? Math.max(min, b.maxPieces) : 0;
			String shown = b.name != null && !b.name.trim().isEmpty() ? b.name.trim() : e.getKey();
			// tooltips say "(full set)" for a set that needs every slot, else the count it needs
			String count = max == min ? String.valueOf(min) : max > min ? min + "-" + max : min + "+";
			String label = shown + (b.fullSet ? " (full set)" : " (" + (max == 0 && min == 1 ? "1" : count)
				+ (min == 1 && max <= 1 ? " piece)" : " pieces)"));
			setBonusList.add(new Object[]{label, pieces, min, counts(b.costPercent), counts(b.costMinus),
				Math.max(0, b.bufferOverload), Math.max(0, b.bufferDepletion), b.noCritical,
				Math.max(0, Math.min(100, b.saveOverload)), max});
		}
		lowerMap(rules.criticalSaveItems(), criticalSaveByName, v -> Math.max(0, v));
		chatTriggerEffects.clear();
		for (ContentPack.ChatTrigger t : rules.chatTriggers())
		{
			if (t != null && t.contains != null && !t.contains.trim().isEmpty())
			{
				chatTriggerEffects.put(lc(t.contains), parseSpecEffect(t.effects));
			}
		}
		lowerMap(rules.weaponHitGambles(), hitGambleByName, Math::abs);
		lowerMap(rules.decayingRangedWeapons(), decayByName, v -> v);
		lowerMap(rules.wornBonuses(), wornBonusByName,
			b -> new int[]{b.meleeGain, b.blockGain, Math.max(0, b.regenPercent), Math.max(0, b.restorePercent)});
		parseSpellChances(rules.carriedSpellChances(), carriedChanceByItem);
		parseSpellChances(rules.wornSpellChances(), wornChanceByItem);
		setActionChances.clear();
		for (Map.Entry<String, ContentPack.SetActionChance> e : rules.setActionChances().entrySet())
		{
			ContentPack.SetActionChance a = e.getValue();
			List<Set<String>> pieces = parsePieces(a == null ? null : a.pieces);
			if (a == null || a.chance <= 0 || a.effect == null || pieces.isEmpty())
			{
				continue;
			}
			setActionChances.add(new Object[]{Math.min(100, a.chance), a.effect.trim(), pieces, a.minPieces,
				parseFactions(a.factions), e.getKey(), Math.max(0, a.amount), a.maxPieces});
		}
		setChances.clear();
		Map<String, Object[]> parsedSets = new HashMap<>();
		Map<String, ContentPack.CarriedSpellChance> asChances = new LinkedHashMap<>(rules.setSpellChances());
		parseSpellChances(asChances, parsedSets);
		for (Map.Entry<String, ContentPack.SetSpellChance> e : rules.setSpellChances().entrySet())
		{
			Object[] base = e.getKey() == null ? null : parsedSets.get(lc(e.getKey()));
			if (base == null || e.getValue().pieces == null || e.getValue().pieces.isEmpty())
			{
				continue;
			}
			List<Set<String>> pieces = parsePieces(e.getValue().pieces);
			if (!pieces.isEmpty())
			{
				setChances.add(new Object[]{base[0], base[1], base[2], pieces, e.getValue().minPieces,
					parseFactions(e.getValue().factions), e.getValue().maxPieces, base[3]});
			}
		}
		rebuildSetListings();
		ContentPack.ThrallBeads beads = rules.thrallBeads();
		thrallBeadNames.clear();
		addLowerNames(thrallBeadNames, beads.items);
		beadMagicPercent = Math.max(0, beads.magicCostPercent);
		beadMeleePercent = Math.max(0, beads.meleeGainPercent);
		beadRangedPercent = Math.max(0, beads.rangedGainPercent);
		ContentPack.ElementSwap swap = rules.elementSwap();
		elementSwapNames.clear();
		addLowerNames(elementSwapNames, swap.items);
		elementSwapBuffer = Math.max(0, swap.depletionBuffer);
		poweredAttackAnimations.clear();
		poweredAutocastNames.clear();
		ContentPack.PoweredAttacks powered = rules.poweredAttacks();
		addLowerNames(poweredAutocastNames, powered.autocastItems);
		lowerMap(powered.costs, poweredAttackCost, v -> v > 0 ? v : null);
		if (powered.animationIds != null)
		{
			for (Integer a : powered.animationIds)
			{
				if (a != null && a > 0)
				{
					poweredAttackAnimations.add(a);
				}
			}
		}
		randomPkpLastMs.clear();
		lowerMap(rules.randomPkpItems(), randomPkpByItem,
			r -> r.amount > 0 ? new int[]{r.amount, Math.max(200, r.everyMs), r.safe ? 1 : 0} : null);
		lowerMap(rules.chanceItems(), chanceByName,
			c -> new int[]{Math.max(0, Math.min(100, c.freeCast)), Math.max(0, Math.min(100, c.noGain))});
		ContentPack.Alcohol sipRules = rules.alcohol();
		lowerMap(sipRules == null ? null : sipRules.firstSipItems, firstSipByName, v -> v > 1 ? v : null);
		baldNames.clear();
		addLowerNames(baldNames, rules.baldItems());
		wildernessImmuneNames.clear();
		addLowerNames(wildernessImmuneNames, rules.wildernessDepletionImmuneItems());
		lowerMap(rules.itemOptionEffects(), optionEffectsByName, opts ->
		{
			Map<String, Object[]> out = new HashMap<>();
			lowerMap(opts, out, o -> new Object[]{o.delta, parseSpecEffect(o.effects)});
			return out;
		});
		lowerMap(rules.stateSaveItems(), stateSaveByName, sv -> sv.chance <= 0 ? null : new int[]{
			Math.min(100, sv.chance), Math.max(0, sv.spotanim),
			(sv.overload ? SAVE_OVERLOAD : 0) | (sv.depletion ? SAVE_DEPLETION : 0) | (sv.critical ? SAVE_CRITICAL : 0)});
		lowerMap(rules.pkpBufferItems(), pkpBufferByName,
			v -> new int[]{Math.max(0, v.overload), Math.max(0, v.depletion)});
		parsePairs(rules.spellCostItems(), spellCostItemNames, spellCostItemIds);
		ContentPack.Alcohol booze = rules.alcohol();
		parseList(booze == null ? "" : String.join(",", booze.items), alcoholNames, alcoholIds);
		// the sheet just changed, so what is worn may be worth a different amount now
		recomputeWornMaxPkpBonus();
		recomputeWornBuffers();

		parseNameSet(rules.blockedGodSpells(), blockedGodSpells);
		parseNameSet(rules.curseSpells(), curseSpells);
	}

	/** A codex name, as the caches key it: trimmed and lower-case. */
	private static String lc(String s)
	{
		return s.trim().toLowerCase(Locale.ROOT);
	}

	/**
	 * A codex map into a cache keyed by lower-case name: emptied first, entries with a null name or
	 * value skipped, each value converted (a null result skips that entry too).
	 */
	private static <V, R> void lowerMap(Map<String, V> from, Map<String, R> into, java.util.function.Function<V, R> conv)
	{
		into.clear();
		if (from == null)
		{
			return;
		}
		from.forEach((k, v) ->
		{
			final R r = k == null || v == null ? null : conv.apply(v);
			if (r != null)
			{
				into.put(lc(k), r);
			}
		});
	}

	/** A codex map of amounts by lower-case name, none below 0 (an absent map gives an empty one). */
	private static Map<String, Integer> counts(Map<String, Integer> from)
	{
		final Map<String, Integer> out = new HashMap<>();
		lowerMap(from, out, v -> Math.max(0, v));
		return out;
	}

	/**
	 * Splits the quest-item entries into the two caches the lookup uses: the unconditional ones, and
	 * the ones gated on a quest being in progress.
	 *
	 * <p>Entries are keyed by item id when the codex gives a number and by lower-cased name
	 * otherwise, the same way {@link #parseList} does, so both spellings of an entry work. An entry
	 * whose quests are all unknown to this client is kept in the gated map with an empty list, which
	 * means "never allowed" rather than "always allowed" - a typo should not silently hand out a
	 * permanent exemption.
	 */
	private void parseQuestItems(List<ContentPack.QuestItem> entries)
	{
		questItemNames.clear();
		questItemIds.clear();
		questGatedNames.clear();
		questGatedIds.clear();

		for (ContentPack.QuestItem entry : entries)
		{
			if (entry == null || entry.item == null || entry.item.trim().isEmpty())
			{
				continue;
			}
			final String token = entry.item.trim();
			Integer id = null;
			try
			{
				id = Integer.valueOf(token);
			}
			catch (NumberFormatException e)
			{
				// a name, not an id
			}

			if (entry.unconditional())
			{
				if (id != null)
				{
					questItemIds.add(id);
				}
				else
				{
					questItemNames.add(token.toLowerCase(Locale.ROOT));
				}
				continue;
			}

			List<Quest> resolved = new ArrayList<>();
			for (String questName : entry.quests)
			{
				Quest q = questByName(questName);
				if (q != null)
				{
					resolved.add(q);
				}
				else if (questName != null && !questName.trim().isEmpty()
					&& unknownQuests.add(lc(questName)))
				{
					log.warn(Txt.t("q4o"),
						token, questName.trim());
				}
			}
			if (id != null)
			{
				questGatedIds.put(id, resolved);
			}
			else
			{
				questGatedNames.put(token.toLowerCase(Locale.ROOT), resolved);
			}
		}
		refreshQuestProgress();
		refreshMageArena2();
	}

	private void parseList(String raw, Set<String> names, Set<Integer> ids)
	{
		names.clear();
		ids.clear();
		for (String token : split(raw))
		{
			try
			{
				ids.add(Integer.parseInt(token));
			}
			catch (NumberFormatException e)
			{
				names.add(token.toLowerCase(Locale.ROOT));
			}
		}
	}

	/** Parses "name-or-id:delta[:effects]" entries into the spec-weapon delta and effect caches. */
	private void parseSpecWeapons(String raw)
	{
		parseEffectSpec(raw, specDeltaIds, specDeltaNames, specEffectIds, specEffectNames);
	}

	/** Parses "name-or-id:delta[:effects]" entries into the consumable delta and effect caches. */
	private void parseConsumables(String raw)
	{
		parseEffectSpec(raw, consumableDeltaIds, consumableDeltaNames, consumableEffectIds, consumableEffectNames);
	}

	/**
	 * Parses "weapon-or-id[:spell+spell]" entries into the sustained-freeze caches.
	 *
	 * <p>A weapon with no spells listed still sustains on its own melee attack, so an empty spell set
	 * is meaningful rather than a parse failure - it means "melee only".
	 */
	private void parseSustainedFreeze(String raw)
	{
		sustainSpellsByName.clear();
		sustainSpellsById.clear();
		for (String token : split(raw))
		{
			String[] parts = token.split(":", 2);
			String key = parts[0].trim();
			if (key.isEmpty())
			{
				continue;
			}
			Set<String> spells = new HashSet<>();
			if (parts.length > 1)
			{
				for (String sp : parts[1].split("\\+"))
				{
					String t = sp.trim();
					if (!t.isEmpty())
					{
						spells.add(t.toLowerCase(Locale.ROOT));
					}
				}
			}
			try
			{
				sustainSpellsById.put(Integer.valueOf(key.trim()), spells);
			}
			catch (NumberFormatException e)
			{
				sustainSpellsByName.put(key.toLowerCase(Locale.ROOT), spells);
			}
		}
	}

	/** Shared parser for "name-or-id:delta[:effects]" entries (used by spec weapons and consumables). */
	private void parseEffectSpec(String raw, Map<Integer, Integer> deltaIds, Map<String, Integer> deltaNames,
		Map<Integer, SpecEffect> effectIds, Map<String, SpecEffect> effectNames)
	{
		deltaNames.clear();
		deltaIds.clear();
		effectNames.clear();
		effectIds.clear();
		for (String token : split(raw))
		{
			String[] parts = token.split(":", 3);
			if (parts.length < 2)
			{
				continue;
			}
			String key = parts[0].trim();
			if (key.isEmpty())
			{
				continue;
			}
			int delta;
			try
			{
				delta = Integer.parseInt(parts[1].trim());
			}
			catch (NumberFormatException e)
			{
				continue;
			}
			SpecEffect fx = parts.length >= 3 ? parseSpecEffect(parts[2].trim()) : null;
			Integer id = null;
			try
			{
				id = Integer.parseInt(key);
			}
			catch (NumberFormatException ignored)
			{
				// it's a name
			}
			if (id != null)
			{
				deltaIds.put(id, delta);
				if (fx != null && fx.any())
				{
					effectIds.put(id, fx);
				}
			}
			else
			{
				String lower = key.toLowerCase(Locale.ROOT);
				deltaNames.put(lower, delta);
				if (fx != null && fx.any())
				{
					effectNames.put(lower, fx);
				}
			}
		}
	}

	/** Parses effect codes like "F5", "O3a", "D10s" joined with '+'. */
	/** A whole number above zero, or 0 for anything else. */
	private static int parsePositive(String raw)
	{
		try
		{
			int n = Integer.parseInt(raw.trim());
			return Math.max(0, n);
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	private SpecEffect parseSpecEffect(String raw)
	{
		SpecEffect fx = new SpecEffect();
		if (raw == null || raw.isEmpty())
		{
			return fx;
		}
		for (String codeRaw : raw.split("\\+"))
		{
			String code = codeRaw.trim();
			if (code.length() < 2)
			{
				continue;
			}
			char type = Character.toUpperCase(code.charAt(0));
			String rest = code.substring(1).trim();

			// clear tokens: CO clears an active overload, CD clears an active depletion (both reset to 50%)
			String upper = code.toUpperCase(Locale.ROOT);
			if (upper.equals("CO"))
			{
				fx.clearOverload = true;
				continue;
			}
			if (upper.equals("CD"))
			{
				fx.clearDepletion = true;
				continue;
			}
			// KO: critical overload. DP: straight into depletion, breaking any depletion immunity.
			if (upper.equals("KO"))
			{
				fx.criticalOverload = true;
				continue;
			}
			// HALF: PKP to 50%, always
			if (upper.equals("HALF"))
			{
				fx.setHalf = true;
				continue;
			}
			if (upper.equals("DP"))
			{
				fx.forceDepletion = true;
				continue;
			}
			// G<pct>/<n> and S<pct>/<n>: PKP gained / spent at pct percent for n seconds.
			if ((type == 'G' || type == 'S') && rest.indexOf('/') > 0)
			{
				int slash = rest.indexOf('/');
				int pct = parsePositive(rest.substring(0, slash));
				int secs = parsePositive(rest.substring(slash + 1).toLowerCase(Locale.ROOT).replace("s", ""));
				if (pct > 0 && secs > 0)
				{
					if (type == 'G')
					{
						fx.gainPercent = pct;
						fx.gainSeconds = secs;
					}
					else
					{
						fx.spendPercent = pct;
						fx.spendSeconds = secs;
					}
				}
				continue;
			}

			// The gamble: R<amount> is a coin flip for plus-or-minus that amount, R<gain>/<loss> an
			// uneven one. Parsed here, ahead of the a/s suffix handling below, because its payload is
			// one or two plain numbers and a trailing 's' would otherwise be eaten as "seconds".
			//
			// Both halves are magnitudes, so they are written unsigned: R50/25 is "+50 or -25", never
			// "-50 or 25". A half that will not parse, or is not positive, makes the whole token
			// nothing rather than half a gamble - a typo must not leave a weapon that only ever loses.
			// X<secs>/<every>: the Poison chalice's chaos - see SpecEffect#chaosSeconds
			if (type == 'X' && rest.indexOf('/') > 0)
			{
				int slash = rest.indexOf('/');
				int secs = parsePositive(rest.substring(0, slash));
				int every = parsePositive(rest.substring(slash + 1).toLowerCase(Locale.ROOT).replace("s", ""));
				if (secs > 0 && every > 0)
				{
					fx.chaosSeconds = secs;
					fx.chaosEvery = every;
				}
				continue;
			}
			if (type == 'R')
			{
				int slash = rest.indexOf('/');
				String gainPart = slash < 0 ? rest : rest.substring(0, slash);
				String lossPart = slash < 0 ? rest : rest.substring(slash + 1);
				int gain;
				int loss;
				try
				{
					gain = Integer.parseInt(gainPart.trim());
					loss = Integer.parseInt(lossPart.trim());
				}
				catch (NumberFormatException e)
				{
					continue;
				}
				// The GAIN must be positive: a gamble with nothing to win is a weapon that only ever
				// loses, which is what a typo looks like, so it voids the whole token. A zero LOSS is
				// a real thing to want, though - "R33/0" is a free gamble, +33 or nothing - so zero is
				// allowed on that side alone.
				if (gain <= 0 || loss < 0)
				{
					continue;
				}
				// Two R codes on one weapon take the bigger of each side rather than stacking, the
				// same way the freeze and immunity codes do.
				fx.randomGain = Math.max(fx.randomGain, gain);
				fx.randomLoss = Math.max(fx.randomLoss, loss);
				continue;
			}


			boolean attacks = rest.toLowerCase(Locale.ROOT).endsWith("a");
			boolean secs = rest.toLowerCase(Locale.ROOT).endsWith("s");
			String num = (attacks || secs) ? rest.substring(0, rest.length() - 1) : rest;
			int n;
			try
			{
				n = Integer.parseInt(num.trim());
			}
			catch (NumberFormatException e)
			{
				continue;
			}
			if (n <= 0)
			{
				continue;
			}
			switch (type)
			{
				case 'F':
					if (attacks)
					{
						fx.freezeAttacks = n;
					}
					else
					{
						fx.freezeSeconds = n;
					}
					break;
				case 'O':
					if (attacks)
					{
						fx.overloadImmuneAttacks = n;
					}
					else
					{
						fx.overloadImmuneSeconds = n;
					}
					break;
				case 'D':
					if (attacks)
					{
						fx.depletionImmuneAttacks = n;
					}
					else
					{
						fx.depletionImmuneSeconds = n;
					}
					break;
				case 'Z':
					fx.freezeNowSeconds = n;
					break;
				default:
					break;
			}
		}
		return fx;
	}

	private void parseNameSet(String raw, Set<String> names)
	{
		names.clear();
		for (String token : split(raw))
		{
			names.add(token.toLowerCase(Locale.ROOT));
		}
	}

	private void parseIntSet(String raw, Set<Integer> out)
	{
		out.clear();
		for (String token : split(raw))
		{
			try
			{
				out.add(Integer.parseInt(token));
			}
			catch (NumberFormatException ignored)
			{
				// skip
			}
		}
	}

	private void parsePairs(String raw, Map<String, Integer> names, Map<Integer, Integer> ids)
	{
		names.clear();
		ids.clear();
		for (String token : split(raw))
		{
			int colon = token.lastIndexOf(':');
			if (colon < 0)
			{
				continue;
			}
			String key = token.substring(0, colon).trim();
			String valStr = token.substring(colon + 1).trim();
			if (key.isEmpty())
			{
				continue;
			}
			int amount;
			try
			{
				amount = Integer.parseInt(valStr);
			}
			catch (NumberFormatException e)
			{
				continue;
			}
			try
			{
				ids.put(Integer.parseInt(key), amount);
			}
			catch (NumberFormatException e)
			{
				names.put(key.toLowerCase(Locale.ROOT), amount);
			}
		}
	}

	private static List<String> split(String raw)
	{
		List<String> out = new ArrayList<>();
		if (raw == null)
		{
			return out;
		}
		for (String t : raw.split(","))
		{
			String s = t.trim();
			if (!s.isEmpty())
			{
				out.add(s);
			}
		}
		return out;
	}
}
