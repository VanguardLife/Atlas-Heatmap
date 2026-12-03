package com.tileheatmap;

import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/**
 * Small panel with the stats of the tile the player is standing on, or of the tile picked with
 * Shift + right-click "Tile stats".
 */
class TileInfoOverlay extends OverlayPanel
{
	private final TileHeatmapPlugin plugin;
	private final TileHeatmapConfig config;

	@Inject
	TileInfoOverlay(TileHeatmapPlugin plugin, TileHeatmapConfig config)
	{
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.TOP_LEFT);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		DataStore store = plugin.getStore();
		WorldPoint inspected = plugin.getInspectedTile();
		WorldPoint tile = inspected != null ? inspected : plugin.getCurrentTile();
		if (store == null || tile == null || (inspected == null && !config.infoPanel()))
		{
			return null;
		}
		TileData data = store.peek(tile.getX(), tile.getY(), tile.getPlane());

		panelComponent.getChildren().add(TitleComponent.builder()
			.text((inspected != null ? "Inspecting " : "Tile ") + tile.getX() + ", " + tile.getY() + ", " + tile.getPlane())
			.build());
		line("Steps", data == null ? "0" : Fmt.num(data.steps));
		line("Time", data == null ? "0s" : Fmt.duration(data.ticks));
		if (data != null)
		{
			long xp = data.totalXp();
			if (xp > 0)
			{
				line("XP", Fmt.num(xp));
				double rate = data.perHour(xp);
				if (rate > 0)
				{
					line("XP/hour", Fmt.num((long) rate));
				}
				line("Best drop", Fmt.num(data.maxDrop));
			}
			long kills = data.totalKills();
			if (kills > 0)
			{
				line("Kills", Fmt.num(kills));
			}
			if (data.lootValue > 0 || data.lootHa > 0)
			{
				line("Loot GE / alch", Fmt.num(data.lootValue) + " / " + Fmt.num(data.lootHa));
			}
			long gathered = data.totalGathered();
			if (gathered > 0)
			{
				line("Gathered", Fmt.num(gathered) + " (" + Fmt.num(data.gatherValue) + " gp)");
			}
			double gpRate = data.perHour(data.lootValue + data.gatherValue);
			if (gpRate > 0)
			{
				line("GP/hour", Fmt.num((long) gpRate));
			}
			if (data.dmgDealt > 0 || data.dmgTaken > 0)
			{
				line("Dmg dealt/taken", Fmt.num(data.dmgDealt) + " / " + Fmt.num(data.dmgTaken));
			}
			if (data.deaths > 0)
			{
				line("Deaths", Fmt.num(data.deaths));
			}
			if (data.tpIn + data.tpOut > 0)
			{
				line("Teleports in/out", data.tpIn + " / " + data.tpOut);
			}
		}
		return super.render(graphics);
	}

	private void line(String left, String right)
	{
		panelComponent.getChildren().add(LineComponent.builder().left(left).right(right).build());
	}
}
