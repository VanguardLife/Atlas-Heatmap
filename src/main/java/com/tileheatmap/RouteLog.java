package com.tileheatmap;


import net.runelite.client.util.Filepath;
import java.time.LocalDate;

/**
 * Where the player was, tick by tick, as one row per stay on a tile:
 * {@code <profile>/routes/2026-11-23.csv} with {@code epochSec,x,y,plane,ticks,kind}.
 *
 * <p>kind: w = walked/ran onto the tile, r = ran through it (0 ticks), t = arrived by teleport,
 * o = sailed onto it on your own ship, s = sailed onto it on another ship,
 * l = logged in / tracking started here, c = still standing here (a long stay is split every minute
 * so little is lost if the client dies).
 *
 * <p>This is what makes route replay and "only today / only this session" heatmaps possible.
 * All methods except {@link #flush()} are called on the client thread.
 */
class RouteLog
{
	static final String HEADER = "epochSec,x,y,plane,ticks,kind";
	static final int MAX_STAY_TICKS = 100;

	private final DailyCsvLog log;
	private boolean open;
	private int x;
	private int y;
	private int plane;
	private int ticks;
	private long start;
	private char kind;

	RouteLog(Filepath profileDir)
	{
		this.log = new DailyCsvLog(dir(profileDir), HEADER);
	}

	static Filepath dir(Filepath profileDir)
	{
		return profileDir.joinSegment("routes");
	}

	static Filepath fileFor(Filepath profileDir, LocalDate date)
	{
		return DailyCsvLog.file(dir(profileDir), date);
	}

	/** The player is now on this tile; ends the previous stay. */
	void arrive(int x, int y, int plane, char kind)
	{
		leave();
		open = true;
		this.x = x;
		this.y = y;
		this.plane = plane;
		this.ticks = 0;
		this.start = Clock.now();
		this.kind = kind;
	}

	/** A tile that was crossed mid-tick while running. Call {@link #leave()} first. */
	void passThrough(int x, int y, int plane)
	{
		passThrough(x, y, plane, 'r');
	}

	/** A tile crossed mid-tick: 'r' running, 'o' on your own ship, 's' on another ship. */
	void passThrough(int x, int y, int plane, char kind)
	{
		long now = Clock.now();
		log.add(now, (now / 1000) + "," + x + ',' + y + ',' + plane + ",0," + kind);
	}

	/** One game tick spent on the current tile. */
	void tick(int x, int y, int plane)
	{
		if (!open)
		{
			arrive(x, y, plane, 'l');
		}
		ticks++;
		if (ticks >= MAX_STAY_TICKS)
		{
			emit();
			start = Clock.now();
			ticks = 0;
			kind = 'c';
		}
	}

	/** Ends the current stay (moved on, logged out). */
	void leave()
	{
		if (open)
		{
			if (!(kind == 'c' && ticks == 0))
			{
				emit();
			}
			open = false;
		}
	}

	private void emit()
	{
		log.add(start, (start / 1000) + "," + x + ',' + y + ',' + plane + ',' + ticks + ',' + kind);
	}

	void flush()
	{
		log.flush();
	}
}
