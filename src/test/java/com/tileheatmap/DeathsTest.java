package com.tileheatmap;

import com.google.gson.Gson;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.After;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Deaths (and who did it), player kills, the loss of hardcore status, and when labels show. */
public class DeathsTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();

	@After
	public void restoreClock()
	{
		Clock.source = System::currentTimeMillis;
	}

	@Test
	public void whoKilledYou()
	{
		CombatMemory c = new CombatMemory();
		assertNull(c.killer(10)); // nobody seen

		c.attackedByNpc(100, "Vorkath", 732);
		CombatMemory.Killer k = c.killer(105);
		assertFalse(k.player);
		assertEquals("Vorkath", k.name);
		assertEquals(732, k.level);

		// a player attacking you counts first, even with an NPC on you too
		c.attackedByNpc(200, "Chaos elemental", 305);
		c.attackedByPlayer(201, "Wildy Wanderer", 87);
		k = c.killer(210);
		assertTrue(k.player);
		assertEquals("Wildy Wanderer", k.name);

		// but not a player who stopped attacking a while ago
		c.attackedByPlayer(300, "Wildy Wanderer", 87);
		c.attackedByNpc(330, "Revenant knight", 126);
		k = c.killer(331);
		assertFalse(k.player);
		assertEquals("Revenant knight", k.name);
		assertNull(c.killer(332)); // it's used up
	}

	@Test
	public void playerKills()
	{
		CombatMemory c = new CombatMemory();
		c.hitPlayer(10, "Pure Pker");
		assertFalse(c.killedPlayer(12, "Someone else"));
		assertTrue(c.killedPlayer(20, "Pure Pker"));
		assertFalse(c.killedPlayer(21, "Pure Pker")); // counted once
		c.hitPlayer(100, "Pure Pker");
		assertFalse(c.killedPlayer(100 + CombatMemory.VICTIM_TICKS + 1, "Pure Pker")); // too long ago
	}

	@Test
	public void hardcoreStatus()
	{
		assertTrue(DataStore.hardcoreLost(3, 1));
		assertTrue(DataStore.hardcoreLost(5, 4));
		assertFalse(DataStore.hardcoreLost(1, 1));
		assertFalse(DataStore.hardcoreLost(0, 1));
		assertFalse(DataStore.hardcoreLost(3, 3));
		assertFalse(DataStore.hardcoreLost(-1, 1));
		assertFalse(DataStore.hardcoreLost(3, 0)); // not loaded yet, not a loss
	}

	@Test
	public void keptWithTimeAndPlace() throws Exception
	{
		long start = LocalDateTime.of(2026, 11, 20, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
		DataStore store = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		Sim sim = new Sim(store, start);
		sim.login(start, 3100, 3580, 0);
		sim.pkKill("Pure Pker", 62);
		sim.walkTo(3110, 3600);
		sim.death("Wildy Wanderer", 87, true);
		sim.hardcoreLost(false);
		sim.teleport(3222, 3218, 0, new TeleportTracker.Method(TeleportTracker.Kind.DEATH, "Respawn", null, -1, -1));
		sim.walkTo(3230, 3218);
		sim.death("Goblin", 2, false);
		sim.logout();
		sim.flush();

		DataStore reloaded = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		reloaded.loadAll();
		DataStore.LifeEvents le = gson.fromJson(reloaded.lifeJson(), DataStore.LifeEvents.class);
		assertEquals(4, le.events.size());
		assertEquals(DataStore.PK_KILL, le.events.get(0).type);
		assertEquals("Pure Pker", le.events.get(0).name);
		assertEquals(3100, le.events.get(0).x);
		assertEquals(DataStore.PK_DEATH, le.events.get(1).type);
		assertEquals(3110, le.events.get(1).x);
		assertEquals(3600, le.events.get(1).y);
		assertEquals(87, le.events.get(1).level);
		assertEquals(DataStore.DEATH, le.events.get(3).type);
		assertEquals("Goblin", le.events.get(3).name);
		DataStore.LifeEvent hc = reloaded.hardcoreLoss();
		assertNotNull(hc);
		assertEquals(3110, hc.x);
		assertEquals("Hardcore ironman status lost", MapCanvas.lifeText(hc));
		assertEquals("Killed by Wildy Wanderer (level 87)", MapCanvas.lifeText(le.events.get(1)));
		assertEquals("Killed Pure Pker (level 62)", MapCanvas.lifeText(le.events.get(0)));
		assertEquals("Died to Goblin (level 2)", MapCanvas.lifeText(le.events.get(3)));
		DataStore.Sessions sessions = gson.fromJson(reloaded.sessionsJson(), DataStore.Sessions.class);
		assertEquals(1, sessions.sessions.get(0).playerKills);
		assertEquals(2, sessions.sessions.get(0).deaths);

		// the same from the event logs, for accounts that had deaths before the list existed
		List<DataStore.LifeEvent> fromLogs = RangeAggregator.lifeEvents(store.getDir());
		assertEquals(4, fromLogs.size());
		assertEquals(DataStore.PK_DEATH, fromLogs.get(1).type);
		assertEquals("Wildy Wanderer", fromLogs.get(1).name);
		assertEquals(DataStore.HARDCORE_LOST, fromLogs.get(2).type);
		assertFalse(reloaded.lifeBackfilled());
		reloaded.backfillLife(fromLogs.subList(0, 1));
		assertTrue(reloaded.lifeBackfilled());
	}

	@Test
	public void labelsByZoom()
	{
		// normal: regions while zoomed out, then towns, then the smaller places
		assertTrue(MapCanvas.labelShown(1, 0.5, 1));
		assertFalse(MapCanvas.labelShown(1, 1, 1));
		assertFalse(MapCanvas.labelShown(2, 0.5, 1));
		assertTrue(MapCanvas.labelShown(2, 1, 1));
		assertFalse(MapCanvas.labelShown(3, 2, 1));
		assertTrue(MapCanvas.labelShown(3, 3, 1));
		// fewer waits longer, more shows them sooner
		assertFalse(MapCanvas.labelShown(2, 1.5, 0));
		assertTrue(MapCanvas.labelShown(1, 1.5, 0));
		assertFalse(MapCanvas.labelShown(3, 4, 0));
		assertTrue(MapCanvas.labelShown(2, 0.5, 2));
		assertTrue(MapCanvas.labelShown(3, 1.5, 2));
		// seas are told apart
		assertTrue(Places.all().stream().anyMatch(p -> p.water && p.name.equals("Lunar Sea")));
		assertFalse(Places.all().stream().filter(p -> p.name.equals("Varrock")).findFirst().get().water);
	}
}
