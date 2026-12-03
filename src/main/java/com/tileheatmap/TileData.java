package com.tileheatmap;

import java.util.HashMap;
import java.util.Map;

/**
 * Everything recorded for one game tile. Written to the region files by {@link TileDataAdapter},
 * which leaves out anything that is zero or empty.
 */
public class TileData
{
	/** A tile needs at least this much time on it (1 minute) before per-hour rates are shown. */
	static final int RATE_MIN_TICKS = 100;

	/** World coordinates and plane. */
	int x;
	int y;
	int p;

	/** Number of times the tile was stepped on. */
	int steps;
	/** Game ticks (0.6s each) spent standing on the tile. */
	long ticks;
	/** Skill name -> XP gained while standing on the tile. */
	Map<String, Long> xp;
	/** NPC id -> kills. */
	Map<Integer, Integer> kills;
	/** Item id -> quantity looted. */
	Map<Integer, Long> loot;
	/** Total value (GE price, or your custom value) of the loot at the time it dropped. */
	long lootValue;
	/** Item id -> value of that item's drops at the time they dropped. */
	Map<Integer, Long> lootVal;
	/** Total high alchemy value of the loot at the time it dropped. */
	long lootHa;
	/** Item id -> quantity gathered (logs, ore, fish, ...). */
	Map<Integer, Long> gathered;
	/** Total value of the gathered items at the time they were gathered. */
	long gatherValue;
	/** Times the player died here. */
	int deaths;
	long dmgDealt;
	long dmgTaken;
	/** Teleport arrivals / departures. */
	int tpIn;
	int tpOut;
	/** Chat messages you sent while standing here (public, private, friends, clan; only counted, never the text). */
	int msgs;
	/** Ship passes over this tile, on your own ships and on other ships (other players' or NPC boats). */
	int sailOwn;
	int sailOther;
	/** Game ticks a ship you were on spent on this tile. */
	long sailTicks;
	/** Biggest single XP drop and its skill. */
	long maxDrop;
	String maxDropSkill;
	/** Most XP earned in one uninterrupted stay on the tile. */
	long bestVisit;
	/** Most XP earned on the tile within one session. */
	long bestSession;
	/** Session the running total {@link #sx} belongs to. */
	int sid;
	long sx;

	TileData()
	{
	}

	TileData(int x, int y, int p)
	{
		this.x = x;
		this.y = y;
		this.p = p;
	}

	/** Deep copy, for reading on another thread. */
	TileData copy()
	{
		TileData c = new TileData(x, y, p);
		c.steps = steps;
		c.ticks = ticks;
		c.xp = xp == null ? null : new HashMap<>(xp);
		c.kills = kills == null ? null : new HashMap<>(kills);
		c.loot = loot == null ? null : new HashMap<>(loot);
		c.lootValue = lootValue;
		c.lootVal = lootVal == null ? null : new HashMap<>(lootVal);
		c.lootHa = lootHa;
		c.gathered = gathered == null ? null : new HashMap<>(gathered);
		c.gatherValue = gatherValue;
		c.deaths = deaths;
		c.dmgDealt = dmgDealt;
		c.dmgTaken = dmgTaken;
		c.tpIn = tpIn;
		c.tpOut = tpOut;
		c.msgs = msgs;
		c.sailOwn = sailOwn;
		c.sailOther = sailOther;
		c.sailTicks = sailTicks;
		c.maxDrop = maxDrop;
		c.maxDropSkill = maxDropSkill;
		c.bestVisit = bestVisit;
		c.bestSession = bestSession;
		c.sid = sid;
		c.sx = sx;
		return c;
	}

	void addXp(String skill, long amount)
	{
		if (xp == null)
		{
			xp = new HashMap<>();
		}
		xp.merge(skill, amount, Long::sum);
		if (amount > maxDrop)
		{
			maxDrop = amount;
			maxDropSkill = skill;
		}
	}

	void addKill(int npcId)
	{
		if (kills == null)
		{
			kills = new HashMap<>();
		}
		kills.merge(npcId, 1, Integer::sum);
	}

	void addLoot(int itemId, long quantity, long value)
	{
		addLoot(itemId, quantity, value, 0);
	}

	/**
	 * @param value total GE / custom value of the stack
	 * @param ha    total high alchemy value of the stack
	 */
	void addLoot(int itemId, long quantity, long value, long ha)
	{
		if (loot == null)
		{
			loot = new HashMap<>();
		}
		loot.merge(itemId, quantity, Long::sum);
		lootValue += value;
		if (value != 0)
		{
			if (lootVal == null)
			{
				lootVal = new HashMap<>();
			}
			lootVal.merge(itemId, value, Long::sum);
		}
		lootHa += ha;
	}

	void addGathered(int itemId, long quantity, long value)
	{
		if (gathered == null)
		{
			gathered = new HashMap<>();
		}
		gathered.merge(itemId, quantity, Long::sum);
		gatherValue += value;
	}

	long totalXp()
	{
		long sum = 0;
		if (xp != null)
		{
			for (long v : xp.values())
			{
				sum += v;
			}
		}
		return sum;
	}

	long totalKills()
	{
		long sum = 0;
		if (kills != null)
		{
			for (int v : kills.values())
			{
				sum += v;
			}
		}
		return sum;
	}

	long totalGathered()
	{
		long sum = 0;
		if (gathered != null)
		{
			for (long v : gathered.values())
			{
				sum += v;
			}
		}
		return sum;
	}

	/** @return amount per hour spent on this tile, or 0 when too little time was spent here to say. */
	double perHour(double amount)
	{
		return ticks < RATE_MIN_TICKS ? 0 : amount / (ticks * 0.6 / 3600.0);
	}

	/**
	 * @param skillName skill used for {@link Metric#XP_SKILL}
	 */
	double value(Metric metric, String skillName)
	{
		switch (metric)
		{
			case STEPS:
				return steps;
			case TIME:
				return ticks;
			case XP_TOTAL:
				return totalXp();
			case XP_SKILL:
				if (xp == null || skillName == null)
				{
					return 0;
				}
				Long v = xp.get(skillName);
				return v == null ? 0 : v;
			case XP_PER_HOUR:
				return perHour(totalXp());
			case KILLS:
				return totalKills();
			case LOOT_VALUE:
				return lootValue;
			case LOOT_HA:
				return lootHa;
			case GATHERED:
				return totalGathered();
			case GP_PER_HOUR:
				return perHour(lootValue + gatherValue);
			case DAMAGE_DEALT:
				return dmgDealt;
			case DAMAGE_TAKEN:
				return dmgTaken;
			case DEATHS:
				return deaths;
			case TELEPORTS:
				return tpIn + tpOut;
			case MESSAGES:
				return msgs;
			case SAILING:
				return sailOwn + sailOther;
			case SAILING_OWN:
				return sailOwn;
			case SAILING_OTHER:
				return sailOther;
			case MOVEMENT:
				return steps + sailOwn + sailOther;
			case BEST_XP_DROP:
				return maxDrop;
			case BEST_VISIT_XP:
				return bestVisit;
			case BEST_SESSION_XP:
				return bestSession;
			default:
				return 0;
		}
	}
}
