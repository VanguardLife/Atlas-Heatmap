package com.tileheatmap;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/**
 * Launches RuneLite with the Gielinor Atlas plugin loaded.
 */
public class TileHeatmapPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(TileHeatmapPlugin.class);
		RuneLite.main(args);
	}
}
