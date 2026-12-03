package com.tileheatmap;

import com.google.gson.Gson;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.After;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TrackingTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();

	@After
	public void restoreClock()
	{
		Clock.source = System::currentTimeMillis;
	}

	private static long at(int day, int hour, int minute, int second)
	{
		return LocalDateTime.of(2026, 11, day, hour, minute, second).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
	}

	private DataStore open() throws Exception
	{
		DataStore store = new DataStore(TestFs.fp(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		return store;
	}

	@Test
	public void sessionsContinueAfterAShortBreakOnly() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		sim.login(at(20, 12, 0, 0), 3222, 3218, 0);
		sim.stay(99);
		sim.xp("Attack", 500);
		sim.logout();
		assertNull(store.currentSession());

		sim.login(at(20, 12, 5, 0), 3222, 3218, 0); // 4 minutes later: same session
		assertEquals(1, store.sessionId());
		sim.stay(49);
		sim.logout();

		sim.login(at(20, 14, 0, 0), 3222, 3218, 0); // two hours later: a new one
		assertEquals(2, store.sessionId());
		sim.xp("Attack", 70);
		sim.logout();
		sim.flush();

		DataStore reloaded = open();
		DataStore.Sessions sessions = gson.fromJson(reloaded.sessionsJson(), DataStore.Sessions.class);
		assertEquals(2, sessions.sessions.size());
		assertEquals(150, sessions.sessions.get(0).ticks);
		assertEquals(500, sessions.sessions.get(0).totalXp());
		assertEquals(at(20, 12, 0, 0), sessions.sessions.get(0).start);
		assertEquals(1, sessions.sessions.get(1).ticks);
		assertEquals(70, sessions.sessions.get(1).totalXp());
	}

	@Test
	public void xpRecordsPerTile() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		sim.login(at(20, 12, 0, 0), 3222, 3218, 0);
		sim.xp("Attack", 30);
		store.noteVisitXp(3222, 3218, 0, 30);
		sim.xp("Strength", 45);
		store.noteVisitXp(3222, 3218, 0, 75);
		sim.logout();
		sim.login(at(21, 12, 0, 0), 3222, 3218, 0);
		sim.xp("Attack", 40);
		store.noteVisitXp(3222, 3218, 0, 40);
		sim.stay(200);
		sim.logout();
		sim.flush();

		TileData t = open().peek(3222, 3218, 0);
		assertEquals(45, t.maxDrop);
		assertEquals("Strength", t.maxDropSkill);
		assertEquals(75, t.bestVisit);
		assertEquals(75, t.bestSession); // first session 30 + 45, second only 40
		assertEquals(115, t.totalXp());
		assertEquals(45.0, t.value(Metric.BEST_XP_DROP, null), 0);
		// 202 ticks = 121.2 s on the tile -> 115 xp is 3415.8 xp/hour
		assertEquals(115 / (202 * 0.6 / 3600.0), t.value(Metric.XP_PER_HOUR, null), 0.001);
		assertEquals(0, new TileData(1, 1, 0).perHour(500), 0); // too little time to give a rate
	}

	@Test
	public void dropTablesAndTeleportLinks() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		sim.login(at(20, 12, 0, 0), 3250, 3240, 0);
		for (int i = 0; i < 4; i++)
		{
			sim.kill(3029, "Goblin", 2);
			sim.loot("Goblin", 2, 526, "Bones", 1, 95);
		}
		sim.loot("Goblin", 2, 995, "Coins", 12, 12);
		sim.teleport(3213, 3424, 0);
		sim.teleport(3250, 3240, 0);
		sim.teleport(3213, 3424, 0);
		sim.logout();
		sim.flush();

		DataStore reloaded = open();
		DataStore.Drops drops = gson.fromJson(reloaded.dropsJson(), DataStore.Drops.class);
		DataStore.DropSource goblin = drops.sources.get("Goblin|2");
		assertEquals(4, goblin.kills);
		assertEquals(5, goblin.lootEvents);
		assertEquals(4 * 95 + 12, goblin.value);
		assertEquals(4, goblin.items.get(526).qty);
		assertEquals(4, goblin.items.get(526).times);
		assertEquals(12, goblin.items.get(995).qty);
		assertEquals(1, goblin.items.get(995).times);

		DataStore.Teleports tp = gson.fromJson(reloaded.teleportsJson(), DataStore.Teleports.class);
		assertEquals(2, (int) tp.links.get("3250,3240,0>3213,3424,0"));
		assertEquals(1, (int) tp.links.get("3213,3424,0>3250,3240,0"));
		assertEquals(3, reloaded.totalTeleports.get());
		assertEquals(2, reloaded.peek(3213, 3424, 0).tpIn);
		assertEquals(1, reloaded.peek(3213, 3424, 0).tpOut);
	}

	@Test
	public void lootKeepsGeAndHighAlchValueAtTheTimeOfTheDrop() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		sim.login(at(20, 12, 0, 0), 3250, 3240, 0);
		// rune scimitar: GE 15,000, alch 15,000; then the GE price changes before the second drop
		sim.loot("Hill giant", 28, 1333, "Rune scimitar", 1, 15_000, 15_000);
		sim.loot("Hill giant", 28, 1333, "Rune scimitar", 1, 14_200, 15_000);
		// big bones: GE 300, alch 0
		sim.loot("Hill giant", 28, 532, "Big bones", 3, 900, 0);
		sim.logout();
		sim.flush();

		DataStore reloaded = open();
		TileData t = reloaded.peek(3250, 3240, 0);
		assertEquals(30_100, t.lootValue);
		assertEquals(30_000, t.lootHa);
		assertEquals(29_200L, (long) t.lootVal.get(1333)); // each drop at its own price
		assertEquals(900L, (long) t.lootVal.get(532));
		assertEquals(30_000.0, t.value(Metric.LOOT_HA, null), 0);
		assertEquals(30_000, reloaded.totalLootHa.get());
		assertEquals(Integer.valueOf(15_000), reloaded.itemHa().get(1333));
		assertEquals(Integer.valueOf(0), reloaded.itemHa().get(532));

		DataStore.Drops drops = gson.fromJson(reloaded.dropsJson(), DataStore.Drops.class);
		DataStore.DropSource giant = drops.sources.get("Hill giant|28");
		assertEquals(30_100, giant.value);
		assertEquals(30_000, giant.ha);
		assertEquals(30_000, giant.items.get(1333).ha);
		assertEquals(29_200, giant.items.get(1333).value);

		DataStore.Sessions sessions = gson.fromJson(reloaded.sessionsJson(), DataStore.Sessions.class);
		assertEquals(30_000, sessions.sessions.get(0).lootHa);

		Gson tileGson = DataStore.tileGson(gson);
		TileData back = tileGson.fromJson(tileGson.toJson(t), TileData.class);
		assertEquals(30_000, back.lootHa);
		assertEquals(29_200L, (long) back.lootVal.get(1333));
	}

	@Test
	public void tileJsonLeavesOutEmptyFields() throws Exception
	{
		Gson tileGson = DataStore.tileGson(gson);
		TileData walked = new TileData(3222, 3218, 0);
		walked.steps = 3;
		walked.ticks = 9;
		assertEquals("{\"x\":3222,\"y\":3218,\"p\":0,\"steps\":3,\"ticks\":9}", tileGson.toJson(walked));

		TileData busy = new TileData(3222, 3218, 1);
		busy.addXp("Attack", 40);
		busy.addKill(3029);
		busy.addLoot(526, 2, 190);
		busy.addGathered(317, 5, 75);
		busy.deaths = 1;
		busy.dmgDealt = 12;
		busy.dmgTaken = 4;
		busy.tpIn = 2;
		busy.tpOut = 1;
		busy.bestVisit = 40;
		busy.bestSession = 40;
		busy.sid = 3;
		busy.sx = 40;
		TileData back = tileGson.fromJson(tileGson.toJson(busy), TileData.class);
		assertEquals(40L, (long) back.xp.get("Attack"));
		assertEquals(1, (int) back.kills.get(3029));
		assertEquals(2L, (long) back.loot.get(526));
		assertEquals(190, back.lootValue);
		assertEquals(5L, (long) back.gathered.get(317));
		assertEquals(75, back.gatherValue);
		assertEquals(1, back.deaths);
		assertEquals(12, back.dmgDealt);
		assertEquals(4, back.dmgTaken);
		assertEquals(2, back.tpIn);
		assertEquals(1, back.tpOut);
		assertEquals(40, back.maxDrop);
		assertEquals("Attack", back.maxDropSkill);
		assertEquals(40, back.bestVisit);
		assertEquals(40, back.bestSession);
		assertEquals(3, back.sid);
		assertEquals(40, back.sx);

		// a version 1 file (always had lootValue, unknown fields are ignored)
		TileData old = tileGson.fromJson("{\"x\":1,\"y\":2,\"p\":0,\"steps\":4,\"ticks\":5,\"lootValue\":0,\"future\":{\"a\":[1]}}", TileData.class);
		assertEquals(4, old.steps);
		assertEquals(5, old.ticks);
	}

	@Test
	public void eventsNearMidnightGoToTheRightDay() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 23, 59, 50));
		sim.login(at(20, 23, 59, 50), 3222, 3218, 0);
		sim.xp("Attack", 10);
		sim.stay(40); // 24 seconds: now past midnight
		sim.xp("Attack", 20);
		sim.logout();
		sim.flush();
		assertEquals(2, Files.readAllLines(TestFs.path(EventLog.fileFor(store.getDir(), LocalDate.of(2026, 11, 20)))).size());
		assertEquals(2, Files.readAllLines(TestFs.path(EventLog.fileFor(store.getDir(), LocalDate.of(2026, 11, 21)))).size());
	}
}
