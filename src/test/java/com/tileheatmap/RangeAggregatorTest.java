package com.tileheatmap;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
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

/** Today / last N days / one session views, rebuilt from the plugin's event and route logs. */
public class RangeAggregatorTest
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
		DataStore store = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		return store;
	}

	private Filepath profileDir()
	{
		return Filepath.Unchecked.getRooted(folder.getRoot().toPath().resolve("profiles").resolve("abc"));
	}

	@Test
	public void periodViewsAreRebuiltFromTheLogs() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));

		// day 1: walk three tiles east, fight and fish there, die
		sim.login(at(20, 12, 0, 0), 3222, 3218, 0);
		sim.walkTo(3225, 3218);
		sim.stay(10);
		sim.xp("Attack", 50);
		sim.damage(7, 3);
		sim.kill(3029, "Goblin", 2);
		sim.loot("Goblin", 2, 526, "Bones, big", 1, 95);
		sim.gather(317, "Raw shrimps", 2, 30);
		sim.death();
		sim.logout();

		// day 2: teleport to Varrock and train a little
		sim.login(at(21, 9, 0, 0), 3222, 3218, 0);
		sim.teleport(3213, 3424, 0);
		sim.stay(5);
		sim.xp("Magic", 20);
		sim.logout();
		sim.flush();

		Filepath dir = profileDir();
		Path plain = TestFs.path(dir);
		assertTrue(Files.exists(plain.resolve("routes").resolve("2026-11-20.csv")));
		assertTrue(Files.exists(plain.resolve("routes").resolve("2026-11-21.csv")));
		assertTrue(Files.exists(plain.resolve("events").resolve("2026-11-21.csv")));

		// everything: must equal the all-time tile data exactly
		Map<Integer, Map<Integer, TileData>> all = RangeAggregator.aggregate(dir, 0, Long.MAX_VALUE);
		int tiles = 0;
		for (RegionData region : store.regions())
		{
			for (TileData expected : region.tiles.values())
			{
				TileData got = all.get(region.id).get(RegionData.key(expected.x, expected.y, expected.p));
				assertNotNull(got);
				assertEquals(expected.steps, got.steps);
				assertEquals(expected.ticks, got.ticks);
				assertEquals(expected.totalXp(), got.totalXp());
				assertEquals(expected.totalKills(), got.totalKills());
				assertEquals(expected.lootValue, got.lootValue);
				assertEquals(expected.gatherValue, got.gatherValue);
				assertEquals(expected.dmgDealt, got.dmgDealt);
				assertEquals(expected.dmgTaken, got.dmgTaken);
				assertEquals(expected.deaths, got.deaths);
				assertEquals(expected.tpIn, got.tpIn);
				assertEquals(expected.tpOut, got.tpOut);
				assertEquals(expected.maxDrop, got.maxDrop);
				tiles++;
			}
		}
		assertEquals(5, tiles);

		// only day 2
		Map<Integer, Map<Integer, TileData>> day2 = RangeAggregator.aggregate(dir, at(21, 0, 0, 0), at(22, 0, 0, 0));
		assertNull(day2.get(RegionData.idOf(3225, 3218)).get(RegionData.key(3225, 3218, 0)));
		TileData lumbridge = day2.get(RegionData.idOf(3222, 3218)).get(RegionData.key(3222, 3218, 0));
		assertEquals(1, lumbridge.ticks);
		assertEquals(1, lumbridge.tpOut);
		TileData varrock = day2.get(RegionData.idOf(3213, 3424)).get(RegionData.key(3213, 3424, 0));
		assertEquals(6, varrock.ticks);
		assertEquals(1, varrock.steps);
		assertEquals(1, varrock.tpIn);
		assertEquals(20, varrock.totalXp());

		// the same thing as the viewer receives it
		JsonObject json = gson.fromJson(RangeAggregator.rangeJson(dir, at(21, 0, 0, 0), at(22, 0, 0, 0), DataStore.tileGson(gson), store.itemHa()), JsonObject.class);
		assertEquals(2, json.getAsJsonObject("regions").size());

		JsonObject route = gson.fromJson(RangeAggregator.routeJson(dir, 0, Long.MAX_VALUE, 1000), JsonObject.class);
		JsonArray rows = route.getAsJsonArray("rows");
		assertEquals(6, rows.size()); // login, 3 steps, login, teleport
		assertEquals("l", rows.get(0).getAsJsonArray().get(5).getAsString());
		assertEquals("w", rows.get(1).getAsJsonArray().get(5).getAsString());
		assertEquals("t", rows.get(5).getAsJsonArray().get(5).getAsString());
		assertEquals(3213, rows.get(5).getAsJsonArray().get(1).getAsInt());
		assertFalse(route.get("truncated").getAsBoolean());
		assertTrue(gson.fromJson(RangeAggregator.routeJson(dir, 0, Long.MAX_VALUE, 2), JsonObject.class).get("truncated").getAsBoolean());
	}

	@Test
	public void periodLootHasGeAndHighAlchValues() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		sim.login(at(20, 12, 0, 0), 3250, 3240, 0);
		sim.loot("Hill giant", 28, 1333, "Rune scimitar", 1, 15_000, 15_000);
		sim.loot("Hill giant", 28, 1333, "Rune scimitar", 1, 14_200, 15_000);
		sim.loot("Hill giant", 28, 532, "Big bones", 3, 900, 0);
		sim.logout();
		sim.flush();

		TileData rebuilt = RangeAggregator.aggregate(profileDir(), 0, Long.MAX_VALUE, store.itemHa())
			.get(RegionData.idOf(3250, 3240)).get(RegionData.key(3250, 3240, 0));
		assertEquals(30_100, rebuilt.lootValue);
		assertEquals(30_000, rebuilt.lootHa);
		assertEquals(29_200L, (long) rebuilt.lootVal.get(1333));
	}

	@Test
	public void periodTeleportsKeepTheirMethod() throws Exception
	{
		DataStore store = open();
		Sim sim = new Sim(store, at(20, 12, 0, 0));
		TeleportTracker.Method ring = new TeleportTracker.Method(TeleportTracker.Kind.ITEM, "Ring of dueling(8)", "Castle Wars", 2552, -1);
		TeleportTracker.Method boat = new TeleportTracker.Method(TeleportTracker.Kind.TRAVEL, "Ferryman", null, -1, -1);
		sim.login(at(20, 12, 0, 0), 3222, 3218, 0);
		sim.teleport(2440, 3090, 0, ring);
		sim.logout();
		sim.login(at(21, 12, 0, 0), 3222, 3218, 0);
		sim.teleport(2440, 3090, 0, ring);
		sim.teleport(3047, 3236, 0, boat);
		sim.teleport(3222, 3218, 0);
		sim.logout();
		sim.flush();

		List<DataStore.TpRoute> day2 = RangeAggregator.teleports(profileDir(), at(21, 0, 0, 0), at(22, 0, 0, 0));
		assertEquals(3, day2.size());
		DataStore.TpRoute r = day2.stream().filter(x -> "ITEM".equals(x.kind)).findFirst().get();
		assertEquals(1, r.count); // day 1's use isn't in this period
		assertEquals("Ring of dueling", r.name); // charges dropped
		assertEquals("Castle Wars", r.detail);
		assertEquals(2552, r.itemId);
		assertEquals(3222, r.fx);
		assertEquals(2440, r.tx);
		assertEquals("Ring of dueling → Castle Wars", r.label());
		DataStore.TpRoute travel = day2.stream().filter(x -> "TRAVEL".equals(x.kind)).findFirst().get();
		assertEquals("Ferryman", travel.name);
		assertEquals("Travel: Ferryman", travel.label());
		assertEquals("OTHER", day2.stream().filter(x -> x.tx == 3222).findFirst().get().kind);
		assertEquals(4, RangeAggregator.teleports(profileDir(), 0, Long.MAX_VALUE).stream().mapToInt(x -> x.count).sum());
	}

	@Test
	public void parsesQuotedCsv()
	{
		assertEquals(Arrays.asList("a", "Bones, big", "say \"hi\"", ""), RangeAggregator.parseCsv("a,\"Bones, big\",\"say \"\"hi\"\"\","));
	}
}
