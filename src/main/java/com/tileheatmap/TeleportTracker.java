package com.tileheatmap;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Works out how a teleport happened from the last thing the player clicked before it.
 *
 * <ul>
 * <li><b>ITEM</b> – a teleport item: jewellery, tablets, scrolls, capes, ... with its destination
 * when it can be seen (the right-click option or the dialog choice, e.g. "Castle Wars").</li>
 * <li><b>SPELL</b> – a teleport spell from the spellbook (the spell's icon is kept).</li>
 * <li><b>MINIGAME</b> – the minigame / grouping teleport.</li>
 * <li><b>TRAVEL</b> – anything in the world: boats (Tempoross, ...), ladders, portals, fairy rings,
 * spirit trees, NPCs. Kept short on purpose: just what was clicked.</li>
 * <li><b>SHORTCUT</b> – an agility shortcut (see {@link ShortcutWatcher} for the short ones).</li>
 * <li><b>DEATH</b> – respawning after a death.</li>
 * <li><b>OTHER</b> – nothing recognisable was clicked (cutscenes, instance changes, ...).</li>
 * </ul>
 *
 * Plain data in, plain data out, so it is easy to test; the plugin feeds it menu clicks.
 */
class TeleportTracker
{
	enum Kind
	{
		ITEM("Item"), SPELL("Spell"), MINIGAME("Minigame"), TRAVEL("Travel"), SHORTCUT("Shortcut"), DEATH("Death"), OTHER("Other");

		final String label;

		Kind(String label)
		{
			this.label = label;
		}
	}

	/** How one teleport happened. */
	static final class Method
	{
		final Kind kind;
		/** Item / spell / thing clicked, e.g. "Ring of dueling(8)", "Varrock Teleport", "Rowboat". */
		final String name;
		/** Destination or option when known, e.g. "Castle Wars"; may be null. */
		final String detail;
		final int itemId;
		final int spriteId;
		/** For travel: the {@link Transport} type (spirit tree, fairy ring, boat, ...), else null. */
		final String transport;

		Method(Kind kind, String name, String detail, int itemId, int spriteId)
		{
			this(kind, name, detail, itemId, spriteId, kind == Kind.TRAVEL ? Transport.ofName(name).name() : null);
		}

		Method(Kind kind, String name, String detail, int itemId, int spriteId, String transport)
		{
			this.kind = kind;
			this.name = name;
			this.detail = detail;
			this.itemId = itemId;
			this.spriteId = spriteId;
			this.transport = transport;
		}

		/** e.g. "Ring of dueling(8) → Castle Wars", "Varrock Teleport", "Travel: Rowboat". */
		String label()
		{
			String base = kind == Kind.TRAVEL ? "Travel: " + name : kind == Kind.SHORTCUT ? "Shortcut: " + name : name;
			return detail == null || detail.isEmpty() ? base : base + " → " + detail;
		}
	}

	/** Item options that never teleport. */
	private static final Set<String> IGNORED_ITEM_OPTIONS = new HashSet<>(Arrays.asList(
		"use", "drop", "examine", "wield", "wear", "remove", "eat", "drink", "cancel", "check", "destroy",
		"empty", "fill", "take", "light", "bury", "clean", "open", "close", "deposit", "withdraw", "value",
		"buy", "sell", "trade", "follow", "walk here", "craft", "uncharge", "charge", "dismantle", "break down"));
	/** Item options that only open a destination dialog; the dialog choice is the destination. */
	private static final Set<String> GENERIC_ITEM_OPTIONS = new HashSet<>(Arrays.asList(
		"rub", "break", "teleport", "read", "commune", "operate", "invoke", "activate", "reminisce", "tele"));

	/** How long a click stays the explanation for a following teleport (home teleport takes ~16 ticks). */
	static final int WINDOW_TICKS = 30;
	/** A destination dialog may stay open this long after rubbing an item. */
	static final int DIALOG_TICKS = 300;

	private Kind kind;
	private String name;
	private String detail;
	private int itemId;
	private int spriteId;
	private String transport;
	private int tick = Integer.MIN_VALUE / 2;
	private int deathTick = Integer.MIN_VALUE / 2;

	void clear()
	{
		kind = null;
		tick = Integer.MIN_VALUE / 2;
		deathTick = Integer.MIN_VALUE / 2;
	}

	void death(int tick)
	{
		deathTick = tick;
	}

	private void set(int tick, Kind kind, String name, String detail, int itemId, int spriteId)
	{
		this.tick = tick;
		this.kind = kind;
		this.name = name;
		this.detail = detail;
		this.itemId = itemId;
		this.spriteId = spriteId;
		this.transport = null;
	}

	/** An item was clicked (inventory or worn). */
	void itemClicked(int tick, String option, String itemName, int itemId)
	{
		String opt = clean(option);
		String lower = opt.toLowerCase(Locale.ROOT);
		if (IGNORED_ITEM_OPTIONS.contains(lower) || itemId <= 0)
		{
			return;
		}
		set(tick, Kind.ITEM, itemName(itemName), GENERIC_ITEM_OPTIONS.contains(lower) ? null : opt, itemId, -1);
	}

	/** A spellbook spell was clicked. */
	void spellClicked(int tick, String option, String spellName, int spriteId)
	{
		String spell = clean(spellName);
		String opt = clean(option);
		if (!spell.toLowerCase(Locale.ROOT).contains("teleport") && !opt.toLowerCase(Locale.ROOT).contains("teleport"))
		{
			return;
		}
		set(tick, Kind.SPELL, spell.isEmpty() ? opt : spell, opt.equalsIgnoreCase("cast") || opt.isEmpty() ? null : opt, -1, spriteId);
	}

	/** The minigame / grouping teleport button. */
	void minigameClicked(int tick, String option, String target, int spriteId)
	{
		if (!clean(option).toLowerCase(Locale.ROOT).contains("teleport"))
		{
			return;
		}
		String t = clean(target);
		set(tick, Kind.MINIGAME, t.isEmpty() ? "Minigame teleport" : t, null, -1, spriteId);
	}

	/** Something in the world was clicked: an object, or an NPC when {@code npc}. */
	void worldClicked(int tick, String option, String target, boolean npc)
	{
		String opt = clean(option);
		if (opt.isEmpty() || opt.equalsIgnoreCase("walk here") || opt.equalsIgnoreCase("examine") || opt.equalsIgnoreCase("cancel"))
		{
			return;
		}
		String t = clean(target);
		set(tick, Kind.TRAVEL, t.isEmpty() ? opt : t, null, -1, -1);
		transport = Transport.classify(t, opt, npc).name();
	}

	void worldClicked(int tick, String option, String target)
	{
		worldClicked(tick, option, target, false);
	}

	/** An agility shortcut was clicked; {@code name} is the kind of shortcut ("Log Balance"). */
	void shortcutClicked(int tick, String name)
	{
		set(tick, Kind.SHORTCUT, name, null, -1, Transport.SHORTCUT.iconId);
	}

	/** A short shortcut crossing was recorded on its own: it doesn't explain a later teleport. */
	void clearShortcut()
	{
		if (kind == Kind.SHORTCUT)
		{
			kind = null;
		}
	}

	/**
	 * A choice in a travel interface (spirit tree list, fairy ring dials, ...): it belongs to the
	 * spirit tree / fairy ring clicked just before; otherwise it is the travel itself.
	 */
	void interfaceClicked(int tick, String option, String target)
	{
		if (kind == Kind.TRAVEL && tick - this.tick <= DIALOG_TICKS)
		{
			this.tick = tick;
			return;
		}
		worldClicked(tick, option, target, false);
	}

	/** A choice in a dialog: when an item or travel option is waiting, it's the destination. */
	void dialogChosen(int tick, String text)
	{
		if (kind == null || tick - this.tick > DIALOG_TICKS || (kind != Kind.ITEM && kind != Kind.TRAVEL))
		{
			return;
		}
		String t = clean(text);
		if (t.endsWith("."))
		{
			t = t.substring(0, t.length() - 1);
		}
		if (!t.isEmpty() && t.length() <= 60 && !t.equalsIgnoreCase("nowhere") && !t.toLowerCase(Locale.ROOT).startsWith("click here"))
		{
			if (kind == Kind.ITEM)
			{
				detail = t;
			}
			this.tick = tick;
		}
	}

	/** Called when the player jumped 10+ tiles: how did that happen? Consumes the waiting click. */
	Method resolve(int tick)
	{
		Method m;
		if (tick - deathTick <= WINDOW_TICKS)
		{
			m = new Method(Kind.DEATH, "Respawn", null, -1, -1);
			deathTick = Integer.MIN_VALUE / 2;
		}
		else if (kind != null && tick - this.tick <= WINDOW_TICKS)
		{
			m = new Method(kind, name, detail, itemId, spriteId, kind == Kind.TRAVEL ? (transport != null ? transport : Transport.ofName(name).name()) : null);
		}
		else
		{
			m = new Method(Kind.OTHER, "Unknown", null, -1, -1);
		}
		kind = null;
		return m;
	}

	/**
	 * An item's name without its charges, so every charge of one item is one teleport method:
	 * "Ring of dueling(8)" and "Ring of dueling(3)" are both "Ring of dueling".
	 */
	static String itemName(String s)
	{
		return clean(s).replaceAll("\\s*\\([a-z]?\\d+\\)$", "");
	}

	/** Removes colour tags and odd spacing from menu text. */
	static String clean(String s)
	{
		if (s == null)
		{
			return "";
		}
		return s.replaceAll("<[^>]*>", "").replace(' ', ' ').trim().replaceAll("\\s+", " ");
	}
}
