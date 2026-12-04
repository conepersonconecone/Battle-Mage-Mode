# Battle-Mage Mode

A self-imposed challenge mode for Old School RuneScape. Swear an oath to one of four gods (Saradomin, Zamorak, Guthix or Zaros). Magic runs off a new resource called **PKP**, and your progression is shaped in accordance with the god you selected.

## How it works

- **PKP.** Combat spells cost PKP. Melee and ranged attacks earn it back. Some consumables, special attacks and shields add, drain, or interact with PKP in unique ways.
- **Failure states.** Gaining PKP while the bar is full leaves you **Overloaded** (no melee, ranged or eating until you cast). Dropping below zero leaves you **Depleted** (no drinking until you regenerate). Attacking while Overloaded triggers **Critical Overload**, which forces you to exit combat. Only your Cowbell Amulet will be able to teleport you out.
- **Equipment.** Armour and Weapons are Balanced on a per-faction basis to match both the Battle-Mage Archetype, as well as the god-faction the player has opted into. Each faction starts with a basic requirement of +1 Magic Attack for Weapons and -12 or Greater Magic Attack for Equipment.
- **Blocking.** Blocking a hit may restore or drain PKP. It never causes an overload or depletion. Right-click a shield and choose **Toggle PKP** to switch its block PKP off or back on.

## Using it

1. Enable **Battle-Mage Mode**, then head to the **Wise Old Man** in Draynor Village. Stand two tiles directly south of him and **Ring** your **Cowbell amulet**. Choose **Begin Battle-Mage Mode** and select your faction. The PKP bar appears and the rules take effect.
2. Have fun flowing through the combat triangle! Figure out what is possible!
3. Don't forget your Tea Flask and Cowbell Amulet!

## Party

Battle-Mage Mode has its own party system, built on RuneLite's party feature and run from the **Party** box in the Battle-Mage side panel.

- **Create or join.** Create a party to get a passphrase, or paste a friend's passphrase to join theirs. Up to **5** Battle-Mages can be in one party.
- **See your team.** Teammates see each other's god, party pictures and PKP status.
- **Ready check and chat.** The leader can call a ready check. The pop-out party chat works easily.
- **Voice chat.** Press **Voice chat** to copy the passphrase and open #how-to-voice on the Battle-Mage Discord. Type **/room** there and paste the passphrase to get a private voice room matched to your party. The leader can right-click the button to share their own voice link instead.
- **Link groups.** A party leader can link up to **3** parties into one alliance, for up to 15 Battle-Mages. Linked parties see each other's visuals, but party lists, ready checks and god bonds stay within each party.

### God bonds

One member forms a **Pact**; two or more form a **Bond**, which adds a second effect. **Saradomin** gives both the Pact and the Bond from a single follower. Playing alone, outside a party, you still get your own god's Pact. Active bonds show as crests in the Party box, and with the X-Ray aura each one flashes its own effect on your ring when it fires.

| God | Pact (1 member) | Bond (2+ members) |
| --- | --- | --- |
| Saradomin ✦ *Pact and Bond from just 1 in Party* | **Shield of Faith:** your first depletion is prevented (12 s cooldown). | **Sanctuary:** when a teammate depletes, everyone else's next spell can't deplete them. |
| Guthix | **Equilibrium:** every 6 s, PKP drifts 15% toward the halfway mark, 25% with 2 Guthix followers, or 33% with 3. Teammates not sworn to Guthix only share it within 7 tiles of a Guthix follower, and must be within 7 tiles of each one that counts. | **Equal Arms:** land magic, ranged and melee in a row, and your next 2 attacks don't change PKP (12 s cooldown). |
| Zamorak | **Bloodlust:** an overload has a 25% chance not to happen, and overload and depletion prevention have a 33% chance not to use a charge. | **Chain Fury:** when a teammate overloads, everyone else loses 33 PKP without being able to deplete (12 s cooldown). Teammates not sworn to Zamorak are only affected if within 6 tiles of them. |
| Zaros | **Ancient Accord:** cast 3 times in a row (no melee or ranged between) and your PKP freezes for 4 s (12 s cooldown). | **Empty Lord's Will:** ranged attacks have a 25% chance to gain no PKP, and Ancient spells cost 25% less. |

## Privacy

The plugin makes no network requests of its own. It saves only your chosen god, your appearance settings and your party image, in RuneLite's normal plugin configuration. In a party, it shares your god, PKP status, party picture and group link with your teammates through RuneLite's own party service, and nothing else.

## Rules data

All costs, item lists and faction rules live in the plugin's rules data, so they can be balanced without touching the code. The full per-faction equipment lists are in the rulebook.
