package com.tileheatmap;

import com.google.gson.Gson;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DataStoreTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();

	private DataStore fill(Path root) throws Exception
	{
		DataStore store = new DataStore(TestFs.fp(root), "abc123", gson);
		store.loadAll();
		// Lumbridge, region 12850
		store.addStep(3222, 3218, 0);
		store.addStep(3222, 3218, 0);
		store.addTicks(3222, 3218, 0, 100);
		store.addXp(3222, 3218, 0, "Attack", 40);
		store.addXp(3222, 3218, 0, "Attack", 60);
		store.addXp(3222, 3218, 0, "Hitpoints", 33);
		store.addKill(3222, 3218, 0, 3029, "Goblin", 2);
		store.addKill(3222, 3218, 0, 3029, "Goblin", 2);
		store.addLoot(3222, 3218, 0, 526, "Bones", 2, 190);
		// same x/y upstairs, and a tile in another region
		store.addTicks(3222, 3218, 1, 7);
		store.addStep(3100, 3500, 0);
		store.setProfileInfo("Tester", "STANDARD");
		return store;
	}

	@Test
	public void savesAndReloadsEverything() throws Exception
	{
		Path root = folder.getRoot().toPath();
		fill(root).save();

		DataStore reloaded = new DataStore(TestFs.fp(root), "abc123", gson);
		reloaded.loadAll();

		TileData t = reloaded.peek(3222, 3218, 0);
		assertNotNull(t);
		assertEquals(2, t.steps);
		assertEquals(100, t.ticks);
		assertEquals(100L, (long) t.xp.get("Attack"));
		assertEquals(33L, (long) t.xp.get("Hitpoints"));
		assertEquals(133, t.totalXp());
		assertEquals(2, (int) t.kills.get(3029));
		assertEquals(2L, (long) t.loot.get(526));
		assertEquals(190, t.lootValue);
		assertEquals(7, reloaded.peek(3222, 3218, 1).ticks);
		assertEquals(1, reloaded.peek(3100, 3500, 0).steps);
		assertNull(reloaded.peek(3223, 3218, 0));

		assertEquals(3, reloaded.totalTiles.get());
		assertEquals(3, reloaded.totalSteps.get());
		assertEquals(107, reloaded.totalTicks.get());
		assertEquals(133, reloaded.totalXp.get());
		assertEquals(2, reloaded.totalKills.get());
		assertEquals(190, reloaded.totalLootValue.get());
		assertEquals("Tester", reloaded.displayName());
		assertEquals("Goblin", reloaded.npcName(3029));
		assertEquals(133.0, t.value(Metric.XP_TOTAL, null), 0);
		assertEquals(100.0, t.value(Metric.XP_SKILL, "Attack"), 0);
	}

	@Test
	public void recoversFromACorruptRegionFile() throws Exception
	{
		Path root = folder.getRoot().toPath();
		DataStore store = fill(root);
		store.save();
		// second save creates the .bak of the first version
		store.addStep(3222, 3218, 0);
		store.save();

		Path regionFile = root.resolve("profiles/abc123/regions/12850.json");
		assertTrue(Files.exists(regionFile));
		assertTrue(Files.exists(regionFile.resolveSibling("12850.json.bak")));
		Files.write(regionFile, "{\"v\":1,\"region\":12850,\"tiles\":[{\"x\":32".getBytes(StandardCharsets.UTF_8));

		DataStore reloaded = new DataStore(TestFs.fp(root), "abc123", gson);
		reloaded.loadAll();
		TileData t = reloaded.peek(3222, 3218, 0);
		assertNotNull("falls back to the previous version", t);
		assertEquals(2, t.steps);
		assertEquals(100, t.ticks);

		// the damaged file is kept aside and the region is rewritten on the next save
		assertTrue(Files.isDirectory(root.resolve("profiles/abc123/corrupt")));
		reloaded.save();
		DataStore again = new DataStore(TestFs.fp(root), "abc123", gson);
		again.loadAll();
		assertEquals(2, again.peek(3222, 3218, 0).steps);
	}

	@Test
	public void backupContainsAllFilesAndIsPruned() throws Exception
	{
		Path root = folder.getRoot().toPath();
		DataStore store = fill(root);
		store.save();
		assertTrue(store.takeChangedSinceBackup());

		Path zip = TestFs.path(BackupManager.backup(store, TestFs.fp(root), 2));
		try (ZipFile zf = new ZipFile(zip.toFile()))
		{
			assertNotNull(zf.getEntry("regions/12850.json"));
			assertNotNull(zf.getEntry("names.json"));
			assertNotNull(zf.getEntry("profile.json"));
			assertNotNull(zf.getEntry("drops.json"));
			assertEquals(5, zf.size()); // two regions + names + profile + drops
		}

		for (int i = 0; i < 3; i++)
		{
			Thread.sleep(1100); // backup names have one second resolution
			BackupManager.backup(store, TestFs.fp(root), 2);
		}
		int count = 0;
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(root.resolve("backups/abc123"), "backup-*.zip"))
		{
			for (Path ignored : ds)
			{
				count++;
			}
		}
		assertEquals(2, count);
	}

	@Test
	public void regionJsonIsWhatTheViewerExpects() throws Exception
	{
		DataStore store = fill(folder.getRoot().toPath());
		DataStore.RegionFile f = gson.fromJson(store.regionJson(12850), DataStore.RegionFile.class);
		assertEquals(12850, f.region);
		assertEquals(2, f.tiles.size());
		assertNull(store.regionJson(1));
		assertEquals(2, store.versions().size());
	}

	@Test
	public void parsesCustomLootValues()
	{
		LootValuer v = new LootValuer("Ancient shard = 50k\nClue scroll (hard)=150000, 21034 = 1.2m ; junk line\nDark totem: 300 000");
		assertEquals(4, v.size());
		assertEquals(50_000L, (long) v.custom(1, "Ancient Shard"));
		assertEquals(150_000L, (long) v.custom(2, "Clue scroll (hard)"));
		assertEquals(1_200_000L, (long) v.custom(21034, "Whatever"));
		assertEquals(300_000L, (long) v.custom(3, "Dark totem"));
		assertNull(v.custom(4, "Bones"));
	}

	@Test
	public void eventLogWritesCsv() throws Exception
	{
		Path profileDir = folder.getRoot().toPath().resolve("p");
		EventLog log = new EventLog(TestFs.fp(profileDir));
		log.add("XP", 10, 302, 7, 3222, 3218, 0, 0, "Attack", 40, 0, null);
		log.add("LOOT", 11, 302, 7, 3222, 3218, 0, 526, "Bones, big", 1, 95, "Goblin");
		log.flush();
		log.flush();
		Path file = TestFs.path(EventLog.fileFor(TestFs.fp(profileDir), java.time.LocalDate.now()));
		java.util.List<String> lines = Files.readAllLines(file);
		assertEquals(3, lines.size());
		assertEquals(EventLog.HEADER, lines.get(0));
		assertTrue(lines.get(1).endsWith(",10,302,7,XP,3222,3218,0,0,Attack,40,0,"));
		assertTrue(lines.get(2).endsWith(",11,302,7,LOOT,3222,3218,0,526,\"Bones, big\",1,95,Goblin"));
	}
}
