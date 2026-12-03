package com.tileheatmap;

import com.google.gson.Gson;
import java.io.BufferedReader;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.client.util.Filepath;

/**
 * Rebuilds tile data for a time window (today, last week, one session) from the route and event
 * logs, in the same shape as the all-time region files, so any period can be mapped.
 */
final class RangeAggregator
{
	private RangeAggregator()
	{
	}

	/** @return the daily log files in {@code dir} whose date lies within the window, oldest first. */
	private static List<Filepath> files(Filepath dir, long fromMs, long toMs) throws IOException
	{
		List<Filepath> out = new ArrayList<>();
		LocalDate from = DailyCsvLog.dateOf(fromMs);
		LocalDate to = DailyCsvLog.dateOf(toMs);
		for (Filepath p : Fs.list(dir, ".csv"))
		{
			String name = p.getFileName();
			if (name.length() != 14)
			{
				continue; // not yyyy-MM-dd.csv (e.g. an older file moved aside)
			}
			try
			{
				LocalDate date = LocalDate.parse(name.substring(0, 10));
				if (!date.isBefore(from) && !date.isAfter(to))
				{
					out.add(p);
				}
			}
			catch (RuntimeException e)
			{
				// not a daily log
			}
		}
		return out;
	}

	private static TileData tile(Map<Integer, Map<Integer, TileData>> regions, int x, int y, int plane)
	{
		if (x < 0 || y < 0 || x >= 16384 || y >= 16384 || plane < 0 || plane > 3)
		{
			return null;
		}
		return regions.computeIfAbsent(RegionData.idOf(x, y), k -> new HashMap<>())
			.computeIfAbsent(RegionData.key(x, y, plane), k -> new TileData(x, y, plane));
	}

	/** @return region id -> tile key -> tile, built only from what happened in [fromMs, toMs). */
	static Map<Integer, Map<Integer, TileData>> aggregate(Filepath profileDir, long fromMs, long toMs) throws IOException
	{
		return aggregate(profileDir, fromMs, toMs, Collections.emptyMap());
	}

