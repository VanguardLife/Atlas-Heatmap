package com.tileheatmap;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * Data of one account.
 *
 * <pre>
 * &lt;root&gt;/profiles/&lt;profile&gt;/profile.json    account name
 * &lt;root&gt;/profiles/&lt;profile&gt;/names.json      npc and item names
 * &lt;root&gt;/profiles/&lt;profile&gt;/sessions.json   one entry per play session
 * &lt;root&gt;/profiles/&lt;profile&gt;/drops.json      per monster / chest: kills and every item received
 * &lt;root&gt;/profiles/&lt;profile&gt;/teleports.json  from-tile -> to-tile counts
 * &lt;root&gt;/profiles/&lt;profile&gt;/regions/12850.json  all tiles of one 64x64 region (+ .bak = previous version)
 * </pre>
 *
 * Threading: everything is only modified on the client thread. Every modification and every
 * serialization takes the store lock, so the save thread always sees a
 * consistent state. The client thread may read tiles without the lock.
 */
@Slf4j
public class DataStore
{
	public static final int FORMAT_VERSION = 2;

	static class RegionFile
	{
		int v = FORMAT_VERSION;
		int region;
		List<TileData> tiles = new ArrayList<>();
	}

	static class NpcName
	{
		String name;
		int level;
	}

	static class Names
	{
		Map<Integer, NpcName> npcs = new HashMap<>();
		Map<Integer, String> items = new HashMap<>();
		/** Gathering message ("FISH:shrimps") -> item id, learned while playing. */
		Map<String, Integer> gather = new HashMap<>();
		/** Item id -> high alchemy value of one, as last seen. */
		Map<Integer, Integer> itemHa = new HashMap<>();
	}

	static class ProfileMeta
	{
		String id;
		String name;
		String type;
		long lastSeen;
		/** The game's account type (ironman varbit) last seen: 3 = hardcore, 5 = group hardcore; -1 = not seen yet. */
		int accountType = -1;
	}

	/** One play session: login until logout. Logging back in within the configured gap continues it. */
	static class Session
	{
		int id;
		long start;
		long end;
		long ticks;
		long steps;
		Map<String, Long> xp = new HashMap<>();
		long kills;
		long lootValue;
		long lootHa;
		long gathered;
		long gatherValue;
		int deaths;
		int playerKills;
		long dmgDealt;
		long dmgTaken;
		int teleports;
		long messages;
		long sailTicks;
		long sailTiles;

		long totalXp()
		{
			long sum = 0;
			if (xp != null)
			{
				for (long v : xp.values())
				{
					sum += v;
				}
			}
			return sum;
		}
	}

	static class Sessions
	{
		List<Session> sessions = new ArrayList<>();
	}

	static class ItemStat
	{
		/** Total quantity received. */
		long qty;
		/** Number of kills / openings that gave this item at all. */
		long times;
		/** GE / custom value at the time of each drop. */
		long value;
		/** High alchemy value at the time of each drop. */
		long ha;
	}

	/** Everything received from one source: a monster (name + combat level), chest, pickpocket target, ... */
	static class DropSource
	{
		String name;
		int level;
		String type;
		long kills;
		long lootEvents;
		long value;
		long ha;
		Map<Integer, ItemStat> items = new HashMap<>();
	}

	static class Drops
	{
		Map<String, DropSource> sources = new HashMap<>();
	}

	/** A drop worth noting: when and where it happened. */
	static class NotableDrop
	{
		long time;
		int x;
		int y;
		int p;
		int itemId;
		String item;
		long qty;
		/** GE / custom value of the stack at drop time. */
		long value;
		/** High alch value of the stack at drop time. */
		long ha;
		String source;
	}

	static class NotableDrops
	{
		List<NotableDrop> drops = new ArrayList<>();
		/** Set once the event logs from before this list existed have been read into it. */
		boolean backfilled;
	}

	/** A death, a player kill or the loss of hardcore status: when and where. */
	static class LifeEvent
	{
		long time;
		/** -1 when the place isn't known (hardcore status lost while the plugin wasn't running). */
		int x;
		int y;
		int p;
		/** {@link #DEATH}, {@link #PK_DEATH}, {@link #PK_KILL} or {@link #HARDCORE_LOST}. */
		String type;
		/** Who killed you, what you died to, or whom you killed; null when not known. */
		String name;
		/** Their combat level, 0 when not known. */
		int level;
		int world;
	}

	static class LifeEvents
	{
		List<LifeEvent> events = new ArrayList<>();
		/** Set once the deaths in the event logs from before this list existed have been read into it. */
		boolean backfilled;
	}

