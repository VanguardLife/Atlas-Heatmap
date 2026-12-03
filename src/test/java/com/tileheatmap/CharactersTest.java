package com.tileheatmap;

import com.google.gson.Gson;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import net.runelite.client.util.Filepath;
import org.junit.After;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The characters with data, for the map window's character picker. */
public class CharactersTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	private final Gson gson = new Gson();

	@After
	public void restoreClock()
	{
		Clock.source = System::currentTimeMillis;
	}

	private static long day(int d)
	{
		return LocalDateTime.of(2026, 11, d, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
	}

	private void play(Filepath root, String id, String name, String type, int onDay) throws Exception
	{
		DataStore store = new DataStore(root, id, gson);
		store.loadAll();
		store.setProfileInfo(name, type);
		Sim sim = new Sim(store, day(onDay));
		sim.login(day(onDay), 3222, 3218, 0);
		sim.walkTo(3225, 3218);
		sim.logout();
		sim.flush();
	}

	@Test
	public void listsEveryCharacterMostRecentFirst() throws Exception
	{
		Filepath root = Filepath.Unchecked.getRooted(folder.getRoot().toPath());
		play(root, "1a2b3c4d", "Main Man", "STANDARD", 20);
		play(root, "5e6f7a8b", "Iron Alt", "STANDARD", 24);
		play(root, "1a2b3c4d-raging_echoes_league", "Main Man", "RAGING_ECHOES_LEAGUE", 22);
		// a folder with nothing in it is not a character
		root.join("profiles", "empty").createDirectories();

		List<Characters.Entry> list = Characters.list(root, gson);
		assertEquals(3, list.size());
		assertEquals("Iron Alt", list.get(0).toString());
		assertEquals("Main Man · Raging Echoes League", list.get(1).toString());
		assertEquals("Main Man", list.get(2).toString());
		assertEquals("2026-11-24", list.get(0).lastDay);
		assertTrue(list.get(2).withLive(true).toString().endsWith("(logged in)"));
		assertEquals("Raging Echoes League", Characters.mode("RAGING_ECHOES_LEAGUE"));
	}

	@Test
	public void noDataYet() throws Exception
	{
		Filepath root = Filepath.Unchecked.getRooted(folder.getRoot().toPath());
		assertTrue(Characters.list(root, gson).isEmpty());
		assertTrue(Characters.list(null, gson).isEmpty());
	}
}
