package com.tileheatmap;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import javax.swing.plaf.basic.BasicSliderUI;
import java.awt.RenderingHints;
import java.awt.Graphics;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Skill;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SkillIconManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.Filepath;

/**
 * The plugin's own map window: the heatmap on a full world map with periods, sessions, loot,
 * teleports, areas and route replay. Reads the live data in memory (all time) or the plugin's
 * logs (a period); never leaves the PC except for map pictures, when the user allows them.
 */
@Slf4j
class MapWindow extends JFrame
{
	private static final Color GREEN = new Color(91, 209, 122);
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm").withZone(ZoneId.systemDefault());
	private static final long DAY = 86_400_000L;
	private static final int ROUTE_ROWS = 400_000;
	private static final Metric[] METRICS = {
		Metric.TIME, Metric.STEPS, Metric.XP_TOTAL, Metric.XP_PER_HOUR, Metric.KILLS, Metric.LOOT_VALUE, Metric.LOOT_HA,
		Metric.GATHERED, Metric.GP_PER_HOUR, Metric.DAMAGE_DEALT, Metric.DAMAGE_TAKEN, Metric.DEATHS, Metric.TELEPORTS, Metric.MESSAGES,
		Metric.SAILING, Metric.SAILING_OWN, Metric.SAILING_OTHER, Metric.MOVEMENT,
		Metric.BEST_XP_DROP, Metric.BEST_VISIT_XP, Metric.BEST_SESSION_XP};

	/** The logged-in character's data, or null. */
	private final Supplier<DataStore> storeSupplier;
	/** The plugin's data folder, where every character's data is. */
	private final Supplier<Filepath> dataRoot;
	/** Your position {x, y, plane}, or null when not logged in. */
	private final Supplier<int[]> me;
	/** Which character's data to show. */
	private final JComboBox<Characters.Entry> characterBox = new JComboBox<>();
	private boolean fillingCharacters;
	/** The characters with data, most recently played first. */
	private List<Characters.Entry> characters = new ArrayList<>();
	/** The character picked in the list, or null to follow whoever is logged in. */
	private String pickedId;
	/** Another character's data, opened read-only for viewing. */
	private DataStore viewStore;
	/** The character whose data is being opened, or null. */
	private String opening;
	private final SkillIconManager skillIcons;
	/** True until the map has been centred once (on your position when known). */
	private boolean firstCentre = true;
	private List<DataStore.NotableDrop> notable = new ArrayList<>();
	private Map<String, DataStore.Ship> ships = new HashMap<>();
	/** Deaths, player kills and the loss of hardcore status, oldest first. */
	private List<DataStore.LifeEvent> life = new ArrayList<>();
	private final Runnable flushLogs;
	private final ScheduledExecutorService io;
	private final Gson gson;
	private final ItemManager itemManager;
	private final SpriteManager spriteManager;
	private final ConfigManager configManager;
	private final TileHeatmapConfig config;
	private final MapTileCache tileCache;

	private final MapModel model = new MapModel();
	private final MapCanvas canvas;
	private final Map<String, BufferedImage> icons = new ConcurrentHashMap<>();
	private final Set<String> iconRequested = ConcurrentHashMap.newKeySet();

	private DataStore loadedStore;
	private List<DataStore.Session> sessions = new ArrayList<>();
	private Map<String, DataStore.DropSource> drops = new HashMap<>();
	private List<DataStore.TpRoute> routes = new ArrayList<>();
	/** Teleports of the selected period (rebuilt from the event log), or null for all time. */
	private List<DataStore.TpRoute> periodRoutes;
	private final Set<TeleportTracker.Kind> kinds = EnumSet.allOf(TeleportTracker.Kind.class);
	private int loadToken;
	private int tick;

	// map tab
	private final JComboBox<Period> period = new JComboBox<>();
	private final JComboBox<Metric> metric = new JComboBox<>(METRICS);
	private final JComboBox<Option> filter = new JComboBox<>();
	private final JComboBox<String> plane = new JComboBox<>(new String[]{"All planes", "0 (ground)", "1", "2", "3"});
	private final JComboBox<String> scale = new JComboBox<>(new String[]{"Logarithmic colours", "Linear colours"});
	private final JComboBox<String> lootOrder = new JComboBox<>(new String[]{"GE value", "High alch value", "Best of GE / alch", "Alch beats GE by most", "Quantity"});
	private final JLabel totals = html();
	private final JLabel detail = html();
	private final DefaultListModel<String> topModel = new DefaultListModel<>();
	private final JList<String> topList = new JList<>(topModel);
	private final JLabel mapStatus = new JLabel();
	private final JButton mapButton = new JButton();
	private final JLabel hoverText = new JLabel(" ");
	private final JLabel legend = new JLabel(" ");

	// sessions tab
	private final JComboBox<String> sessionSort = new JComboBox<>(new String[]{"Newest", "Most XP", "Best XP/hour", "Most GP", "Longest"});
	private final DefaultListModel<String> sessionModel = new DefaultListModel<>();
	private final JList<String> sessionList = new JList<>(sessionModel);
	private final List<DataStore.Session> sessionRows = new ArrayList<>();

	// loot tab
	private final JComboBox<String> lootOrder2 = new JComboBox<>(new String[]{"GE value", "High alch value", "Best of GE / alch", "Alch beats GE by most", "Quantity"});
	private final DefaultTableModel allLootModel = table("Item", "Qty", "GE", "Alch");
	private final DefaultTableModel sourceModel = table("Monster / chest", "Kills", "GE", "Alch", "GE/kill");
	private final DefaultTableModel sourceItemsModel = table("Item", "Qty", "Rate", "GE", "Alch");
	private final DefaultTableModel notableModel = table("When", "Item", "Qty", "GE", "Alch", "From", "Where");
	private final List<DataStore.NotableDrop> notableRows = new ArrayList<>();
	private final DefaultTableModel destModel = table("Destination", "Uses", "Most used way");
	private final List<int[]> destPoints = new ArrayList<>();
	private final DefaultTableModel shipModel = table("Ship", "Tiles sailed", "Time", "Last used");
	private final JTable sourceTable = new JTable(sourceModel);
	private final JLabel allLootTotal = new JLabel(" ");
	private final List<String> sourceKeys = new ArrayList<>();

	// teleports tab
	private final DefaultTableModel methodModel = table("Kind", "Method", "Uses", "Places");
	private final JTable methodTable = new JTable(methodModel);
	private final List<String> methodLabels = new ArrayList<>();

	// areas tab
	private final JLabel areaStats = html();
	private final JTextField areaName = new JTextField();
	private final DefaultListModel<String> areaModel = new DefaultListModel<>();
	private final JList<String> areaList = new JList<>(areaModel);
	private final DefaultListModel<String> regionModel = new DefaultListModel<>();
	private final JList<String> regionList = new JList<>(regionModel);
	private final List<Integer> regionIds = new ArrayList<>();

	// replay
	private final JPanel replayBar = new JPanel(new BorderLayout(8, 0));
	private final JButton play = new JButton("Play");
	private final JComboBox<String> speed = new JComboBox<>(new String[]{"10x", "60x", "300x", "1200x"});
	private final JSlider scrub = new JSlider(0, 1000, 1000);
	private final JLabel replayTime = new JLabel(" ");
	private final TimelineMarks timelineMarks = new TimelineMarks();
	private final Timer replayTimer;
	private long lastFrame;
	private boolean scrubbing;

	private final Timer refreshTimer;

	/** A period choice: all time, today, last N days or one session. */
	private static final class Period
	{
		final String label;
		final int days;
		final DataStore.Session session;

		Period(String label, int days, DataStore.Session session)
		{
			this.label = label;
			this.days = days;
			this.session = session;
		}

		boolean allTime()
		{
			return days < 0 && session == null;
		}

		/** {from, to} in epoch ms. */
		long[] range()
		{
			long now = System.currentTimeMillis();
			if (session != null)
			{
				boolean live = now - session.end < 120_000;
				return new long[]{session.start, live ? now + DAY : session.end + 1000};
			}
			if (days == 0)
			{
				return new long[]{LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), now + DAY};
			}
			return new long[]{now - days * DAY, now + DAY};
		}