	/** You died (to an NPC, or nothing seen). */
	static final String DEATH = "DEATH";
	/** A player killed you. */
	static final String PK_DEATH = "PK_DEATH";
	/** You killed a player. */
	static final String PK_KILL = "PK_KILL";
	/** Your account lost its hardcore (or group hardcore) ironman status. */
	static final String HARDCORE_LOST = "HARDCORE_LOST";

	/** The game's pictures for these: gravestone, player killer skull, hardcore helmets (sprites), loot key (item). */
	static final int GRAVESTONE_SPRITE = 8920;
	static final int PK_SKULL_SPRITE = 523;
	static final int HARDCORE_SPRITE = 3550;
	static final int GROUP_HARDCORE_SPRITE = 3552;
	static final int LOOT_KEY_ITEM = 26651;

	/** Hardcore ironman becoming an ironman, or group hardcore becoming group ironman. */
	static boolean hardcoreLost(int before, int now)
	{
		return (before == 3 && now == 1) || (before == 5 && now == 4);
	}

	/** One ship you have been on: your own ships by type, other ships together. */
	static class Ship
	{
		boolean own;
		/** Ship type id from the game, -1 when not known. */
		int type;
		long tiles;
		long ticks;
		long first;
		long last;
	}

	static class Ships
	{
		Map<String, Ship> ships = new HashMap<>();
	}

	static class Teleports
	{
		/** "fromX,fromY,fromPlane>toX,toY,toPlane" -> count */
		Map<String, Integer> links = new HashMap<>();
		/** Same, split by how the teleport happened; key "from>to|kind|label". */
		Map<String, TpRoute> routes = new HashMap<>();
	}

	/** One teleport route done with one method, and how often. */
	static class TpRoute
	{
		int fx;
		int fy;
		int fp;
		int tx;
		int ty;
		int tp;
		/** {@link TeleportTracker.Kind} name. */
		String kind;
		String name;
		String detail;
		int itemId;
		int spriteId;
		int count;
		long last;
		/** For travel: {@link Transport} name (spirit tree, fairy ring, boat, ...). */
		String transport;

		String label()
		{
			String base = TeleportTracker.Kind.TRAVEL.name().equals(kind) ? "Travel: " + name
				: TeleportTracker.Kind.SHORTCUT.name().equals(kind) ? "Shortcut: " + name : name;
			return detail == null || detail.isEmpty() ? base : base + " → " + detail;
		}
	}

	/** A named rectangle saved from a map view. */
	static class Area
	{
		String name;
		int x1;
		int y1;
		int x2;
		int y2;
	}

	@Getter
	private final String profileId;
	@Getter
	private final Filepath dir;
	private final Filepath regionDir;
	private final Gson gson;

	private final ConcurrentHashMap<Integer, RegionData> regions = new ConcurrentHashMap<>();
	private final Names names;
	private final ProfileMeta meta;
	private final Sessions sessions;
	private final Drops drops;
	private final Teleports teleports;
	private final NotableDrops notable;
	private final Ships ships;
	private final LifeEvents life;
	private Session current;
	private volatile boolean namesDirty;
	private volatile boolean metaDirty;
	private volatile boolean sessionsDirty;
	private volatile boolean dropsDirty;
	private volatile boolean teleportsDirty;
	private volatile boolean notableDirty;
	private volatile boolean shipsDirty;
	private volatile boolean lifeDirty;
	private volatile boolean allLoaded;
	private volatile boolean changedSinceBackup;
	private final long versionBase = System.currentTimeMillis();
	private final Object saveLock = new Object();

	// running totals, kept up to date as regions load and tiles change
	final AtomicLong totalTiles = new AtomicLong();
	final AtomicLong totalSteps = new AtomicLong();
	final AtomicLong totalTicks = new AtomicLong();
	final AtomicLong totalXp = new AtomicLong();
	final AtomicLong totalKills = new AtomicLong();
	final AtomicLong totalLootValue = new AtomicLong();
	final AtomicLong totalLootHa = new AtomicLong();
	final AtomicLong totalGathered = new AtomicLong();
	final AtomicLong totalGatherValue = new AtomicLong();
	final AtomicLong totalDeaths = new AtomicLong();
	final AtomicLong totalDmgDealt = new AtomicLong();
	final AtomicLong totalDmgTaken = new AtomicLong();
	final AtomicLong totalTeleports = new AtomicLong();
	final AtomicLong totalMessages = new AtomicLong();
	final AtomicLong totalSailTiles = new AtomicLong();

	/** Gson that reads and writes tiles in the compact region file format. */
	static Gson tileGson(Gson base)
	{
		return base.newBuilder().registerTypeAdapter(TileData.class, new TileDataAdapter()).create();
	}

