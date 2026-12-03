package com.tileheatmap;

import java.util.HashMap;

/**
 * All tracked tiles of one 64x64 map region (all four planes). One region = one file on disk.
 */
class RegionData
{
	final int id;
	/** Keyed by {@link #key(int, int, int)}. Only modified on the client thread, under the DataStore lock. */
	final HashMap<Integer, TileData> tiles = new HashMap<>();
	/** Bumped on every change; lets the world map overlay know when to redraw. */
	volatile long version;
	/** True when the in-memory state is newer than the file. */
	volatile boolean dirty;

	RegionData(int id, long version)
	{
		this.id = id;
		this.version = version;
	}

	int baseX()
	{
		return (id >> 8) << 6;
	}

	int baseY()
	{
		return (id & 0xFF) << 6;
	}

	static int idOf(int x, int y)
	{
		return ((x >> 6) << 8) | (y >> 6);
	}

	static int key(int x, int y, int plane)
	{
		return (plane << 12) | ((x & 63) << 6) | (y & 63);
	}
}