		boolean live()
		{
			return session == null || System.currentTimeMillis() - session.end < 120_000;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private static final class Option
	{
		final String value;
		final String label;

		Option(String value, String label)
		{
			this.value = value;
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	MapWindow(Supplier<DataStore> storeSupplier, Runnable flushLogs, ScheduledExecutorService io, Gson gson, ItemManager itemManager,
		SpriteManager spriteManager, ConfigManager configManager, TileHeatmapConfig config, MapTileCache tileCache, BufferedImage icon,
		Supplier<int[]> me, SkillIconManager skillIcons, Supplier<Filepath> dataRoot)
	{
		super("Atlas Heatmap");
		// your position only belongs on the map of the character you're logged in as
		this.me = () -> me != null && showingLive() ? me.get() : null;
		this.skillIcons = skillIcons;
		this.storeSupplier = storeSupplier;
		this.dataRoot = dataRoot;
		this.flushLogs = flushLogs;
		this.io = io;
		this.gson = gson;
		this.itemManager = itemManager;
		this.spriteManager = spriteManager;
		this.configManager = configManager;
		this.config = config;
		this.tileCache = tileCache;
		setIconImage(icon);
		setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

		canvas = new MapCanvas(model, tileCache, new MapCanvas.Icons()
		{
			@Override
			public BufferedImage item(int id)
			{
				return itemIcon(id);
			}

			@Override
			public BufferedImage sprite(int id)
			{
				return spriteIcon(id);
			}

			@Override
			public BufferedImage skill(String name)
			{
				return skillIcon(name);
			}
		}, this.me);
		canvas.onSelect = t -> renderDetail();
		canvas.onBox = b -> renderAreas();
		canvas.onHover = hoverText::setText;
		tileCache.setOnLoaded(() -> SwingUtilities.invokeLater(canvas::repaint));

		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("Map", scroll(buildMapTab()));
		tabs.addTab("Sessions", buildSessionsTab());
		tabs.addTab("Loot", buildLootTab());
		tabs.addTab("Teleports", buildTeleportsTab());
		tabs.addTab("Areas", scroll(buildAreasTab()));
		tabs.addTab("Sailing", buildSailingTab());
		tabs.setPreferredSize(new Dimension(360, 700));

		replayBar.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
		JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		left.add(play);
		left.add(speed);
		speed.setSelectedIndex(1);
		JCheckBox markDeaths = new JCheckBox("Mark deaths", true);
		markDeaths.setToolTipText("Show deaths, player kills and the loss of hardcore status on the timeline");
		markDeaths.addActionListener(e -> timelineMarks.setVisible(markDeaths.isSelected()));
		left.add(markDeaths);
		replayBar.add(left, BorderLayout.WEST);
		JPanel timeline = new JPanel(new BorderLayout());
		timeline.setOpaque(false);
		timeline.add(scrub, BorderLayout.CENTER);
		timeline.add(timelineMarks, BorderLayout.SOUTH);
		replayBar.add(timeline, BorderLayout.CENTER);
		replayBar.add(replayTime, BorderLayout.EAST);
		replayBar.setVisible(false);

		JPanel status = new JPanel(new BorderLayout());
		status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
		status.add(hoverText, BorderLayout.WEST);
		status.add(legend, BorderLayout.EAST);

		JPanel right = new JPanel(new BorderLayout());
		right.add(replayBar, BorderLayout.NORTH);
		right.add(canvas, BorderLayout.CENTER);
		right.add(status, BorderLayout.SOUTH);

		// which character's data is shown, above the tabs (it applies to all of them)
		JPanel who = new JPanel(new BorderLayout(8, 0));
		who.setBorder(BorderFactory.createEmptyBorder(6, 8, 4, 8));
		who.add(new JLabel("Character"), BorderLayout.WEST);
		who.add(characterBox, BorderLayout.CENTER);
		characterBox.setToolTipText("Whose data to show. Other characters are shown as last saved; "
			+ "your position only shows for the character you're logged in as.");
		characterBox.addActionListener(e -> characterPicked());
		JPanel side = new JPanel(new BorderLayout());
		side.add(who, BorderLayout.NORTH);
		side.add(tabs, BorderLayout.CENTER);

		JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, side, right);
		split.setDividerLocation(370);
		split.setResizeWeight(0);
		getContentPane().add(split);
		setSize(1300, 820);
		setLocationByPlatform(true);

		play.addActionListener(e -> togglePlay());
		scrub.addChangeListener(e ->
		{
			if (!scrubbing && scrub.getValueIsAdjusting())
			{
				canvas.seek(canvas.routeTotal * scrub.getValue() / 1000.0);
				updateReplayLabel();
			}
		});
		replayTimer = new Timer(33, e -> replayFrame());
		refreshTimer = new Timer(4000, e -> refresh());

		fillPeriods();
		updateMapButton();
		refreshCharacters();
		reloadAll(true);
		refreshTimer.start();
	}

	@Override
	public void dispose()
	{
		refreshTimer.stop();
		replayTimer.stop();
		tileCache.setOnLoaded(null);
		super.dispose();
	}

	// ------------------------------------------------------------------ helpers

	private static JLabel html()
	{
		JLabel l = new JLabel();
		l.setVerticalAlignment(JLabel.TOP);
		l.setAlignmentX(Component.LEFT_ALIGNMENT);
		return l;
	}

	private static DefaultTableModel table(String... columns)
	{
		return new DefaultTableModel(columns, 0)
		{
			@Override
			public boolean isCellEditable(int row, int column)
			{
				return false;
			}
		};
	}

	private static JScrollPane scroll(JComponent c)
	{
		JScrollPane s = new JScrollPane(c, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		s.getVerticalScrollBar().setUnitIncrement(16);
		s.setBorder(null);
		return s;
	}

	private static JPanel column()
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		return p;
	}

	private static JComponent row(String label, JComponent c)
	{
		JPanel p = new JPanel(new BorderLayout(8, 0));
		JLabel l = new JLabel(label);
		l.setPreferredSize(new Dimension(78, 24));
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		p.add(l, BorderLayout.WEST);
		p.add(c, BorderLayout.CENTER);
		p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
		return p;
	}

	private static JLabel heading(String text)
	{
		JLabel l = new JLabel(text.toUpperCase());
		l.setFont(l.getFont().deriveFont(Font.BOLD, 11f));
		l.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		l.setBorder(BorderFactory.createEmptyBorder(14, 0, 4, 0));
		l.setAlignmentX(Component.LEFT_ALIGNMENT);
		return l;
	}

	private static String esc(String s)
	{
		return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	static String format(Metric m, double v)
	{
		switch (m)
		{
			case TIME:
				return Fmt.duration((long) v);
			case LOOT_VALUE:
			case LOOT_HA:
				return Fmt.num((long) v) + " gp";
			case XP_PER_HOUR:
				return Fmt.num((long) v) + " xp/h";
			case GP_PER_HOUR:
				return Fmt.num((long) v) + " gp/h";
			case XP_TOTAL:
			case BEST_XP_DROP:
			case BEST_VISIT_XP:
			case BEST_SESSION_XP:
				return Fmt.num((long) v) + " xp";
			default:
				return Fmt.num((long) v);
		}
	}

	private String formatCurrent(double v)
	{
		// a single item's loot is a quantity, not gp
		if ((model.metric == Metric.LOOT_VALUE) && model.filter != null)
		{
			return Fmt.num((long) v);
		}
		return format(model.metric, v);
	}

	private static String table2(List<String[]> rows)
	{
		StringBuilder sb = new StringBuilder("<table cellpadding=1 cellspacing=0 width=300>");
		for (String[] r : rows)
		{
			if (r.length == 1)
			{
				sb.append("<tr><td colspan=2 style='color:#8a92a0;padding-top:6px'>").append(r[0]).append("</td></tr>");
			}
			else
			{
				sb.append("<tr><td>").append(r[0]).append("</td><td align=right>").append(r[1]).append("</td></tr>");
			}
		}
		return sb.append("</table>").toString();
	}

	// --------------------------------------------------------------- tab: map

	private JComponent buildMapTab()
	{
		JPanel p = column();
		p.add(row("Period", period));
		p.add(row("Show", metric));
		p.add(row("Filter", filter));
		p.add(row("Plane", plane));
		p.add(row("Colours", scale));
		JComboBox<String> mapStyle = new JComboBox<>(new String[]{"Navy (dark blue)", "Original colours", "Dimmed"});
		mapStyle.addActionListener(e ->
		{
			canvas.mapStyle = mapStyle.getSelectedIndex();
			canvas.repaint();
		});
		p.add(row("Map style", mapStyle));
		JComboBox<String> labelAmount = new JComboBox<>(MapCanvas.LABEL_AMOUNTS);
		labelAmount.setSelectedIndex(1);
		labelAmount.setToolTipText("Zoomed out, only regions and seas are named; towns and smaller places appear as you zoom in");
		labelAmount.addActionListener(e ->
		{
			canvas.labelAmount = labelAmount.getSelectedIndex();
			canvas.repaint();
		});
		p.add(row("Labels", labelAmount));
		p.add(row("Loot order", lootOrder));
		JSlider opacity = new JSlider(10, 100, 70);
		p.add(row("Opacity", opacity));
		JTextField go = new JTextField();
		go.setToolTipText("x, y then Enter");
		p.add(row("Go to", go));

		JPanel checks = new JPanel(new GridLayout(0, 2, 6, 2));
		checks.setAlignmentX(Component.LEFT_ALIGNMENT);
		checks.setMaximumSize(new Dimension(Integer.MAX_VALUE, 175));
		checks.add(check("World map", true, v -> canvas.showMap = v));
		checks.add(check("Region grid", false, v -> canvas.grid = v));
		checks.add(check("Saved areas", true, v -> canvas.showAreas = v));
		checks.add(check("Teleport lines", true, v -> canvas.showTeleports = v));
		checks.add(check("Teleport icons", true, v -> canvas.showTeleportIcons = v));
		checks.add(check("Place labels", true, v -> canvas.showLabels = v));
		checks.add(check("Activity icons", true, v -> canvas.showActivity = v));
		checks.add(check("Loot markers", true, v -> canvas.showLoot = v));
		checks.add(check("Deaths & PvP", true, v -> canvas.showLife = v));
		checks.add(check("Group teleport icons", true, v -> canvas.groupTeleports = v));
		checks.add(check("Spread out icons", true, v -> canvas.spreadIcons = v));
		checks.add(check("Route + replay", true, v ->
		{
			canvas.showRoute = v;
			replayBar.setVisible(v && !canvas.route.isEmpty());
		}));
		p.add(checks);

		JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 4));
		buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
		buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 120));
		JButton goMe = new JButton("Go to my position");
		goMe.addActionListener(e -> centreOnMe(true));
		buttons.add(goMe);
		buttons.add(mapButton);
		JButton save = new JButton("Save map as image");
		buttons.add(save);
		p.add(Box.createVerticalStrut(6));
		mapStatus.setAlignmentX(Component.LEFT_ALIGNMENT);
		mapStatus.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		p.add(mapStatus);
		p.add(Box.createVerticalStrut(4));
		p.add(buttons);

		p.add(heading("Totals"));
		p.add(totals);
		p.add(heading("Selected tile"));
		p.add(detail);
		p.add(heading("Hottest tiles"));
		topList.setAlignmentX(Component.LEFT_ALIGNMENT);
		topList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		p.add(topList);