	/**
	 * @param root the plugin's data folder
	 */
	public DataStore(Filepath root, String profileId, Gson gson) throws IOException
	{
		this.profileId = profileId;
		this.gson = tileGson(gson);
		this.dir = root.join("profiles", profileId);
		this.regionDir = dir.joinSegment("regions");
		regionDir.createDirectories();

		Names n = loadJson("names.json", Names.class);
		this.names = n == null ? new Names() : n;
		if (names.npcs == null)
		{
			names.npcs = new HashMap<>();
		}
		if (names.items == null)
		{
			names.items = new HashMap<>();
		}
		if (names.itemHa == null)
		{
			names.itemHa = new HashMap<>();
		}
		if (names.gather == null)
		{
			names.gather = new HashMap<>();
		}

		ProfileMeta m = loadJson("profile.json", ProfileMeta.class);
		this.meta = m == null ? new ProfileMeta() : m;
		meta.id = profileId;

		Sessions s = loadJson("sessions.json", Sessions.class);
		this.sessions = s == null ? new Sessions() : s;
		if (sessions.sessions == null)
		{
			sessions.sessions = new ArrayList<>();
		}
		sessions.sessions.removeIf(x -> x == null);
		for (Session session : sessions.sessions)
		{
			if (session.xp == null)
			{
				session.xp = new HashMap<>();
			}
		}

		Drops d = loadJson("drops.json", Drops.class);
		this.drops = d == null ? new Drops() : d;
		if (drops.sources == null)
		{
			drops.sources = new HashMap<>();
		}
		for (DropSource source : drops.sources.values())
		{
			if (source.items == null)
			{
				source.items = new HashMap<>();
			}
		}

		NotableDrops nd = loadJson("notable-drops.json", NotableDrops.class);
		this.notable = nd == null ? new NotableDrops() : nd;
		if (notable.drops == null)
		{
			notable.drops = new ArrayList<>();
		}
		LifeEvents le = loadJson("deaths.json", LifeEvents.class);
		this.life = le == null ? new LifeEvents() : le;
		if (life.events == null)
		{
			life.events = new ArrayList<>();
		}
		Ships sh = loadJson("ships.json", Ships.class);
		this.ships = sh == null ? new Ships() : sh;
		if (ships.ships == null)
		{
			ships.ships = new HashMap<>();
		}

		Teleports t = loadJson("teleports.json", Teleports.class);
		this.teleports = t == null ? new Teleports() : t;
		if (teleports.routes == null)
		{
			teleports.routes = new HashMap<>();
		}
		mergeItemCharges(teleports.routes);
		if (teleports.links == null)
		{
			teleports.links = new HashMap<>();
		}
	}

	// ------------------------------------------------------------------ loading

	/** Loads every region file. Safe to run in the background while tracking is already active. */
	public void loadAll()
	{
		try
		{
			for (Filepath p : Fs.list(regionDir, ""))
			{
				String name = p.getFileName();
				int dot = name.indexOf('.');
				if (dot <= 0 || !(name.endsWith(".json") || name.endsWith(".json.bak")))
				{
					continue;
				}
				try
				{
					getRegion(Integer.parseInt(name.substring(0, dot)), false);
				}
				catch (NumberFormatException e)
				{
					// not one of ours
				}
			}
		}
		catch (IOException e)
		{
			log.warn("Unable to list region files in {}", regionDir, e);
		}
		allLoaded = true;
		log.debug("Loaded {} regions, {} tiles for profile {}", regions.size(), totalTiles.get(), profileId);
	}

	public boolean isAllLoaded()
	{
		return allLoaded;
	}

	RegionData getRegion(int id, boolean create)
	{
		RegionData r = regions.get(id);
		if (r != null || (allLoaded && !create))
		{
			return r;
		}
		synchronized (this)
		{
			r = regions.get(id);
			if (r != null)
			{
				return r;
			}
			if (!allLoaded)
			{
				r = loadRegionFile(id);
			}
			if (r == null && create)
			{
				r = new RegionData(id, versionBase);
			}
			if (r != null)
			{
				regions.put(id, r);
			}
			return r;
		}
	}

	private RegionData loadRegionFile(int id)
	{
		Filepath main = regionDir.joinSegment(id + ".json");
		Filepath bak = regionDir.joinSegment(id + ".json.bak");
		if (main.exists())
		{
			try
			{
				return parseRegion(id, main);
			}
			catch (Exception e)
			{
				log.warn("Region file {} is unreadable, trying its previous version", main, e);
				quarantine(main);
			}
		}
		if (bak.exists())
		{
			try
			{
				RegionData r = parseRegion(id, bak);
				r.dirty = true; // rewrite the main file on the next save
				return r;
			}
			catch (Exception e)
			{
				log.warn("Region backup file {} is unreadable too; restore it from a zip backup", bak, e);
				quarantine(bak);
			}
		}
		return null;
	}

