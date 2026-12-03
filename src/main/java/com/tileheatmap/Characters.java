package com.tileheatmap;

import com.google.gson.Gson;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.runelite.client.util.Filepath;

/**
 * The characters that have data saved: one folder per account under {@code profiles/}, and a
 * separate one for each special game mode (Leagues, Deadman, ...) played on that account.
 */
final class Characters
{
	static final class Entry
	{
		/** The folder name: the account's id from the game, plus the game mode when not a normal world. */
		final String id;
		/** The name last seen in game, or null. */
		final String name;
		/** The game mode (RuneLite's profile type name), or null for normal worlds. */
		final String type;
		/** The newest day this character has a daily log for ("2026-12-03"), or "" when none. */
		final String lastDay;
		/** Whether this is the character logged in right now. */
		final boolean live;

		Entry(String id, String name, String type, String lastDay, boolean live)
		{
			this.id = id;
			this.name = name;
			this.type = type;
			this.lastDay = lastDay;
			this.live = live;
		}

		Entry withLive(boolean live)
		{
			return new Entry(id, name, type, lastDay, live);
		}

		/** "Zezima", "Zezima · Raging Echoes League", "Unnamed character (1a2b3c)", plus "(logged in)". */
		@Override
		public String toString()
		{
			String who = name != null && !name.isEmpty() ? name : "Unnamed character (" + id.substring(0, Math.min(6, id.length())) + ")";
			if (type != null && !type.isEmpty() && !"STANDARD".equals(type))
			{
				who += " · " + mode(type);
			}
			return live ? who + "  (logged in)" : who;
		}
	}

	private Characters()
	{
	}

	/** "RAGING_ECHOES_LEAGUE" → "Raging Echoes League". */
	static String mode(String type)
	{
		StringBuilder sb = new StringBuilder();
		for (String word : type.toLowerCase(Locale.ROOT).split("_"))
		{
			if (!word.isEmpty())
			{
				sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		return sb.toString();
	}

	/** Every character with data, most recently played first. */
	static List<Entry> list(Filepath root, Gson gson) throws IOException
	{
		List<Entry> out = new ArrayList<>();
		if (root == null)
		{
			return out;
		}
		for (Filepath dir : Fs.listDirs(root.joinSegment("profiles")))
		{
			DataStore.ProfileMeta meta = null;
			Filepath file = dir.joinSegment("profile.json");
			if (file.exists())
			{
				try
				{
					meta = gson.fromJson(Fs.read(file), DataStore.ProfileMeta.class);
				}
				catch (Exception e)
				{
					// unreadable: still list the character, without its name
				}
			}
			// the newest daily log, of either kind (walking alone only writes the route log)
			String lastDay = "";
			for (String log : new String[]{"events", "routes"})
			{
				List<Filepath> days = Fs.list(dir.joinSegment(log), ".csv");
				if (!days.isEmpty())
				{
					String d = days.get(days.size() - 1).getFileName().replace(".csv", "");
					lastDay = d.compareTo(lastDay) > 0 ? d : lastDay;
				}
			}
			if (meta == null && lastDay.isEmpty() && !dir.joinSegment("regions").isDirectory())
			{
				continue; // not a character's folder
			}
			out.add(new Entry(dir.getFileName(), meta == null ? null : meta.name, meta == null ? null : meta.type, lastDay, false));
		}
		out.sort(Comparator.comparing((Entry c) -> c.lastDay).reversed().thenComparing(c -> c.id));
		return out;
	}
}
