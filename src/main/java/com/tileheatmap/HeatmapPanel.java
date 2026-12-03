package com.tileheatmap;

import java.awt.BorderLayout;
import java.awt.GridLayout;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/** Side panel: current session, account totals, where the data is, and manual save / backup. */
class HeatmapPanel extends PluginPanel
{
	private final TileHeatmapPlugin plugin;
	private final JLabel profile = new JLabel();
	private final JLabel tiles = new JLabel();
	private final JLabel steps = new JLabel();
	private final JLabel time = new JLabel();
	private final JLabel xp = new JLabel();
	private final JLabel kills = new JLabel();
	private final JLabel loot = new JLabel();
	private final JLabel gathered = new JLabel();
	private final JLabel combat = new JLabel();
	private final JLabel session = new JLabel();
	private final JLabel sessionXp = new JLabel();
	private final JLabel sessionGp = new JLabel();
	private final JLabel folder = new JLabel();
	private final JLabel backup = new JLabel();
	private final Timer timer;

	HeatmapPanel(TileHeatmapPlugin plugin)
	{
		this.plugin = plugin;
		setLayout(new BorderLayout(0, 10));
		setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

		JLabel title = new JLabel("Gielinor Atlas");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(ColorScheme.BRAND_ORANGE);
		add(title, BorderLayout.NORTH);

		JPanel stats = new JPanel(new GridLayout(0, 1, 0, 4));
		stats.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		stats.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		for (JLabel label : new JLabel[]{profile, session, sessionXp, sessionGp, tiles, steps, time, xp, kills, loot, gathered, combat, folder, backup})
		{
			label.setFont(FontManager.getRunescapeSmallFont());
			stats.add(label);
		}
		add(stats, BorderLayout.CENTER);

		JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 6));
		buttons.add(button("Open map window", plugin::openMapWindow));
		buttons.add(button("Save now", plugin::saveNow));
		buttons.add(button("Back up now", plugin::backupNow));
		add(buttons, BorderLayout.SOUTH);

		timer = new Timer(2000, e -> refresh());
		timer.setInitialDelay(0);
		timer.start();
	}

	void stop()
	{
		timer.stop();
	}

	private static JButton button(String text, Runnable action)
	{
		JButton b = new JButton(text);
		b.setFocusPainted(false);
		b.addActionListener(e -> action.run());
		return b;
	}


	private void refresh()
	{
		DataStore store = plugin.getStore();
		if (store == null)
		{
			profile.setText("Log in to start tracking");
			for (JLabel label : new JLabel[]{session, sessionXp, sessionGp, tiles, steps, time, xp, kills, loot, gathered, combat})
			{
				label.setText(" ");
			}
		}
		else
		{
			DataStore.Session s = store.currentSession();
			if (s == null)
			{
				session.setText("No session running");
				sessionXp.setText(" ");
				sessionGp.setText(" ");
			}
			else
			{
				double hours = Math.max(1, s.ticks) * 0.6 / 3600.0;
				long sxp = s.totalXp();
				long gp = s.lootValue + s.gatherValue;
				session.setText("Session #" + s.id + ": " + Fmt.duration(s.ticks));
				sessionXp.setText("  XP: " + Fmt.num(sxp) + " (" + Fmt.num((long) (sxp / hours)) + "/h)");
				sessionGp.setText("  GP: " + Fmt.num(gp) + " (" + Fmt.num((long) (gp / hours)) + "/h)");
			}
			gathered.setText("Gathered: " + Fmt.num(store.totalGathered.get()) + " (" + Fmt.num(store.totalGatherValue.get()) + " gp)");
			combat.setText("Deaths: " + Fmt.num(store.totalDeaths.get()) + "  Teleports: " + Fmt.num(store.totalTeleports.get()));
			String name = store.displayName();
			profile.setText("Account: " + (name == null ? store.getProfileId() : name)
				+ (store.isAllLoaded() ? "" : " (loading)"));
			tiles.setText("Tiles tracked: " + Fmt.num(store.totalTiles.get()));
			steps.setText("Steps: " + Fmt.num(store.totalSteps.get()));
			time.setText("Time: " + Fmt.duration(store.totalTicks.get()));
			xp.setText("XP: " + Fmt.num(store.totalXp.get()));
			kills.setText("Kills: " + Fmt.num(store.totalKills.get()));
			loot.setText("Loot: " + Fmt.num(store.totalLootValue.get()) + " GE / " + Fmt.num(store.totalLootHa.get()) + " alch");
		}
		folder.setText(plugin.getDataRoot() == null ? "Data folder could not be opened" : "Data: .runelite/plugin-data/tile-heatmap");
		backup.setText(plugin.getBackupStatus());
	}
}