	private RegionData parseRegion(int id, Filepath file) throws IOException
	{
		String text = Fs.read(file);
		RegionFile f = gson.fromJson(text, RegionFile.class);
		if (f == null || f.tiles == null)
		{
			throw new IOException("empty or truncated region file");
		}
		RegionData r = new RegionData(id, versionBase);
		for (TileData t : f.tiles)
		{
			if (t == null || RegionData.idOf(t.x, t.y) != id || t.p < 0 || t.p > 3)
			{
				continue;
			}
			r.tiles.put(RegionData.key(t.x, t.y, t.p), t);
			totalTiles.incrementAndGet();
			totalSteps.addAndGet(t.steps);
			totalTicks.addAndGet(t.ticks);
			totalXp.addAndGet(t.totalXp());
			totalKills.addAndGet(t.totalKills());
			totalLootValue.addAndGet(t.lootValue);
			totalLootHa.addAndGet(t.lootHa);
			totalGathered.addAndGet(t.totalGathered());
			totalGatherValue.addAndGet(t.gatherValue);
			totalDeaths.addAndGet(t.deaths);
			totalDmgDealt.addAndGet(t.dmgDealt);
			totalDmgTaken.addAndGet(t.dmgTaken);
			totalTeleports.addAndGet(t.tpIn);
			totalMessages.addAndGet(t.msgs);
			totalSailTiles.addAndGet(t.sailOwn + t.sailOther);
		}
		return r;
	}

