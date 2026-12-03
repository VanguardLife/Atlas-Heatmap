package com.tileheatmap;

import java.util.HashMap;
import java.util.Map;

/**
 * A scripted player for tests and the viewer demo. Drives the store and both logs the same way
 * the plugin does, on a simulated clock (one game tick = 600 ms).
 */
class Sim
{
	final DataStore store;
	final EventLog events;
	final RouteLog route;
	long time;
	int tick;
	int x;
	int y;
	int p;

	Sim(DataStore store, long startMs)
	{
		this.store = store;
		this.events = new EventLog(store.getDir());
		this.route = new RouteLog(store.getDir());
		this.time = startMs;
		Clock.source = () -> time;
	}

	void login(long atMs, int x, int y, int p)
	{
		time = atMs;
		this.x = x;
		this.y = y;
		this.p = p;
		store.beginSession(10 * 60_000L);
		tick();
	}

	void logout()
	{
		route.leave();
		store.endSession();
	}

	/** One game tick standing on the current tile. */
	void tick()
	{
		time += 600;
		tick++;
		store.sessionTick();
		store.addTicks(x, y, p, 1);
		route.tick(x, y, p);
	}

	void stay(int ticks)
	{
		for (int i = 0; i < ticks; i++)
		{
			tick();
		}
	}

	/** Walks one tile per tick. */
	void walkTo(int nx, int ny)
	{
		while (x != nx || y != ny)
		{
			x += Integer.signum(nx - x);
			y += Integer.signum(ny - y);
			route.leave();
			store.addStep(x, y, p);
			route.arrive(x, y, p, 'w');
			tick();
		}
	}

	/** Takes the stairs to another plane. */
	void climb(int np)
	{
		p = np;
		route.leave();
		store.addStep(x, y, p);
		route.arrive(x, y, p, 'w');
		tick();
	}

	void teleport(int nx, int ny, int np)
	{
		teleport(nx, ny, np, null);
	}

	/** @param how how the teleport was done, or null for unknown */
	void teleport(int nx, int ny, int np, TeleportTracker.Method how)
	{
		route.leave();
		store.addStep(nx, ny, np);
		store.addTeleport(x, y, p, nx, ny, np, how);
		int howId = how == null ? 0 : (how.itemId > 0 ? how.itemId : how.spriteId);
		String source = how == null ? null : how.kind.name() + ":" + how.label();
		event("TP_OUT", howId, nx + " " + ny + " " + np, 1, 0, source);
		int ox = x;
		int oy = y;
		int op = p;
		x = nx;
		y = ny;
		p = np;
		event("TP_IN", howId, ox + " " + oy + " " + op, 1, 0, source);
		route.arrive(x, y, p, 't');
		tick();
	}

	void xp(String skill, long amount)
	{
		store.addXp(x, y, p, skill, amount);
		event("XP", 0, skill, amount, 0, null);
	}

	void kill(int npcId, String name, int level)
	{
		store.addKill(x, y, p, npcId, name, level);
		event("KILL", npcId, name, 1, 0, null);
	}

	void loot(String source, int level, int itemId, String itemName, long qty, long value)
	{
		loot(source, level, itemId, itemName, qty, value, 0);
	}

	/** @param haEach high alchemy value of one item */
	void loot(String source, int level, int itemId, String itemName, long qty, long value, int haEach)
	{
		store.addLoot(x, y, p, itemId, itemName, qty, value, haEach);
		Map<Integer, long[]> items = new HashMap<>();
		items.put(itemId, new long[]{qty, value, (long) haEach * qty});
		store.addSourceLoot(source, level, "NPC", items);
		event("LOOT", itemId, itemName, qty, value, source);
		long ha = (long) haEach * qty;
		if (Math.max(value, ha) >= 10_000)
		{
			DataStore.NotableDrop d = new DataStore.NotableDrop();
			d.time = time;
			d.x = x;
			d.y = y;
			d.p = p;
			d.itemId = itemId;
			d.item = itemName;
			d.qty = qty;
			d.value = value;
			d.ha = ha;
			d.source = source;
			store.addNotableDrop(d);
		}
	}

	void gather(int itemId, String itemName, long qty, long value)
	{
		store.addGathered(x, y, p, itemId, itemName, qty, value);
		event("GATHER", itemId, itemName, qty, value, null);
	}

	void damage(long dealt, long taken)
	{
		store.addDamage(x, y, p, dealt, taken);
		if (dealt > 0)
		{
			event("DMG_DEALT", 0, null, dealt, 0, null);
		}
		if (taken > 0)
		{
			event("DMG_TAKEN", 0, null, taken, 0, null);
		}
	}

	/** A chat message sent here (only counted). */
	void message(String channel)
	{
		store.addMessage(x, y, p);
		event("MSG", 0, channel, 1, 0, null);
	}

	/**
	 * Sails to (nx, ny), about two tiles a tick, the way the plugin records a ship: every tile
	 * crossed counts, on your own ship or another one.
	 */
	void sailTo(int nx, int ny, boolean own)
	{
		char kind = own ? 'o' : 's';
		route.leave();
		route.arrive(x, y, p, kind);
		store.addSail(x, y, p, own, own ? 1 : -1, 0, true);
		while (x != nx || y != ny)
		{
			int sx = x;
			int sy = y;
			int dx = Math.max(-2, Math.min(2, nx - x));
			int dy = Math.max(-2, Math.min(2, ny - y));
			x += dx;
			y += dy;
			int dist = Math.max(Math.abs(dx), Math.abs(dy));
			route.leave();
			for (int i = 1; i < dist; i++)
			{
				int mx = sx + (int) Math.round(dx * i / (double) dist);
				int my = sy + (int) Math.round(dy * i / (double) dist);
				store.addSail(mx, my, p, own, own ? 1 : -1, 0, true);
				route.passThrough(mx, my, p, kind);
			}
			route.arrive(x, y, p, kind);
			store.addSail(x, y, p, own, own ? 1 : -1, 1, true);
			time += 600;
			tick++;
			store.sessionTick();
			route.tick(x, y, p);
		}
	}

	void death()
	{
		death(null, 0, false);
	}

	/** You died to {@code killer} (a player when {@code player}), recorded like the plugin does. */
	void death(String killer, int level, boolean player)
	{
		store.addDeath(x, y, p);
		store.addLifeEvent(life(player ? DataStore.PK_DEATH : DataStore.DEATH, killer, level));
		event("DEATH", level, killer, 1, 0, killer == null ? null : player ? "PLAYER" : "NPC");
	}

	/** You killed another player here. */
	void pkKill(String victim, int level)
	{
		store.addLifeEvent(life(DataStore.PK_KILL, victim, level));
		event("PK_KILL", level, victim, 1, 0, null);
	}

	/** The account lost its hardcore status here. */
	void hardcoreLost(boolean group)
	{
		String what = group ? "Group hardcore" : "Hardcore";
		store.addLifeEvent(life(DataStore.HARDCORE_LOST, what, 0));
		event("HC_LOST", group ? 4 : 1, what, 1, 0, null);
	}

	private DataStore.LifeEvent life(String type, String name, int level)
	{
		DataStore.LifeEvent e = new DataStore.LifeEvent();
		e.time = Clock.now();
		e.x = x;
		e.y = y;
		e.p = p;
		e.type = type;
		e.name = name;
		e.level = level;
		e.world = 302;
		return e;
	}

	private void event(String type, int id, String name, long amount, long value, String source)
	{
		events.add(type, tick, 302, store.sessionId(), x, y, p, id, name, amount, value, source);
	}

	void flush()
	{
		events.flush();
		route.flush();
		store.save();
	}
}
