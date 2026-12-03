package com.tileheatmap;

import com.google.gson.Gson;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TeleportTrackerTest
{
	@Rule
	public TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void jewelleryWithItsDestination()
	{
		TeleportTracker t = new TeleportTracker();
		// right-click option names the destination directly
		t.itemClicked(100, "Castle Wars", "<col=ff9040>Ring of dueling(8)</col>", 2552);
		TeleportTracker.Method m = t.resolve(104);
		assertEquals(TeleportTracker.Kind.ITEM, m.kind);
		assertEquals("Ring of dueling", m.name);
		assertEquals("Castle Wars", m.detail);
		assertEquals(2552, m.itemId);
		assertEquals("Ring of dueling → Castle Wars", m.label());

		// "Rub" opens a dialog; the choice made there is the destination, even a while later
		t.itemClicked(200, "Rub", "Amulet of glory(4)", 1712);
		t.dialogChosen(260, "Edgeville");
		m = t.resolve(264);
		assertEquals("Amulet of glory", m.name);
		assertEquals("Edgeville", m.detail);
	}

	@Test
	public void wornAndCarriedItemsAreOneMethodWhateverTheCharges()
	{
		TeleportTracker t = new TeleportTracker();
		// worn ring, right-click option in the equipment tab
		t.itemClicked(10, "Emir's Arena", "Ring of dueling(3)", 2564);
		TeleportTracker.Method worn = t.resolve(14);
		// the same ring from the inventory: Rub, then the dialog
		t.itemClicked(100, "Rub", "<col=ff9040>Ring of dueling(8)</col>", 2552);
		t.dialogChosen(104, "Emir's Arena.");
		TeleportTracker.Method carried = t.resolve(108);
		assertEquals("Ring of dueling → Emir's Arena", worn.label());
		assertEquals(worn.label(), carried.label());
		assertEquals("Max cape", TeleportTracker.itemName("Max cape"));
		assertEquals("Amulet of glory", TeleportTracker.itemName("Amulet of glory(t4)"));
		assertEquals("Games necklace", TeleportTracker.itemName("Games necklace(8)"));
	}

	@Test
	public void spellsMinigamesTravelDeathAndUnknown()
	{
		TeleportTracker t = new TeleportTracker();
		t.spellClicked(10, "Cast", "<col=00ff00>Varrock Teleport</col>", 15);
		TeleportTracker.Method m = t.resolve(14);
		assertEquals(TeleportTracker.Kind.SPELL, m.kind);
		assertEquals("Varrock Teleport", m.name);
		assertNull(m.detail);
		assertEquals(15, m.spriteId);

		// casting a non-teleport spell doesn't count
		t.spellClicked(20, "Cast", "High Level Alchemy", 41);
		assertEquals(TeleportTracker.Kind.OTHER, t.resolve(22).kind);

		t.minigameClicked(30, "Teleport", "", 1234);
		assertEquals(TeleportTracker.Kind.MINIGAME, t.resolve(40).kind);

		// boats, ladders, portals: kept simple
		t.worldClicked(50, "Board", "<col=ffff>Boat</col>");
		m = t.resolve(53);
		assertEquals(TeleportTracker.Kind.TRAVEL, m.kind);
		assertEquals("Travel: Boat", m.label());

		t.death(60);
		assertEquals(TeleportTracker.Kind.DEATH, t.resolve(70).kind);

		// a click long ago doesn't explain a jump now
		t.itemClicked(100, "Break", "Varrock teleport", 8007);
		assertEquals(TeleportTracker.Kind.OTHER, t.resolve(100 + TeleportTracker.WINDOW_TICKS + 1).kind);
		// and a click is used only once
		t.itemClicked(200, "Break", "Varrock teleport", 8007);
		assertEquals(TeleportTracker.Kind.ITEM, t.resolve(203).kind);
		assertEquals(TeleportTracker.Kind.OTHER, t.resolve(204).kind);
		// eating, walking etc. never count
		t.itemClicked(300, "Eat", "Shark", 385);
		assertEquals(TeleportTracker.Kind.OTHER, t.resolve(301).kind);
	}

	@Test
	public void routesAreStoredPerMethod() throws Exception
	{
		Gson gson = new Gson();
		DataStore store = new DataStore(TestFs.fp(folder.getRoot().toPath()), "abc", gson);
		store.loadAll();
		TeleportTracker.Method ring = new TeleportTracker.Method(TeleportTracker.Kind.ITEM, "Ring of dueling(8)", "Castle Wars", -1, -1);
		TeleportTracker.Method spell = new TeleportTracker.Method(TeleportTracker.Kind.SPELL, "Varrock Teleport", null, -1, 15);
		store.addTeleport(3200, 3200, 0, 2440, 3090, 0, ring);
		// saved by an older version with the charges in the name: merged into the same method on load
		store.addTeleport(3200, 3200, 0, 2440, 3090, 0, new TeleportTracker.Method(TeleportTracker.Kind.ITEM, "Ring of dueling(3)", "Castle Wars", -1, -1));
		store.addTeleport(3200, 3200, 0, 3213, 3424, 0, spell);
		store.addTeleport(3200, 3200, 0, 3213, 3424, 0); // older callers: unknown method
		store.save();

		DataStore reloaded = new DataStore(TestFs.fp(folder.getRoot().toPath()), "abc", gson);
		DataStore.Teleports tp = gson.fromJson(reloaded.teleportsJson(), DataStore.Teleports.class);
		assertEquals(3, tp.routes.size());
		DataStore.TpRoute r = tp.routes.get("3200,3200,0>2440,3090,0|ITEM|Ring of dueling → Castle Wars");
		assertEquals(2, r.count);
		assertEquals("Castle Wars", r.detail);
		assertEquals(1, tp.routes.get("3200,3200,0>3213,3424,0|SPELL|Varrock Teleport").count);
		assertEquals(15, tp.routes.get("3200,3200,0>3213,3424,0|SPELL|Varrock Teleport").spriteId);
		assertEquals(1, tp.routes.get("3200,3200,0>3213,3424,0|OTHER|Unknown").count);
		assertEquals(2, (int) tp.links.get("3200,3200,0>3213,3424,0"));
	}
}