	private void quarantine(Filepath file)
	{
		try
		{
			Filepath corruptDir = dir.joinSegment("corrupt");
			corruptDir.createDirectories();
			file.moveTo(corruptDir.joinSegment(file.getFileName() + "." + System.currentTimeMillis()), StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			log.warn("Unable to move corrupt file {} aside", file, e);
		}
	}

	private <T> T loadJson(String name, Class<T> type)
	{
		Filepath file = dir.joinSegment(name);
		for (Filepath p : new Filepath[]{file, Fs.sibling(file, ".bak")})
		{
			if (!p.exists())
			{
				continue;
			}
			try
			{
				T value = gson.fromJson(Fs.read(p), type);
				if (value != null)
				{
					return value;
				}
			}
			catch (Exception e)
			{
				log.warn("Unable to read {}", p, e);
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ reading

	/** Snapshot view of the loaded regions. */
	Collection<RegionData> regions()
	{
		return regions.values();
	}

	/** @return the tile, or null when nothing has been recorded there. Client thread only. */
	TileData peek(int x, int y, int plane)
	{
		RegionData r = getRegion(RegionData.idOf(x, y), false);
		return r == null ? null : r.tiles.get(RegionData.key(x, y, plane));
	}

	// ----------------------------------------------------------------- sessions

	/**
	 * Starts a session, or continues the previous one when it ended less than {@code gapMs} ago
	 * (a disconnect or a quick relog).
	 */
	public synchronized Session beginSession(long gapMs)
	{
		long now = Clock.now();
		Session last = sessions.sessions.isEmpty() ? null : sessions.sessions.get(sessions.sessions.size() - 1);
		if (last != null && now - last.end <= gapMs)
		{
			current = last;
		}
		else
		{
			current = new Session();
			current.id = last == null ? 1 : last.id + 1;
			current.start = now;
			sessions.sessions.add(current);
		}
		current.end = now;
		sessionsDirty = true;
		return current;
	}

	public synchronized void sessionTick()
	{
		if (current != null)
		{
			current.ticks++;
			current.end = Clock.now();
			sessionsDirty = true;
		}
	}

	public synchronized void endSession()
	{
		if (current != null)
		{
			current.end = Clock.now();
			sessionsDirty = true;
			current = null;
		}
	}

	/** @return the running session (live object, for display only) or null. */
	public synchronized Session currentSession()
	{
		return current;
	}

	public synchronized int sessionId()
	{
		return current == null ? 0 : current.id;
	}

	// ----------------------------------------------------------------- tracking

	private TileData touch(int x, int y, int plane)
	{
		RegionData r = getRegion(RegionData.idOf(x, y), true);
		int key = RegionData.key(x, y, plane);
		TileData t = r.tiles.get(key);
		if (t == null)
		{
			t = new TileData(x, y, plane);
			r.tiles.put(key, t);
			totalTiles.incrementAndGet();
		}
		r.version++;
		r.dirty = true;
		changedSinceBackup = true;
		return t;
	}

	private static boolean valid(int x, int y, int plane)
	{
		return x >= 0 && y >= 0 && x < 16384 && y < 16384 && plane >= 0 && plane <= 3;
	}

	public synchronized void addStep(int x, int y, int plane)
	{
		if (valid(x, y, plane))
		{
			touch(x, y, plane).steps++;
			totalSteps.incrementAndGet();
			if (current != null)
			{
				current.steps++;
			}
		}
	}

	public synchronized void addTicks(int x, int y, int plane, int ticks)
	{
		if (valid(x, y, plane))
		{
			touch(x, y, plane).ticks += ticks;
			totalTicks.addAndGet(ticks);
		}
	}

	public synchronized void addXp(int x, int y, int plane, String skill, long amount)
	{
		if (!valid(x, y, plane) || amount <= 0)
		{
			return;
		}
		TileData t = touch(x, y, plane);
		t.addXp(skill, amount);
		totalXp.addAndGet(amount);
		if (current != null)
		{
			if (t.sid != current.id)
			{
				t.sid = current.id;
				t.sx = 0;
			}
			t.sx += amount;
			if (t.sx > t.bestSession)
			{
				t.bestSession = t.sx;
			}
			current.xp.merge(skill, amount, Long::sum);
		}
	}

	/** Records the XP earned so far during the current uninterrupted stay on a tile. */
	public synchronized void noteVisitXp(int x, int y, int plane, long visitXp)
	{
		if (valid(x, y, plane))
		{
			TileData t = touch(x, y, plane);
			if (visitXp > t.bestVisit)
			{
				t.bestVisit = visitXp;
			}
		}
	}

	public synchronized void addKill(int x, int y, int plane, int npcId, String npcName, int combatLevel)
	{
		if (!valid(x, y, plane))
		{
			return;
		}
		touch(x, y, plane).addKill(npcId);
		totalKills.incrementAndGet();
		if (current != null)
		{
			current.kills++;
		}
		NpcName known = names.npcs.get(npcId);
		if (npcName != null && (known == null || !npcName.equals(known.name) || known.level != combatLevel))
		{
			NpcName n = new NpcName();
			n.name = npcName;
			n.level = combatLevel;
			names.npcs.put(npcId, n);
			namesDirty = true;
		}
		if (npcName != null)
		{
			source(npcName, combatLevel, "NPC").kills++;
			dropsDirty = true;
		}
	}

	public synchronized void addLoot(int x, int y, int plane, int itemId, String itemName, long quantity, long totalValue)
	{
		addLoot(x, y, plane, itemId, itemName, quantity, totalValue, -1);
	}

	/**
	 * @param totalValue GE / custom value of the whole stack at this moment
	 * @param haEach     high alchemy value of one item at this moment, or -1 when unknown
	 */
	public synchronized void addLoot(int x, int y, int plane, int itemId, String itemName, long quantity, long totalValue, int haEach)
	{
		if (!valid(x, y, plane) || quantity <= 0)
		{
			return;
		}
		long ha = haEach > 0 ? haEach * quantity : 0;
		touch(x, y, plane).addLoot(itemId, quantity, totalValue, ha);
		totalLootValue.addAndGet(totalValue);
		totalLootHa.addAndGet(ha);
		if (current != null)
		{
			current.lootValue += totalValue;
			current.lootHa += ha;
		}
		nameItem(itemId, itemName);
		if (haEach >= 0 && !Integer.valueOf(haEach).equals(names.itemHa.get(itemId)))
		{
			names.itemHa.put(itemId, haEach);
			namesDirty = true;
		}
	}

	/** @return copy of item id -> high alchemy value of one. */
	public synchronized Map<Integer, Integer> itemHa()
	{
		return new HashMap<>(names.itemHa);
	}

	public synchronized void addGathered(int x, int y, int plane, int itemId, String itemName, long quantity, long totalValue)
	{
		if (!valid(x, y, plane) || quantity <= 0)
		{
			return;
		}
		touch(x, y, plane).addGathered(itemId, quantity, totalValue);
		totalGathered.addAndGet(quantity);
		totalGatherValue.addAndGet(totalValue);
		if (current != null)
		{
			current.gathered += quantity;
			current.gatherValue += totalValue;
		}
		nameItem(itemId, itemName);
	}

	private void nameItem(int itemId, String itemName)
	{
		if (itemName != null && !itemName.equals(names.items.get(itemId)))
		{
			names.items.put(itemId, itemName);
			namesDirty = true;
		}
	}

	/** A chat message you sent (public, private, friends or clan chat). Only counted. */
	public synchronized void addMessage(int x, int y, int plane)
	{
		if (valid(x, y, plane))
		{
			touch(x, y, plane).msgs++;
			totalMessages.incrementAndGet();
			if (current != null)
			{
				current.messages++;
			}
		}
	}

	/**
	 * A ship you are on moved onto a tile (or crossed it on the way).
	 *
	 * @param own   your own ship rather than another player's or an NPC's
	 * @param type  ship type id, -1 when unknown
	 * @param ticks game ticks to add for the tile (0 when it was only crossed)
	 */
	public synchronized void addSail(int x, int y, int plane, boolean own, int type, int ticks, boolean newTile)
	{
		if (!valid(x, y, plane))
		{
			return;
		}
		TileData t = touch(x, y, plane);
		if (newTile)
		{
			if (own)
			{
				t.sailOwn++;
			}
			else
			{
				t.sailOther++;
			}
			totalSailTiles.incrementAndGet();
		}
		t.sailTicks += ticks;
		String key = own ? "own:" + type : "other";
		Ship ship = ships.ships.computeIfAbsent(key, k ->
		{
			Ship n = new Ship();
			n.own = own;
			n.type = own ? type : -1;
			n.first = Clock.now();
			return n;
		});
		ship.tiles += newTile ? 1 : 0;
		ship.ticks += ticks;
		ship.last = Clock.now();
		shipsDirty = true;
		if (current != null)
		{
			current.sailTicks += ticks;
			current.sailTiles += newTile ? 1 : 0;
		}
	}

	/** Remembers a valuable drop with its time and place (the list keeps the newest 20,000). */
	public synchronized void addNotableDrop(NotableDrop d)
	{
		notable.drops.add(d);
		if (notable.drops.size() > 20_000)
		{
			notable.drops.subList(0, notable.drops.size() - 20_000).clear();
		}
		notableDirty = true;
		changedSinceBackup = true;
	}

	public synchronized boolean notableBackfilled()
	{
		return notable.backfilled;
	}

	/** Adds drops found in old event logs, oldest first, and marks the backfill as done. */
	public synchronized void backfillNotable(List<NotableDrop> old)
	{
		List<NotableDrop> all = new ArrayList<>(old);
		all.addAll(notable.drops);
		all.sort((a, b) -> Long.compare(a.time, b.time));
		notable.drops = all;
		notable.backfilled = true;
		notableDirty = true;
	}

	public synchronized void addDeath(int x, int y, int plane)
	{
		if (valid(x, y, plane))
		{
			touch(x, y, plane).deaths++;
			totalDeaths.incrementAndGet();
			if (current != null)
			{
				current.deaths++;
			}
		}
	}

	public synchronized void addDamage(int x, int y, int plane, long dealt, long taken)
	{
		if (!valid(x, y, plane))
		{
			return;
		}
		TileData t = touch(x, y, plane);
		t.dmgDealt += dealt;
		t.dmgTaken += taken;
		totalDmgDealt.addAndGet(dealt);
		totalDmgTaken.addAndGet(taken);
		if (current != null)
		{
			current.dmgDealt += dealt;
			current.dmgTaken += taken;
		}
	}

	public synchronized void addTeleport(int fx, int fy, int fp, int tx, int ty, int tp)
	{
		addTeleport(fx, fy, fp, tx, ty, tp, null);
	}

	/** @param method how it happened, or null when unknown */
	public synchronized void addTeleport(int fx, int fy, int fp, int tx, int ty, int tp, TeleportTracker.Method method)
	{
		if (!valid(fx, fy, fp) || !valid(tx, ty, tp))
		{
			return;
		}
		TeleportTracker.Method m = method != null ? method : new TeleportTracker.Method(TeleportTracker.Kind.OTHER, "Unknown", null, -1, -1);
		// agility shortcuts are kept with the teleports (icons, counts, lines) but aren't teleports
		boolean shortcut = m.kind == TeleportTracker.Kind.SHORTCUT;
		String link = fx + "," + fy + "," + fp + ">" + tx + "," + ty + "," + tp;
		if (!shortcut)
		{
			touch(fx, fy, fp).tpOut++;
			touch(tx, ty, tp).tpIn++;
			totalTeleports.incrementAndGet();
			teleports.links.merge(link, 1, Integer::sum);
		}
		String key = link + "|" + m.kind.name() + "|" + m.label();
		TpRoute r = teleports.routes.get(key);
		if (r == null)
		{
			r = new TpRoute();
			r.fx = fx;
			r.fy = fy;
			r.fp = fp;
			r.tx = tx;
			r.ty = ty;
			r.tp = tp;
			r.kind = m.kind.name();
			r.name = m.name;
			r.detail = m.detail;
			r.itemId = m.itemId;
			r.spriteId = m.spriteId;
			r.transport = m.transport;
			teleports.routes.put(key, r);
		}
		r.count++;
		r.last = Clock.now();
		teleportsDirty = true;
		if (current != null && !shortcut)
		{
			current.teleports++;
		}
	}

	/** Teleports saved before item names dropped their charges: "Ring of dueling(8)" joins "Ring of dueling". */
	private void mergeItemCharges(Map<String, TpRoute> routes)
	{
		Map<String, TpRoute> merged = new HashMap<>();
		boolean changed = false;
		for (TpRoute r : routes.values())
		{
			if (TeleportTracker.Kind.ITEM.name().equals(r.kind) && r.name != null)
			{
				String n = TeleportTracker.itemName(r.name);
				changed |= !n.equals(r.name);
				r.name = n;
			}
			String key = r.fx + "," + r.fy + "," + r.fp + ">" + r.tx + "," + r.ty + "," + r.tp + "|" + r.kind + "|" + r.label();
			TpRoute have = merged.get(key);
			if (have == null)
			{
				merged.put(key, r);
			}
			else
			{
				have.count += r.count;
				have.last = Math.max(have.last, r.last);
			}
		}
		if (changed)
		{
			routes.clear();
			routes.putAll(merged);
			teleportsDirty = true;
		}
	}

	// ------------------------------------------------------------------ areas

	/** Areas saved from a map view (areas.json). */
	public synchronized List<Area> loadAreas()
	{
		Area[] a = loadJson("areas.json", Area[].class);
		List<Area> out = new ArrayList<>();
		if (a != null)
		{
			for (Area x : a)
			{
				if (x != null && x.name != null)
				{
					out.add(x);
				}
			}
		}
		return out;
	}

	/** Writes the areas immediately. Not on the client thread. */
	public void saveAreas(List<Area> areas) throws IOException
	{
		Fs.writeSafely(dir.joinSegment("areas.json"), gson.toJson(areas));
	}

	/** Deep copy of one region's tiles, safe to use on any thread; null when nothing recorded there. */
	public List<TileData> copyRegion(int id)
	{
		RegionData r = getRegion(id, false);
		if (r == null)
		{
			return null;
		}
		synchronized (this)
		{
			List<TileData> out = new ArrayList<>(r.tiles.size());
			for (TileData t : r.tiles.values())
			{
				out.add(t.copy());
			}
			return out;
		}
	}

	public synchronized Names namesCopy()
	{
		return gson.fromJson(gson.toJson(names), Names.class);
	}

	private DropSource source(String name, int level, String type)
	{
		String key = name + "|" + level;
		DropSource s = drops.sources.get(key);
		if (s == null)
		{
			s = new DropSource();
			s.name = name;
			s.level = level;
			s.type = type;
			drops.sources.put(key, s);
		}
		return s;
	}

	/**
	 * Records one loot event (one kill's drop, one chest opening, ...) in the drop tables.
	 *
	 * @param items item id -> {quantity, total GE / custom value, total high alch value (optional)}
	 */
	public synchronized void addSourceLoot(String name, int level, String type, Map<Integer, long[]> items)
	{
		if (name == null || items == null)
		{
			return;
		}
		DropSource s = source(name, level, type);
		s.lootEvents++;
		for (Map.Entry<Integer, long[]> e : items.entrySet())
		{
			long[] v = e.getValue();
			long ha = v.length > 2 ? v[2] : 0;
			ItemStat stat = s.items.computeIfAbsent(e.getKey(), k -> new ItemStat());
			stat.qty += v[0];
			stat.value += v[1];
			stat.ha += ha;
			stat.times++;
			s.value += v[1];
			s.ha += ha;
		}
		dropsDirty = true;
		changedSinceBackup = true;
	}

	public synchronized void setProfileInfo(String displayName, String type)
	{
		if (displayName != null && !displayName.equals(meta.name))
		{
			meta.name = displayName;
			metaDirty = true;
		}
		if (type != null && !type.equals(meta.type))
		{
			meta.type = type;
			metaDirty = true;
		}
	}

	public synchronized String displayName()
	{
		return meta.name;
	}

	/** @return copy of the learned gathering message -> item id links. */
	public synchronized Map<String, Integer> learnedGather()
	{
		return new HashMap<>(names.gather);
	}

	public synchronized void learnGather(String key, int itemId)
	{
		if (!Integer.valueOf(itemId).equals(names.gather.get(key)))
		{
			names.gather.put(key, itemId);
			namesDirty = true;
		}
	}

	public synchronized String npcName(int id)
	{
		NpcName n = names.npcs.get(id);
		return n == null ? null : n.name;
	}

	// ------------------------------------------------------------ serialization

	private RegionFile toFile(RegionData r)
	{
		RegionFile f = new RegionFile();
		f.region = r.id;
		f.tiles = new ArrayList<>(r.tiles.values());
		return f;
	}

	/** JSON of one region, including changes not yet written to disk. */
	public String regionJson(int id)
	{
		RegionData r = getRegion(id, false);
		if (r == null)
		{
			return null;
		}
		synchronized (this)
		{
			return gson.toJson(toFile(r));
		}
	}

	public synchronized String namesJson()
	{
		return gson.toJson(names);
	}

	public synchronized String sessionsJson()
	{
		return gson.toJson(sessions);
	}

	public synchronized String dropsJson()
	{
		return gson.toJson(drops);
	}

	public synchronized String notableJson()
	{
		return gson.toJson(notable);
	}

	public synchronized String shipsJson()
	{
		return gson.toJson(ships);
	}

	public synchronized String lifeJson()
	{
		return gson.toJson(life);
	}

	public synchronized void addLifeEvent(LifeEvent e)
	{
		life.events.add(e);
		if (PK_KILL.equals(e.type) && current != null)
		{
			current.playerKills++;
			sessionsDirty = true;
		}
		lifeDirty = true;
		changedSinceBackup = true;
	}

	public synchronized boolean lifeBackfilled()
	{
		return life.backfilled;
	}

	/** Puts deaths found in the event logs (from before this list existed) in front of the list. */
	public synchronized void backfillLife(List<LifeEvent> old)
	{
		List<LifeEvent> all = new ArrayList<>(old);
		all.addAll(life.events);
		all.sort(java.util.Comparator.comparingLong(e -> e.time));
		life.events = all;
		life.backfilled = true;
		lifeDirty = true;
	}

	/** When and where hardcore status was lost, or null. */
	public synchronized LifeEvent hardcoreLoss()
	{
		for (LifeEvent e : life.events)
		{
			if (HARDCORE_LOST.equals(e.type))
			{
				return e;
			}
		}
		return null;
	}

	public synchronized int accountType()
	{
		return meta.accountType;
	}

	public synchronized void setAccountType(int type)
	{
		if (meta.accountType != type)
		{
			meta.accountType = type;
			metaDirty = true;
		}
	}

	public synchronized String teleportsJson()
	{
		return gson.toJson(teleports);
	}

	/** region id -> version (bumped on every change). */
	public Map<Integer, Long> versions()
	{
		Map<Integer, Long> out = new HashMap<>();
		for (RegionData r : regions.values())
		{
			out.put(r.id, r.version);
		}
		return out;
	}

	// ------------------------------------------------------------------- saving

	/** Writes everything that changed to disk. Never call this on the client thread. */
	public void save()
	{
		synchronized (saveLock)
		{
			for (RegionData r : regions.values())
			{
				if (!r.dirty)
				{
					continue;
				}
				String json;
				synchronized (this)
				{
					r.dirty = false;
					json = gson.toJson(toFile(r));
				}
				try
				{
					Fs.writeSafely(regionDir.joinSegment(r.id + ".json"), json);
				}
				catch (IOException e)
				{
					r.dirty = true;
					log.warn("Unable to save region {}", r.id, e);
				}
			}

			if (namesDirty)
			{
				namesDirty = false;
				if (!saveAux("names.json", names))
				{
					namesDirty = true;
				}
			}
			if (metaDirty)
			{
				metaDirty = false;
				synchronized (this)
				{
					meta.lastSeen = System.currentTimeMillis();
				}
				if (!saveAux("profile.json", meta))
				{
					metaDirty = true;
				}
			}
			if (sessionsDirty)
			{
				sessionsDirty = false;
				if (!saveAux("sessions.json", sessions))
				{
					sessionsDirty = true;
				}
			}
			if (dropsDirty)
			{
				dropsDirty = false;
				if (!saveAux("drops.json", drops))
				{
					dropsDirty = true;
				}
			}
			if (notableDirty)
			{
				notableDirty = false;
				if (!saveAux("notable-drops.json", notable))
				{
					notableDirty = true;
				}
			}
			if (shipsDirty)
			{
				shipsDirty = false;
				if (!saveAux("ships.json", ships))
				{
					shipsDirty = true;
				}
			}
			if (lifeDirty)
			{
				lifeDirty = false;
				if (!saveAux("deaths.json", life))
				{
					lifeDirty = true;
				}
			}
			if (teleportsDirty)
			{
				teleportsDirty = false;
				if (!saveAux("teleports.json", teleports))
				{
					teleportsDirty = true;
				}
			}
		}
	}

	private boolean saveAux(String name, Object value)
	{
		String json;
		synchronized (this)
		{
			json = gson.toJson(value);
		}
		try
		{
			Fs.writeSafely(dir.joinSegment(name), json);
			return true;
		}
		catch (IOException e)
		{
			log.warn("Unable to save {}", name, e);
			return false;
		}
	}

	/** @return true when data changed since the last call that returned true. */
	boolean takeChangedSinceBackup()
	{
		boolean changed = changedSinceBackup;
		changedSinceBackup = false;
		return changed;
	}

	void markChanged()
	{
		changedSinceBackup = true;
	}
}
