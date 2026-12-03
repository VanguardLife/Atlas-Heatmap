package com.tileheatmap;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Perspective;
import net.runelite.api.Player;
import net.runelite.api.Tile;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Colours the tiles around the player in the game world. Colours are scaled to the hottest
 * tile currently in range, so local differences stay visible.
 */
class SceneHeatOverlay extends Overlay
{
	private final Client client;
	private final TileHeatmapPlugin plugin;
	private final TileHeatmapConfig config;

	private final List<LocalPoint> points = new ArrayList<>();
	private final List<Double> values = new ArrayList<>();

	@Inject
	SceneHeatOverlay(Client client, TileHeatmapPlugin plugin, TileHeatmapConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ABOVE_SCENE);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		DataStore store = plugin.getStore();
		Player player = client.getLocalPlayer();
		if (!config.sceneOverlay() || store == null || player == null)
		{
			return null;
		}
		WorldView wv = client.getTopLevelWorldView();
		WorldView playerView = player.getWorldView();
		LocalPoint playerLocal = player.getLocalLocation();
		if (wv == null || playerLocal == null || (playerView != null && !playerView.isTopLevel()))
		{
			return null;
		}

		Tile[][][] tiles = wv.getScene().getTiles();
		int plane = wv.getPlane();
		if (plane < 0 || plane >= tiles.length)
		{
			return null;
		}
		Tile[][] level = tiles[plane];
		int radius = config.sceneRadius();
		int px = playerLocal.getSceneX();
		int py = playerLocal.getSceneY();
		Metric metric = config.metric();
		String skill = config.skill().getName();

		points.clear();
		values.clear();
		double max = 0;
		for (int sx = Math.max(0, px - radius); sx <= Math.min(level.length - 1, px + radius); sx++)
		{
			Tile[] column = level[sx];
			for (int sy = Math.max(0, py - radius); sy <= Math.min(column.length - 1, py + radius); sy++)
			{
				Tile tile = column[sy];
				if (tile == null)
				{
					continue;
				}
				LocalPoint lp = tile.getLocalLocation();
				WorldPoint wp = WorldPoint.fromLocalInstance(client, lp);
				TileData data = store.peek(wp.getX(), wp.getY(), wp.getPlane());
				if (data == null)
				{
					continue;
				}
				double v = data.value(metric, skill);
				if (v <= 0)
				{
					continue;
				}
				points.add(lp);
				values.add(v);
				max = Math.max(max, v);
			}
		}

		int alpha = Math.round(config.opacity() * 2.55f);
		for (int i = 0; i < points.size(); i++)
		{
			Polygon poly = Perspective.getCanvasTilePoly(client, points.get(i));
			if (poly != null)
			{
				graphics.setColor(new Color(HeatColors.argb(HeatColors.normalize(values.get(i), max), alpha), true));
				graphics.fillPolygon(poly);
			}
		}
		return null;
	}
}
