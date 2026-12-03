package com.tileheatmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out what was gathered, including items that go straight into a fish barrel, log basket,
 * gem bag, coal bag, herb sack etc. and so never show up in the inventory.
 *
 * <p>Three sources are combined per game action (a cluster of two ticks):
 * <ul>
 * <li>inventory gains (only trusted when gathering XP arrived in the same window),</li>
 * <li>gathering chat messages ("You catch some shrimps.", "You get some oak logs.", ...),</li>
 * <li>gathering XP drops.</li>
 * </ul>
 * Each message stands for one item. A message whose item also appeared in the inventory is the
 * same item, so it is not counted twice; a message with no matching inventory gain is an item that
 * went into a storage container. Which item a message means is resolved from its wording, and also
 * learned whenever a message and an inventory gain of exactly one item arrive together.
 *
 * <p>Gathering XP with no item and no recognised message is reported through
 * {@link #takeUnmatched()} with the chat lines of that moment, so unknown wordings can be added.
 *
 * <p>Not thread safe: use from the client thread only.
 */
class GatherMatcher
{
	enum Kind
	{
		LOGS, FISH, ORE, GEM, HERB
	}

	/** One parsed gathering message. */
	static final class Parsed
	{
		final Kind kind;
		final String noun;

		Parsed(Kind kind, String noun)
		{
			this.kind = kind;
			this.noun = noun;
		}

		String key()
		{
			return kind + ":" + noun;
		}
	}

	/** Something that was gathered. */
	static final class Gain
	{
		final int itemId;
		final long qty;
		/** True when the item never entered the inventory (it went into a storage container). */
		final boolean storage;

		Gain(int itemId, long qty, boolean storage)
		{
			this.itemId = itemId;
			this.qty = qty;
			this.storage = storage;
		}

		@Override
		public String toString()
		{
			return itemId + "x" + qty + (storage ? " (storage)" : "");
		}
	}

	/** Turns a message noun ("shrimps", "oak logs", "copper") into an item id, or -1. */
	interface Resolver
	{
		int resolve(Kind kind, String noun);
	}

	private static final Pattern[] PATTERNS = {
		// "You get some oak logs." / "You get some mushrooms."
		Pattern.compile("You get (?:some|an?) ([\\w' -]*?(?:logs?|mushrooms|bark))\\.?"),
		// "You catch some shrimps." / "You catch a lobster!"
		Pattern.compile("You catch (?:a|an|some) ([\\w' -]+?)[.!]?"),
		// "You manage to mine some copper."
		Pattern.compile("You manage to mine (?:some|an?) ([\\w' -]+?)[.!]?"),
		// "You just found a Sapphire!" / "You just mined a Ruby!"
		Pattern.compile("You just (?:found|mined) (?:a|an) ([\\w' -]+?)[.!]?"),
		// herb patches: "You pick a Grimy ranarr weed." (wording unconfirmed; resolved only when it names a real item)
		Pattern.compile("You (?:pick|harvest) (?:a|an|some) ([\\w' -]+?)[.!]?"),
	};
	private static final Kind[] KINDS = {Kind.LOGS, Kind.FISH, Kind.ORE, Kind.GEM, Kind.HERB};
	/** Varrock platebody / celestial ring / Rada's blessing style "one more" messages. */
	private static final Pattern EXTRA = Pattern.compile("(?i).*\\b(?:an? )?(?:additional|extra) (?:ore|fish|logs?|gems?|herbs?)\\b.*");

	private static final int TYPE_INV = 0;
	private static final int TYPE_MSG = 1;
	private static final int TYPE_EXTRA = 2;

	private static final class Entry
	{
		final int tick;
		final int type;
		final int itemId;
		final int qty;
		final Parsed parsed;

		Entry(int tick, int type, int itemId, int qty, Parsed parsed)
		{
			this.tick = tick;
			this.type = type;
			this.itemId = itemId;
			this.qty = qty;
			this.parsed = parsed;
		}
	}

	private static final class Raw
	{
		final int tick;
		final String text;

		Raw(int tick, String text)
		{
			this.tick = tick;
			this.text = text;
		}
	}

	private final Resolver resolver;
	private final BiConsumer<String, Integer> onLearn;
	private final Map<String, Integer> learned = new HashMap<>();
	private final List<Entry> pending = new ArrayList<>();
	private final List<Integer> xpTicks = new ArrayList<>();
	private final List<Raw> raw = new ArrayList<>();
	private final Set<String> unmatched = new LinkedHashSet<>();

	/**
	 * @param learned message key -> item id learned earlier (copied)
	 * @param onLearn called when a new message key -> item id link is learned
	 */
	GatherMatcher(Resolver resolver, Map<String, Integer> learned, BiConsumer<String, Integer> onLearn)
	{
		this.resolver = resolver;
		this.onLearn = onLearn;
		if (learned != null)
		{
			this.learned.putAll(learned);
		}
	}

	/** @return the gathering message, or null when the text isn't one. */
	static Parsed parse(String text)
	{
		if (text == null)
		{
			return null;
		}
		String t = text.trim();
		for (int i = 0; i < PATTERNS.length; i++)
		{
			Matcher m = PATTERNS[i].matcher(t);
			if (m.matches())
			{
				String noun = m.group(1).trim().toLowerCase(Locale.ROOT);
				if (!noun.isEmpty())
				{
					return new Parsed(KINDS[i], noun);
				}
			}
		}
		return null;
	}

	/** The item names a message noun can stand for, most likely first. */
	static List<String> candidates(Kind kind, String noun)
	{
		String cap = noun.isEmpty() ? noun : Character.toUpperCase(noun.charAt(0)) + noun.substring(1);
		List<String> out = new ArrayList<>(3);
		switch (kind)
		{
			case FISH:
				out.add("Raw " + noun);
				out.add(cap);
				break;
			case ORE:
				out.add(cap + " ore");
				out.add(cap);
				break;
			case GEM:
				out.add("Uncut " + noun);
				out.add(cap);
				break;
			case HERB:
				out.add("Grimy " + noun);
				out.add(cap);
				break;
			default:
				out.add(cap);
				break;
		}
		return out;
	}

	void clear()
	{
		pending.clear();
		xpTicks.clear();
		raw.clear();
	}

	void inventoryGain(int tick, int itemId, int qty)
	{
		if (qty > 0)
		{
			pending.add(new Entry(tick, TYPE_INV, itemId, qty, null));
		}
	}

	void gatherXp(int tick)
	{
		xpTicks.add(tick);
	}

	/** Every game / spam message; gathering ones are used, the rest kept briefly for the unmatched report. */
	void message(int tick, String text)
	{
		if (text == null || text.isEmpty())
		{
			return;
		}
		raw.add(new Raw(tick, text));
		Parsed p = parse(text);
		if (p != null)
		{
			pending.add(new Entry(tick, TYPE_MSG, -1, 1, p));
		}
		else if (EXTRA.matcher(text).matches())
		{
			pending.add(new Entry(tick, TYPE_EXTRA, -1, 1, null));
		}
	}

	private int resolve(Parsed p)
	{
		Integer id = learned.get(p.key());
		if (id != null)
		{
			return id;
		}
		int r = resolver.resolve(p.kind, p.noun);
		if (r > 0)
		{
			learned.put(p.key(), r);
		}
		return r;
	}

	private boolean xpNear(int from, int to)
	{
		for (int t : xpTicks)
		{
			if (t >= from && t <= to)
			{
				return true;
			}
		}
		return false;
	}

	/** Resolves every action that is complete by tick {@code now}. Call once per game tick. */
	List<Gain> process(int now)
	{
		List<Gain> out = new ArrayList<>();
		while (true)
		{
			int t0 = Integer.MAX_VALUE;
			for (Entry e : pending)
			{
				t0 = Math.min(t0, e.tick);
			}
			for (int t : xpTicks)
			{
				t0 = Math.min(t0, t);
			}
			if (t0 == Integer.MAX_VALUE || now < t0 + 3)
			{
				break;
			}
			processCluster(t0, out);
		}
		raw.removeIf(r -> r.tick < now - 6);
		return out;
	}

	/** One action: everything that happened in ticks t0 and t0 + 1. */
	private void processCluster(int t0, List<Gain> out)
	{
		final int t1 = t0 + 1;
		boolean xp = xpNear(t0 - 1, t1 + 1);
		xpTicks.removeIf(t -> t <= t1);

		Map<Integer, Long> inv = new HashMap<>();
		List<Parsed> messages = new ArrayList<>();
		int extras = 0;
		for (Iterator<Entry> it = pending.iterator(); it.hasNext(); )
		{
			Entry e = it.next();
			if (e.tick > t1)
			{
				continue;
			}
			it.remove();
			if (e.type == TYPE_INV)
			{
				inv.merge(e.itemId, (long) e.qty, Long::sum);
			}
			else if (e.type == TYPE_MSG)
			{
				messages.add(e.parsed);
			}
			else
			{
				extras++;
			}
		}
		// "you got an extra one" repeats the message before it
		if (extras > 0 && !messages.isEmpty())
		{
			Parsed last = messages.get(messages.size() - 1);
			for (int i = 0; i < extras; i++)
			{
				messages.add(last);
			}
		}

		// messages explained by an inventory gain of the same item
		Map<Integer, Long> invLeft = new HashMap<>(inv);
		List<Parsed> leftover = new ArrayList<>();
		Map<Parsed, Integer> resolved = new HashMap<>();
		for (Parsed p : messages)
		{
			int id = resolved.computeIfAbsent(p, this::resolve);
			Long have = id > 0 ? invLeft.get(id) : null;
			if (have != null && have > 0)
			{
				invLeft.put(id, have - 1);
			}
			else
			{
				leftover.add(p);
			}
		}

		// learn: messages of one kind left over and exactly one item gained -> that's what they mean
		invLeft.values().removeIf(v -> v <= 0);
		if (!leftover.isEmpty() && invLeft.size() == 1 && allSameKey(leftover))
		{
			Map.Entry<Integer, Long> only = invLeft.entrySet().iterator().next();
			String key = leftover.get(0).key();
			if (!Integer.valueOf(only.getKey()).equals(learned.get(key)))
			{
				learned.put(key, only.getKey());
				if (onLearn != null)
				{
					onLearn.accept(key, only.getKey());
				}
			}
			long used = Math.min(leftover.size(), only.getValue());
			for (int i = 0; i < used; i++)
			{
				leftover.remove(leftover.size() - 1);
			}
		}

		// inventory gains count when gathering XP came with them
		if (xp)
		{
			for (Map.Entry<Integer, Long> e : inv.entrySet())
			{
				out.add(new Gain(e.getKey(), e.getValue(), false));
			}
		}
		// messages with no inventory gain: the item went into a container
		Map<Integer, Long> stored = new HashMap<>();
		for (Parsed p : leftover)
		{
			int id = resolve(p);
			if (id > 0)
			{
				stored.merge(id, 1L, Long::sum);
			}
			else
			{
				report(t0, t1, "unknown item: ");
			}
		}
		for (Map.Entry<Integer, Long> e : stored.entrySet())
		{
			out.add(new Gain(e.getKey(), e.getValue(), true));
		}

		if (xp && inv.isEmpty() && messages.isEmpty())
		{
			report(t0, t1, "");
		}
	}

	private static boolean allSameKey(List<Parsed> list)
	{
		String key = list.get(0).key();
		for (Parsed p : list)
		{
			if (!p.key().equals(key))
			{
				return false;
			}
		}
		return true;
	}

	private void report(int t0, int t1, String prefix)
	{
		for (Raw r : raw)
		{
			if (r.tick >= t0 - 1 && r.tick <= t1 + 1 && unmatched.size() < 500)
			{
				unmatched.add(prefix + r.text.replaceAll("\\d+", "#"));
			}
		}
	}

	/** Chat lines seen with gathering XP that could not be turned into an item; each is returned once. */
	List<String> takeUnmatched()
	{
		List<String> out = new ArrayList<>(unmatched);
		unmatched.clear();
		return out;
	}

	Map<String, Integer> learned()
	{
		return new HashMap<>(learned);
	}
}
