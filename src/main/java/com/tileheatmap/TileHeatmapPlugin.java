package com.tileheatmap;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.SwingUtilities;
import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Actor;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuAction;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Skill;
import net.runelite.api.Tile;
import net.runelite.api.WorldEntity;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.InteractingChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuEntryAdded;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.events.StatChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfileType;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ClientShutdown;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.events.PlayerLootReceived;
import net.runelite.client.game.AgilityShortcut;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.Text;
import okhttp3.OkHttpClient;
import net.runelite.http.api.loottracker.LootRecordType;

@Slf4j
@PluginDescriptor(
	name = "Gielinor Atlas",
	description = "Heatmaps of everywhere you've been: XP, kills, loot, deaths and teleports on every tile, stored locally on your computer",
	tags = {"heatmap", "atlas", "xp", "tile", "map", "tracker", "kills", "loot", "session", "teleport", "deaths"},
	// data lives in .runelite/plugin-data/tile-heatmap; data from older versions in .runelite/tile-heatmap is moved there
	internalName = "tile-heatmap",
	legacyDataDirectory = "tile-heatmap"
)
public class TileHeatmapPlugin extends Plugin
{
	private static final int TAG_EXPIRY_TICKS = 300;
	/** A position change of at least this many tiles in one tick is a teleport. */
	private static final int TELEPORT_MIN_TILES = 10;
	private static final long INSPECT_MS = 60_000;
	/** Items that arrive together with XP in one of these skills count as gathered. */
	private static final Set<Skill> GATHERING = EnumSet.of(Skill.WOODCUTTING, Skill.MINING, Skill.FISHING, Skill.FARMING, Skill.HUNTER);

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private TileHeatmapConfig config;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private ItemManager itemManager;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private SpriteManager spriteManager;
	@Inject
	private net.runelite.client.game.SkillIconManager skillIconManager;
	@Inject
	private ConfigManager configManager;
	@Inject
	private OkHttpClient okHttpClient;
	@Inject
	private Gson gson;
	/** RuneLite's shared background thread; all saving, logging and backups run on it. */
	@Inject
	private ScheduledExecutorService io;
	@Inject
	private SceneHeatOverlay sceneOverlay;
	@Inject
	private WorldMapHeatOverlay worldMapOverlay;
	@Inject
	private MinimapHeatOverlay minimapOverlay;
	@Inject
	private TileInfoOverlay infoOverlay;

	/** Data of the account that is (or was last) logged in. */
	@Getter
	private volatile DataStore store;
	/** The tile the player was on at the last game tick. */
	@Getter
	private volatile WorldPoint currentTile;
	@Getter
	private volatile String backupStatus = "No backup yet this session";
	/** The plugin's data folder (.runelite/plugin-data/tile-heatmap), or null when it couldn't be opened. */
	@Getter
	private volatile Filepath dataRoot;

	private volatile EventLog eventLog;
	private volatile RouteLog routeLog;
	private volatile LootValuer valuer = new LootValuer("");
	private ScheduledFuture<?> housekeepingTask;
	private MapTileCache tileCache;
	private MapWindow mapWindow;
	private NavigationButton navButton;
	private HeatmapPanel panel;

	private final int[] lastXp = new int[Skill.values().length];
	private WorldPoint lastTile;
	/** Whether the player was on a ship at the last tick. */
	private boolean lastSailing;
	/** The store the running session was started in. */
	private DataStore sessionStore;
	/** XP earned during the current uninterrupted stay on a tile. */
	private WorldPoint visitTile;
	private long visitXp;
	/** NPC index -> tick of my last hit on it. */
	private final Map<Integer, Integer> tagged = new HashMap<>();
	/** NPC index -> tick its kill was counted, so the loot event doesn't count it twice. */
	private final Map<Integer, Integer> counted = new HashMap<>();
	/** Inventory contents (item id -> quantity) as last seen; null until first seen after login. */
	private Map<Integer, Integer> inventory;
	/** Matches gathering XP, inventory gains and chat messages; belongs to {@link #matcherStore}. */
	private GatherMatcher gatherMatcher;
	private DataStore matcherStore;
	/** Works out how each teleport happened from the clicks before it. */
	private final TeleportTracker teleportTracker = new TeleportTracker();
	private final ShortcutWatcher shortcutWatcher = new ShortcutWatcher();
	private final CombatMemory combat = new CombatMemory();
	/** The account type (ironman varbit) seen this login, -1 before it has been read. */
	private int accountTypeSeen = -1;
	private int ticksLoggedIn;
	private int lastDeathTick = Integer.MIN_VALUE / 2;
	private WorldPoint lastDeathTile;
	/** RuneLite's agility shortcuts by obstacle object id. */
	private static final Map<Integer, List<AgilityShortcut>> SHORTCUTS = new HashMap<>();

	static
	{
		for (AgilityShortcut s : AgilityShortcut.values())
		{
			for (int id : s.getObstacleIds())
			{
				SHORTCUTS.computeIfAbsent(id, k -> new ArrayList<>()).add(s);
			}
		}
	}
	/** Unrecognised gathering chat lines waiting to be written to the profile's diagnostics file. */
	private final ConcurrentLinkedQueue<String> unmatchedLines = new ConcurrentLinkedQueue<>();
	private volatile Filepath unmatchedFile;
	private Set<String> unmatchedWritten;
	private Filepath unmatchedWrittenFile;
	private volatile WorldPoint inspectedTile;
	private volatile long inspectedUntil;
	private volatile long lastSave;
	private volatile long lastBackup;

