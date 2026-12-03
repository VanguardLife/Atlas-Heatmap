package com.tileheatmap;

/**
 * Notices the use of an agility shortcut. Most shortcuts move you only a few tiles (a wall, a log,
 * stepping stones), far too little to look like a teleport, so after a shortcut is clicked this
 * watches for the crossing itself: the player moving near the shortcut while doing an agility move
 * (an animation or a non-walking pose), or hopping 3+ tiles in one tick (more than running can).
 * The crossing ends once the player stands still or walks normally again.
 *
 * <p>Plain data in, plain data out, so it is easy to test; the plugin feeds it clicks and ticks.
 */
class ShortcutWatcher
{
	/** How long the player may take to walk up to the shortcut after clicking it. */
	static final int WAIT_TICKS = 50;
	/** How close to the shortcut object the crossing must start. */
	static final int NEAR = 4;
	/** A crossing longer than this is cut off (and still counted). */
	static final int MAX_CROSSING_TICKS = 40;

	/** One use of a shortcut: where it started and ended. */
	static final class Crossing
	{
		final String name;
		final int fx;
		final int fy;
		final int fp;
		final int tx;
		final int ty;
		final int tp;

		Crossing(String name, int fx, int fy, int fp, int tx, int ty, int tp)
		{
			this.name = name;
			this.fx = fx;
			this.fy = fy;
			this.fp = fp;
			this.tx = tx;
			this.ty = ty;
			this.tp = tp;
		}
	}

	private boolean pending;
	private String name;
	private int clickTick;
	private int ox;
	private int oy;
	private int op;

	private boolean crossing;
	private int since;
	private int sx;
	private int sy;
	private int sp;

	/** A shortcut object at (x, y, plane) was clicked. */
	void clicked(int tick, String name, int x, int y, int plane)
	{
		this.pending = true;
		this.crossing = false;
		this.name = name;
		this.clickTick = tick;
		this.ox = x;
		this.oy = y;
		this.op = plane;
	}

	/** Anything else was clicked: the shortcut was not meant after all, unless it's already being crossed. */
	void otherClick()
	{
		if (!crossing)
		{
			pending = false;
		}
	}

	/** A teleport, logout or death: forget the shortcut. */
	void cancel()
	{
		pending = false;
		crossing = false;
	}

	boolean waiting()
	{
		return pending;
	}

	/**
	 * One game tick: the player went from {@code prev} to {@code cur}; {@code agilityMove} is true
	 * while the player plays an animation or a pose other than standing, walking or running.
	 *
	 * @return the crossing when one just finished, else null
	 */
	Crossing tick(int tick, int px, int py, int pp, int cx, int cy, int cp, boolean agilityMove)
	{
		if (!pending)
		{
			return null;
		}
		int moved = Math.max(Math.abs(cx - px), Math.abs(cy - py));
		boolean planeChanged = pp != cp;
		if (!crossing)
		{
			if (tick - clickTick > WAIT_TICKS)
			{
				pending = false;
				return null;
			}
			boolean near = near(px, py, pp) || near(cx, cy, cp);
			if (near && (moved > 0 || planeChanged) && (agilityMove || moved >= 3))
			{
				crossing = true;
				since = tick;
				sx = px;
				sy = py;
				sp = pp;
				if (!agilityMove)
				{
					// a single hop with nothing more to come
					return finish(cx, cy, cp);
				}
			}
			return null;
		}
		if (tick - since > MAX_CROSSING_TICKS)
		{
			return finish(cx, cy, cp);
		}
		if (agilityMove)
		{
			return null;
		}
		// the move is over: standing still ends it here, walking on ends it where the walk began
		return moved == 0 && !planeChanged ? finish(cx, cy, cp) : finish(px, py, pp);
	}

	private Crossing finish(int x, int y, int plane)
	{
		pending = false;
		crossing = false;
		if (x == sx && y == sy && plane == sp)
		{
			return null; // back where it started (a failed attempt, or nothing happened)
		}
		return new Crossing(name, sx, sy, sp, x, y, plane);
	}

	private boolean near(int x, int y, int plane)
	{
		return plane == op && Math.max(Math.abs(x - ox), Math.abs(y - oy)) <= NEAR;
	}
}
