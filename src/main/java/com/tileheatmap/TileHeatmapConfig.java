package com.tileheatmap;

import net.runelite.api.Skill;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(TileHeatmapConfig.GROUP)
public interface TileHeatmapConfig extends Config
{
	String GROUP = "tileheatmap";

	enum Attribution
	{
		PLAYER_TILE("Tile I'm standing on"),
		NPC_TILE("Tile the NPC is on");

		private final String label;

		Attribution(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	enum PlaneMode
	{
		ALL("All planes combined"),
		CURRENT("Plane I'm on"),
		GROUND("Ground floor only");

		private final String label;

		PlaneMode(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	// ------------------------------------------------------------------ tracking

	@ConfigSection(name = "Tracking", description = "What gets recorded", position = 0)
	String trackingSection = "tracking";

	@ConfigItem(keyName = "trackXp", name = "Track XP", description = "Record every XP drop against the tile you are standing on, per skill", position = 1, section = trackingSection)
	default boolean trackXp()
	{
		return true;
	}

	@ConfigItem(keyName = "trackKills", name = "Track kills", description = "Record which NPCs you kill and where", position = 2, section = trackingSection)
	default boolean trackKills()
	{
		return true;
	}

	@ConfigItem(keyName = "trackLoot", name = "Track loot", description = "Record loot items and their value per tile", position = 3, section = trackingSection)
	default boolean trackLoot()
	{
		return true;
	}

	@ConfigItem(keyName = "attribution", name = "Kill/loot tile", description = "Which tile a kill and its loot are recorded on", position = 4, section = trackingSection)
	default Attribution attribution()
	{
		return Attribution.PLAYER_TILE;
	}

	@ConfigItem(keyName = "countRunThrough", name = "Count tiles run through", description = "When running (2 tiles per tick) also count a step on the tile you passed over", position = 5, section = trackingSection)
	default boolean countRunThrough()
	{
		return true;
	}

	@ConfigItem(keyName = "eventLog", name = "Write event log", description = "Also append every XP drop, kill, loot item, hit, death and teleport to a daily CSV file (timestamp, tile, amount). Lets the data be split by day or session later.", position = 6, section = trackingSection)
	default boolean eventLog()
	{
		return true;
	}

	@ConfigItem(keyName = "routeLog", name = "Record route", description = "Record where you are every tick (one line per stay on a tile) in a daily CSV file, so routes can be replayed and steps/time split by day or session.", position = 7, section = trackingSection)
	default boolean routeLog()
	{
		return true;
	}

	@ConfigItem(keyName = "trackGathering", name = "Track gathering", description = "Record items you gather with Woodcutting, Mining, Fishing, Farming or Hunter, including ones that go straight into a fish barrel, log basket, gem bag, coal bag or herb sack", position = 8, section = trackingSection)
	default boolean trackGathering()
	{
		return true;
	}

	@ConfigItem(keyName = "logUnmatchedGathering", name = "Log unknown gathering", description = "When gathering XP arrives but no item can be worked out (for example a storage container with unfamiliar chat wording), write the chat lines to unmatched-gathering.txt in the account's data folder", position = 9, section = trackingSection)
	default boolean logUnmatchedGathering()
	{
		return true;
	}

	@ConfigItem(keyName = "trackDamage", name = "Track damage", description = "Record damage you deal and take per tile", position = 9, section = trackingSection)
	default boolean trackDamage()
	{
		return true;
	}

	@ConfigItem(keyName = "logDamage", name = "Log every hit", description = "Also write every single hit to the event log (the per-tile totals are kept either way). Roughly doubles the event log during combat.", position = 10, section = trackingSection)
	default boolean logDamage()
	{
		return true;
	}

	@ConfigItem(keyName = "trackTeleports", name = "Track teleports", description = "Record where you teleport from and to (any jump of 10+ tiles in one tick)", position = 11, section = trackingSection)
	default boolean trackTeleports()
	{
		return true;
	}

	@ConfigItem(keyName = "trackMessages", name = "Track messages sent", description = "Count the chat messages you send (public, private, friends, clan) on the tile you're on. Only the count is kept, never the text.", position = 13, section = trackingSection)
	default boolean trackMessages()
	{
		return true;
	}

	@ConfigItem(keyName = "trackSailing", name = "Track sailing", description = "Record the tiles your ship sails over in their own heatmap, separately for your own ships and other ships", position = 14, section = trackingSection)
	default boolean trackSailing()
	{
		return true;
	}

	@Range(min = 0, max = 240)
	@Units(Units.MINUTES)
	@ConfigItem(keyName = "sessionGap", name = "Session gap", description = "Logging back in within this time continues the previous session instead of starting a new one", position = 12, section = trackingSection)
	default int sessionGap()
	{
		return 10;
	}

	// ---------------------------------------------------------------------- loot

	@ConfigSection(name = "Loot values", description = "How loot is valued", position = 10)
	String lootSection = "loot";

	@ConfigItem(
		keyName = "customItemValues",
		name = "Custom item values",
		description = "One per line (or comma separated): item name or id = value. Overrides the GE price and gives untradeables a value."
			+ "<br>Example:<br>Ancient shard = 50k<br>Clue scroll (hard) = 150000<br>21034 = 1.2m",
		position = 11,
		section = lootSection
	)
	default String customItemValues()
	{
		return "";
	}

	@Units(" gp")
	@Range(min = 0, max = Integer.MAX_VALUE)
	@ConfigItem(keyName = "notableLootValue", name = "Notable drop value", description = "Drops worth at least this much (GE or high alch, for the whole stack) are kept with their time and place, shown as loot markers on the map and in the notable drops list", position = 13, section = lootSection)
	default int notableLootValue()
	{
		return 10_000;
	}

	@ConfigItem(keyName = "onlyCustomLoot", name = "Only track listed items", description = "Ignore any loot that is not in the custom item values list", position = 12, section = lootSection)
	default boolean onlyCustomLoot()
	{
		return false;
	}

	// ------------------------------------------------------------------- display

	@ConfigSection(name = "In-game display", description = "Heatmap overlays inside the client", position = 20)
	String displaySection = "display";

	@ConfigItem(keyName = "metric", name = "Heatmap shows", description = "Which value the in-game heatmaps are coloured by", position = 21, section = displaySection)
	default Metric metric()
	{
		return Metric.TIME;
	}

	@ConfigItem(keyName = "skill", name = "Skill", description = "Skill used when the heatmap shows 'XP (selected skill)'", position = 22, section = displaySection)
	default Skill skill()
	{
		return Skill.ATTACK;
	}

	@ConfigItem(keyName = "worldMapHeatmap", name = "World map heatmap", description = "Also draw the heatmap on the game's own world map. Off by default: the heatmap lives in the map window (side panel → Open map window) and the game's map stays untouched.", position = 23, section = displaySection)
	default boolean worldMapOverlay()
	{
		return false;
	}

	@ConfigItem(keyName = "worldMapPlanes", name = "World map planes", description = "Which planes are included on the world map heatmap", position = 24, section = displaySection)
	default PlaneMode worldMapPlanes()
	{
		return PlaneMode.ALL;
	}

	@ConfigItem(keyName = "sceneOverlay", name = "Ground heatmap", description = "Colour the tiles around you in the game world", position = 25, section = displaySection)
	default boolean sceneOverlay()
	{
		return false;
	}

	@Range(min = 3, max = 50)
	@ConfigItem(keyName = "sceneRadius", name = "Ground heatmap radius", description = "How many tiles around you are coloured", position = 26, section = displaySection)
	default int sceneRadius()
	{
		return 20;
	}

	@Range(min = 5, max = 100)
	@Units(Units.PERCENT)
	@ConfigItem(keyName = "opacity", name = "Opacity", description = "Opacity of the in-game heatmaps", position = 27, section = displaySection)
	default int opacity()
	{
		return 55;
	}

	@ConfigItem(keyName = "tilePanel", name = "Current tile panel", description = "Show a small in-game panel with the stats of the tile you are standing on (off by default: tile stats are in the map window)", position = 28, section = displaySection)
	default boolean infoPanel()
	{
		return false;
	}

	@ConfigItem(keyName = "minimapHeatmap", name = "Minimap heatmap", description = "Also draw the heatmap on the minimap (off by default, so the minimap stays untouched)", position = 29, section = displaySection)
	default boolean minimapOverlay()
	{
		return false;
	}

	@ConfigItem(keyName = "tileStatsMenu", name = "Shift right-click 'Tile stats'", description = "Add a 'Tile stats' option when you hold Shift and right-click the ground (off by default: click a tile in the map window instead)", position = 30, section = displaySection)
	default boolean tileInspector()
	{
		return false;
	}

	// ------------------------------------------------------------------- storage

	@ConfigSection(name = "Storage & backups", description = "How often data is saved and backed up (data is in .runelite/plugin-data/atlas-heatmap)", position = 30)
	String storageSection = "storage";

	@Range(min = 10, max = 3600)
	@Units(Units.SECONDS)
	@ConfigItem(keyName = "autosaveSeconds", name = "Autosave every", description = "How often changed regions are written to disk", position = 32, section = storageSection)
	default int autosaveSeconds()
	{
		return 60;
	}

	@Range(min = 1, max = 1440)
	@Units(Units.MINUTES)
	@ConfigItem(keyName = "backupMinutes", name = "Backup every", description = "How often a verified zip backup of all data is made (only when something changed)", position = 33, section = storageSection)
	default int backupMinutes()
	{
		return 30;
	}

	@Range(min = 0, max = 100000)
	@ConfigItem(keyName = "maxBackups", name = "Backups to keep", description = "Oldest backups beyond this number are deleted. 0 keeps everything.", position = 34, section = storageSection)
	default int maxBackups()
	{
		return 200;
	}

	// ---------------------------------------------------------------- map window

	@ConfigSection(name = "Map window", description = "The full map window (side panel → Open map window)", position = 40)
	String mapSection = "map";

	@ConfigItem(
		keyName = "downloadMapTiles",
		name = "Download map images",
		description = "Lets the map window download world map pictures from GitHub (raw.githubusercontent.com, the public mejrs/layers_osrs map project)."
			+ " Each picture is downloaded once and kept in the plugin's data folder, so the map works offline afterwards."
			+ " Off: the map window shows the heatmap without a map underneath, plus any pictures saved earlier.",
		warning = "This lets the plugin download world map pictures from GitHub (raw.githubusercontent.com). Your IP address is visible to GitHub; nothing about you or your account is sent. Allow it?",
		position = 41,
		section = mapSection
	)
	default boolean downloadMapTiles()
	{
		return false;
	}
}