	@Provides
	TileHeatmapConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(TileHeatmapConfig.class);
	}

	// ---------------------------------------------------------------- lifecycle

	@Override
	protected void startUp()
	{
		Arrays.fill(lastXp, -1);
		resetTransient();
		valuer = new LootValuer(config.customItemValues());
		lastSave = lastBackup = System.currentTimeMillis();

		try
		{
			dataRoot = getPluginDirectory();
			dataRoot.createDirectories();
		}
		catch (IOException e)
		{
			dataRoot = null;
			log.warn("Unable to open the Gielinor Atlas data folder; nothing will be recorded", e);
		}
		housekeepingTask = io.scheduleWithFixedDelay(this::housekeeping, 5, 5, TimeUnit.SECONDS);

		overlayManager.add(sceneOverlay);
		overlayManager.add(worldMapOverlay);
		overlayManager.add(minimapOverlay);
		overlayManager.add(infoOverlay);

		panel = new HeatmapPanel(this);
		navButton = NavigationButton.builder()
			.tooltip("Gielinor Atlas")
			.icon(icon())
			.priority(8)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
		tileCache = new MapTileCache(this::getDataRoot, okHttpClient, io, config::downloadMapTiles);

		// plugin enabled while already logged in: take the current XP as the baseline
		clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				for (Skill skill : Skill.values())
				{
					lastXp[skill.ordinal()] = client.getSkillExperience(skill);
				}
			}
		});
	}

	private void resetTransient()
	{
		lastTile = null;
		currentTile = null;
		visitTile = null;
		visitXp = 0;
		tagged.clear();
		counted.clear();
		inventory = null;
		if (gatherMatcher != null)
		{
			gatherMatcher.clear();
		}
		teleportTracker.clear();
		shortcutWatcher.cancel();
		combat.clear();
		accountTypeSeen = -1;
		ticksLoggedIn = 0;
		lastDeathTile = null;
	}

	/** Client thread. The gathering matcher for the open account, created on first use. */
	private GatherMatcher matcher(DataStore s)
	{
		if (s == null)
		{
			return null;
		}
		if (matcherStore != s)
		{
			matcherStore = s;
			gatherMatcher = new GatherMatcher(this::resolveGatherItem, s.learnedGather(), s::learnGather);
			unmatchedFile = s.getDir().joinSegment("unmatched-gathering.txt");
		}
		return gatherMatcher;
	}

	/** Finds the tradeable item a gathering message names ("shrimps" -> Raw shrimps). */
	private int resolveGatherItem(GatherMatcher.Kind kind, String noun)
	{
		List<String> wanted = GatherMatcher.candidates(kind, noun);
		int best = -1;
		int bestRank = Integer.MAX_VALUE;
		for (var price : itemManager.search(noun))
		{
			for (int i = 0; i < wanted.size() && i < bestRank; i++)
			{
				if (wanted.get(i).equalsIgnoreCase(price.getName()))
				{
					best = price.getId();
					bestRank = i;
				}
			}
		}
		return best;
	}

	/** IO thread. Appends new unrecognised gathering lines; each distinct line is written once. */
	private void flushUnmatched()
	{
		Filepath file = unmatchedFile;
		if (file == null || unmatchedLines.isEmpty())
		{
			return;
		}
		try
		{
			if (unmatchedWritten == null || !file.equals(unmatchedWrittenFile))
			{
				unmatchedWritten = new HashSet<>();
				unmatchedWrittenFile = file;
				if (file.exists())
				{
					unmatchedWritten.addAll(Arrays.asList(Fs.read(file).split("\\R")));
				}
			}
			StringBuilder sb = new StringBuilder();
			if (!file.exists())
			{
				sb.append("# Chat lines seen with gathering XP that Gielinor Atlas could not turn into an item.").append(System.lineSeparator())
					.append("# Numbers are replaced by #. Each line is written once.").append(System.lineSeparator());
			}
			String line;
			while ((line = unmatchedLines.poll()) != null)
			{
				if (unmatchedWritten.size() < 2000 && unmatchedWritten.add(line))
				{
					sb.append(line).append(System.lineSeparator());
				}
			}
			if (sb.length() > 0)
			{
				file.getParent().createDirectories();
				Fs.append(file, sb.toString());
			}
		}
		catch (IOException e)
		{
			log.debug("Unable to write {}", file, e);
		}
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(sceneOverlay);
		overlayManager.remove(worldMapOverlay);
		overlayManager.remove(minimapOverlay);
		overlayManager.remove(infoOverlay);
		clientToolbar.removeNavigation(navButton);
		final MapWindow window = mapWindow;
		mapWindow = null;
		if (window != null)
		{
			SwingUtilities.invokeLater(window::dispose);
		}
		if (panel != null)
		{
			panel.stop();
			panel = null;
		}
		closeSession();
		if (housekeepingTask != null)
		{
			housekeepingTask.cancel(false);
			housekeepingTask = null;
		}
		try
		{
			io.submit(this::flushAll).get(15, TimeUnit.SECONDS);
		}
		catch (Exception e)
		{
			log.warn("Final save did not complete", e);
		}
		store = null;
		eventLog = null;
		routeLog = null;
		currentTile = null;
		inspectedTile = null;
	}

	@Subscribe
	public void onClientShutdown(ClientShutdown event)
	{
		closeSession();
		Future<?> f = io.submit(this::flushAll);
		event.waitFor(f);
	}

	/** Ends the current stay on a tile and the running session (logout, shutdown). */
	private void closeSession()
	{
		RouteLog r = routeLog;
		if (r != null)
		{
			r.leave();
		}
		if (sessionStore != null)
		{
			sessionStore.endSession();
			sessionStore = null;
		}
	}

	private void flushLogs()
	{
		flushUnmatched();
		EventLog l = eventLog;
		if (l != null)
		{
			l.flush();
		}
		RouteLog r = routeLog;
		if (r != null)
		{
			r.flush();
		}
	}

	private void flushAll()
	{
		flushLogs();
		DataStore s = store;
		if (s != null)
		{
			s.save();
		}
	}

	/** Runs every few seconds on the IO thread. */
	private void housekeeping()
	{
		try
		{
			flushLogs();
			DataStore s = store;
			if (s == null)
			{
				return;
			}
			long now = System.currentTimeMillis();
			if (now - lastSave >= config.autosaveSeconds() * 1000L)
			{
				s.save();
				lastSave = now;
			}
			if (now - lastBackup >= config.backupMinutes() * 60_000L)
			{
				lastBackup = now;
				runBackup(false);
			}
		}
		catch (Throwable t)
		{
			log.warn("Gielinor Atlas housekeeping failed", t);
		}
	}

	/** IO thread. Saves, then zips the profile if anything changed since the last backup. */
	private void runBackup(boolean force)
	{
		DataStore s = store;
		Filepath root = dataRoot;
		if (s == null || root == null)
		{
			return;
		}
		flushAll();
		if (!s.takeChangedSinceBackup() && !force)
		{
			return;
		}
		String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
		try
		{
			Filepath out = BackupManager.backup(s, root, config.maxBackups());
			backupStatus = "Last backup " + time;
			log.debug("Gielinor Atlas backup written to {}", out);
		}
		catch (Exception e)
		{
			s.markChanged();
			backupStatus = "Backup FAILED " + time;
			log.warn("Gielinor Atlas backup failed", e);
		}
	}

	void backupNow()
	{
		io.execute(() ->
		{
			lastBackup = System.currentTimeMillis();
			runBackup(true);
		});
	}

	void saveNow()
	{
		io.execute(() ->
		{
			flushAll();
			lastSave = System.currentTimeMillis();
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!TileHeatmapConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		switch (event.getKey())
		{
			case "downloadMapTiles":
				SwingUtilities.invokeLater(() ->
				{
					if (mapWindow != null)
					{
						mapWindow.configChanged();
					}
				});
				break;
			case "customItemValues":
				valuer = new LootValuer(config.customItemValues());
				break;
			default:
				break;
		}
	}

	private static void saveClosed(DataStore old, EventLog oldLog, RouteLog oldRoute)
	{
		if (oldLog != null)
		{
			oldLog.flush();
		}
		if (oldRoute != null)
		{
			oldRoute.flush();
		}
		if (old != null)
		{
			old.save();
		}
	}

	// ------------------------------------------------------------------ profile

	/** Client thread. Opens the data of the logged in account if it isn't open already. */
	private DataStore ensureStore()
	{
		long hash = client.getAccountHash();
		Filepath root = dataRoot;
		if (hash == -1 || root == null)
		{
			return null;
		}
		RuneScapeProfileType type = RuneScapeProfileType.getCurrent(client);
		String id = Long.toHexString(hash) + (type == RuneScapeProfileType.STANDARD ? "" : "-" + type.name().toLowerCase());
		DataStore current = store;
		if (current != null && current.getProfileId().equals(id))
		{
			return current;
		}

		// different account (or first login): save the old one and switch
		closeSession();
		final DataStore old = current;
		final EventLog oldLog = eventLog;
		final RouteLog oldRoute = routeLog;
		io.execute(() -> saveClosed(old, oldLog, oldRoute));
		try
		{
			DataStore opened = new DataStore(root, id, gson);
			opened.setProfileInfo(null, type.name());
			io.execute(opened::loadAll);
			long notableMin = config.notableLootValue();
			io.execute(() ->
			{
				// drops from before the notable list existed, read once from the event logs
				if (!opened.notableBackfilled())
				{
					try
					{
						opened.backfillNotable(RangeAggregator.notableDrops(opened.getDir(), notableMin, opened.itemHa()));
					}
					catch (IOException e)
					{
						log.warn("Unable to read old drops from the event logs", e);
					}
				}
				// and deaths from before the deaths list existed
				if (!opened.lifeBackfilled())
				{
					try
					{
						opened.backfillLife(RangeAggregator.lifeEvents(opened.getDir()));
					}
					catch (IOException e)
					{
						log.warn("Unable to read old deaths from the event logs", e);
					}
				}
			});
			eventLog = new EventLog(opened.getDir());
			routeLog = new RouteLog(opened.getDir());
			store = opened;
			lastTile = null;
			return opened;
		}
		catch (Exception e)
		{
			log.warn("Unable to open Gielinor Atlas data in {}", root, e);
			return null;
		}
	}

	// ---------------------------------------------------------------- positions

	/** The ship the player is standing on, or null when on land. */
	private WorldEntity currentShip()
	{
		Player p = client.getLocalPlayer();
		WorldView wv = p == null ? null : p.getWorldView();
		if (wv == null || wv.isTopLevel())
		{
			return null;
		}
		return client.getTopLevelWorldView().worldEntities().byIndex(wv.getId());
	}

	/**
	 * One tick at sea: the ship's tile (and every tile it crossed since the last tick, as a straight
	 * line) goes into the sailing heatmap, for your own ships or other ships.
	 */
	private void sail(DataStore s, RouteLog route, WorldEntity ship, WorldPoint prev, WorldPoint cur, boolean boarded)
	{
		boolean own = ship.getOwnerType() == WorldEntity.OWNER_TYPE_SELF_PLAYER;
		int type = ship.getConfig() == null ? -1 : ship.getConfig().getId();
		char kind = own ? 'o' : 's';
		boolean moved = prev == null || !prev.equals(cur) || boarded;
		if (moved)
		{
			if (route != null)
			{
				route.leave();
			}
			int dist = prev == null ? 0 : Math.max(Math.abs(cur.getX() - prev.getX()), Math.abs(cur.getY() - prev.getY()));
			if (!boarded && prev != null && prev.getPlane() == cur.getPlane() && dist > 1 && dist < TELEPORT_MIN_TILES)
			{
				// ships can move several tiles a tick: the tiles in between were sailed over too
				for (int i = 1; i < dist; i++)
				{
					int x = prev.getX() + (int) Math.round((cur.getX() - prev.getX()) * i / (double) dist);
					int y = prev.getY() + (int) Math.round((cur.getY() - prev.getY()) * i / (double) dist);
					s.addSail(x, y, cur.getPlane(), own, type, 0, true);
					if (route != null)
					{
						route.passThrough(x, y, cur.getPlane(), kind);
					}
				}
			}
			if (route != null)
			{
				route.arrive(cur.getX(), cur.getY(), cur.getPlane(), kind);
			}
			visitTile = cur;
			visitXp = 0;
		}
		s.addSail(cur.getX(), cur.getY(), cur.getPlane(), own, type, 1, moved);
		if (route != null)
		{
			route.tick(cur.getX(), cur.getY(), cur.getPlane());
		}
	}

	private WorldPoint playerTile()
	{
		Player p = client.getLocalPlayer();
		if (p == null)
		{
			return null;
		}
		LocalPoint lp = p.getLocalLocation();
		WorldView wv = p.getWorldView();
		if (wv != null && !wv.isTopLevel())
		{
			// on a boat: use the boat's position in the main world
			WorldEntity boat = client.getTopLevelWorldView().worldEntities().byIndex(wv.getId());
			if (boat == null)
			{
				return null;
			}
			lp = boat.getLocalLocation();
		}
		return lp == null ? null : WorldPoint.fromLocalInstance(client, lp);
	}

	private WorldPoint npcTile(NPC npc)
	{
		WorldView wv = npc.getWorldView();
		LocalPoint lp = npc.getLocalLocation();
		if (lp == null || (wv != null && !wv.isTopLevel()))
		{
			return null;
		}
		return WorldPoint.fromLocalInstance(client, lp);
	}

	/** The tile a kill or its loot is recorded on, depending on the setting. */
	private WorldPoint eventTile(NPC npc)
	{
		WorldPoint tile = null;
		if (npc != null && config.attribution() == TileHeatmapConfig.Attribution.NPC_TILE)
		{
			tile = npcTile(npc);
		}
		if (tile == null)
		{
			tile = playerTile();
		}
		return tile == null ? lastTile : tile;
	}

	private WorldPoint myTile()
	{
		WorldPoint tile = playerTile();
		return tile == null ? lastTile : tile;
	}

	// ----------------------------------------------------------------- tracking

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING)
		{
			// XP is re-sent after login / hop; the first value per skill becomes the new baseline
			Arrays.fill(lastXp, -1);
			RouteLog r = routeLog;
			if (r != null)
			{
				r.leave();
			}
			if (state == GameState.LOGIN_SCREEN)
			{
				closeSession();
			}
			resetTransient();
			saveNow();
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		DataStore s = ensureStore();
		if (s == null)
		{
			return;
		}
		WorldPoint cur = playerTile();
		if (cur == null)
		{
			return;
		}
		currentTile = cur;

		if (sessionStore != s)
		{
			if (sessionStore != null)
			{
				sessionStore.endSession();
			}
			s.beginSession(config.sessionGap() * 60_000L);
			sessionStore = s;
		}
		s.sessionTick();

		RouteLog route = routeLog;
		if (route != null && !config.routeLog())
		{
			route.leave();
			route = null;
		}

		WorldPoint prev = lastTile;
		WorldEntity ship = currentShip();
		boolean sailing = ship != null && config.trackSailing();
		boolean modeChanged = sailing != lastSailing;
		lastSailing = sailing;
		if (sailing)
		{
			sail(s, route, ship, prev, cur, modeChanged);
			lastTile = cur;
			afterTick(s, cur);
			return;
		}
		if (modeChanged && route != null)
		{
			route.leave();
		}
		if (prev != null && !prev.equals(cur))
		{
			int dx = cur.getX() - prev.getX();
			int dy = cur.getY() - prev.getY();
			int dist = Math.max(Math.abs(dx), Math.abs(dy));
			boolean teleport = dist >= TELEPORT_MIN_TILES;
			if (route != null)
			{
				route.leave();
			}
			if (dist == 2 && prev.getPlane() == cur.getPlane() && config.countRunThrough())
			{
				// ran two tiles this tick: also count the tile in between
				int mx = prev.getX() + Integer.signum(dx);
				int my = prev.getY() + Integer.signum(dy);
				s.addStep(mx, my, cur.getPlane());
				if (route != null)
				{
					route.passThrough(mx, my, cur.getPlane());
				}
			}
			s.addStep(cur.getX(), cur.getY(), cur.getPlane());
			if (teleport && config.trackTeleports())
			{
				TeleportTracker.Method how = teleportTracker.resolve(client.getTickCount());
				s.addTeleport(prev.getX(), prev.getY(), prev.getPlane(), cur.getX(), cur.getY(), cur.getPlane(), how);
				int howId = how.itemId > 0 ? how.itemId : how.spriteId;
				String source = how.kind.name() + ":" + how.label();
				logEvent("TP_OUT", prev, howId, cur.getX() + " " + cur.getY() + " " + cur.getPlane(), 1, 0, source);
				logEvent("TP_IN", cur, howId, prev.getX() + " " + prev.getY() + " " + prev.getPlane(), 1, 0, source);
			}
			if (route != null)
			{
				route.arrive(cur.getX(), cur.getY(), cur.getPlane(), teleport ? 't' : 'w');
			}
			visitTile = cur;
			visitXp = 0;
		}
		if (prev != null && config.trackTeleports() && shortcutWatcher.waiting())
		{
			int far = Math.max(Math.abs(cur.getX() - prev.getX()), Math.abs(cur.getY() - prev.getY()));
			if (far >= TELEPORT_MIN_TILES)
			{
				shortcutWatcher.cancel(); // a long jump through the shortcut: already counted with the teleports
			}
			else
			{
				ShortcutWatcher.Crossing c = shortcutWatcher.tick(client.getTickCount(), prev.getX(), prev.getY(), prev.getPlane(),
					cur.getX(), cur.getY(), cur.getPlane(), agilityMove());
				if (c != null)
				{
					recordShortcut(s, c);
				}
			}
		}
		s.addTicks(cur.getX(), cur.getY(), cur.getPlane(), 1);
		if (route != null)
		{
			route.tick(cur.getX(), cur.getY(), cur.getPlane());
		}
		lastTile = cur;
		afterTick(s, cur);
	}

	/** The end of every game tick, on foot or at sea. */
	private void afterTick(DataStore s, WorldPoint cur)
	{
		checkHardcore(s, cur);
		if (s.displayName() == null)
		{
			Player p = client.getLocalPlayer();
			if (p != null && p.getName() != null)
			{
				s.setProfileInfo(p.getName(), null);
			}
		}

		int tick = client.getTickCount();
		processGains(s, cur, tick);
		if (tick % 100 == 0)
		{
			tagged.values().removeIf(t -> tick - t > TAG_EXPIRY_TICKS);
			counted.values().removeIf(t -> tick - t > TAG_EXPIRY_TICKS);
		}
	}

	@Subscribe
	public void onStatChanged(StatChanged event)
	{
		int idx = event.getSkill().ordinal();
		int xp = event.getXp();
		int prev = lastXp[idx];
		lastXp[idx] = xp;
		if (prev < 0 || xp <= prev)
		{
			return;
		}
		DataStore s = store;
		if (GATHERING.contains(event.getSkill()) && s != null)
		{
			matcher(s).gatherXp(client.getTickCount());
		}
		WorldPoint tile = myTile();
		if (s == null || tile == null || !config.trackXp())
		{
			return;
		}
		int delta = xp - prev;
		String skill = event.getSkill().getName();
		s.addXp(tile.getX(), tile.getY(), tile.getPlane(), skill, delta);
		if (tile.equals(visitTile))
		{
			visitXp += delta;
		}
		else
		{
			visitTile = tile;
			visitXp = delta;
		}
		s.noteVisitXp(tile.getX(), tile.getY(), tile.getPlane(), visitXp);
		logEvent("XP", tile, idx, skill, delta, 0, null);
	}

	// ------------------------------------------------------------------- combat

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		Actor actor = event.getActor();
		Hitsplat hit = event.getHitsplat();
		if (actor instanceof NPC && hit.isMine())
		{
			tagged.put(((NPC) actor).getIndex(), client.getTickCount());
		}
		if (actor instanceof Player && actor != client.getLocalPlayer() && hit.isMine())
		{
			combat.hitPlayer(client.getTickCount(), Text.removeTags(actor.getName()));
		}
		if (actor == client.getLocalPlayer())
		{
			noteAttackers();
		}

		int amount = hit.getAmount();
		DataStore s = store;
		if (s == null || amount <= 0 || !config.trackDamage() || hit.getHitsplatType() == HitsplatID.HEAL)
		{
			return;
		}
		WorldPoint tile = myTile();
		if (tile == null)
		{
			return;
		}
		if (actor == client.getLocalPlayer())
		{
			s.addDamage(tile.getX(), tile.getY(), tile.getPlane(), 0, amount);
			if (config.logDamage())
			{
				logEvent("DMG_TAKEN", tile, 0, null, amount, 0, null);
			}
		}
		else if (hit.isMine())
		{
			s.addDamage(tile.getX(), tile.getY(), tile.getPlane(), amount, 0);
			if (config.logDamage())
			{
				String target = actor.getName() == null ? null : Text.removeTags(actor.getName());
				int id = actor instanceof NPC ? ((NPC) actor).getId() : 0;
				logEvent("DMG_DEALT", tile, id, target, amount, 0, null);
			}
		}
	}

	private DataStore.LifeEvent lifeEvent(String type, WorldPoint tile, String name, int level)
	{
		DataStore.LifeEvent e = new DataStore.LifeEvent();
		e.time = Clock.now();
		e.x = tile == null ? -1 : tile.getX();
		e.y = tile == null ? -1 : tile.getY();
		e.p = tile == null ? 0 : tile.getPlane();
		e.type = type;
		e.name = name;
		e.level = level;
		e.world = client.getWorld();
		return e;
	}

	/**
	 * Notices the account losing its hardcore (or group hardcore) status: the game's account type
	 * going from hardcore to plain ironman. Seen at login, it happened while the plugin wasn't running.
	 */
	private void checkHardcore(DataStore s, WorldPoint cur)
	{
		if (++ticksLoggedIn < 3)
		{
			return; // the account type arrives just after login
		}
		int type = client.getVarbitValue(VarbitID.IRONMAN);
		if (type == accountTypeSeen)
		{
			return;
		}
		String what = type == 4 ? "Group hardcore" : "Hardcore";
		if (accountTypeSeen == -1)
		{
			if (DataStore.hardcoreLost(s.accountType(), type) && s.hardcoreLoss() == null)
			{
				// when and where aren't known
				s.addLifeEvent(lifeEvent(DataStore.HARDCORE_LOST, null, what, 0));
			}
		}
		else if (DataStore.hardcoreLost(accountTypeSeen, type) && s.hardcoreLoss() == null)
		{
			// it goes with the death that just happened
			WorldPoint where = lastDeathTile != null && client.getTickCount() - lastDeathTick <= 100 ? lastDeathTile : cur;
			s.addLifeEvent(lifeEvent(DataStore.HARDCORE_LOST, where, what, 0));
			logEvent("HC_LOST", where, type, what, 1, 0, null);
		}
		accountTypeSeen = type;
		s.setAccountType(type);
	}

	/** You were hit: remember who is attacking you (players first), so a death can say who did it. */
	private void noteAttackers()
	{
		Player me = client.getLocalPlayer();
		if (me == null || client.getTopLevelWorldView() == null)
		{
			return;
		}
		int tick = client.getTickCount();
		for (Player p : client.getTopLevelWorldView().players())
		{
			if (p != null && p != me && p.getInteracting() == me)
			{
				combat.attackedByPlayer(tick, Text.removeTags(p.getName()), p.getCombatLevel());
				return;
			}
		}
		for (NPC n : client.getTopLevelWorldView().npcs())
		{
			if (n != null && n.getInteracting() == me)
			{
				combat.attackedByNpc(tick, Text.removeTags(n.getName()), n.getCombatLevel());
				return;
			}
		}
	}

	/** A player turning to attack you counts even before their first hit lands. */
	@Subscribe
	public void onInteractingChanged(InteractingChanged event)
	{
		if (event.getSource() instanceof Player && event.getSource() != client.getLocalPlayer() && event.getTarget() == client.getLocalPlayer())
		{
			Player p = (Player) event.getSource();
			combat.attackedByPlayer(client.getTickCount(), Text.removeTags(p.getName()), p.getCombatLevel());
		}
	}

	@Subscribe
	public void onActorDeath(ActorDeath event)
	{
		Actor actor = event.getActor();
		if (actor == client.getLocalPlayer())
		{
			DataStore s = store;
			WorldPoint tile = myTile();
			if (s != null && tile != null)
			{
				int tick = client.getTickCount();
				CombatMemory.Killer killer = combat.killer(tick);
				s.addDeath(tile.getX(), tile.getY(), tile.getPlane());
				teleportTracker.death(tick);
				shortcutWatcher.cancel();
				lastDeathTick = tick;
				lastDeathTile = tile;
				String type = killer != null && killer.player ? DataStore.PK_DEATH : DataStore.DEATH;
				s.addLifeEvent(lifeEvent(type, tile, killer == null ? null : killer.name, killer == null ? 0 : killer.level));
				logEvent("DEATH", tile, killer == null ? 0 : killer.level, killer == null ? null : killer.name, 1, 0,
					killer == null ? null : killer.player ? "PLAYER" : "NPC");
			}
			return;
		}
		if (actor instanceof Player)
		{
			// another player died: yours if you were fighting them
			DataStore s = store;
			String name = Text.removeTags(actor.getName());
			if (s != null && combat.killedPlayer(client.getTickCount(), name))
			{
				LocalPoint lp = actor.getLocalLocation();
				WorldPoint tile = lp == null ? myTile() : WorldPoint.fromLocalInstance(client, lp);
				if (tile != null)
				{
					int level = ((Player) actor).getCombatLevel();
					s.addLifeEvent(lifeEvent(DataStore.PK_KILL, tile, name, level));
					logEvent("PK_KILL", tile, level, name, 1, 0, null);
				}
			}
			return;
		}
		if (!(actor instanceof NPC))
		{
			return;
		}
		NPC npc = (NPC) actor;
		if (tagged.remove(npc.getIndex()) != null)
		{
			recordKill(npc);
		}
	}

	private void recordKill(NPC npc)
	{
		DataStore s = store;
		if (s == null || !config.trackKills() || counted.containsKey(npc.getIndex()))
		{
			return;
		}
		WorldPoint tile = eventTile(npc);
		if (tile == null)
		{
			return;
		}
		counted.put(npc.getIndex(), client.getTickCount());
		String name = npc.getName() == null ? "Unknown" : Text.removeTags(npc.getName());
		s.addKill(tile.getX(), tile.getY(), tile.getPlane(), npc.getId(), name, npc.getCombatLevel());
		logEvent("KILL", tile, npc.getId(), name, 1, 0, null);
	}

	// --------------------------------------------------------------------- loot

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		NPC npc = event.getNpc();
		// covers monsters whose death was not seen as a normal death animation
		recordKill(npc);
		String source = npc.getName() == null ? "Unknown" : Text.removeTags(npc.getName());
		recordLoot(event.getItems(), source, npc.getCombatLevel(), "NPC", eventTile(npc));
	}

	@Subscribe
	public void onPlayerLootReceived(PlayerLootReceived event)
	{
		Player player = event.getPlayer();
		String source = player == null || player.getName() == null ? "Player" : player.getName();
		recordLoot(event.getItems(), source, player == null ? 0 : player.getCombatLevel(), "PLAYER", eventTile(null));
	}

	/** Chests, pickpockets, clue caskets etc. Posted by the Loot Tracker plugin when it is enabled. */
	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		if (event.getType() == LootRecordType.NPC || event.getType() == LootRecordType.PLAYER)
		{
			return; // already handled above
		}
		recordLoot(event.getItems(), event.getName(), event.getCombatLevel(), String.valueOf(event.getType()), eventTile(null));
	}

	private long valueOf(int itemId, String name)
	{
		Long custom = valuer.custom(itemId, name);
		return custom != null ? custom : itemManager.getItemPrice(itemId);
	}

	/**
	 * High alchemy value of one item, from the game's own item data (no network). Coins and
	 * platinum tokens are worth their face value.
	 */
	private static int haValue(int itemId, ItemComposition comp)
	{
		if (itemId == ItemID.COINS)
		{
			return 1;
		}
		if (itemId == ItemID.PLATINUM)
		{
			return 1000;
		}
		return Math.max(0, comp.getHaPrice());
	}

	private void recordLoot(Collection<ItemStack> items, String source, int level, String type, WorldPoint tile)
	{
		DataStore s = store;
		if (s == null || tile == null || items == null || !config.trackLoot())
		{
			return;
		}
		Map<Integer, long[]> perItem = new HashMap<>();
		for (ItemStack stack : items)
		{
			int id = itemManager.canonicalize(stack.getId());
			long qty = stack.getQuantity();
			ItemComposition comp = itemManager.getItemComposition(id);
			String name = comp.getMembersName();
			if (config.onlyCustomLoot() && valuer.custom(id, name) == null)
			{
				continue;
			}
			long total = valueOf(id, name) * qty;
			int haEach = haValue(id, comp);
			s.addLoot(tile.getX(), tile.getY(), tile.getPlane(), id, name, qty, total, haEach);
			long[] sum = perItem.computeIfAbsent(id, k -> new long[3]);
			sum[0] += qty;
			sum[1] += total;
			sum[2] += (long) haEach * qty;
			logEvent("LOOT", tile, id, name, qty, total, source);
			long haTotal = (long) haEach * qty;
			if (Math.max(total, haTotal) >= config.notableLootValue())
			{
				DataStore.NotableDrop d = new DataStore.NotableDrop();
				d.time = Clock.now();
				d.x = tile.getX();
				d.y = tile.getY();
				d.p = tile.getPlane();
				d.itemId = id;
				d.item = name;
				d.qty = qty;
				d.value = total;
				d.ha = haTotal;
				d.source = source;
				s.addNotableDrop(d);
			}
		}
		if (source != null && (!perItem.isEmpty() || !config.onlyCustomLoot()))
		{
			s.addSourceLoot(source, Math.max(0, level), type, perItem);
		}
	}

	// ---------------------------------------------------------------- gathering

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.INV)
		{
			return;
		}
		Map<Integer, Integer> now = new HashMap<>();
		for (Item item : event.getItemContainer().getItems())
		{
			if (item.getId() > 0 && item.getQuantity() > 0)
			{
				now.merge(item.getId(), item.getQuantity(), Integer::sum);
			}
		}
		Map<Integer, Integer> before = inventory;
		inventory = now;
		GatherMatcher m = matcher(store);
		if (before == null || m == null || !config.trackGathering())
		{
			return;
		}
		int tick = client.getTickCount();
		for (Map.Entry<Integer, Integer> e : now.entrySet())
		{
			int gain = e.getValue() - before.getOrDefault(e.getKey(), 0);
			if (gain > 0)
			{
				m.inventoryGain(tick, itemManager.canonicalize(e.getKey()), gain);
			}
		}
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		ChatMessageType type = event.getType();
		if (OWN_CHAT.contains(type))
		{
			countMessage(event);
			return;
		}
		if (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM && type != ChatMessageType.MESBOX)
		{
			return;
		}
		GatherMatcher m = matcher(store);
		if (m != null && config.trackGathering())
		{
			m.message(client.getTickCount(), Text.removeTags(event.getMessage()));
		}
	}

	/** Chat channels whose messages can be your own. */
	private static final Set<ChatMessageType> OWN_CHAT = EnumSet.of(ChatMessageType.PUBLICCHAT, ChatMessageType.MODCHAT,
		ChatMessageType.PRIVATECHATOUT, ChatMessageType.FRIENDSCHAT, ChatMessageType.CLAN_CHAT, ChatMessageType.CLAN_GUEST_CHAT,
		ChatMessageType.CLAN_GIM_CHAT);

	/** Counts a message you sent on the tile you're on. Only the count is kept, never the text. */
	private void countMessage(ChatMessage event)
	{
		DataStore s = store;
		Player me = client.getLocalPlayer();
		if (s == null || me == null || me.getName() == null || !config.trackMessages())
		{
			return;
		}
		boolean mine = event.getType() == ChatMessageType.PRIVATECHATOUT
			|| Text.standardize(Text.removeTags(event.getName() == null ? "" : event.getName())).equals(Text.standardize(me.getName()));
		WorldPoint tile = myTile();
		if (!mine || tile == null)
		{
			return;
		}
		s.addMessage(tile.getX(), tile.getY(), tile.getPlane());
		logEvent("MSG", tile, 0, event.getType().name(), 1, 0, null);
	}

	/**
	 * Records what was gathered: inventory gains that came with gathering XP, plus items named in
	 * gathering messages that never reached the inventory (fish barrel, log basket, gem bag, ...).
	 */
	private void processGains(DataStore s, WorldPoint tile, int tick)
	{
		GatherMatcher m = matcher(s);
		if (m == null)
		{
			return;
		}
		for (GatherMatcher.Gain gain : m.process(tick))
		{
			int id = gain.itemId;
			String name = itemManager.getItemComposition(id).getMembersName();
			long total = valueOf(id, name) * gain.qty;
			s.addGathered(tile.getX(), tile.getY(), tile.getPlane(), id, name, gain.qty, total);
			logEvent("GATHER", tile, id, name, gain.qty, total, gain.storage ? "storage" : null);
		}
		if (config.logUnmatchedGathering())
		{
			unmatchedLines.addAll(m.takeUnmatched());
		}
		else
		{
			m.takeUnmatched();
		}
	}

	private void logEvent(String type, WorldPoint tile, int id, String name, long amount, long value, String source)
	{
		EventLog l = eventLog;
		DataStore s = store;
		if (l != null && s != null && config.eventLog())
		{
			l.add(type, client.getTickCount(), client.getWorld(), s.sessionId(), tile.getX(), tile.getY(), tile.getPlane(), id, name, amount, value, source);
		}
	}

	// ----------------------------------------------------------- tile inspector

	// ---------------------------------------------------------------- teleports

	/** Words that mark a click in an interface as travel (fairy rings, spirit trees, portals, boats, ...). */
	private static final java.util.regex.Pattern TRAVEL_WORDS = java.util.regex.Pattern.compile(
		"(?i).*\\b(teleport|travel|confirm|fly|board|sail|destination|portal|go to|journey)\\b.*");

	/** Remembers what was clicked, so a teleport that follows can say how it happened. */
	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		int tick = client.getTickCount();
		Widget w = event.getWidget();
		int group = w == null ? -1 : WidgetUtil.componentToInterface(w.getId());
		String option = event.getMenuOption();
		String target = event.getMenuTarget();
		shortcutWatcher.otherClick();
		if (shortcutClicked(event, tick, target))
		{
			return;
		}
		if (group == InterfaceID.CHATMENU)
		{
			teleportTracker.dialogChosen(tick, w.getText());
			return;
		}
		int itemId = event.getItemId() > 0 ? event.getItemId() : (w != null ? w.getItemId() : -1);
		boolean itemTab = group == InterfaceID.WORNITEMS || group == InterfaceID.EQUIPMENT || group == InterfaceID.EQUIPMENT_SIDE
			|| group == InterfaceID.INVENTORY;
		if (itemId <= 0 && itemTab)
		{
			// worn items (equipment tab) don't say which item was clicked: find it by name
			itemId = carriedItem(target);
		}
		if (itemId > 0 && group != InterfaceID.MAGIC_SPELLBOOK)
		{
			int id = itemManager.canonicalize(itemId);
			teleportTracker.itemClicked(tick, option, itemManager.getItemComposition(id).getMembersName(), id);
			return;
		}
		if (group == InterfaceID.MAGIC_SPELLBOOK)
		{
			teleportTracker.spellClicked(tick, option, target, w.getSpriteId());
			return;
		}
		if (group == InterfaceID.GROUPING)
		{
			teleportTracker.minigameClicked(tick, option, target, w.getSpriteId());
			return;
		}
		MenuAction action = event.getMenuAction();
		String type = action == null ? "" : action.name();
		if (type.startsWith("GAME_OBJECT_") || type.startsWith("NPC_"))
		{
			teleportTracker.worldClicked(tick, option, target, type.startsWith("NPC_"));
		}
		else if (w != null && (group == InterfaceID.FAIRYRINGS || TRAVEL_WORDS.matcher(option + " " + target).matches()))
		{
			teleportTracker.interfaceClicked(tick, option, target);
		}
	}

	/** A click on an agility shortcut: remember it, so its crossing (or a long jump through it) is counted. */
	private boolean shortcutClicked(MenuOptionClicked event, int tick, String target)
	{
		MenuAction action = event.getMenuAction();
		if (action == null || !action.name().startsWith("GAME_OBJECT_") || !config.trackTeleports())
		{
			return false;
		}
		List<AgilityShortcut> candidates = SHORTCUTS.get(event.getId());
		Player me = client.getLocalPlayer();
		if (candidates == null || me == null || me.getWorldView() == null)
		{
			return false;
		}
		WorldView wv = me.getWorldView();
		WorldPoint at = WorldPoint.fromLocalInstance(client, LocalPoint.fromScene(event.getParam0(), event.getParam1(), wv), wv.getPlane());
		// one object can be several shortcuts in different places: take the one closest to the click
		AgilityShortcut best = candidates.get(0);
		int bestD = Integer.MAX_VALUE;
		for (AgilityShortcut s : candidates)
		{
			WorldPoint p = s.getWorldLocation();
			int d = p == null || at == null ? Integer.MAX_VALUE - 1 : p.distanceTo2D(at);
			if (d < bestD)
			{
				bestD = d;
				best = s;
			}
		}
		String name = best.getDescription();
		if (name == null || name.equalsIgnoreCase("Shortcut"))
		{
			// the catch-all entry: use what the object is called instead
			String t = TeleportTracker.clean(target);
			name = t.isEmpty() ? "Shortcut" : t;
		}
		teleportTracker.shortcutClicked(tick, name);
		if (at != null)
		{
			shortcutWatcher.clicked(tick, name, at.getX(), at.getY(), at.getPlane());
		}
		return true;
	}

	/** True while the player plays an animation, or a pose other than standing, turning, walking or running. */
	private boolean agilityMove()
	{
		Player p = client.getLocalPlayer();
		if (p == null)
		{
			return false;
		}
		if (p.getAnimation() != -1)
		{
			return true;
		}
		int pose = p.getPoseAnimation();
		return pose != -1 && pose != p.getIdlePoseAnimation() && pose != p.getWalkAnimation() && pose != p.getRunAnimation()
			&& pose != p.getWalkRotate180() && pose != p.getWalkRotateLeft() && pose != p.getWalkRotateRight()
			&& pose != p.getIdleRotateLeft() && pose != p.getIdleRotateRight();
	}

	/** Records a finished shortcut crossing alongside the teleports. */
	private void recordShortcut(DataStore s, ShortcutWatcher.Crossing c)
	{
		teleportTracker.clearShortcut();
		TeleportTracker.Method how = new TeleportTracker.Method(TeleportTracker.Kind.SHORTCUT, c.name, null, -1, Transport.SHORTCUT.iconId);
		s.addTeleport(c.fx, c.fy, c.fp, c.tx, c.ty, c.tp, how);
		String source = how.kind.name() + ":" + how.label();
		WorldPoint from = new WorldPoint(c.fx, c.fy, c.fp);
		WorldPoint to = new WorldPoint(c.tx, c.ty, c.tp);
		logEvent("TP_OUT", from, how.spriteId, c.tx + " " + c.ty + " " + c.tp, 1, 0, source);
		logEvent("TP_IN", to, how.spriteId, c.fx + " " + c.fy + " " + c.fp, 1, 0, source);
	}

	/** The id of the worn or carried item whose name the menu target shows, or -1. Client thread. */
	private int carriedItem(String target)
	{
		String name = TeleportTracker.clean(target);
		if (name.isEmpty())
		{
			return -1;
		}
		for (int container : new int[]{InventoryID.WORN, InventoryID.INV})
		{
			net.runelite.api.ItemContainer c = client.getItemContainer(container);
			if (c == null)
			{
				continue;
			}
			for (Item item : c.getItems())
			{
				if (item.getId() > 0 && name.equalsIgnoreCase(itemManager.getItemComposition(item.getId()).getMembersName()))
				{
					return item.getId();
				}
			}
		}
		return -1;
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		if (!config.tileInspector() || event.getType() != MenuAction.WALK.getId() || !client.isKeyPressed(KeyCode.KC_SHIFT))
		{
			return;
		}
		WorldView wv = client.getTopLevelWorldView();
		Tile tile = wv == null ? null : wv.getSelectedSceneTile();
		if (tile == null)
		{
			return;
		}
		final WorldPoint wp = WorldPoint.fromLocalInstance(client, tile.getLocalLocation());
		client.getMenu().createMenuEntry(-1)
			.setOption("Tile stats")
			.setTarget("")
			.setType(MenuAction.RUNELITE)
			.onClick(e -> inspect(wp));
	}

	private void inspect(WorldPoint wp)
	{
		if (wp.equals(getInspectedTile()))
		{
			inspectedTile = null;
			return;
		}
		inspectedTile = wp;
		inspectedUntil = System.currentTimeMillis() + INSPECT_MS;
		DataStore s = store;
		TileData t = s == null ? null : s.peek(wp.getX(), wp.getY(), wp.getPlane());
		String where = "Tile " + wp.getX() + ", " + wp.getY() + ", " + wp.getPlane() + ": ";
		String msg = t == null
			? where + "nothing recorded."
			: where + Fmt.num(t.steps) + " steps, " + Fmt.duration(t.ticks) + ", " + Fmt.num(t.totalXp()) + " xp, "
			+ Fmt.num(t.totalKills()) + " kills, " + Fmt.num(t.lootValue + t.gatherValue) + " gp.";
		client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", msg, null);
	}

	/** @return the tile picked with "Tile stats", for a minute after picking it. */
	WorldPoint getInspectedTile()
	{
		WorldPoint wp = inspectedTile;
		return wp != null && System.currentTimeMillis() < inspectedUntil ? wp : null;
	}

	// --------------------------------------------------------------------- misc

	/** Your current position {x, y, plane} for the map window, or null when not logged in. */
	int[] myPosition()
	{
		WorldPoint t = currentTile;
		return t == null || client.getGameState() != GameState.LOGGED_IN ? null : new int[]{t.getX(), t.getY(), t.getPlane()};
	}

	/** Opens the map window (or brings it to the front). Any thread. */
	void openMapWindow()
	{
		SwingUtilities.invokeLater(() ->
		{
			if (mapWindow == null || !mapWindow.isDisplayable())
			{
				mapWindow = new MapWindow(this::getStore, this::flushLogs, io, gson, itemManager, spriteManager, configManager, config, tileCache, icon(),
					this::myPosition, skillIconManager);
			}
			mapWindow.setVisible(true);
			mapWindow.toFront();
		});
	}

	private static BufferedImage icon()
	{
		BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		for (int y = 0; y < 4; y++)
		{
			for (int x = 0; x < 4; x++)
			{
				double d = Math.hypot(x - 1.5, y - 1.5) / 2.2;
				g.setColor(new Color(HeatColors.argb(1 - Math.min(1, d), 255), true));
				g.fillRect(x * 4, y * 4, 3, 3);
			}
		}
		g.dispose();
		return img;
	}
}
