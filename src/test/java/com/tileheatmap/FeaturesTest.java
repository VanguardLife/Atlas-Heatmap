package com.tileheatmap;

import com.google.gson.Gson;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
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

/** Transport types, messages, sailing, notable drops and place names. */
public class FeaturesTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();

	@After
	public void restoreClock()
	{
		Clock.source = System::currentTimeMillis;
	}

	private static long at(int day, int hour)
	{
		return LocalDateTime.of(2026, 11, day, hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
	}

	private DataStore open() throws Exception
	{
		DataStore store = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		return store;
	}

	@Test
	public void transportTypes()
	{
		assertEquals(Transport.SPIRIT_TREE, Transport.classify("Spirit tree", "Travel", false));
		assertEquals(Transport.FAIRY_RING, Transport.classify("Fairy ring", "Last-destination (AIQ)", false));
		assertEquals(Transport.MINECART, Transport.classify("Minecart", "Travel", false));
		assertEquals(Transport.GLIDER, Transport.classify("Captain Errdo", "Glider", true));
		assertEquals(Transport.BOAT, Transport.classify("Ferryman Sathwood", "Travel", true));
		assertEquals(Transport.BOAT, Transport.classify("Gangplank", "Cross", false));
		assertEquals(Transport.STAIRS, Transport.classify("Ladder", "Climb-down", false));
		assertEquals(Transport.STAIRS, Transport.classify("Cave entrance", "Enter", false));
		assertEquals(Transport.PORTAL, Transport.classify("Portal Nexus", "Teleport Menu", false));
		assertEquals(Transport.SHORTCUT, Transport.classify("Strange thing", "Squeeze-through", false));
		assertEquals(Transport.NPC, Transport.classify("Odd Old Man", "Talk-to", true));
		assertEquals(Transport.OTHER, Transport.classify("Strange thing", "Use", false));
		assertEquals(Transport.SPIRIT_TREE, Transport.ofName("Spirit tree"));

		// the tracker keeps the type; a choice in the spirit tree list doesn't replace it
		TeleportTracker t = new TeleportTracker();
		t.worldClicked(10, "Travel", "Spirit tree", false);
		t.interfaceClicked(30, "Continue", "Grand Exchange");
		TeleportTracker.Method m = t.resolve(34);
		assertEquals(TeleportTracker.Kind.TRAVEL, m.kind);
		assertEquals("Spirit tree", m.name);
		assertEquals("SPIRIT_TREE", m.transport);
		t.worldClicked(50, "Travel", "Ferryman Nathwood", true);
		assertEquals("BOAT", t.resolve(52).transport);
	}

	@Test
	public void messagesSailingAndShips() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12));
		sim.login(at(20, 12), 3041, 3193, 0);
		sim.message("PUBLICCHAT");
		sim.message("PRIVATECHATOUT");
		sim.sailTo(3049, 3193, true);   // 4 ticks of 2 tiles: 8 tiles + the start
		sim.sailTo(3049, 3185, false);
		sim.logout();
		sim.flush();

		DataStore reloaded = open();
		assertEquals(2, reloaded.peek(3041, 3193, 0).msgs);
		assertEquals(2, reloaded.totalMessages.get());
		// every tile the ship went over, including the ones crossed mid-tick
		for (int x = 3041; x <= 3049; x++)
		{
			assertTrue("own ship over " + x, reloaded.peek(x, 3193, 0).sailOwn >= 1);
		}
		assertEquals(0, reloaded.peek(3045, 3193, 0).sailOther);
		assertEquals(1, reloaded.peek(3049, 3189, 0).sailOther);
		assertEquals(0, reloaded.peek(3045, 3193, 0).steps); // sailing isn't walking
		assertEquals(1.0, reloaded.peek(3045, 3193, 0).value(Metric.SAILING_OWN, null), 0);
		assertEquals(1.0, reloaded.peek(3049, 3189, 0).value(Metric.SAILING, null), 0);

		DataStore.Ships ships = gson.fromJson(reloaded.shipsJson(), DataStore.Ships.class);
		assertEquals(2, ships.ships.size());
		DataStore.Ship own = ships.ships.get("own:1");
		assertTrue(own.own);
		assertEquals(9, own.tiles);
		assertEquals(4, own.ticks);
		assertFalse(ships.ships.get("other").own);

		DataStore.Sessions sessions = gson.fromJson(reloaded.sessionsJson(), DataStore.Sessions.class);
		assertEquals(2, sessions.sessions.get(0).messages);
		assertTrue(sessions.sessions.get(0).sailTiles >= 17);

		// the period rebuild from the logs agrees
		Map<Integer, Map<Integer, TileData>> all = RangeAggregator.aggregate(store.getDir(), 0, Long.MAX_VALUE);
		TileData t = all.get(RegionData.idOf(3045, 3193)).get(RegionData.key(3045, 3193, 0));
		assertEquals(1, t.sailOwn);
		assertEquals(0, t.steps);
		assertEquals(2, all.get(RegionData.idOf(3041, 3193)).get(RegionData.key(3041, 3193, 0)).msgs);
		assertEquals(1, all.get(RegionData.idOf(3049, 3189)).get(RegionData.key(3049, 3189, 0)).sailOther);
	}

	@Test
	public void notableDropsWithTimeAndPlace() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12));
		sim.login(at(20, 12), 3110, 3450, 0);
		sim.loot("Hill giant", 28, 532, "Big bones", 1, 300, 0);              // not notable
		sim.loot("Hill giant", 28, 1319, "Rune 2h sword", 1, 38_000, 38_400);  // notable
		sim.loot("Hill giant", 28, 1333, "Rune scimitar", 1, 9_000, 15_000);   // notable by alch
		sim.logout();
		sim.flush();

		DataStore reloaded = open();
		DataStore.NotableDrops nd = gson.fromJson(reloaded.notableJson(), DataStore.NotableDrops.class);
		assertEquals(2, nd.drops.size());
		DataStore.NotableDrop d = nd.drops.get(0);
		assertEquals("Rune 2h sword", d.item);
		assertEquals(3110, d.x);
		assertEquals(3450, d.y);
		assertEquals("Hill giant", d.source);
		assertTrue(d.time >= at(20, 12));

		// drops from before the list existed come from the event logs
		List<DataStore.NotableDrop> old = RangeAggregator.notableDrops(store.getDir(), 10_000, reloaded.itemHa());
		assertEquals(2, old.size());
		assertEquals(38_400, old.get(0).ha);
		assertFalse(reloaded.notableBackfilled());
		reloaded.backfillNotable(old.subList(0, 1));
		assertTrue(reloaded.notableBackfilled());
	}

	@Test
	public void placeNames()
	{
		// the game's own map labels: towns, places, oceans, dungeon areas, on their own floors
		assertTrue(Places.all().size() > 1000);
		assertTrue(Places.all().stream().anyMatch(p -> p.plane > 0));
		Places.Place draynor = Places.all().stream().filter(p -> p.name.equals("Draynor Village")).findFirst().orElse(null);
		assertNotNull(draynor);
		assertEquals(2, draynor.tier);
		assertEquals(2, draynor.lines.length);
		assertEquals("Village", draynor.lines[1]);
		assertEquals("Varrock", Places.describe(3213, 3424));
		assertEquals("Lumbridge", Places.describe(3222, 3218));
		assertEquals("Castle Wars", Places.describe(2440, 3090));
		assertEquals("Grand Exchange", Places.describe(3165, 3487));
		assertEquals("100, 100", Places.describe(100, 100));
		assertNotNull(Places.near(3165, 3480, 30));
		assertNull(Places.near(100, 100, 30));
	}
}
