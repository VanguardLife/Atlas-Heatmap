package com.tileheatmap;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;

/**
 * Place names for map labels and for naming teleport destinations: the game's own world map labels
 * ({@code places.tsv} in the plugin jar, read once from the game cache), with their floor and the
 * line breaks the game map uses.
 */
@Slf4j
final class Places
{
	static final class Place
	{
		/** 1 = region or ocean, 2 = city / town, 3 = smaller place. */
		final int tier;
		final int x;
		final int y;
		/** The floor the label belongs to (0 = ground level). */
		final int plane;
		/** The name on one line ("Draynor Village"). */
		final String name;
		/** The name as the game map breaks it over lines ("Draynor", "Village"). */
		final String[] lines;
		/** A sea, bay, strait, ... (drawn in blue italics). */
		final boolean water;

		Place(int tier, int x, int y, int plane, String label)
		{
			this.tier = tier;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.lines = label.split("\\|");
			this.name = String.join(" ", lines);
			this.water = WATER.matcher(name).find();
		}
	}

	private static final java.util.regex.Pattern WATER = java.util.regex.Pattern.compile(
		"(?i)\\b(sea|ocean|bay|strait|gulf|lagoon|channel|reef|shallows|waters|tides|sound|cove|harbour|lake|river)\\b");

	private static List<Place> all;
	/** Names already worked out, by tile (the map asks for the same teleport ends on every repaint). */
	private static final Map<Long, String> described = new ConcurrentHashMap<>();

	private Places()
	{
	}

	static synchronized List<Place> all()
	{
		if (all == null)
		{
			List<Place> list = new ArrayList<>();
			try (InputStream in = Places.class.getResourceAsStream("places.tsv"))
			{
				if (in != null)
				{
					BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
					String line;
					while ((line = r.readLine()) != null)
					{
						if (line.isEmpty() || line.startsWith("#"))
						{
							continue;
						}
						String[] f = line.split("\t");
						if (f.length >= 5)
						{
							list.add(new Place(Integer.parseInt(f[0].trim()), Integer.parseInt(f[1].trim()), Integer.parseInt(f[2].trim()),
								Integer.parseInt(f[3].trim()), f[4].trim()));
						}
						else if (f.length == 4)
						{
							list.add(new Place(Integer.parseInt(f[0].trim()), Integer.parseInt(f[1].trim()), Integer.parseInt(f[2].trim()), 0, f[3].trim()));
						}
					}
				}
			}
			catch (Exception e)
			{
				log.warn("Unable to read the place names", e);
			}
			all = Collections.unmodifiableList(list);
		}
		return all;
	}

	/** The nearest town or place (not region) within {@code maxDist} tiles, or null. */
	static Place near(int x, int y, int maxDist)
	{
		return nearest(x, y, maxDist, 2, 3);
	}

	private static Place nearest(int x, int y, double maxDist, int minTier, int maxTier)
	{
		Place best = null;
		double bestD = maxDist;
		for (Place p : all())
		{
			if (p.tier < minTier || p.tier > maxTier)
			{
				continue;
			}
			double d = Math.hypot(p.x - x, p.y - y);
			if (d <= bestD)
			{
				bestD = d;
				best = p;
			}
		}
		return best;
	}

	/**
	 * A name for a spot: a small place right next to it ("Grand Exchange"), else the town it's in
	 * ("Varrock"), else any place nearby, else "3213, 3424".
	 */
	static String describe(int x, int y)
	{
		return described.computeIfAbsent(((long) x << 32) | (y & 0xffffffffL), k -> lookUp(x, y));
	}

	private static String lookUp(int x, int y)
	{
		Place p = nearest(x, y, 25, 3, 3);
		if (p == null)
		{
			p = nearest(x, y, 60, 2, 2);
		}
		if (p == null)
		{
			p = nearest(x, y, 60, 3, 3);
		}
		return p != null ? p.name : x + ", " + y;
	}
}
