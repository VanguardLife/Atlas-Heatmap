package com.tileheatmap;

import java.util.HashMap;
import java.util.Map;

/**
 * Remembers who was fighting you and which players you hit, so a death can say who did it:
 * killed by a player (a player was attacking you in the last few seconds), died to an NPC, or a
 * player you hit recently died (a player kill).
 *
 * <p>Plain data in, plain data out, so it is easy to test; the plugin feeds it combat events.
 */
class CombatMemory
{
	/** A player or NPC attacking you this recently (about 10 seconds) is who killed you. */
	static final int ATTACKER_TICKS = 16;
	/** A player you hit this recently (about 30 seconds) who dies is your kill. */
	static final int VICTIM_TICKS = 50;

	/** Who killed you. */
	static final class Killer
	{
		final boolean player;
		final String name;
		final int level;

		Killer(boolean player, String name, int level)
		{
			this.player = player;
			this.name = name;
			this.level = level;
		}
	}

	private static final int NEVER = Integer.MIN_VALUE / 2;

	private String player;
	private int playerLevel;
	private int playerTick = NEVER;
	private String npc;
	private int npcLevel;
	private int npcTick = NEVER;
	private final Map<String, Integer> hitPlayers = new HashMap<>();

	void attackedByPlayer(int tick, String name, int level)
	{
		player = name;
		playerLevel = level;
		playerTick = tick;
	}

	void attackedByNpc(int tick, String name, int level)
	{
		npc = name;
		npcLevel = level;
		npcTick = tick;
	}

	/** You hit another player. */
	void hitPlayer(int tick, String name)
	{
		if (name != null)
		{
			hitPlayers.put(name, tick);
		}
	}

	/** You died: who did it, or null when nobody was seen attacking you. */
	Killer killer(int tick)
	{
		Killer k = null;
		if (player != null && tick - playerTick <= ATTACKER_TICKS)
		{
			k = new Killer(true, player, playerLevel);
		}
		else if (npc != null && tick - npcTick <= ATTACKER_TICKS)
		{
			k = new Killer(false, npc, npcLevel);
		}
		clear();
		return k;
	}

	/** Another player died: was it one you were fighting? Counts once. */
	boolean killedPlayer(int tick, String name)
	{
		Integer hit = name == null ? null : hitPlayers.remove(name);
		hitPlayers.values().removeIf(t -> tick - t > VICTIM_TICKS);
		return hit != null && tick - hit <= VICTIM_TICKS;
	}

	void clear()
	{
		player = null;
		npc = null;
		playerTick = NEVER;
		npcTick = NEVER;
		hitPlayers.clear();
	}
}
