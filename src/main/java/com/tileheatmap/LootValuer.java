package com.tileheatmap;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Parses the "custom item values" setting: one entry per line (or comma/semicolon separated),
 * each "item name or id = value". Values accept k / m / b suffixes.
 */
class LootValuer
{
	private final Map<Integer, Long> byId = new HashMap<>();
	private final Map<String, Long> byName = new HashMap<>();

	LootValuer(String text)
	{
		if (text == null)
		{
			return;
		}
		for (String entry : text.split("[\\r\\n,;]+"))
		{
			int eq = Math.max(entry.lastIndexOf('='), entry.lastIndexOf(':'));
			if (eq <= 0)
			{
				continue;
			}
			String key = entry.substring(0, eq).trim().toLowerCase(Locale.ROOT);
			Long value = parseValue(entry.substring(eq + 1));
			if (key.isEmpty() || value == null)
			{
				continue;
			}
			try
			{
				byId.put(Integer.parseInt(key), value);
			}
			catch (NumberFormatException e)
			{
				byName.put(key, value);
			}
		}
	}

	static Long parseValue(String raw)
	{
		String s = raw.trim().toLowerCase(Locale.ROOT).replace("gp", "").replace("_", "").replace(" ", "");
		if (s.isEmpty())
		{
			return null;
		}
		double mult = 1;
		char last = s.charAt(s.length() - 1);
		if (last == 'k')
		{
			mult = 1_000;
		}
		else if (last == 'm')
		{
			mult = 1_000_000;
		}
		else if (last == 'b')
		{
			mult = 1_000_000_000;
		}
		if (mult != 1)
		{
			s = s.substring(0, s.length() - 1);
		}
		try
		{
			return Math.round(Double.parseDouble(s) * mult);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/** @return the user-set value for one of this item, or null when the item is not listed. */
	Long custom(int itemId, String name)
	{
		Long v = byId.get(itemId);
		if (v == null && name != null)
		{
			v = byName.get(name.trim().toLowerCase(Locale.ROOT));
		}
		return v;
	}

	int size()
	{
		return byId.size() + byName.size();
	}
}