		period.addActionListener(e ->
		{
			reloadAll(true);
			applyDrops();
		});
		metric.addActionListener(e ->
		{
			fillFilter();
			applySettings();
		});
		filter.addActionListener(e -> applySettings());
		plane.addActionListener(e -> applySettings());
		scale.addActionListener(e -> applySettings());
		lootOrder.addActionListener(e -> setLootOrder(lootOrder.getSelectedIndex()));
		opacity.addChangeListener(e ->
		{
			canvas.opacity = opacity.getValue() / 100f;
			canvas.repaint();
		});
		go.addActionListener(e ->
		{
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\D+(\\d+)").matcher(go.getText());
			if (m.find())
			{
				select(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
			}
		});
		topList.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				int i = topList.getSelectedIndex();
				if (i >= 0 && i < model.top.size())
				{
					double[] t = model.top.get(i);
					select((int) t[0], (int) t[1]);
				}
			}
		});
		mapButton.addActionListener(e -> mapButtonClicked());
		save.addActionListener(e -> saveImage());
		return p;
	}

	private JCheckBox check(String label, boolean on, java.util.function.Consumer<Boolean> set)
	{
		JCheckBox c = new JCheckBox(label, on);
		c.addActionListener(e ->
		{
			set.accept(c.isSelected());
			canvas.repaint();
		});
		return c;
	}

	private void select(int x, int y)
	{
		canvas.selected = new int[]{x, y};
		canvas.goTo(x, y, 12);
		renderDetail();
	}

	private void applySettings()
	{
		model.metric = (Metric) metric.getSelectedItem();
		Option f = (Option) filter.getSelectedItem();
		model.filter = f == null || f.value == null ? null : f.value;
		model.plane = plane.getSelectedIndex() - 1;
		model.logScale = scale.getSelectedIndex() == 0;
		model.recompute();
		renderAll();
	}

	private void fillFilter()
	{
		Metric m = (Metric) metric.getSelectedItem();
		Option keep = (Option) filter.getSelectedItem();
		List<Option> opts = new ArrayList<>();
		if (m == Metric.XP_TOTAL || m == Metric.XP_PER_HOUR)
		{
			opts.add(new Option(null, "All skills"));
			Set<String> skills = new TreeSet<>();
			for (MapModel.Region r : model.regions().values())
			{
				for (TileData t : r.tiles)
				{
					if (t.xp != null)
					{
						skills.addAll(t.xp.keySet());
					}
				}
			}
			if (skills.isEmpty())
			{
				for (Skill s : Skill.values())
				{
					skills.add(s.getName());
				}
			}
			skills.forEach(s -> opts.add(new Option(s, s)));
		}
		else if (m == Metric.KILLS)
		{
			opts.add(new Option(null, "All monsters"));
			Set<String> n = new TreeSet<>();
			model.names.npcs.values().forEach(v -> n.add(v.name));
			n.forEach(s -> opts.add(new Option(s, s)));
		}
		else if (m == Metric.LOOT_VALUE || m == Metric.GATHERED)
		{
			opts.add(new Option(null, m == Metric.LOOT_VALUE ? "Total value (gp)" : "All items (quantity)"));
			Set<Integer> ids = new java.util.HashSet<>();
			for (MapModel.Region r : model.regions().values())
			{
				for (TileData t : r.tiles)
				{
					Map<Integer, Long> items = m == Metric.LOOT_VALUE ? t.loot : t.gathered;
					if (items != null)
					{
						ids.addAll(items.keySet());
					}
				}
			}
			ids.stream().map(id -> new Option(String.valueOf(id), model.itemName(id) + (m == Metric.LOOT_VALUE ? " (quantity)" : "")))
				.sorted(Comparator.comparing(o -> o.label)).forEach(opts::add);
		}
		ActionListenerGuard.run(filter, () ->
		{
			filter.removeAllItems();
			opts.forEach(filter::addItem);
			filter.setEnabled(!opts.isEmpty());
			if (keep != null)
			{
				for (Option o : opts)
				{
					if (java.util.Objects.equals(o.value, keep.value))
					{
						filter.setSelectedItem(o);
					}
				}
			}
		});
	}

	private void fillPeriods()
	{
		Period keep = (Period) period.getSelectedItem();
		List<Period> list = new ArrayList<>();
		list.add(new Period("All time", -1, null));
		list.add(new Period("Today", 0, null));
		list.add(new Period("Last 7 days", 7, null));
		list.add(new Period("Last 30 days", 30, null));
		List<DataStore.Session> recent = new ArrayList<>(sessions);
		recent.sort((a, b) -> Long.compare(b.start, a.start));
		for (DataStore.Session s : recent.subList(0, Math.min(60, recent.size())))
		{
			list.add(new Period("Session #" + s.id + " · " + WHEN.format(Instant.ofEpochMilli(s.start)) + " · " + Fmt.duration(s.ticks), -1, s));
		}
		ActionListenerGuard.run(period, () ->
		{
			period.removeAllItems();
			list.forEach(period::addItem);
			period.setSelectedIndex(0);
			if (keep != null)
			{
				for (Period p : list)
				{
					if (p.label.equals(keep.label) || (p.session != null && keep.session != null && p.session.id == keep.session.id))
					{
						period.setSelectedItem(p);
					}
				}
			}
		});
	}

	private void updateMapButton()
	{
		if (config.downloadMapTiles())
		{
			mapButton.setText("Update map images");
			mapButton.setToolTipText("Deletes the saved map pictures; they download fresh as you look around (do this after a game update)");
			mapStatus.setText("<html>Map pictures: downloaded as you look around and kept for offline use.</html>");
		}
		else
		{
			mapButton.setText("Download map images");
			mapButton.setToolTipText("Allow downloading world map pictures from GitHub");
			mapStatus.setText("<html>Map pictures are off: only the heatmap (and any pictures saved earlier) is shown.</html>");
		}
	}

	private void mapButtonClicked()
	{
		if (!config.downloadMapTiles())
		{
			int ok = JOptionPane.showConfirmDialog(this,
				"<html>World map pictures are downloaded from GitHub (raw.githubusercontent.com,<br>"
					+ "the public mejrs/layers_osrs map project) the first time you view an area,<br>"
					+ "and kept in the plugin's data folder so the map works offline afterwards.<br><br>"
					+ "Your IP address is visible to GitHub; nothing about you or your account is sent.<br>"
					+ "You can turn this off again in the plugin settings (Map window → Download map images).</html>",
				"Download map images?", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
			if (ok == JOptionPane.OK_OPTION)
			{
				if (configManager != null)
				{
					configManager.setConfiguration(TileHeatmapConfig.GROUP, "downloadMapTiles", true);
				}
				tileCache.retry();
			}
		}
		else
		{
			int ok = JOptionPane.showConfirmDialog(this,
				"<html>Delete all saved map pictures?<br>They download again, fresh, as you look around the map.<br>"
					+ "Do this after a game update changed the map.</html>",
				"Update map images", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
			if (ok == JOptionPane.OK_OPTION)
			{
				tileCache.clear(null);
			}
		}
		updateMapButton();
		canvas.repaint();
	}

	/** Called by the plugin when the download setting changes. */
	void configChanged()
	{
		updateMapButton();
		tileCache.retry();
		canvas.repaint();
	}

	private void saveImage()
	{
		int w = Math.max(1, canvas.getWidth());
		int h = Math.max(1, canvas.getHeight());
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		canvas.paintMap(g, w, h);
		g.dispose();
		List<Filepath> chosen = new Filepath.Chooser()
			.setIsSave()
			.setDialogTitle("Save map as image")
			.addExtensionFilter("PNG image", "png")
			.setDefaultExtension("png")
			.setFileName("atlas-heatmap-" + LocalDate.now() + ".png")
			.showDialog(this);
		if (chosen == null || chosen.isEmpty())
		{
			return;
		}
		Filepath file = chosen.get(0);
		io.execute(() ->
		{
			try (OutputStream out = file.openOutputStream())
			{
				ImageIO.write(img, "png", out);
			}
			catch (IOException e)
			{
				log.warn("Unable to save map image", e);
			}
		});
	}

	private void renderAll()
	{
		renderTotals();
		renderDetail();
		renderTop();
		renderLoot();
		renderAreas();
		legend.setText(model.max > 0 ? model.metric + (model.filter != null ? " · " + filter.getSelectedItem() : "") + "   max " + formatCurrent(model.max) : " ");
		canvas.repaint();
	}

	private void renderTotals()
	{
		MapModel.Totals t = model.totals;
		double h = t.ticks * 0.6 / 3600;
		List<String[]> rows = new ArrayList<>();
		rows.add(new String[]{"Tiles tracked", Fmt.num(t.tiles)});
		rows.add(new String[]{"Steps", Fmt.num(t.steps)});
		rows.add(new String[]{"Time", Fmt.duration(t.ticks)});
		rows.add(new String[]{"XP", Fmt.num(t.xp) + (h > 0 ? " (" + Fmt.num((long) (t.xp / h)) + "/h)" : "")});
		rows.add(new String[]{"Kills", Fmt.num(t.kills)});
		rows.add(new String[]{"Loot", Fmt.num(t.loot) + " GE · " + Fmt.num(t.lootHa) + " alch"});
		rows.add(new String[]{"Gathered", Fmt.num(t.gathered) + " (" + Fmt.num(t.gatherValue) + " gp)"});
		rows.add(new String[]{"GP per hour", h > 0 ? Fmt.num((long) ((t.loot + t.gatherValue) / h)) : "-"});
		rows.add(new String[]{"Damage dealt / taken", Fmt.num(t.dealt) + " / " + Fmt.num(t.taken)});
		rows.add(new String[]{"Deaths", Fmt.num(t.deaths)});
		long pkDeaths = canvas.life.stream().filter(e -> DataStore.PK_DEATH.equals(e.type)).count();
		long pkKills = canvas.life.stream().filter(e -> DataStore.PK_KILL.equals(e.type)).count();
		if (pkDeaths > 0 || pkKills > 0)
		{
			rows.add(new String[]{"Killed by players", Fmt.num(pkDeaths)});
			rows.add(new String[]{"Players killed", Fmt.num(pkKills)});
		}
		for (DataStore.LifeEvent e : canvas.life)
		{
			if (DataStore.HARDCORE_LOST.equals(e.type))
			{
				rows.add(new String[]{e.name + " status lost", e.x < 0 ? "while not tracked"
					: DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(e.time)) + ", " + Places.describe(e.x, e.y)});
			}
		}
		rows.add(new String[]{"Teleports", Fmt.num(t.teleports)});
		rows.add(new String[]{"Messages sent", Fmt.num(t.messages)});
		rows.add(new String[]{"Tiles sailed", Fmt.num(t.sailed)});
		totals.setText("<html>" + table2(rows) + "</html>");
	}

	private void renderDetail()
	{
		int[] sel = canvas.selected;
		if (sel == null)
		{
			detail.setText("<html><span style='color:#8a92a0'>Click a tile on the map for its full breakdown.</span></html>");
			return;
		}
		List<TileData> ts = model.tilesAt(sel[0], sel[1]);
		StringBuilder sb = new StringBuilder("<html><b style='color:#ff981f'>" + sel[0] + ", " + sel[1] + "</b>");
		if (ts.isEmpty())
		{
			sb.append("<br><span style='color:#8a92a0'>Nothing recorded here.</span>");
		}
		for (TileData t : ts)
		{
			List<String[]> rows = new ArrayList<>();
			rows.add(new String[]{"Plane " + t.p});
			rows.add(new String[]{"Steps", Fmt.num(t.steps)});
			rows.add(new String[]{"Time", Fmt.duration(t.ticks)});
			if (t.xp != null && !t.xp.isEmpty())
			{
				double rate = t.perHour(t.totalXp());
				rows.add(new String[]{"XP gained · " + Fmt.num(t.totalXp()) + (rate > 0 ? " (" + Fmt.num((long) rate) + "/h)" : "")});
				t.xp.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
					.forEach(e -> rows.add(new String[]{esc(e.getKey()), Fmt.num(e.getValue())}));
				if (t.maxDrop > 0)
				{
					rows.add(new String[]{"Biggest drop", Fmt.num(t.maxDrop) + (t.maxDropSkill != null ? " " + esc(t.maxDropSkill) : "")});
				}
				if (t.bestVisit > 0)
				{
					rows.add(new String[]{"Most in one stay", Fmt.num(t.bestVisit)});
				}
				if (t.bestSession > 0)
				{
					rows.add(new String[]{"Most in one session", Fmt.num(t.bestSession)});
				}
			}
			if (t.kills != null && !t.kills.isEmpty())
			{
				rows.add(new String[]{"Kills · " + Fmt.num(t.totalKills())});
				t.kills.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).forEach(e ->
				{
					DataStore.NpcName n = model.names.npcs.get(e.getKey());
					rows.add(new String[]{esc(n == null ? "NPC " + e.getKey() : n.name + (n.level > 0 ? " (lvl " + n.level + ")" : "")), Fmt.num(e.getValue())});
				});
			}
			if (t.gathered != null && !t.gathered.isEmpty())
			{
				rows.add(new String[]{"Gathered · " + Fmt.num(t.gatherValue) + " gp"});
				t.gathered.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
					.forEach(e -> rows.add(new String[]{esc(model.itemName(e.getKey())), "× " + Fmt.num(e.getValue())}));
			}
			double gp = t.perHour(t.lootValue + t.gatherValue);
			if (gp > 0)
			{
				rows.add(new String[]{"GP per hour", Fmt.num((long) gp)});
			}
			if (t.dmgDealt > 0 || t.dmgTaken > 0)
			{
				rows.add(new String[]{"Damage dealt / taken", Fmt.num(t.dmgDealt) + " / " + Fmt.num(t.dmgTaken)});
			}
			if (t.deaths > 0)
			{
				rows.add(new String[]{"Deaths", Fmt.num(t.deaths)});
			}
			if (t.tpIn + t.tpOut > 0)
			{
				rows.add(new String[]{"Teleports in / out", t.tpIn + " / " + t.tpOut});
			}
			sb.append(table2(rows));
			if (t.loot != null && !t.loot.isEmpty())
			{
				List<TileData> one = new ArrayList<>();
				one.add(t);
				sb.append(lootHtml(sortLoot(model.loot(one)), "Loot · " + Fmt.num(t.lootValue) + " GE · " + Fmt.num(MapModel.haOf(t, model.names.itemHa)) + " alch", 20));
			}
		}
		detail.setText(sb.append("</html>").toString());
	}

	private String lootHtml(List<MapModel.LootLine> items, String title, int limit)
	{
		StringBuilder sb = new StringBuilder("<table cellpadding=1 cellspacing=0 width=300>");
		sb.append("<tr><td colspan=4 style='color:#8a92a0;padding-top:6px'>").append(esc(title)).append("</td></tr>");
		sb.append("<tr style='color:#8a92a0'><td>Item</td><td align=right>Qty</td><td align=right>GE</td><td align=right>Alch</td></tr>");
		int n = 0;
		for (MapModel.LootLine l : items)
		{
			if (n++ >= limit)
			{
				break;
			}
			boolean geWins = l.ge != null && l.ge > l.ha;
			boolean haWins = l.ha > (l.ge == null ? 0 : l.ge);
			sb.append("<tr><td>").append(esc(model.itemName(l.itemId))).append("</td><td align=right>").append(Fmt.num(l.qty))
				.append("</td><td align=right>").append(geWins ? "<b style='color:#5bd17a'>" : "").append(l.ge == null ? "–" : Fmt.num(l.ge)).append(geWins ? "</b>" : "")
				.append("</td><td align=right>").append(haWins ? "<b style='color:#5bd17a'>" : "").append(Fmt.num(l.ha)).append(haWins ? "</b>" : "")
				.append("</td></tr>");
		}
		return sb.append("</table>").toString();
	}

	private void renderTop()
	{
		topModel.clear();
		for (double[] t : model.top)
		{
			topModel.addElement("<html>" + (int) t[0] + ", " + (int) t[1] + " &nbsp; <span style='color:#8a92a0'>" + formatCurrent(t[2]) + "</span></html>");
		}
		if (model.top.isEmpty())
		{
			topModel.addElement("<html><span style='color:#8a92a0'>Nothing recorded for this selection.</span></html>");
		}
	}

	// ----------------------------------------------------------- tab: sessions

	private JComponent buildSessionsTab()
	{
		JPanel p = new JPanel(new BorderLayout(0, 6));
		p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		JPanel top = column();
		top.setBorder(null);
		top.add(row("Sort by", sessionSort));
		JLabel hint = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>Click a session to map only that session and replay its route.</span></html>");
		hint.setAlignmentX(Component.LEFT_ALIGNMENT);
		top.add(hint);
		p.add(top, BorderLayout.NORTH);
		sessionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		p.add(new JScrollPane(sessionList), BorderLayout.CENTER);
		sessionSort.addActionListener(e -> renderSessions());
		sessionList.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				int i = sessionList.getSelectedIndex();
				if (i < 0 || i >= sessionRows.size())
				{
					return;
				}
				DataStore.Session s = sessionRows.get(i);
				for (int k = 0; k < period.getItemCount(); k++)
				{
					Period pp = period.getItemAt(k);
					if (pp.session != null && pp.session.id == s.id)
					{
						period.setSelectedIndex(k);
						((JTabbedPane) p.getParent()).setSelectedIndex(0);
						return;
					}
				}
			}
		});
		return p;
	}

	/** "Hardcore status lost here" on the session it happened in. */
	private String hardcoreNote(DataStore.Session s)
	{
		for (DataStore.LifeEvent e : life)
		{
			if (DataStore.HARDCORE_LOST.equals(e.type) && e.x >= 0 && e.time >= s.start && e.time <= s.end + 60_000)
			{
				return "<br><span style='color:#ff5a4a'>" + esc(MapCanvas.lifeText(e)) + " at " + esc(Places.describe(e.x, e.y)) + "</span>";
			}
		}
		return "";
	}

	private void renderSessions()
	{
		int sort = sessionSort.getSelectedIndex();
		ToDoubleFunction<DataStore.Session> hours = s -> Math.max(s.ticks * 0.6 / 3600, 1 / 3600.0);
		ToDoubleFunction<DataStore.Session> key;
		switch (sort)
		{
			case 1:
				key = s -> s.totalXp();
				break;
			case 2:
				key = s -> s.ticks >= TileData.RATE_MIN_TICKS ? s.totalXp() / hours.applyAsDouble(s) : 0;
				break;
			case 3:
				key = s -> s.lootValue + s.gatherValue;
				break;
			case 4:
				key = s -> s.ticks;
				break;
			default:
				key = s -> s.start;
				break;
		}
		List<DataStore.Session> list = new ArrayList<>(sessions);
		final ToDoubleFunction<DataStore.Session> k = key;
		list.sort((a, b) -> Double.compare(k.applyAsDouble(b), k.applyAsDouble(a)));
		sessionModel.clear();
		sessionRows.clear();
		long now = System.currentTimeMillis();
		for (DataStore.Session s : list.subList(0, Math.min(300, list.size())))
		{
			double h = hours.applyAsDouble(s);
			long gp = s.lootValue + s.gatherValue;
			String best = s.xp == null ? "" : s.xp.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(3)
				.map(e -> esc(e.getKey()) + " " + Fmt.num(e.getValue())).reduce((a, b) -> a + ", " + b).orElse("");
			sessionModel.addElement("<html><div style='padding:4px 0'><b>#" + s.id + " · " + WHEN.format(Instant.ofEpochMilli(s.start)) + " · " + Fmt.duration(s.ticks) + "</b>"
				+ (now - s.end < 120_000 ? " <span style='color:#ff981f'>live</span>" : "")
				+ "<br><span style='color:#8a92a0'>" + Fmt.num(s.totalXp()) + " xp (" + Fmt.num((long) (s.totalXp() / h)) + "/h) · " + Fmt.num(gp) + " gp (" + Fmt.num((long) (gp / h)) + "/h)"
				+ "<br>" + Fmt.num(s.kills) + " kills · loot " + Fmt.num(s.lootValue) + " GE / " + Fmt.num(s.lootHa) + " alch · " + Fmt.num(s.deaths) + " deaths · " + Fmt.num(s.teleports) + " teleports · " + Fmt.num(s.messages) + " messages" + (s.sailTiles > 0 ? " · " + Fmt.num(s.sailTiles) + " tiles sailed" : "")
				+ (s.playerKills > 0 ? " · " + Fmt.num(s.playerKills) + " players killed" : "")
				+ (best.isEmpty() ? "" : "<br>" + best) + "</span>" + hardcoreNote(s) + "</div></html>");
			sessionRows.add(s);
		}
		if (list.isEmpty())
		{
			sessionModel.addElement("<html><span style='color:#8a92a0'>No sessions recorded yet.</span></html>");
		}
	}

	// --------------------------------------------------------------- tab: loot

	private JComponent buildLootTab()
	{
		JPanel p = new JPanel(new BorderLayout(0, 6));
		p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		JPanel top = column();
		top.setBorder(null);
		top.add(row("Sort by", lootOrder2));
		JLabel hint = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>GE = the price when the item dropped (or your custom value). Alch = high alchemy value. "
			+ "The higher of the two is <span style='color:#5bd17a'>green</span>.</span></html>");
		hint.setAlignmentX(Component.LEFT_ALIGNMENT);
		top.add(hint);
		p.add(top, BorderLayout.NORTH);

		JTable all = new JTable(allLootModel);
		JTable items = new JTable(sourceItemsModel);
		for (JTable t : new JTable[]{all, sourceTable, items})
		{
			t.setFillsViewportHeight(true);
			t.setRowHeight(20);
			t.getTableHeader().setReorderingAllowed(false);
			t.setDefaultRenderer(Object.class, new LootRenderer());
		}
		all.getColumnModel().getColumn(0).setPreferredWidth(150);
		sourceTable.getColumnModel().getColumn(0).setPreferredWidth(140);
		items.getColumnModel().getColumn(0).setPreferredWidth(140);
		sourceTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		sourceTable.getSelectionModel().addListSelectionListener(e ->
		{
			if (!e.getValueIsAdjusting())
			{
				renderSourceItems();
			}
		});

		JPanel allPanel = new JPanel(new BorderLayout());
		allPanel.add(heading("All loot in this period"), BorderLayout.NORTH);
		allPanel.add(new JScrollPane(all), BorderLayout.CENTER);
		allPanel.add(allLootTotal, BorderLayout.SOUTH);
		JPanel srcPanel = new JPanel(new BorderLayout());
		srcPanel.add(heading("By monster / chest (all time)"), BorderLayout.NORTH);
		JSplitPane srcSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(sourceTable), new JScrollPane(items));
		srcSplit.setResizeWeight(0.5);
		srcPanel.add(srcSplit, BorderLayout.CENTER);
		JTable notableTable = new JTable(notableModel);
		notableTable.setFillsViewportHeight(true);
		notableTable.setRowHeight(20);
		notableTable.getTableHeader().setReorderingAllowed(false);
		notableTable.setDefaultRenderer(Object.class, new LootRenderer());
		notableTable.getColumnModel().getColumn(0).setPreferredWidth(95);
		notableTable.getColumnModel().getColumn(1).setPreferredWidth(120);
		notableTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		notableTable.getSelectionModel().addListSelectionListener(e ->
		{
			int row = notableTable.getSelectedRow();
			if (!e.getValueIsAdjusting() && row >= 0 && row < notableRows.size())
			{
				DataStore.NotableDrop d = notableRows.get(row);
				select(d.x, d.y);
			}
		});
		JPanel notablePanel = new JPanel(new BorderLayout());
		JLabel nh = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>Drops worth at least the <i>Notable drop value</i> setting, with when and where. "
			+ "They show as loot markers on the map. Click one to go there.</span></html>");
		nh.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
		notablePanel.add(nh, BorderLayout.NORTH);
		notablePanel.add(new JScrollPane(notableTable), BorderLayout.CENTER);

		JTabbedPane sub = new JTabbedPane();
		sub.addTab("Notable drops", notablePanel);
		sub.addTab("All loot", allPanel);
		sub.addTab("By monster", srcPanel);
		p.add(sub, BorderLayout.CENTER);
		lootOrder2.addActionListener(e -> setLootOrder(lootOrder2.getSelectedIndex()));
		return p;
	}

	/** Colours the better of the GE and alch columns green. */
	private static final class LootRenderer extends DefaultTableCellRenderer
	{
		@Override
		public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column)
		{
			Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
			String name = table.getColumnName(column);
			setHorizontalAlignment(column == 0 || name.equals("Kind") || name.equals("Method") ? LEFT : RIGHT);
			setFont(getFont().deriveFont(Font.PLAIN));
			if (!selected)
			{
				c.setForeground(table.getForeground());
			}
			if (name.equals("GE") || name.equals("Alch"))
			{
				int ge = table.getColumnModel().getColumnIndex("GE");
				int ha = table.getColumnModel().getColumnIndex("Alch");
				long g = parse(table.getValueAt(row, ge));
				long h = parse(table.getValueAt(row, ha));
				boolean win = name.equals("GE") ? g > h : h > g;
				if (win)
				{
					c.setForeground(GREEN);
					setFont(getFont().deriveFont(Font.BOLD));
				}
			}
			return c;
		}

		private static long parse(Object v)
		{
			try
			{
				return Long.parseLong(String.valueOf(v).replace(",", ""));
			}
			catch (NumberFormatException e)
			{
				return -1;
			}
		}
	}

	private void setLootOrder(int i)
	{
		ActionListenerGuard.run(lootOrder, () -> lootOrder.setSelectedIndex(i));
		ActionListenerGuard.run(lootOrder2, () -> lootOrder2.setSelectedIndex(i));
		renderLoot();
		renderDetail();
		renderAreas();
		applyDrops();
	}

	private List<MapModel.LootLine> sortLoot(List<MapModel.LootLine> lines)
	{
		int k = lootOrder.getSelectedIndex();
		ToDoubleFunction<MapModel.LootLine> key;
		switch (k)
		{
			case 1:
				key = l -> l.ha;
				break;
			case 2:
				key = l -> Math.max(l.ge == null ? 0 : l.ge, l.ha);
				break;
			case 3:
				key = l -> l.ha - (l.ge == null ? 0 : l.ge);
				break;
			case 4:
				key = l -> l.qty;
				break;
			default:
				key = l -> l.ge == null ? 0 : l.ge;
				break;
		}
		final ToDoubleFunction<MapModel.LootLine> kk = key;
		lines.sort((a, b) -> Double.compare(kk.applyAsDouble(b), kk.applyAsDouble(a)) != 0
			? Double.compare(kk.applyAsDouble(b), kk.applyAsDouble(a)) : Long.compare(b.qty, a.qty));
		return lines;
	}

	private void renderLoot()
	{
		List<MapModel.LootLine> all = sortLoot(model.allLoot());
		allLootModel.setRowCount(0);
		long ge = 0;
		long ha = 0;
		for (MapModel.LootLine l : all)
		{
			allLootModel.addRow(new Object[]{model.itemName(l.itemId), Fmt.num(l.qty), l.ge == null ? "–" : Fmt.num(l.ge), Fmt.num(l.ha)});
			ge += l.ge == null ? 0 : l.ge;
			ha += l.ha;
		}
		allLootTotal.setText("  Total: " + Fmt.num(ge) + " GE · " + Fmt.num(ha) + " alch");

		String keep = sourceTable.getSelectedRow() >= 0 && sourceTable.getSelectedRow() < sourceKeys.size() ? sourceKeys.get(sourceTable.getSelectedRow()) : null;
		List<Map.Entry<String, DataStore.DropSource>> list = new ArrayList<>(drops.entrySet());
		int k = lootOrder.getSelectedIndex();
		list.sort((a, b) ->
		{
			DataStore.DropSource x = a.getValue();
			DataStore.DropSource y = b.getValue();
			if (k == 4)
			{
				return Long.compare(Math.max(y.kills, y.lootEvents), Math.max(x.kills, x.lootEvents));
			}
			return k == 1 ? Long.compare(y.ha, x.ha) : Long.compare(y.value, x.value);
		});
		sourceModel.setRowCount(0);
		sourceKeys.clear();
		for (Map.Entry<String, DataStore.DropSource> e : list)
		{
			DataStore.DropSource s = e.getValue();
			long n = s.kills > 0 ? s.kills : s.lootEvents;
			sourceModel.addRow(new Object[]{s.name + (s.level > 0 ? " (lvl " + s.level + ")" : ""), Fmt.num(n), Fmt.num(s.value), Fmt.num(s.ha), n > 0 ? Fmt.num(s.value / n) : "-"});
			sourceKeys.add(e.getKey());
		}
		int sel = keep == null ? -1 : sourceKeys.indexOf(keep);
		if (sel >= 0)
		{
			sourceTable.setRowSelectionInterval(sel, sel);
		}
		renderSourceItems();
	}

	private void renderSourceItems()
	{
		sourceItemsModel.setRowCount(0);
		int row = sourceTable.getSelectedRow();
		if (row < 0 || row >= sourceKeys.size())
		{
			return;
		}
		DataStore.DropSource s = drops.get(sourceKeys.get(row));
		if (s == null || s.items == null)
		{
			return;
		}
		long n = s.kills > 0 ? s.kills : s.lootEvents;
		List<MapModel.LootLine> lines = new ArrayList<>();
		for (Map.Entry<Integer, DataStore.ItemStat> e : s.items.entrySet())
		{
			MapModel.LootLine l = new MapModel.LootLine(e.getKey());
			l.qty = e.getValue().qty;
			l.ge = e.getValue().value;
			l.ha = e.getValue().ha > 0 ? e.getValue().ha : e.getValue().qty * model.names.itemHa.getOrDefault(e.getKey(), 0);
			l.times = e.getValue().times;
			lines.add(l);
		}
		for (MapModel.LootLine l : sortLoot(lines))
		{
			String rate = n > 0 && l.times < n ? "1/" + String.format("%.1f", n / (double) Math.max(1, l.times)) : "always";
			sourceItemsModel.addRow(new Object[]{model.itemName(l.itemId), Fmt.num(l.qty), rate, Fmt.num(l.ge), Fmt.num(l.ha)});
		}
	}

	// ---------------------------------------------------------- tab: teleports

	private JComponent buildTeleportsTab()
	{
		JPanel p = new JPanel(new BorderLayout(0, 6));
		p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		JPanel top = column();
		top.setBorder(null);
		JLabel hint = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>Every teleport and agility shortcut, by how it was done. Lines start where you left from; "
			+ "the icon there is the item, spell or transport used. Zoomed out, icons close together are grouped: click a group to zoom in. Click a method to show only its lines.</span></html>");
		hint.setAlignmentX(Component.LEFT_ALIGNMENT);
		top.add(hint);
		JPanel kindsPanel = new JPanel(new GridLayout(0, 3, 4, 2));
		kindsPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		for (TeleportTracker.Kind k : TeleportTracker.Kind.values())
		{
			JCheckBox c = new JCheckBox(k.label + (k == TeleportTracker.Kind.ITEM || k == TeleportTracker.Kind.SPELL || k == TeleportTracker.Kind.MINIGAME || k == TeleportTracker.Kind.SHORTCUT ? "s" : ""), true);
			c.addActionListener(e ->
			{
				if (c.isSelected())
				{
					kinds.add(k);
				}
				else
				{
					kinds.remove(k);
				}
				applyTeleports();
			});
			c.setForeground(MapCanvas.kindColor(k.name()));
			kindsPanel.add(c);
		}
		top.add(Box.createVerticalStrut(6));
		top.add(kindsPanel);
		JComboBox<String> lineStyle = new JComboBox<>(new String[]{"Curved lines", "Straight lines", "Icons only"});
		lineStyle.addActionListener(e ->
		{
			canvas.lineStyle = lineStyle.getSelectedIndex();
			canvas.repaint();
		});
		top.add(Box.createVerticalStrut(6));
		top.add(row("Lines", lineStyle));
		JCheckBox far = new JCheckBox("Hide lines to dungeons and instances", true);
		far.setToolTipText("Underground areas and instances sit far north on the map; their lines would cross the whole map. Their icons are still shown.");
		far.setAlignmentX(Component.LEFT_ALIGNMENT);
		far.addActionListener(e ->
		{
			canvas.hideFarLines = far.isSelected();
			canvas.repaint();
		});
		top.add(far);
		JButton showAll = new JButton("Show all methods");
		showAll.setAlignmentX(Component.LEFT_ALIGNMENT);
		showAll.addActionListener(e ->
		{
			methodTable.clearSelection();
			canvas.highlight = null;
			canvas.repaint();
		});
		top.add(Box.createVerticalStrut(6));
		top.add(showAll);
		p.add(top, BorderLayout.NORTH);

		methodTable.setFillsViewportHeight(true);
		methodTable.setRowHeight(20);
		methodTable.setDefaultRenderer(Object.class, new LootRenderer());
		methodTable.getColumnModel().getColumn(0).setPreferredWidth(60);
		methodTable.getColumnModel().getColumn(1).setPreferredWidth(220);
		methodTable.getColumnModel().getColumn(2).setPreferredWidth(50);
		methodTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		methodTable.getSelectionModel().addListSelectionListener(e ->
		{
			if (e.getValueIsAdjusting())
			{
				return;
			}
			int row = methodTable.getSelectedRow();
			if (row < 0 || row >= methodLabels.size())
			{
				return;
			}
			String label = methodLabels.get(row);
			canvas.highlight = label;
			// jump to where this method is used most
			activeRoutes().stream().filter(r -> label.equals(r.label())).max(Comparator.comparingInt(r -> r.count))
				.ifPresent(r -> canvas.goTo(r.fx, r.fy, Math.min(canvas.zoom, 8)));
			canvas.repaint();
		});
		JTable destTable = new JTable(destModel);
		destTable.setFillsViewportHeight(true);
		destTable.setRowHeight(20);
		destTable.setDefaultRenderer(Object.class, new LootRenderer());
		destTable.getColumnModel().getColumn(0).setPreferredWidth(130);
		destTable.getColumnModel().getColumn(1).setPreferredWidth(45);
		destTable.getColumnModel().getColumn(2).setPreferredWidth(170);
		destTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		destTable.getSelectionModel().addListSelectionListener(e ->
		{
			int row = destTable.getSelectedRow();
			if (!e.getValueIsAdjusting() && row >= 0 && row < destPoints.size())
			{
				int[] d = destPoints.get(row);
				canvas.goTo(d[0], d[1], Math.min(canvas.zoom, 9));
			}
		});
		JPanel methods = new JPanel(new BorderLayout());
		methods.add(heading("How: uses per method"), BorderLayout.NORTH);
		methods.add(new JScrollPane(methodTable), BorderLayout.CENTER);
		JPanel dests = new JPanel(new BorderLayout());
		dests.add(heading("Where: uses per destination"), BorderLayout.NORTH);
		dests.add(new JScrollPane(destTable), BorderLayout.CENTER);
		JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, methods, dests);
		split.setResizeWeight(0.5);
		p.add(split, BorderLayout.CENTER);
		return p;
	}

	private void applyTeleports()
	{
		List<DataStore.TpRoute> shown = new ArrayList<>();
		for (DataStore.TpRoute r : activeRoutes())
		{
			TeleportTracker.Kind k;
			try
			{
				k = TeleportTracker.Kind.valueOf(r.kind);
			}
			catch (RuntimeException e)
			{
				k = TeleportTracker.Kind.OTHER;
			}
			if (kinds.contains(k) && (model.plane < 0 || r.fp == model.plane || r.tp == model.plane))
			{
				shown.add(r);
			}
		}
		canvas.teleports = shown;

		// methods table
		Map<String, Object[]> methods = new LinkedHashMap<>();
		Map<String, Set<String>> methodPlaces = new HashMap<>();
		Map<String, int[]> destUses = new HashMap<>();
		Map<String, Map<String, Integer>> destMethods = new HashMap<>();
		for (DataStore.TpRoute r : shown)
		{
			Object[] m = methods.computeIfAbsent(r.label(), k -> new Object[]{kindLabel(r.kind), r.label(), 0});
			m[2] = (Integer) m[2] + r.count;
			String where = Places.describe(r.tx, r.ty);
			methodPlaces.computeIfAbsent(r.label(), k -> new TreeSet<>()).add(where);
			int[] d = destUses.computeIfAbsent(where, k -> new int[]{0, r.tx, r.ty});
			d[0] += r.count;
			destMethods.computeIfAbsent(where, k -> new HashMap<>()).merge(r.label(), r.count, Integer::sum);
		}
		List<Map.Entry<String, int[]>> dl = new ArrayList<>(destUses.entrySet());
		dl.sort((x, y) -> y.getValue()[0] - x.getValue()[0]);
		destModel.setRowCount(0);
		destPoints.clear();
		for (Map.Entry<String, int[]> e : dl)
		{
			Map.Entry<String, Integer> top = destMethods.get(e.getKey()).entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
			destModel.addRow(new Object[]{e.getKey(), Fmt.num(e.getValue()[0]), top == null ? "" : top.getKey() + " (" + top.getValue() + "×)"});
			destPoints.add(new int[]{e.getValue()[1], e.getValue()[2]});
		}
		List<Object[]> rows = new ArrayList<>(methods.values());
		rows.sort((a, b) -> (Integer) b[2] - (Integer) a[2]);
		String keep = methodTable.getSelectedRow() >= 0 && methodTable.getSelectedRow() < methodLabels.size() ? methodLabels.get(methodTable.getSelectedRow()) : null;
		methodModel.setRowCount(0);
		methodLabels.clear();
		for (Object[] r : rows)
		{
			Set<String> pl = methodPlaces.get((String) r[1]);
			methodModel.addRow(new Object[]{r[0], r[1], Fmt.num((Integer) r[2]), pl == null ? "" : String.join(", ", pl)});
			methodLabels.add((String) r[1]);
		}
		int sel = keep == null ? -1 : methodLabels.indexOf(keep);
		if (sel >= 0)
		{
			methodTable.setRowSelectionInterval(sel, sel);
		}
		canvas.repaint();
	}

	/** Teleports of the selected period, or all teleports for all time. */
	private List<DataStore.TpRoute> activeRoutes()
	{
		return periodRoutes != null ? periodRoutes : routes;
	}

	private static String kindLabel(String kind)
	{
		try
		{
			return TeleportTracker.Kind.valueOf(kind).label;
		}
		catch (RuntimeException e)
		{
			return "Other";
		}
	}

	/** An item's picture, loaded once and kept. */
	private BufferedImage itemIcon(int id)
	{
		if (itemManager == null || id <= 0)
		{
			return null;
		}
		String key = "i" + id;
		BufferedImage img = icons.get(key);
		if (img == null && iconRequested.add(key))
		{
			AsyncBufferedImage a = itemManager.getImage(id);
			a.onLoaded(() ->
			{
				icons.put(key, a);
				SwingUtilities.invokeLater(canvas::repaint);
			});
		}
		return img;
	}

	/** A game sprite (spell icon, world-map symbol), loaded once and kept. */
	private BufferedImage spriteIcon(int id)
	{
		if (spriteManager == null || id <= 0)
		{
			return null;
		}
		String key = "s" + id;
		BufferedImage img = icons.get(key);
		if (img == null && iconRequested.add(key))
		{
			spriteManager.getSpriteAsync(id, 0, sp ->
			{
				if (sp != null)
				{
					icons.put(key, sp);
					SwingUtilities.invokeLater(canvas::repaint);
				}
			});
		}
		return img;
	}

	/** The small icon of a skill, by its name ("Woodcutting"). */
	private BufferedImage skillIcon(String name)
	{
		if (skillIcons == null || name == null)
		{
			return null;
		}
		String key = "k" + name;
		BufferedImage img = icons.get(key);
		if (img == null && iconRequested.add(key))
		{
			for (Skill sk : Skill.values())
			{
				if (sk.getName().equalsIgnoreCase(name))
				{
					BufferedImage si = skillIcons.getSkillImage(sk, true);
					if (si != null)
					{
						icons.put(key, si);
						img = si;
					}
				}
			}
		}
		return img;
	}

	/** Centres the map on your position. @return false when your position is not known */
	private boolean centreOnMe(boolean zoomIn)
	{
		int[] pos = me == null ? null : me.get();
		if (pos == null)
		{
			hoverText.setText(storeSupplier.get() != null && !showingLive()
				? "You're logged in as a different character than the one shown."
				: "Your position is known once you are logged in.");
			return false;
		}
		canvas.cx = pos[0] + 0.5;
		canvas.cy = pos[1] + 0.5;
		if (zoomIn || canvas.zoom < 10)
		{
			canvas.zoom = Math.max(canvas.zoom, 10);
		}
		canvas.repaint();
		return true;
	}

	// ------------------------------------------------------------ tab: sailing

	private JComponent buildSailingTab()
	{
		JPanel p = new JPanel(new BorderLayout(0, 6));
		p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		JPanel top = column();
		top.setBorder(null);
		JLabel hint = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>Every tile a ship you were on sailed over has its own heatmap, kept apart for "
			+ "<b>your own ships</b> and <b>other ships</b> (other players' or NPC boats). Show one of them on the map:</span></html>");
		hint.setAlignmentX(Component.LEFT_ALIGNMENT);
		top.add(hint);
		JPanel buttons = new JPanel(new GridLayout(0, 2, 4, 4));
		buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
		buttons.setMaximumSize(new Dimension(Integer.MAX_VALUE, 64));
		for (Metric m : new Metric[]{Metric.SAILING_OWN, Metric.SAILING_OTHER, Metric.SAILING, Metric.MOVEMENT})
		{
			JButton b = new JButton(m == Metric.SAILING_OWN ? "Your ships" : m == Metric.SAILING_OTHER ? "Other ships" : m == Metric.SAILING ? "All ships" : "On foot + sailing");
			b.addActionListener(e -> metric.setSelectedItem(m));
			buttons.add(b);
		}
		top.add(Box.createVerticalStrut(6));
		top.add(buttons);
		top.add(heading("Ships"));
		p.add(top, BorderLayout.NORTH);
		JTable t = new JTable(shipModel);
		t.setFillsViewportHeight(true);
		t.setRowHeight(20);
		t.setDefaultRenderer(Object.class, new LootRenderer());
		t.getColumnModel().getColumn(0).setPreferredWidth(150);
		p.add(new JScrollPane(t), BorderLayout.CENTER);
		return p;
	}

	private void renderShips()
	{
		shipModel.setRowCount(0);
		List<DataStore.Ship> list = new ArrayList<>(ships.values());
		list.sort((a, b) -> a.own != b.own ? (a.own ? -1 : 1) : Long.compare(b.tiles, a.tiles));
		for (DataStore.Ship sh : list)
		{
			String name = sh.own ? "Your ship" + (sh.type >= 0 ? " (type " + sh.type + ")" : "") : "Other ships";
			shipModel.addRow(new Object[]{name, Fmt.num(sh.tiles), Fmt.duration(sh.ticks), sh.last > 0 ? WHEN.format(Instant.ofEpochMilli(sh.last)) : ""});
		}
		if (list.isEmpty())
		{
			shipModel.addRow(new Object[]{"No sailing recorded yet", "", "", ""});
		}
	}

	/** The notable drops of the selected period: on the map and in the Loot tab. */
	private void applyDrops()
	{
		Period pp = (Period) period.getSelectedItem();
		long[] range = pp == null || pp.allTime() ? null : pp.range();
		List<DataStore.NotableDrop> shown = new ArrayList<>();
		for (DataStore.NotableDrop d : notable)
		{
			if (range == null || (d.time >= range[0] && d.time < range[1]))
			{
				shown.add(d);
			}
		}
		canvas.drops = shown;
		// deaths and player kills of the period; losing hardcore status always shows
		List<DataStore.LifeEvent> lifeShown = new ArrayList<>();
		for (DataStore.LifeEvent e : life)
		{
			if (range == null || DataStore.HARDCORE_LOST.equals(e.type) || (e.time >= range[0] && e.time < range[1]))
			{
				lifeShown.add(e);
			}
		}
		canvas.life = lifeShown;
		timelineMarks.repaint();
		renderTotals();
		List<DataStore.NotableDrop> rows = new ArrayList<>(shown);
		int k = lootOrder.getSelectedIndex();
		if (k == 1 || k == 2 || k == 3)
		{
			rows.sort((a, b) -> Long.compare(k == 1 ? b.ha : Math.max(b.value, b.ha), k == 1 ? a.ha : Math.max(a.value, a.ha)));
		}
		else if (k == 0)
		{
			rows.sort((a, b) -> Long.compare(b.time, a.time));
		}
		else
		{
			rows.sort((a, b) -> Long.compare(b.qty, a.qty));
		}
		notableModel.setRowCount(0);
		notableRows.clear();
		for (DataStore.NotableDrop d : rows.subList(0, Math.min(2000, rows.size())))
		{
			notableModel.addRow(new Object[]{WHEN.format(Instant.ofEpochMilli(d.time)), d.item == null ? model.itemName(d.itemId) : d.item, Fmt.num(d.qty),
				Fmt.num(d.value), Fmt.num(d.ha), d.source == null ? "" : d.source, Places.describe(d.x, d.y)});
			notableRows.add(d);
		}
		canvas.repaint();
	}

	// -------------------------------------------------------------- tab: areas

	private JComponent buildAreasTab()
	{
		JPanel p = column();
		JLabel hint = new JLabel("<html><body style='width:290px'><span style='color:#8a92a0'>Hold <b>Shift</b> and drag on the map to select an area.</span></html>");
		hint.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(hint);
		p.add(heading("Selection"));
		p.add(areaStats);
		JPanel save = new JPanel(new BorderLayout(4, 0));
		save.setAlignmentX(Component.LEFT_ALIGNMENT);
		save.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		JButton saveButton = new JButton("Save");
		JButton clear = new JButton("Clear");
		JPanel bs = new JPanel(new GridLayout(1, 2, 4, 0));
		bs.add(saveButton);
		bs.add(clear);
		save.add(areaName, BorderLayout.CENTER);
		save.add(bs, BorderLayout.EAST);
		areaName.setToolTipText("Name this area");
		p.add(Box.createVerticalStrut(6));
		p.add(save);
		p.add(heading("Saved areas (click to show, double-click to delete)"));
		areaList.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(areaList);
		p.add(heading("Top regions"));
		regionList.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(regionList);

		saveButton.addActionListener(e ->
		{
			String name = areaName.getText().trim();
			if (canvas.box == null || name.isEmpty())
			{
				areaName.requestFocus();
				return;
			}
			DataStore.Area a = new DataStore.Area();
			a.name = name.length() > 60 ? name.substring(0, 60) : name;
			a.x1 = canvas.box[0];
			a.y1 = canvas.box[1];
			a.x2 = canvas.box[2];
			a.y2 = canvas.box[3];
			canvas.areas.add(a);
			areaName.setText("");
			saveAreas();
		});
		clear.addActionListener(e ->
		{
			canvas.box = null;
			renderAreas();
			canvas.repaint();
		});
		areaList.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				int i = areaList.getSelectedIndex();
				if (i < 0 || i >= canvas.areas.size())
				{
					return;
				}
				DataStore.Area a = canvas.areas.get(i);
				if (e.getClickCount() >= 2)
				{
					if (JOptionPane.showConfirmDialog(MapWindow.this, "Delete the area \"" + a.name + "\"?", "Delete area", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
					{
						canvas.areas.remove(i);
						saveAreas();
					}
					return;
				}
				canvas.box = new int[]{a.x1, a.y1, a.x2, a.y2};
				canvas.fit(a.x1, a.y1, a.x2, a.y2);
				renderAreas();
			}
		});
		regionList.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				int i = regionList.getSelectedIndex();
				if (i >= 0 && i < regionIds.size())
				{
					int id = regionIds.get(i);
					int bx = (id >> 8) << 6;
					int by = (id & 0xFF) << 6;
					canvas.fit(bx, by, bx + 63, by + 63);
				}
			}
		});
		return p;
	}

	private void saveAreas()
	{
		DataStore s = loadedStore;
		List<DataStore.Area> copy = new ArrayList<>(canvas.areas);
		if (s != null)
		{
			io.execute(() ->
			{
				try
				{
					s.saveAreas(copy);
				}
				catch (IOException e)
				{
					log.warn("Unable to save areas", e);
				}
			});
		}
		renderAreas();
		canvas.repaint();
	}

	private void renderAreas()
	{
		int[] b = canvas.box;
		if (b == null)
		{
			areaStats.setText("<html><span style='color:#8a92a0'>Nothing selected.</span></html>");
		}
		else
		{
			List<TileData> inside = new ArrayList<>();
			MapModel.Totals t = model.areaTotals(b[0], b[1], b[2], b[3], inside);
			double h = t.ticks * 0.6 / 3600;
			List<String[]> rows = new ArrayList<>();
			rows.add(new String[]{b[0] + ", " + b[1] + " to " + b[2] + ", " + b[3] + " (" + (b[2] - b[0] + 1) + " × " + (b[3] - b[1] + 1) + " tiles)"});
			rows.add(new String[]{"Tiles tracked", Fmt.num(t.tiles)});
			rows.add(new String[]{"Time", Fmt.duration(t.ticks)});
			rows.add(new String[]{"XP", Fmt.num(t.xp) + (h > 0 ? " (" + Fmt.num((long) (t.xp / h)) + "/h)" : "")});
			rows.add(new String[]{"Kills", Fmt.num(t.kills)});
			rows.add(new String[]{"Loot", Fmt.num(t.loot) + " GE · " + Fmt.num(t.lootHa) + " alch"});
			rows.add(new String[]{"Gathered", Fmt.num(t.gathered) + " (" + Fmt.num(t.gatherValue) + " gp)"});
			rows.add(new String[]{"GP per hour", h > 0 ? Fmt.num((long) ((t.loot + t.gatherValue) / h)) : "-"});
			rows.add(new String[]{"Deaths", Fmt.num(t.deaths)});
			if (!t.xpBySkill.isEmpty())
			{
				rows.add(new String[]{"XP by skill"});
				t.xpBySkill.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue()))
					.forEach(e -> rows.add(new String[]{esc(e.getKey()), Fmt.num(e.getValue())}));
			}
			if (!t.killsByName.isEmpty())
			{
				rows.add(new String[]{"Kills"});
				t.killsByName.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(15)
					.forEach(e -> rows.add(new String[]{esc(e.getKey()), Fmt.num(e.getValue())}));
			}
			StringBuilder sb = new StringBuilder("<html>").append(table2(rows));
			List<MapModel.LootLine> loot = sortLoot(model.loot(inside));
			if (!loot.isEmpty())
			{
				sb.append(lootHtml(loot, "Loot", 25));
			}
			areaStats.setText(sb.append("</html>").toString());
		}

		areaModel.clear();
		for (DataStore.Area a : canvas.areas)
		{
			MapModel.Totals t = model.areaTotals(a.x1, a.y1, a.x2, a.y2, null);
			double h = t.ticks * 0.6 / 3600;
			long gp = t.loot + t.gatherValue;
			areaModel.addElement("<html><b>" + esc(a.name) + "</b><br><span style='color:#8a92a0'>" + Fmt.duration(t.ticks) + " · " + Fmt.num(t.xp) + " xp"
				+ (h > 0 ? " (" + Fmt.num((long) (t.xp / h)) + "/h)" : "") + " · " + Fmt.num(gp) + " gp" + (h > 0 ? " (" + Fmt.num((long) (gp / h)) + "/h)" : "") + "</span></html>");
		}
		if (canvas.areas.isEmpty())
		{
			areaModel.addElement("<html><span style='color:#8a92a0'>No saved areas yet.</span></html>");
		}

		regionModel.clear();
		regionIds.clear();
		List<double[]> list = new ArrayList<>();
		for (MapModel.Region r : model.regions().values())
		{
			if (r.max <= 0)
			{
				continue;
			}
			double v = 0;
			int walked = 0;
			for (int i = 0; i < 4096; i++)
			{
				v = model.metric.peak ? Math.max(v, r.vals[i]) : v + r.vals[i];
			}
			for (TileData t : r.tiles)
			{
				if (model.plane < 0 || t.p == model.plane)
				{
					walked++;
				}
			}
			list.add(new double[]{r.id, v, walked});
		}
		list.sort((a, c) -> Double.compare(c[1], a[1]));
		for (double[] r : list.subList(0, Math.min(15, list.size())))
		{
			int id = (int) r[0];
			regionModel.addElement("<html>Region " + id + " <span style='color:#8a92a0'>· " + (((id >> 8) << 6) + 32) + ", " + (((id & 0xFF) << 6) + 32)
				+ " · " + Fmt.num((long) r[2]) + " tiles</span> &nbsp; " + formatCurrent(r[1]) + "</html>");
			regionIds.add(id);
		}
	}

	// ----------------------------------------------------------------- replay

	private void togglePlay()
	{
		if (canvas.route.isEmpty())
		{
			return;
		}
		if (replayTimer.isRunning())
		{
			replayTimer.stop();
		}
		else
		{
			if (canvas.routePos >= canvas.routeTotal)
			{
				canvas.seek(0);
			}
			lastFrame = System.nanoTime();
			replayTimer.start();
		}
		play.setText(replayTimer.isRunning() ? "Pause" : "Play");
	}

	private void replayFrame()
	{
		long now = System.nanoTime();
		double dt = Math.min(0.25, (now - lastFrame) / 1e9);
		lastFrame = now;
		int[] speeds = {10, 60, 300, 1200};
		canvas.seek(canvas.routePos + dt * speeds[speed.getSelectedIndex()]);
		canvas.follow();
		if (canvas.routePos >= canvas.routeTotal)
		{
			replayTimer.stop();
			play.setText("Play");
		}
		updateReplayLabel();
	}

	/** Deaths, player kills and the loss of hardcore status as small icons under the replay scrubber. */
	private final class TimelineMarks extends JComponent
	{
		TimelineMarks()
		{
			setPreferredSize(new Dimension(10, 16));
			setToolTipText("");
			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mouseClicked(MouseEvent e)
				{
					DataStore.LifeEvent ev = at(e.getX());
					double pos = ev == null ? -1 : canvas.routePosAt(ev.time);
					if (pos >= 0)
					{
						// replay from just before it
						replayTimer.stop();
						play.setText("Play");
						canvas.seek(Math.max(0, pos - 5));
						canvas.follow();
						updateReplayLabel();
						canvas.repaint();
					}
				}
			});
		}

		/** The x of a scrubber value, where the scrubber itself draws it. */
		private int xOf(int value)
		{
			BasicSliderUI ui = scrub.getUI() instanceof BasicSliderUI ? (BasicSliderUI) scrub.getUI() : null;
			if (ui != null && ui.valueForXPosition(1) == ui.valueForXPosition(scrub.getWidth() - 2))
			{
				// the scrubber hasn't laid out its track yet (it paints after this strip): estimate, look again shortly
				ui = null;
				SwingUtilities.invokeLater(this::repaint);
			}
			if (ui != null)
			{
				int lo = 0;
				int hi = scrub.getWidth();
				while (lo < hi)
				{
					int mid = (lo + hi) / 2;
					if (ui.valueForXPosition(mid) < value)
					{
						lo = mid + 1;
					}
					else
					{
						hi = mid;
					}
				}
				return lo;
			}
			return 8 + (int) Math.round((scrub.getWidth() - 16) * value / 1000.0);
		}

		/** {x, event} for every event the replayed route covers. */
		private List<Object[]> marks()
		{
			List<Object[]> out = new ArrayList<>();
			if (canvas.route.isEmpty() || canvas.routeTotal <= 0)
			{
				return out;
			}
			for (DataStore.LifeEvent ev : canvas.life)
			{
				double pos = canvas.routePosAt(ev.time);
				if (pos >= 0)
				{
					out.add(new Object[]{xOf((int) Math.round(pos / canvas.routeTotal * 1000)), ev});
				}
			}
			return out;
		}

		private DataStore.LifeEvent at(int x)
		{
			for (Object[] m : marks())
			{
				if (Math.abs((int) m[0] - x) <= 7)
				{
					return (DataStore.LifeEvent) m[1];
				}
			}
			return null;
		}

		@Override
		public String getToolTipText(MouseEvent e)
		{
			DataStore.LifeEvent ev = at(e.getX());
			return ev == null ? null : MapCanvas.lifeText(ev) + "  ·  "
				+ DateTimeFormatter.ofPattern("EEE d MMM HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ev.time))
				+ "  ·  " + Places.describe(ev.x, ev.y) + "  (click to replay from here)";
		}

		@Override
		protected void paintComponent(Graphics g0)
		{
			Graphics2D g = (Graphics2D) g0.create();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			for (Object[] m : marks())
			{
				DataStore.LifeEvent ev = (DataStore.LifeEvent) m[1];
				int x = (int) m[0];
				if (DataStore.HARDCORE_LOST.equals(ev.type))
				{
					g.setColor(new Color(255, 60, 50, 110));
					g.fillOval(x - 8, 0, 16, 16);
				}
				BufferedImage img = lifeIcon(ev);
				if (img != null)
				{
					double s = 14.0 / Math.max(img.getWidth(), img.getHeight());
					int iw = (int) Math.round(img.getWidth() * s);
					int ih = (int) Math.round(img.getHeight() * s);
					g.drawImage(img, x - iw / 2, 1 + (14 - ih) / 2, iw, ih, null);
				}
				else
				{
					g.setColor(DataStore.PK_KILL.equals(ev.type) ? new Color(255, 200, 70) : new Color(220, 80, 70));
					g.fillOval(x - 4, 4, 8, 8);
				}
			}
			g.dispose();
		}
	}

	private BufferedImage lifeIcon(DataStore.LifeEvent e)
	{
		switch (e.type == null ? "" : e.type)
		{
			case DataStore.PK_DEATH:
				return spriteIcon(DataStore.PK_SKULL_SPRITE);
			case DataStore.PK_KILL:
				return itemIcon(DataStore.LOOT_KEY_ITEM);
			case DataStore.HARDCORE_LOST:
				return spriteIcon("Group hardcore".equals(e.name) ? DataStore.GROUP_HARDCORE_SPRITE : DataStore.HARDCORE_SPRITE);
			default:
				return spriteIcon(DataStore.GRAVESTONE_SPRITE);
		}
	}

	private void updateReplayLabel()
	{
		timelineMarks.repaint();
		scrubbing = true;
		if (!scrub.getValueIsAdjusting())
		{
			scrub.setValue(canvas.routeTotal > 0 ? (int) Math.round(canvas.routePos / canvas.routeTotal * 1000) : 1000);
		}
		scrubbing = false;
		replayTime.setText(canvas.routeIdx >= 0
			? DateTimeFormatter.ofPattern("d MMM HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(canvas.route.get(canvas.routeIdx)[0]))
			: " ");
	}

	// ---------------------------------------------------------------- loading

	/** Every few seconds: pick up new data. */
	private void refresh()
	{
		if (!isShowing())
		{
			return;
		}
		tick++;
		if (tick % 10 == 0)
		{
			refreshCharacters(); // a new character, a name change, or a different login
		}
		Period p = (Period) period.getSelectedItem();
		if (p == null || p.allTime())
		{
			reloadAll(false);
		}
		else if (p.live() && tick % 4 == 0)
		{
			reloadAll(false);
		}
		else if (tick % 3 == 0)
		{
			loadMeta(false);
		}
	}

	// ------------------------------------------------------------- characters

	/** Whether the map shows the character that is logged in right now. */
	private boolean showingLive()
	{
		DataStore live = storeSupplier.get();
		return live != null && live == loadedStore;
	}

	/**
	 * The data to show: the picked character's, or whoever is logged in; when logged out, the most
	 * recently played character. Null while another character's data is still being opened.
	 */
	private DataStore shownStore()
	{
		DataStore live = storeSupplier.get();
		String want = pickedId;
		if (want == null)
		{
			if (live != null)
			{
				return live;
			}
			if (characters.isEmpty())
			{
				return null;
			}
			want = characters.get(0).id;
		}
		if (live != null && live.getProfileId().equals(want))
		{
			return live; // never a second copy of the data being written to
		}
		if (viewStore != null && viewStore.getProfileId().equals(want))
		{
			return viewStore;
		}
		openCharacter(want);
		return null;
	}

	/** Opens another character's data, read-only, in the background, then shows it. */
	private void openCharacter(String id)
	{
		Filepath root = dataRoot == null ? null : dataRoot.get();
		if (root == null || id.equals(opening))
		{
			return;
		}
		opening = id;
		io.execute(() ->
		{
			DataStore opened = null;
			try
			{
				opened = new DataStore(root, id, gson);
				opened.loadAll();
			}
			catch (Exception e)
			{
				log.warn("Unable to open the data of character {}", id, e);
			}
			DataStore done = opened;
			SwingUtilities.invokeLater(() ->
			{
				if (!id.equals(opening))
				{
					return; // another character was picked meanwhile
				}
				opening = null;
				if (done == null)
				{
					hoverText.setText("That character's data could not be opened.");
					return;
				}
				viewStore = done;
				reloadAll(true);
			});
		});
	}

	private void characterPicked()
	{
		Characters.Entry c = (Characters.Entry) characterBox.getSelectedItem();
		if (fillingCharacters || c == null)
		{
			return;
		}
		DataStore live = storeSupplier.get();
		// picking the logged-in character means: follow whoever is logged in again
		pickedId = live != null && live.getProfileId().equals(c.id) ? null : c.id;
		reloadAll(true);
	}

	/** Reads which characters have data (in the background) and fills the list. */
	private void refreshCharacters()
	{
		Filepath root = dataRoot == null ? null : dataRoot.get();
		if (root == null)
		{
			return;
		}
		io.execute(() ->
		{
			List<Characters.Entry> found;
			try
			{
				found = Characters.list(root, gson);
			}
			catch (Exception e)
			{
				log.warn("Unable to list the characters", e);
				return;
			}
			SwingUtilities.invokeLater(() ->
			{
				boolean first = characters.isEmpty() && !found.isEmpty();
				characters = found;
				fillCharacters();
				if (first && loadedStore == null)
				{
					reloadAll(true); // logged out: show the most recent character now that it's known
				}
			});
		});
	}

	/** Puts the characters in the list, marks who is logged in, and selects the one shown. */
	private void fillCharacters()
	{
		DataStore live = storeSupplier.get();
		String liveId = live == null ? null : live.getProfileId();
		String shownId = loadedStore != null ? loadedStore.getProfileId() : pickedId;
		fillingCharacters = true;
		characterBox.removeAllItems();
		Characters.Entry selected = null;
		boolean liveListed = false;
		for (Characters.Entry c : characters)
		{
			Characters.Entry item = c.withLive(c.id.equals(liveId));
			liveListed |= item.live;
			characterBox.addItem(item);
			if (c.id.equals(shownId))
			{
				selected = item;
			}
		}
		if (live != null && !liveListed)
		{
			// logged in on a character whose data folder was only just made
			Characters.Entry item = new Characters.Entry(liveId, live.displayName(), null, "", true);
			characterBox.insertItemAt(item, 0);
			if (liveId.equals(shownId))
			{
				selected = item;
			}
		}
		if (selected != null)
		{
			characterBox.setSelectedItem(selected);
		}
		fillingCharacters = false;
	}

	/** @param fresh the period changed: also reload the route and move the map */
	private void reloadAll(boolean fresh)
	{
		DataStore s = shownStore();
		if (s == null)
		{
			hoverText.setText(opening != null ? "Opening that character's data…"
				: characters.isEmpty() ? "Log in to the game to see your data." : "Pick a character above.");
			return;
		}
		boolean switched = s != loadedStore;
		loadedStore = s;
		if (switched)
		{
			if (viewStore != null && viewStore != s)
			{
				viewStore = null; // done with the character shown before
			}
			setTitle("Atlas Heatmap · " + (s.displayName() != null ? s.displayName() : "your character"));
			hoverText.setText(" ");
			fillCharacters();
			firstCentre = showingLive(); // your own character: centre on you; others: on their busiest tile
			loadMeta(true);
			fresh = true;
		}
		final boolean moveMap = fresh;
		int token = ++loadToken;
		Period p = (Period) period.getSelectedItem();
		Map<Integer, MapModel.Region> current = switched ? new HashMap<>() : model.regions();
		io.execute(() ->
		{
			try
			{
				Map<Integer, MapModel.Region> next = new HashMap<>();
				List<long[]> route = null;
				List<DataStore.TpRoute> tps = null;
				if (p == null || p.allTime())
				{
					for (Map.Entry<Integer, Long> e : s.versions().entrySet())
					{
						MapModel.Region old = current.get(e.getKey());
						if (old != null && old.version == e.getValue())
						{
							next.put(e.getKey(), old);
							continue;
						}
						List<TileData> tiles = s.copyRegion(e.getKey());
						if (tiles != null)
						{
							next.put(e.getKey(), new MapModel.Region(e.getKey(), tiles, e.getValue()));
						}
					}
				}
				else
				{
					flushLogs.run();
					long[] range = p.range();
					for (Map.Entry<Integer, Map<Integer, TileData>> e : RangeAggregator.aggregate(s.getDir(), range[0], range[1], s.itemHa()).entrySet())
					{
						next.put(e.getKey(), new MapModel.Region(e.getKey(), new ArrayList<>(e.getValue().values()), 0));
					}
					if (moveMap)
					{
						route = parseRoute(RangeAggregator.routeJson(s.getDir(), range[0], range[1], ROUTE_ROWS));
					}
					tps = RangeAggregator.teleports(s.getDir(), range[0], range[1]);
				}
				final List<long[]> routeRows = route;
				final List<DataStore.TpRoute> periodTps = tps;
				SwingUtilities.invokeLater(() ->
				{
					if (token != loadToken)
					{
						return;
					}
					boolean tpsChanged = periodTps == null ? periodRoutes != null : periodRoutes == null || periodTps.size() != periodRoutes.size()
						|| periodTps.stream().mapToInt(r -> r.count).sum() != periodRoutes.stream().mapToInt(r -> r.count).sum();
					periodRoutes = periodTps;
					if (tpsChanged)
					{
						applyTeleports();
					}
					boolean changed = next.size() != current.size() || !next.equals(current);
					if (changed || moveMap)
					{
						model.setRegions(next);
						if (moveMap)
						{
							fillFilter();
							applySettingsQuiet();
						}
						renderAll();
					}
					if (moveMap)
					{
						if (routeRows != null)
						{
							canvas.setRoute(routeRows);
						}
						else
						{
							canvas.setRoute(new ArrayList<>());
						}
						replayTimer.stop();
						play.setText("Play");
						replayBar.setVisible(canvas.showRoute && !canvas.route.isEmpty());
						updateReplayLabel();
						if (firstCentre && centreOnMe(false))
						{
							firstCentre = false;
						}
						else if (!model.top.isEmpty())
						{
							double[] t = model.top.get(0);
							canvas.cx = t[0] + 0.5;
							canvas.cy = t[1] + 0.5;
						}
						canvas.repaint();
					}
				});
			}
			catch (Exception e)
			{
				log.warn("Unable to load map data", e);
			}
		});
	}

	private void applySettingsQuiet()
	{
		model.metric = (Metric) metric.getSelectedItem();
		Option f = (Option) filter.getSelectedItem();
		model.filter = f == null || f.value == null ? null : f.value;
		model.plane = plane.getSelectedIndex() - 1;
		model.logScale = scale.getSelectedIndex() == 0;
		model.recompute();
	}

	private List<long[]> parseRoute(String json)
	{
		JsonObject o = gson.fromJson(json, JsonObject.class);
		JsonArray rows = o.getAsJsonArray("rows");
		List<long[]> out = new ArrayList<>(rows.size());
		for (JsonElement el : rows)
		{
			JsonArray r = el.getAsJsonArray();
			out.add(new long[]{r.get(0).getAsLong(), r.get(1).getAsLong(), r.get(2).getAsLong(), r.get(3).getAsLong(), r.get(4).getAsLong(), r.get(5).getAsString().charAt(0)});
		}
		return out;
	}

	/** Names, sessions, drop tables, teleports (and saved areas on first load). */
	private void loadMeta(boolean withAreas)
	{
		DataStore s = loadedStore;
		if (s == null)
		{
			return;
		}
		io.execute(() ->
		{
			DataStore.Names names = s.namesCopy();
			DataStore.Sessions ss = gson.fromJson(s.sessionsJson(), DataStore.Sessions.class);
			DataStore.Drops dd = gson.fromJson(s.dropsJson(), DataStore.Drops.class);
			DataStore.Teleports tt = gson.fromJson(s.teleportsJson(), DataStore.Teleports.class);
			DataStore.NotableDrops nd = gson.fromJson(s.notableJson(), DataStore.NotableDrops.class);
			DataStore.Ships sh = gson.fromJson(s.shipsJson(), DataStore.Ships.class);
			DataStore.LifeEvents le = gson.fromJson(s.lifeJson(), DataStore.LifeEvents.class);
			List<DataStore.Area> areas = withAreas ? s.loadAreas() : null;
			SwingUtilities.invokeLater(() ->
			{
				if (s != loadedStore)
				{
					return;
				}
				model.names = names;
				fixNames(model.names);
				sessions = ss == null || ss.sessions == null ? new ArrayList<>() : ss.sessions;
				drops = dd == null || dd.sources == null ? new HashMap<>() : dd.sources;
				routes = tt == null || tt.routes == null ? new ArrayList<>() : new ArrayList<>(tt.routes.values());
				notable = nd == null || nd.drops == null ? new ArrayList<>() : nd.drops;
				ships = sh == null || sh.ships == null ? new HashMap<>() : sh.ships;
				life = le == null || le.events == null ? new ArrayList<>() : le.events;
				applyDrops();
				renderShips();
				if (areas != null)
				{
					canvas.areas = areas;
				}
				fillPeriods();
				renderSessions();
				applyTeleports();
				renderLoot();
				renderAreas();
			});
		});
	}

	private static void fixNames(DataStore.Names n)
	{
		if (n.npcs == null)
		{
			n.npcs = new HashMap<>();
		}
		if (n.items == null)
		{
			n.items = new HashMap<>();
		}
		if (n.itemHa == null)
		{
			n.itemHa = new HashMap<>();
		}
	}

	/** Changes a combo box without firing its listeners. */
	private static final class ActionListenerGuard
	{
		static void run(JComboBox<?> box, Runnable change)
		{
			java.awt.event.ActionListener[] ls = box.getActionListeners();
			for (java.awt.event.ActionListener l : ls)
			{
				box.removeActionListener(l);
			}
			try
			{
				change.run();
			}
			finally
			{
				for (java.awt.event.ActionListener l : ls)
				{
					box.addActionListener(l);
				}
			}
		}
	}
}
