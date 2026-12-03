package com.tileheatmap;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class GatherMatcherTest
{
	private static final int SHRIMPS = 317;
	private static final int OAK_LOGS = 1521;
	private static final int SAPPHIRE = 1623;
	private static final int COPPER = 436;
	private static final int COAL = 453;

	/** Stands in for the item price search: only knows a few tradeable item names. */
	private static final Map<String, Integer> ITEMS = new HashMap<>();

	static
	{
		ITEMS.put("raw shrimps", SHRIMPS);
		ITEMS.put("oak logs", OAK_LOGS);
		ITEMS.put("uncut sapphire", SAPPHIRE);
		ITEMS.put("copper ore", COPPER);
		ITEMS.put("coal", COAL);
	}

	private final Map<String, Integer> learnedCalls = new HashMap<>();

	private GatherMatcher matcher()
	{
		return new GatherMatcher((kind, noun) ->
		{
			for (String candidate : GatherMatcher.candidates(kind, noun))
			{
				Integer id = ITEMS.get(candidate.toLowerCase());
				if (id != null)
				{
					return id;
				}
			}
			return -1;
		}, null, learnedCalls::put);
	}

	private static String str(List<GatherMatcher.Gain> gains)
	{
		return gains.toString();
	}

	@Test
	public void parsesGatheringMessages()
	{
		GatherMatcher.Parsed p = GatherMatcher.parse("You get some oak logs.");
		assertEquals(GatherMatcher.Kind.LOGS, p.kind);
		assertEquals("oak logs", p.noun);
		assertEquals("logs", GatherMatcher.parse("You get some logs.").noun);
		assertEquals("shrimps", GatherMatcher.parse("You catch some shrimps.").noun);
		assertEquals("lobster", GatherMatcher.parse("You catch a lobster!").noun);
		assertEquals(GatherMatcher.Kind.FISH, GatherMatcher.parse("You catch a leaping trout.").kind);
		assertEquals("copper", GatherMatcher.parse("You manage to mine some copper.").noun);
		assertEquals("soft clay", GatherMatcher.parse("You manage to mine some soft clay.").noun);
		GatherMatcher.Parsed gem = GatherMatcher.parse("You just found a Sapphire!");
		assertEquals(GatherMatcher.Kind.GEM, gem.kind);
		assertEquals("sapphire", gem.noun);
		assertNull(GatherMatcher.parse("You swing your axe at the tree."));
		assertNull(GatherMatcher.parse("You pick the man's pocket."));
		assertNull(GatherMatcher.parse("The barrel is full. It may be emptied at a bank."));

		assertEquals(Arrays.asList("Raw shrimps", "Shrimps"), GatherMatcher.candidates(GatherMatcher.Kind.FISH, "shrimps"));
		assertEquals(Arrays.asList("Copper ore", "Copper"), GatherMatcher.candidates(GatherMatcher.Kind.ORE, "copper"));
		assertEquals(Arrays.asList("Uncut sapphire", "Sapphire"), GatherMatcher.candidates(GatherMatcher.Kind.GEM, "sapphire"));
	}

	@Test
	public void inventoryCatchIsCountedOnce()
	{
		GatherMatcher m = matcher();
		m.gatherXp(10);
		m.message(10, "You catch some shrimps.");
		m.inventoryGain(10, SHRIMPS, 1);
		assertTrue(m.process(12).isEmpty()); // waits until the action is complete
		assertEquals("[317x1]", str(m.process(13)));
		assertTrue(m.process(20).isEmpty());
	}

	@Test
	public void fishBarrelCatchIsCountedFromTheMessage()
	{
		GatherMatcher m = matcher();
		for (int tick = 10; tick < 30; tick += 5)
		{
			m.gatherXp(tick);
			m.message(tick, "You catch some shrimps.");
		}
		List<GatherMatcher.Gain> gains = m.process(40);
		assertEquals("[317x1 (storage), 317x1 (storage), 317x1 (storage), 317x1 (storage)]", str(gains));
	}

	@Test
	public void logBasketGemBagAndCoalBag()
	{
		GatherMatcher m = matcher();
		m.gatherXp(10);
		m.message(10, "You get some oak logs.");
		m.gatherXp(20);
		m.message(20, "You manage to mine some coal.");
		// a gem with the gem bag open: possibly no XP, never in the inventory
		m.message(30, "You just found a Sapphire!");
		m.message(30, "You put it straight into your open gem bag.");
		assertEquals("[1521x1 (storage), 453x1 (storage), 1623x1 (storage)]", str(m.process(40)));
	}

	@Test
	public void extraResourceGoesToInventoryWhileTheMainOneIsStored()
	{
		GatherMatcher m = matcher();
		m.gatherXp(10);
		m.message(10, "You manage to mine some copper.");
		m.message(10, "The Varrock platebody enabled you to mine an additional ore.");
		m.inventoryGain(10, COPPER, 1);
		assertEquals("[436x1, 436x1 (storage)]", str(m.process(13)));
	}

	@Test
	public void learnsUnknownWordingFromTheInventory()
	{
		GatherMatcher m = matcher();
		// "anglerfish" isn't in the stand-in price list; learned from the inventory gain
		m.gatherXp(10);
		m.message(10, "You catch an anglerfish.");
		m.inventoryGain(10, 13439, 1);
		assertEquals("[13439x1]", str(m.process(13)));
		assertEquals(Integer.valueOf(13439), learnedCalls.get("FISH:anglerfish"));

		// later, with the barrel open
		m.gatherXp(20);
		m.message(20, "You catch an anglerfish.");
		assertEquals("[13439x1 (storage)]", str(m.process(23)));
		assertEquals(Integer.valueOf(13439), m.learned().get("FISH:anglerfish"));
	}

	@Test
	public void inventoryChangesWithoutGatheringAreIgnored()
	{
		GatherMatcher m = matcher();
		m.inventoryGain(10, SHRIMPS, 28); // withdrawn from the bank
		assertTrue(m.process(20).isEmpty());
		assertTrue(m.takeUnmatched().isEmpty());
	}

	@Test
	public void unknownGatheringIsReported()
	{
		GatherMatcher m = matcher();
		m.message(9, "You swing your axe at the tree.");
		m.gatherXp(10);
		m.message(10, "Some 12 strange logs drift into your basket.");
		m.message(30, "Unrelated message later.");
		assertTrue(m.process(13).isEmpty());
		List<String> lines = m.takeUnmatched();
		assertTrue(lines.contains("Some # strange logs drift into your basket."));
		assertTrue(lines.contains("You swing your axe at the tree."));
		assertFalse(lines.contains("Unrelated message later."));
		assertTrue(m.takeUnmatched().isEmpty());
	}

	@Test
	public void separateActionsStaySeparate()
	{
		GatherMatcher m = matcher();
		m.gatherXp(10);
		m.message(10, "You catch some shrimps.");
		m.inventoryGain(10, SHRIMPS, 1);
		// next catch two ticks later goes into the barrel (inventory now full)
		m.gatherXp(12);
		m.message(12, "You catch some shrimps.");
		assertEquals("[317x1]", str(m.process(13)));
		assertEquals("[317x1 (storage)]", str(m.process(15)));
	}
}
