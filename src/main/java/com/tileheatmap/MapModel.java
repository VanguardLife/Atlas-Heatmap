package com.tileheatmap;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the map window shows: the tiles of the chosen period, the value of each tile for the chosen
 * metric, the colour scale and the totals. Only used on the Swing thread; new tile data is built
 * elsewhere and handed over with {@link #setRegions}.
 */
class MapModel
{
	static final class Region
	{
		final int id;
		final int bx;
		final int by;
		final List<TileData> tiles;
		final long version;
		/** Value per tile of the selected plane(s), row 0 = northern edge. */
		final double[] vals = new double[4096];
		double max;
		/** Heat images: level 0 = 1 px per tile, 1..3 = 2x2, 4x4, 8x8 tiles per pixel. */
		final BufferedImage[] heat = new BufferedImage[4];
		private Map<Integer, List<TileData>> byXY;

		Region(int id, List<TileData> tiles, long version)
		{
			this.id = id;
			this.bx = (id >> 8) << 6;
			this.by = (id & 0xFF) << 6;
			this.tiles = tiles;
			this.version = version;
		}

		List<TileData> at(int x, int y)
		{
			if (byXY == null)
			{
				byXY = new HashMap<>();
				for (TileData t : tiles)
				{
					byXY.computeIfAbsent(((t.x & 63) << 6) | (t.y & 63), k -> new ArrayList<>()).add(t);
				}
			}
			List<TileData> list = byXY.get(((x & 63) << 6) | (y & 63));
			return list == null ? Collections.emptyList() : list;
		}
	}

	/** Totals of everything on the selected plane(s). */
	static final class Totals
	{
		long tiles;
		long steps;
		long ticks;
		long xp;
		long kills;
		long loot;
		long lootHa;
		long gathered;
		long gatherValue;
		long dealt;
		long taken;
		long deaths;
		long teleports;
		long messages;
		long sailed;
		final Map<String, Long> xpBySkill = new HashMap<>();
		final Map<String, Long> killsByName = new HashMap<>();

		void add(TileData t, Map<Integer, DataStore.NpcName> npcs)
		{
			tiles++;
			steps += t.steps;
			ticks += t.ticks;
			xp += t.totalXp();
			kills += t.totalKills();
			loot += t.lootValue;
			lootHa += haOf(t, null);
			gathered += t.totalGathered();
			gatherValue += t.gatherValue;
			dealt += t.dmgDealt;
			taken += t.dmgTaken;
			deaths += t.deaths;
			teleports += t.tpIn;
			messages += t.msgs;
			sailed += t.sailOwn + t.sailOther;
			if (t.xp != null)
			{
				t.xp.forEach((k, v) -> xpBySkill.merge(k, v, Long::sum));
			}
			if (t.kills != null)
			{
				t.kills.forEach((id, n) ->
				{
					DataStore.NpcName nn = npcs == null ? null : npcs.get(id);
					killsByName.merge(nn == null ? "NPC " + id : nn.name, (long) n, Long::sum);
				});
			}
		}
	}

	/** One line of a loot list: an item with its quantity, GE value at drop time (null = unknown) and alch value. */
	static final class LootLine
	{
		final int itemId;
		long qty;
		Long ge = 0L;
		long ha;
		/** for drop tables: how many kills / openings gave it */
		long times;

		LootLine(int itemId)
		{
			this.itemId = itemId;
		}
	}

	private Map<Integer, Region> regions = new HashMap<>();
	DataStore.Names names = new DataStore.Names();

	Metric metric = Metric.TIME;
	/** Skill name, monster name or item id (as text) depending on the metric; null = all. */
	String filter;
	/** -1 = all planes. */
	int plane = -1;
	boolean logScale = true;

	double max;
	Totals totals = new Totals();
	/** Hottest tiles: {x, y, value}. */
	List<double[]> top = new ArrayList<>();

	Map<Integer, Region> regions()
	{
		return regions;
	}

	void setRegions(Map<Integer, Region> regions)
	{
		this.regions = regions;
		recompute();
	}

	private static double rate(double amount, TileData t)
	{
		return t.perHour(amount);
	}

	static long haOf(TileData t, Map<Integer, Integer> itemHa)
	{
		if (t.lootHa != 0 || t.loot == null || itemHa == null)
		{
			return t.lootHa;
		}
		long v = 0;
		for (Map.Entry<Integer, Long> e : t.loot.entrySet())
		{
			v += e.getValue() * itemHa.getOrDefault(e.getKey(), 0);
		}
		return v;
	}

	/** The number the chosen metric gives this tile. */
	double value(TileData t)
	{
		switch (metric)
		{
			case XP_TOTAL:
				return filter == null ? t.totalXp() : xpOf(t, filter);
			case XP_PER_HOUR:
				return rate(filter == null ? t.totalXp() : xpOf(t, filter), t);
			case KILLS:
				if (filter == null)
				{
					return t.totalKills();
				}
				if (t.kills == null)
				{
					return 0;
				}
				long n = 0;
				for (Map.Entry<Integer, Integer> e : t.kills.entrySet())
				{
					DataStore.NpcName nn = names.npcs.get(e.getKey());
					if (nn != null && filter.equals(nn.name))
					{
						n += e.getValue();
					}
				}
				return n;
			case LOOT_VALUE:
				if (filter == null)
				{
					return t.lootValue;
				}
				Long q = t.loot == null ? null : t.loot.get(Integer.parseInt(filter));
				return q == null ? 0 : q;
			case LOOT_HA:
				return haOf(t, names.itemHa);
			case GATHERED:
				if (filter == null)
				{
					return t.totalGathered();
				}
				Long g = t.gathered == null ? null : t.gathered.get(Integer.parseInt(filter));
				return g == null ? 0 : g;
			default:
				return t.value(metric, null);
		}
	}

	private static long xpOf(TileData t, String skill)
	{
		Long v = t.xp == null ? null : t.xp.get(skill);
		return v == null ? 0 : v;
	}

	/** Rebuilds the values, colour scale, totals and hottest tiles after the data or a setting changed. */
	void recompute()
	{
		boolean peak = metric.peak;
		double globalMax = 0;
		Totals tot = new Totals();
		for (Region r : regions.values())
		{
			java.util.Arrays.fill(r.vals, 0);
			java.util.Arrays.fill(r.heat, null);
			double rmax = 0;
			for (TileData t : r.tiles)
			{
				if (plane >= 0 && t.p != plane)
				{
					continue;
				}
				tot.add(t, names.npcs);
				double v = value(t);
				if (v <= 0)
				{
					continue;
				}
				int i = (63 - (t.y & 63)) * 64 + (t.x & 63);
				r.vals[i] = peak ? Math.max(r.vals[i], v) : r.vals[i] + v;
				rmax = Math.max(rmax, r.vals[i]);
			}
			r.max = rmax;
			globalMax = Math.max(globalMax, rmax);
		}
		max = globalMax;
		version++;
		totals = tot;

		List<double[]> best = new ArrayList<>();
		double threshold = 0;
		for (Region r : regions.values())
		{
			if (r.max <= threshold)
			{
				continue;
			}
			for (int i = 0; i < 4096; i++)
			{
				if (r.vals[i] > threshold)
				{
					best.add(new double[]{r.bx + (i & 63), r.by + 63 - (i >> 6), r.vals[i]});
					if (best.size() >= 400)
					{
						best.sort((a, b) -> Double.compare(b[2], a[2]));
						best.subList(25, best.size()).clear();
						threshold = best.get(24)[2];
					}
				}
			}
		}
		best.sort((a, b) -> Double.compare(b[2], a[2]));
		if (best.size() > 25)
		{
			best.subList(25, best.size()).clear();
		}
		top = best;
	}

	double valueAt(int x, int y)
	{
		Region r = regions.get(RegionData.idOf(x, y));
		return r == null ? 0 : r.vals[(63 - (y & 63)) * 64 + (x & 63)];
	}

	List<TileData> tilesAt(int x, int y)
	{
		Region r = regions.get(RegionData.idOf(x, y));
		if (r == null)
		{
			return Collections.emptyList();
		}
		List<TileData> out = new ArrayList<>();
		for (TileData t : r.at(x, y))
		{
			if (plane < 0 || t.p == plane)
			{
				out.add(t);
			}
		}
		out.sort((a, b) -> a.p - b.p);
		return out;
	}

	/** Heat image of a region; level 0 = one pixel per tile, higher levels pool tiles (keeping the max). */
	BufferedImage heat(Region r, int level)
	{
		BufferedImage img = r.heat[level];
		if (img != null)
		{
			return img;
		}
		int size = 64 >> level;
		int block = 1 << level;
		img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		int[] px = new int[size * size];
		for (int py = 0; py < size; py++)
		{
			for (int pxx = 0; pxx < size; pxx++)
			{
				double v = 0;
				for (int by = 0; by < block; by++)
				{
					for (int bx = 0; bx < block; bx++)
					{
						v = Math.max(v, r.vals[(py * block + by) * 64 + pxx * block + bx]);
					}
				}
				if (v > 0)
				{
					double t = logScale ? HeatColors.normalize(v, max) : Math.min(1, v / max);
					px[py * size + pxx] = HeatColors.argb(t, 255);
				}
			}
		}
		img.setRGB(0, 0, size, size, px, 0, size);
		r.heat[level] = img;
		return img;
	}

	/** What was done in one patch of the map. */
	static final class Activity
	{
		/** XP-weighted centre, in tiles. */
		double x;
		double y;
		long xp;
		long ticks;
		final Map<String, Long> skills = new HashMap<>();
		final Map<Integer, Long> gathered = new HashMap<>();
		final Map<Integer, Long> kills = new HashMap<>();

		String topSkill()
		{
			return skills.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
		}
	}

	/** Bumped whenever values are recomputed, so cached summaries know they're stale. */
	int version;
	private int activityVersion = -1;
	private int activityCell;
	private List<Activity> activityCache = Collections.emptyList();

	/**
	 * XP grouped into square cells of {@code cell} tiles (only cells with a reasonable amount of
	 * XP: at least 500 and at least 2% of the busiest cell), busiest first, at most 80.
	 */
	List<Activity> activity(int cell)
	{
		if (activityVersion == version && activityCell == cell)
		{
			return activityCache;
		}
		Map<Long, Activity> cells = new HashMap<>();
		for (Region r : regions.values())
		{
			for (TileData t : r.tiles)
			{
				if (t.xp == null || t.xp.isEmpty() || (plane >= 0 && t.p != plane))
				{
					continue;
				}
				long xp = t.totalXp();
				if (xp <= 0)
				{
					continue;
				}
				long key = ((long) (t.x / cell) << 32) | (t.y / cell);
				Activity a = cells.computeIfAbsent(key, k -> new Activity());
				a.x += (t.x + 0.5) * xp;
				a.y += (t.y + 0.5) * xp;
				a.xp += xp;
				a.ticks += t.ticks;
				t.xp.forEach((k, v) -> a.skills.merge(k, v, Long::sum));
				if (t.gathered != null)
				{
					t.gathered.forEach((k, v) -> a.gathered.merge(k, v, Long::sum));
				}
				if (t.kills != null)
				{
					t.kills.forEach((k, v) -> a.kills.merge(k, (long) v, Long::sum));
				}
			}
		}
		long most = 0;
		for (Activity a : cells.values())
		{
			most = Math.max(most, a.xp);
		}
		final long min = Math.max(500, most / 50);
		List<Activity> list = new ArrayList<>();
		for (Activity a : cells.values())
		{
			if (a.xp >= min)
			{
				a.x /= a.xp;
				a.y /= a.xp;
				list.add(a);
			}
		}
		list.sort((a, b) -> Long.compare(b.xp, a.xp));
		if (list.size() > 80)
		{
			list = new ArrayList<>(list.subList(0, 80));
		}
		activityCache = list;
		activityVersion = version;
		activityCell = cell;
		return list;
	}

	/** "Woodcutting · Willow logs" or "Attack · Goblin": the skill and what was gathered or fought. */
	String caption(Activity a)
	{
		String skill = a.topSkill();
		String what = a.gathered.entrySet().stream().max(Map.Entry.comparingByValue()).map(e -> itemName(e.getKey())).orElse(null);
		if (what == null)
		{
			what = a.kills.entrySet().stream().max(Map.Entry.comparingByValue()).map(e ->
			{
				DataStore.NpcName n = names.npcs.get(e.getKey());
				return n == null ? null : n.name;
			}).orElse(null);
		}
		return (skill == null ? "XP" : skill) + (what == null ? "" : " · " + what);
	}

	/** "Woodcutting · 12,340 xp (1,234/h) · Willow logs ×520" */
	String describe(Activity a)
	{
		String skill = a.topSkill();
		StringBuilder sb = new StringBuilder(skill == null ? "XP" : skill).append(" · ").append(Fmt.num(a.xp)).append(" xp");
		double h = a.ticks * 0.6 / 3600;
		if (a.ticks >= TileData.RATE_MIN_TICKS)
		{
			sb.append(" (").append(Fmt.num((long) (a.xp / h))).append("/h)");
		}
		a.gathered.entrySet().stream().max(Map.Entry.comparingByValue())
			.ifPresent(e -> sb.append(" · ").append(itemName(e.getKey())).append(" ×").append(Fmt.num(e.getValue())));
		a.kills.entrySet().stream().max(Map.Entry.comparingByValue()).ifPresent(e ->
		{
			DataStore.NpcName n = names.npcs.get(e.getKey());
			sb.append(" · ").append(n == null ? "NPC " + e.getKey() : n.name).append(" ×").append(Fmt.num(e.getValue()));
		});
		return sb.toString();
	}

	/** Everything recorded inside a rectangle, on the selected plane(s). */
	Totals areaTotals(int x1, int y1, int x2, int y2, List<TileData> into)
	{
		Totals tot = new Totals();
		for (int rx = x1 >> 6; rx <= x2 >> 6; rx++)
		{
			for (int ry = y1 >> 6; ry <= y2 >> 6; ry++)
			{
				Region r = regions.get((rx << 8) | ry);
				if (r == null)
				{
					continue;
				}
				for (TileData t : r.tiles)
				{
					if (t.x < x1 || t.x > x2 || t.y < y1 || t.y > y2 || (plane >= 0 && t.p != plane))
					{
						continue;
					}
					tot.add(t, names.npcs);
					if (into != null)
					{
						into.add(t);
					}
				}
			}
		}
		return tot;
	}

	/** All loot of some tiles, one line per item. */
	List<LootLine> loot(Iterable<TileData> tiles)
	{
		Map<Integer, LootLine> m = new HashMap<>();
		for (TileData t : tiles)
		{
			if (t.loot == null || (plane >= 0 && t.p != plane))
			{
				continue;
			}
			for (Map.Entry<Integer, Long> e : t.loot.entrySet())
			{
				LootLine l = m.computeIfAbsent(e.getKey(), LootLine::new);
				l.qty += e.getValue();
				if (t.lootVal != null)
				{
					// recorded with per-item values; items worth nothing aren't listed there
					if (l.ge != null)
					{
						l.ge += t.lootVal.getOrDefault(e.getKey(), 0L);
					}
				}
				else if (t.loot.size() == 1 && l.ge != null)
				{
					l.ge += t.lootValue; // older tile with a single item: its total is that item's value
				}
				else
				{
					l.ge = null;
				}
				l.ha += e.getValue() * names.itemHa.getOrDefault(e.getKey(), 0);
			}
		}
		return new ArrayList<>(m.values());
	}

	List<LootLine> allLoot()
	{
		List<TileData> all = new ArrayList<>();
		for (Region r : regions.values())
		{
			all.addAll(r.tiles);
		}
		return loot(all);
	}

	String itemName(int id)
	{
		String n = names.items.get(id);
		return n == null ? "Item " + id : n;
	}
}
