package com.tileheatmap;


import net.runelite.client.util.Filepath;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Log of every individual event - XP drop, kill, loot item, gathered item, hit, death, teleport:
 * {@code <profile>/events/2026-11-23.csv}, one file per day.
 *
 * <p>Types: XP, KILL, LOOT, GATHER, DMG_DEALT, DMG_TAKEN, DEATH, TP_OUT, TP_IN.
 */
class EventLog
{
	static final String HEADER = "time,epochMs,tick,world,session,type,x,y,plane,id,name,amount,value,source";
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

	private final DailyCsvLog log;

	EventLog(Filepath profileDir)
	{
		this.log = new DailyCsvLog(dir(profileDir), HEADER);
	}

	static Filepath dir(Filepath profileDir)
	{
		return profileDir.joinSegment("events");
	}

	static Filepath fileFor(Filepath profileDir, LocalDate date)
	{
		return DailyCsvLog.file(dir(profileDir), date);
	}

	/** Queues one event; written to disk by the next {@link #flush()}. */
	void add(String type, int tick, int world, int session, int x, int y, int plane, int id, String name, long amount, long value, String source)
	{
		long now = Clock.now();
		log.add(now, TIME.format(Instant.ofEpochMilli(now)) + ',' + now + ',' + tick + ',' + world + ',' + session + ',' + type + ','
			+ x + ',' + y + ',' + plane + ',' + id + ',' + DailyCsvLog.csv(name) + ',' + amount + ',' + value + ',' + DailyCsvLog.csv(source));
	}

	void flush()
	{
		log.flush();
	}
}