	/**
	 * @param itemHa item id -> high alchemy value of one, used for the loot high alch totals
	 */
	static Map<Integer, Map<Integer, TileData>> aggregate(Filepath profileDir, long fromMs, long toMs, Map<Integer, Integer> itemHa) throws IOException
	{
		Map<Integer, Map<Integer, TileData>> regions = new HashMap<>();

		// where the player was: steps and time
		for (Filepath file : files(profileDir.joinSegment("routes"), fromMs, toMs))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!RouteLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					String[] f = line.split(",");
					if (f.length < 6)
					{
						continue;
					}
					try
					{
						long t = Long.parseLong(f[0]) * 1000L;
						if (t < fromMs || t >= toMs)
						{
							continue;
						}
						TileData tile = tile(regions, Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]));
						if (tile == null)
						{
							continue;
						}
						char kind = f[5].isEmpty() ? '?' : f[5].charAt(0);
						if (kind == 'o' || kind == 's')
						{
							// at sea: the sailing heatmap, not the on-foot one
							tile.sailTicks += Long.parseLong(f[4]);
							if (kind == 'o')
							{
								tile.sailOwn++;
							}
							else
							{
								tile.sailOther++;
							}
							continue;
						}
						tile.ticks += Long.parseLong(f[4]);
						if (kind == 'w' || kind == 'r' || kind == 't')
						{
							tile.steps++;
						}
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}

		// what happened there
		for (Filepath file : files(profileDir.joinSegment("events"), fromMs, toMs))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!EventLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					List<String> f = parseCsv(line);
					if (f.size() < 14)
					{
						continue;
					}
					try
					{
						long t = Long.parseLong(f.get(1));
						if (t < fromMs || t >= toMs)
						{
							continue;
						}
						TileData tile = tile(regions, Integer.parseInt(f.get(6)), Integer.parseInt(f.get(7)), Integer.parseInt(f.get(8)));
						if (tile == null)
						{
							continue;
						}
						int id = Integer.parseInt(f.get(9));
						String name = f.get(10);
						long amount = Long.parseLong(f.get(11));
						long value = Long.parseLong(f.get(12));
						switch (f.get(5))
						{
							case "XP":
								tile.addXp(name, amount);
								break;
							case "KILL":
								tile.addKill(id);
								break;
							case "LOOT":
								tile.addLoot(id, amount, value, (long) itemHa.getOrDefault(id, 0) * amount);
								break;
							case "GATHER":
								tile.addGathered(id, amount, value);
								break;
							case "DMG_DEALT":
								tile.dmgDealt += amount;
								break;
							case "DMG_TAKEN":
								tile.dmgTaken += amount;
								break;
							case "DEATH":
								tile.deaths++;
								break;
							case "TP_OUT":
								if (!f.get(13).startsWith("SHORTCUT:"))
								{
									tile.tpOut++;
								}
								break;
							case "TP_IN":
								if (!f.get(13).startsWith("SHORTCUT:"))
								{
									tile.tpIn++;
								}
								break;
							case "MSG":
								tile.msgs++;
								break;
							default:
								break;
						}
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}
		return regions;
	}

	/** Same JSON shape as the viewer's /api/all. */
	static String rangeJson(Filepath profileDir, long fromMs, long toMs, Gson tileGson, Map<Integer, Integer> itemHa) throws IOException
	{
		Map<Integer, Map<Integer, TileData>> regions = aggregate(profileDir, fromMs, toMs, itemHa);
		StringBuilder sb = new StringBuilder(1 << 16).append("{\"regions\":{");
		boolean first = true;
		for (Map.Entry<Integer, Map<Integer, TileData>> e : regions.entrySet())
		{
			DataStore.RegionFile f = new DataStore.RegionFile();
			f.region = e.getKey();
			f.tiles = new ArrayList<>(e.getValue().values());
			if (!first)
			{
				sb.append(',');
			}
			first = false;
			sb.append('"').append(e.getKey()).append("\":{\"version\":0,\"data\":").append(tileGson.toJson(f)).append('}');
		}
		return sb.append("}}").toString();
	}

	/**
	 * The route walked in the window as {@code [[epochSec,x,y,plane,ticks,"kind"],...]}, oldest first.
	 * Rows beyond {@code maxRows} are dropped and "truncated" is set.
	 */
	static String routeJson(Filepath profileDir, long fromMs, long toMs, int maxRows) throws IOException
	{
		StringBuilder sb = new StringBuilder(1 << 16).append("{\"rows\":[");
		int rows = 0;
		boolean truncated = false;
		outer:
		for (Filepath file : files(profileDir.joinSegment("routes"), fromMs, toMs))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!RouteLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					String[] f = line.split(",");
					if (f.length < 6 || f[5].isEmpty())
					{
						continue;
					}
					try
					{
						long sec = Long.parseLong(f[0]);
						if (sec * 1000L < fromMs || sec * 1000L >= toMs)
						{
							continue;
						}
						int x = Integer.parseInt(f[1]);
						int y = Integer.parseInt(f[2]);
						int plane = Integer.parseInt(f[3]);
						long ticks = Long.parseLong(f[4]);
						char kind = f[5].charAt(0);
						if (!Character.isLetter(kind))
						{
							continue;
						}
						if (rows >= maxRows)
						{
							truncated = true;
							break outer;
						}
						if (rows++ > 0)
						{
							sb.append(',');
						}
						sb.append('[').append(sec).append(',').append(x).append(',').append(y).append(',').append(plane)
							.append(',').append(ticks).append(",\"").append(kind).append("\"]");
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}
		return sb.append("],\"truncated\":").append(truncated).append('}').toString();
	}

	/** The teleports done in [fromMs, toMs), by route and method, rebuilt from the event log. */
	static List<DataStore.TpRoute> teleports(Filepath profileDir, long fromMs, long toMs) throws IOException
	{
		Map<String, DataStore.TpRoute> routes = new HashMap<>();
		for (Filepath file : files(profileDir.joinSegment("events"), fromMs, toMs))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!EventLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					if (!line.contains(",TP_OUT,"))
					{
						continue;
					}
					List<String> f = parseCsv(line);
					if (f.size() < 14)
					{
						continue;
					}
					try
					{
						long t = Long.parseLong(f.get(1));
						if (t < fromMs || t >= toMs)
						{
							continue;
						}
						String[] to = f.get(10).trim().split(" ");
						if (to.length < 3)
						{
							continue;
						}
						String source = f.get(13);
						int colon = source.indexOf(':');
						String kind = colon > 0 ? source.substring(0, colon) : "OTHER";
						String label = colon > 0 ? source.substring(colon + 1) : "Unknown";
						if ("ITEM".equals(kind))
						{
							// older rows kept the charges ("Ring of dueling(8)"); one item is one method
							int cut = label.indexOf(" → ");
							label = TeleportTracker.itemName(cut > 0 ? label.substring(0, cut) : label) + (cut > 0 ? label.substring(cut) : "");
						}
						String key = f.get(6) + "," + f.get(7) + "," + f.get(8) + ">" + to[0] + "," + to[1] + "," + to[2] + "|" + kind + "|" + label;
						DataStore.TpRoute route = routes.get(key);
						if (route == null)
						{
							route = new DataStore.TpRoute();
							route.fx = Integer.parseInt(f.get(6));
							route.fy = Integer.parseInt(f.get(7));
							route.fp = Integer.parseInt(f.get(8));
							route.tx = Integer.parseInt(to[0]);
							route.ty = Integer.parseInt(to[1]);
							route.tp = Integer.parseInt(to[2]);
							route.kind = kind;
							String name = label;
							int arrow = label.indexOf(" → ");
							if (arrow > 0)
							{
								route.detail = label.substring(arrow + 3);
								name = label.substring(0, arrow);
							}
							if ("TRAVEL".equals(kind) && name.startsWith("Travel: "))
							{
								name = name.substring(8);
							}
							else if ("SHORTCUT".equals(kind) && name.startsWith("Shortcut: "))
							{
								name = name.substring(10);
							}
							route.name = name;
							if ("TRAVEL".equals(kind))
							{
								route.transport = Transport.ofName(name).name();
							}
							int id = Integer.parseInt(f.get(9));
							if ("ITEM".equals(kind))
							{
								route.itemId = id;
							}
							else if ("SPELL".equals(kind) || "MINIGAME".equals(kind) || "SHORTCUT".equals(kind))
							{
								route.spriteId = id;
							}
							routes.put(key, route);
						}
						route.count++;
						route.last = Math.max(route.last, t);
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}
		return new ArrayList<>(routes.values());
	}

	/**
	 * Drops worth at least {@code minValue} (GE or alch) in all event logs, oldest first; used once
	 * to fill the notable-drops list with what happened before it existed.
	 */
	static List<DataStore.NotableDrop> notableDrops(Filepath profileDir, long minValue, Map<Integer, Integer> itemHa) throws IOException
	{
		List<DataStore.NotableDrop> out = new ArrayList<>();
		for (Filepath file : files(profileDir.joinSegment("events"), 0, Long.MAX_VALUE / 2))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!EventLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					if (!line.contains(",LOOT,"))
					{
						continue;
					}
					List<String> f = parseCsv(line);
					if (f.size() < 14)
					{
						continue;
					}
					try
					{
						int id = Integer.parseInt(f.get(9));
						long qty = Long.parseLong(f.get(11));
						long value = Long.parseLong(f.get(12));
						long ha = qty * itemHa.getOrDefault(id, 0);
						if (Math.max(value, ha) < minValue)
						{
							continue;
						}
						DataStore.NotableDrop d = new DataStore.NotableDrop();
						d.time = Long.parseLong(f.get(1));
						d.x = Integer.parseInt(f.get(6));
						d.y = Integer.parseInt(f.get(7));
						d.p = Integer.parseInt(f.get(8));
						d.itemId = id;
						d.item = f.get(10);
						d.qty = qty;
						d.value = value;
						d.ha = ha;
						d.source = f.get(13).isEmpty() ? null : f.get(13);
						out.add(d);
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}
		out.sort((a, b) -> Long.compare(a.time, b.time));
		return out;
	}

	/**
	 * Deaths, player kills and the loss of hardcore status in all event logs, oldest first; used
	 * once to fill the deaths list with what happened before it existed. DEATH rows carry the killer
	 * (name, combat level in the id column, PLAYER or NPC as the source) since version 1.9.
	 */
	static List<DataStore.LifeEvent> lifeEvents(Filepath profileDir) throws IOException
	{
		List<DataStore.LifeEvent> out = new ArrayList<>();
		for (Filepath file : files(profileDir.joinSegment("events"), 0, Long.MAX_VALUE / 2))
		{
			try (BufferedReader r = Fs.reader(file))
			{
				String line = r.readLine();
				if (!EventLog.HEADER.equals(line))
				{
					continue;
				}
				while ((line = r.readLine()) != null)
				{
					if (!line.contains(",DEATH,") && !line.contains(",PK_KILL,") && !line.contains(",HC_LOST,"))
					{
						continue;
					}
					List<String> f = parseCsv(line);
					if (f.size() < 14)
					{
						continue;
					}
					try
					{
						DataStore.LifeEvent e = new DataStore.LifeEvent();
						String type = f.get(5);
						e.time = Long.parseLong(f.get(1));
						e.world = Integer.parseInt(f.get(3));
						e.x = Integer.parseInt(f.get(6));
						e.y = Integer.parseInt(f.get(7));
						e.p = Integer.parseInt(f.get(8));
						e.level = Integer.parseInt(f.get(9));
						e.name = f.get(10).isEmpty() ? null : f.get(10);
						if ("DEATH".equals(type))
						{
							e.type = "PLAYER".equals(f.get(13)) ? DataStore.PK_DEATH : DataStore.DEATH;
						}
						else if ("PK_KILL".equals(type))
						{
							e.type = DataStore.PK_KILL;
						}
						else if ("HC_LOST".equals(type))
						{
							e.type = DataStore.HARDCORE_LOST;
						}
						else
						{
							continue;
						}
						out.add(e);
					}
					catch (NumberFormatException e)
					{
						// damaged row
					}
				}
			}
		}
		out.sort((a, b) -> Long.compare(a.time, b.time));
		return out;
	}

	/** Splits one CSV line, honouring double-quoted fields. */
	static List<String> parseCsv(String line)
	{
		List<String> out = new ArrayList<>(16);
		StringBuilder cur = new StringBuilder();
		boolean quoted = false;
		for (int i = 0; i < line.length(); i++)
		{
			char c = line.charAt(i);
			if (quoted)
			{
				if (c == '"')
				{
					if (i + 1 < line.length() && line.charAt(i + 1) == '"')
					{
						cur.append('"');
						i++;
					}
					else
					{
						quoted = false;
					}
				}
				else
				{
					cur.append(c);
				}
			}
			else if (c == '"')
			{
				quoted = true;
			}
			else if (c == ',')
			{
				out.add(cur.toString());
				cur.setLength(0);
			}
			else
			{
				cur.append(c);
			}
		}
		out.add(cur.toString());
		return out;
	}
}
