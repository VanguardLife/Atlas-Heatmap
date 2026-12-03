package com.tileheatmap;

import java.awt.AlphaComposite;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.worldmap.WorldMap;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;

/**
 * Draws the heatmap on the in-game world map, one pixel-exact square per game tile.
 * Each region is rendered to a 64x64 image once and only redrawn when its data changes.
 */
class WorldMapHeatOverlay extends Overlay
{
	private static final int REGION_SIZE = 64;

	private static class Heat
	{
		long version = Long.MIN_VALUE;
		int settings;
		final double[] values = new double[REGION_SIZE * REGION_SIZE];
		double max;

		BufferedImage image;
		long imageVersion = Long.MIN_VALUE;
		int imageSettings;
		double imageMax = -1;
	}

	private final Client client;
	private final TileHeatmapPlugin plugin;
	private final TileHeatmapConfig config;

	private final Map<Integer, Heat> cache = new HashMap<>();
	private DataStore cachedStore;
	private final int[] pixels = new int[REGION_SIZE * REGION_SIZE];

	@Inject
	WorldMapHeatOverlay(Client client, TileHeatmapPlugin plugin, TileHeatmapConfig config)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(Overlay.PRIORITY_LOW);
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.WORLDMAP);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		DataStore store = plugin.getStore();
		if (!config.worldMapOverlay() || store == null)
		{
			return null;
		}
		Widget mapWidget = client.getWidget(InterfaceID.Worldmap.MAP_CONTAINER);
		WorldMap worldMap = client.getWorldMap();
		if (mapWidget == null || mapWidget.isHidden() || worldMap == null)
		{
			return null;
		}
		Rectangle rect = mapWidget.getBounds();
		float ppt = worldMap.getWorldMapZoom(); // pixels per tile
		Point center = worldMap.getWorldMapPosition();
		if (rect == null || center == null || ppt <= 0)
		{
			return null;
		}

		if (store != cachedStore)
		{
			cache.clear();
			cachedStore = store;
		}

		// which planes to include: -1 = all
		int plane;
		switch (config.worldMapPlanes())
		{
			case GROUND:
				plane = 0;
				break;
			case CURRENT:
				plane = client.getTopLevelWorldView() == null ? 0 : client.getTopLevelWorldView().getPlane();
				break;
			default:
				plane = -1;
				break;
		}
		Metric metric = config.metric();
		String skill = config.skill().getName();
		int settings = (metric.ordinal() * 31 + skill.hashCode()) * 31 + plane;

		// refresh per-region values where needed and find the global maximum for the colour scale
		double globalMax = 0;
		for (RegionData region : store.regions())
		{
			Heat heat = cache.computeIfAbsent(region.id, k -> new Heat());
			if (heat.version != region.version || heat.settings != settings)
			{
				computeValues(region, heat, metric, skill, plane);
				heat.version = region.version;
				heat.settings = settings;
			}
			globalMax = Math.max(globalMax, heat.max);
		}
		if (globalMax <= 0)
		{
			return null;
		}

		// same tile -> pixel mapping the client uses for its own world map markers
		int widthInTiles = (int) Math.ceil(rect.getWidth() / ppt);
		int heightInTiles = (int) Math.ceil(rect.getHeight() / ppt);
		int xTileMin = center.getX() - widthInTiles / 2;
		int yTileMin = center.getY() - heightInTiles / 2;

		Shape oldClip = graphics.getClip();
		Composite oldComposite = graphics.getComposite();
		Object oldHint = graphics.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
		graphics.setClip(rect);
		graphics.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, config.opacity() / 100f));
		graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

		for (RegionData region : store.regions())
		{
			Heat heat = cache.get(region.id);
			if (heat == null || heat.max <= 0)
			{
				continue;
			}
			int baseX = region.baseX();
			int baseY = region.baseY();
			if (!worldMap.getWorldMapData().surfaceContainsPosition(baseX + REGION_SIZE / 2, baseY + REGION_SIZE / 2))
			{
				continue;
			}
			int left = rect.x + (int) ((baseX - xTileMin) * ppt);
			int right = rect.x + (int) ((baseX + REGION_SIZE - xTileMin) * ppt);
			int top = rect.y + rect.height - (int) ((baseY + REGION_SIZE - yTileMin) * ppt);
			int bottom = rect.y + rect.height - (int) ((baseY - yTileMin) * ppt);
			if (right < rect.x || left > rect.x + rect.width || bottom < rect.y || top > rect.y + rect.height)
			{
				continue;
			}
			if (heat.image == null || heat.imageVersion != heat.version || heat.imageSettings != settings || heat.imageMax != globalMax)
			{
				paint(heat, globalMax);
				heat.imageVersion = heat.version;
				heat.imageSettings = settings;
				heat.imageMax = globalMax;
			}
			graphics.drawImage(heat.image, left, top, right, bottom, 0, 0, REGION_SIZE, REGION_SIZE, null);
		}

		graphics.setClip(oldClip);
		graphics.setComposite(oldComposite);
		if (oldHint != null)
		{
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldHint);
		}
		return null;
	}

	private static void computeValues(RegionData region, Heat heat, Metric metric, String skill, int plane)
	{
		java.util.Arrays.fill(heat.values, 0);
		double max = 0;
		for (TileData t : region.tiles.values())
		{
			if (plane != -1 && t.p != plane)
			{
				continue;
			}
			double v = t.value(metric, skill);
			if (v <= 0)
			{
				continue;
			}
			// row 0 of the image is the northern edge of the region
			int i = (REGION_SIZE - 1 - (t.y & 63)) * REGION_SIZE + (t.x & 63);
			// rates and records don't add up across planes; keep the highest
			heat.values[i] = metric.peak ? Math.max(heat.values[i], v) : heat.values[i] + v;
			max = Math.max(max, heat.values[i]);
		}
		heat.max = max;
	}

	private void paint(Heat heat, double globalMax)
	{
		if (heat.image == null)
		{
			heat.image = new BufferedImage(REGION_SIZE, REGION_SIZE, BufferedImage.TYPE_INT_ARGB);
		}
		for (int i = 0; i < pixels.length; i++)
		{
			double v = heat.values[i];
			pixels[i] = v <= 0 ? 0 : HeatColors.argb(HeatColors.normalize(v, globalMax), 255);
		}
		heat.image.setRGB(0, 0, REGION_SIZE, REGION_SIZE, pixels, 0, REGION_SIZE);
	}
}
