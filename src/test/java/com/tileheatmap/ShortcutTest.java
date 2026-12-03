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

/** Agility shortcuts: noticing a crossing, and keeping it with (but apart from) the teleports. */
public class ShortcutTest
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
	public void logBalanceInTheBalancingPose()
	{
		ShortcutWatcher w = new ShortcutWatcher();
		w.clicked(100, "Log Balance", 2602, 3477, 0);
		// walking up to it doesn't count
		assertNull(w.tick(101, 2610, 3477, 0, 2608, 3477, 0, false));
		assertNull(w.tick(102, 2608, 3477, 0, 2606, 3477, 0, false));
		assertNull(w.tick(103, 2606, 3477, 0, 2604, 3477, 0, false));
		// on the log: one tile per tick, not walking
		assertNull(w.tick(104, 2604, 3477, 0, 2603, 3477, 0, true));
		assertNull(w.tick(105, 2603, 3477, 0, 2602, 3477, 0, true));
		assertNull(w.tick(106, 2602, 3477, 0, 2600, 3477, 0, true));
		// off the log, standing still
		ShortcutWatcher.Crossing c = w.tick(107, 2600, 3477, 0, 2600, 3477, 0, false);
		assertNotNull(c);
		assertEquals("Log Balance", c.name);
		assertEquals(2604, c.fx);
		assertEquals(2600, c.tx);
		assertEquals(3477, c.ty);
		assertFalse(w.waiting());
	}

	@Test
	public void wallClimbThenWalkingOn()
	{
		ShortcutWatcher w = new ShortcutWatcher();
		w.clicked(10, "Crumbling Wall", 2936, 3355, 0);
		assertNull(w.tick(11, 2939, 3355, 0, 2937, 3355, 0, false));
		assertNull(w.tick(12, 2937, 3355, 0, 2937, 3355, 0, true)); // climbing animation, not moved yet
		assertNull(w.tick(13, 2937, 3355, 0, 2935, 3355, 0, true)); // over the wall
		// walking on straight away: the crossing ends where the walk began
		ShortcutWatcher.Crossing c = w.tick(14, 2935, 3355, 0, 2933, 3355, 0, false);
		assertNotNull(c);
		assertEquals(2937, c.fx);
		assertEquals(2935, c.tx);
	}

	@Test
	public void hopOfThreeTilesWithoutAnAnimation()
	{
		ShortcutWatcher w = new ShortcutWatcher();
		w.clicked(1, "Stepping Stone", 3150, 3360, 0);
		ShortcutWatcher.Crossing c = w.tick(2, 3151, 3360, 0, 3147, 3360, 0, false);
		assertNotNull(c);
		assertEquals(3151, c.fx);
		assertEquals(3147, c.tx);
	}

	@Test
	public void notCounted()
	{
		ShortcutWatcher w = new ShortcutWatcher();
		// changed their mind: clicked something else
		w.clicked(1, "Rocks", 2900, 3400, 0);
		w.otherClick();
		assertFalse(w.waiting());
		assertNull(w.tick(2, 2901, 3400, 0, 2900, 3400, 0, true));

		// never got there
		w.clicked(10, "Rocks", 2900, 3400, 0);
		assertNull(w.tick(10 + ShortcutWatcher.WAIT_TICKS + 1, 2901, 3400, 0, 2900, 3400, 0, true));
		assertFalse(w.waiting());

		// an agility move far from the shortcut (eating while walking somewhere else)
		w.clicked(100, "Rocks", 2900, 3400, 0);
		assertNull(w.tick(101, 2950, 3400, 0, 2951, 3400, 0, true));
		assertTrue(w.waiting());

		// failed and ended up where it started
		w.clicked(200, "Stepping Stone", 3150, 3360, 0);
		assertNull(w.tick(201, 3151, 3360, 0, 3150, 3360, 0, true));
		assertNull(w.tick(202, 3150, 3360, 0, 3151, 3360, 0, true));
		assertNull(w.tick(203, 3151, 3360, 0, 3151, 3360, 0, false));
		assertFalse(w.waiting());

		// a click during the crossing doesn't stop it
		w.clicked(300, "Pipe Squeeze", 2886, 9799, 0);
		assertNull(w.tick(301, 2886, 9799, 0, 2888, 9799, 0, true));
		w.otherClick();
		assertTrue(w.waiting());
		assertNotNull(w.tick(302, 2888, 9799, 0, 2892, 9799, 0, false));
	}

	@Test
	public void trackerKnowsShortcuts()
	{
		TeleportTracker t = new TeleportTracker();
		t.shortcutClicked(5, "Pipe Squeeze");
		TeleportTracker.Method m = t.resolve(8); // a long pipe: a 10+ tile jump
		assertEquals(TeleportTracker.Kind.SHORTCUT, m.kind);
		assertEquals("Shortcut: Pipe Squeeze", m.label());
		assertEquals(Transport.SHORTCUT.iconId, m.spriteId);

		// a short crossing was already recorded: a later teleport isn't blamed on it
		t.shortcutClicked(20, "Rocks");
		t.clearShortcut();
		assertEquals(TeleportTracker.Kind.OTHER, t.resolve(22).kind);
	}

	@Test
	public void keptWithTeleportsButNotCountedAsTeleports() throws Exception
	{
		long start = LocalDateTime.of(2026, 11, 20, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
		DataStore store = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		Sim sim = new Sim(store, start);
		sim.login(start, 2937, 3355, 0);
		TeleportTracker.Method wall = new TeleportTracker.Method(TeleportTracker.Kind.SHORTCUT, "Crumbling Wall", null, -1, Transport.SHORTCUT.iconId);
		sim.teleport(2935, 3355, 0, wall);
		sim.teleport(2937, 3355, 0, wall);
		sim.teleport(3213, 3424, 0, new TeleportTracker.Method(TeleportTracker.Kind.ITEM, "Varrock teleport", null, 8007, -1));
		sim.logout();
		sim.flush();

		DataStore reloaded = new DataStore(Filepath.Unchecked.getRooted(folder.getRoot().toPath()), "abc", gson);
		reloaded.loadAll();
		assertEquals(0, reloaded.peek(2937, 3355, 0).tpIn);
		assertEquals(1, reloaded.peek(2937, 3355, 0).tpOut); // the Varrock teleport only
		assertEquals(0, reloaded.peek(2935, 3355, 0).tpIn);
		DataStore.Teleports tp = gson.fromJson(reloaded.teleportsJson(), DataStore.Teleports.class);
		assertEquals(3, tp.routes.size());
		assertEquals(1, tp.links.size());
		long shortcuts = tp.routes.values().stream().filter(r -> "SHORTCUT".equals(r.kind)).count();
		assertEquals(2, shortcuts);
		DataStore.TpRoute r = tp.routes.values().stream().filter(x -> "SHORTCUT".equals(x.kind)).findFirst().get();
		assertEquals("Shortcut: Crumbling Wall", r.label());
		assertEquals(Transport.SHORTCUT.iconId, r.spriteId);
		DataStore.Sessions sessions = gson.fromJson(reloaded.sessionsJson(), DataStore.Sessions.class);
		assertEquals(1, sessions.sessions.get(0).teleports);

		// the same from the event logs, for a period
		Map<Integer, Map<Integer, TileData>> all = RangeAggregator.aggregate(store.getDir(), 0, Long.MAX_VALUE);
		assertEquals(0, all.get(RegionData.idOf(2935, 3355)).get(RegionData.key(2935, 3355, 0)).tpIn);
		List<DataStore.TpRoute> routes = RangeAggregator.teleports(store.getDir(), 0, Long.MAX_VALUE);
		assertEquals(3, routes.size());
		DataStore.TpRoute fromLog = routes.stream().filter(x -> "SHORTCUT".equals(x.kind)).findFirst().get();
		assertEquals("Crumbling Wall", fromLog.name);
		assertEquals(Transport.SHORTCUT.iconId, fromLog.spriteId);
	}
}
