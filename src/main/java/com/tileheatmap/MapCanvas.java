package com.tileheatmap;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Path2D;
import java.awt.geom.QuadCurve2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.JPanel;

/**
 * The map in the map window: world map pictures (navy, original or dimmed), the heatmap, place
 * labels, teleport lines and icons, activity icons, loot markers, saved areas, your position and
 * the route of a period with replay. Drag to pan, wheel to zoom, click a tile, Shift + drag to
 * select an area. Icons that would overlap are moved to free space nearby, with a thin line back
 * to where they belong.
 */
class MapCanvas extends JPanel
{
	/** Pictures for icons; each may return null until loaded (the canvas repaints when they arrive). */
	interface Icons
	{
		BufferedImage item(int id);

		BufferedImage sprite(int id);

		BufferedImage skill(String skillName);
	}

	static final double[] ZOOMS = {0.125, 0.1875, 0.25, 0.375, 0.5, 0.75, 1, 1.5, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64};
	private static final Color BG = new Color(8, 14, 28);
	private static final Color AREA = new Color(255, 152, 31);
	private static final int ICON = 22;
	static final int LINES_CURVED = 0;
	static final int LINES_STRAIGHT = 1;
	static final int LINES_NONE = 2;
	static final int MAP_NAVY = 0;
	static final int MAP_ORIGINAL = 1;
	static final int MAP_DIM = 2;
	/** Game world-map marker "you are here". */
	private static final int YOU_ARE_HERE = 1539;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm").withZone(ZoneId.systemDefault());

	private final MapModel model;
	private final MapTileCache tiles;
	private final Icons icons;
	/** Your position {x, y, plane}, or null when not known. */
	private final Supplier<int[]> me;

	double cx = 3222.5;
	double cy = 3218.5;
	int zoom = 10;

	boolean showMap = true;
	int mapStyle = MAP_NAVY;
	boolean grid;
	boolean showAreas = true;
	boolean showTeleports = true;
	boolean showTeleportIcons = true;
	/** {@link #LINES_CURVED}, {@link #LINES_STRAIGHT} or {@link #LINES_NONE} (icons only). */
	int lineStyle = LINES_CURVED;
	/** Leave out lines to dungeons and instances, which cut across the whole map. */
	boolean hideFarLines = true;
	boolean showRoute = true;
	boolean showLabels = true;
	/** 0 = fewer, 1 = normal, 2 = more labels; see {@link #LABEL_AMOUNTS}. */
	int labelAmount = 1;
	boolean showActivity = true;
	boolean showLoot = true;
	/** Gravestones, player killer skulls, loot keys and the hardcore helmet. */
	boolean showLife = true;
	/** Move overlapping icons into free space nearby. */
	boolean spreadIcons = true;
	/** Zoomed out, teleport icons close together are shown as one group. */
	boolean groupTeleports = true;
	float opacity = 0.7f;

	List<DataStore.Area> areas = new ArrayList<>();
	/** Teleport routes to draw (already filtered by kind and period). */
	List<DataStore.TpRoute> teleports = new ArrayList<>();
	/** Notable drops to mark (already filtered by period). */
	List<DataStore.NotableDrop> drops = new ArrayList<>();
	/** Deaths, player kills and the loss of hardcore status to show. */
	List<DataStore.LifeEvent> life = new ArrayList<>();
	/** Highlighted teleport method label, or null. */
	String highlight;

	int[] selected;
	int[] hover;
	/** Selected rectangle {x1, y1, x2, y2}. */
	int[] box;

	// route: rows {epochSec, x, y, plane, ticks, kind}
	List<long[]> route = new ArrayList<>();
	double[] routeCum = new double[1];
	double routeTotal;
	double routePos;
	int routeIdx = -1;

	Consumer<int[]> onSelect = t -> { };
	Consumer<int[]> onBox = b -> { };
	Consumer<String> onHover = s -> { };

	/** Icon areas from the last paint, with their hover text. */
	private final List<Object[]> hits = new ArrayList<>();
	private final Map<BufferedImage, BufferedImage> shadows = new WeakHashMap<>();
	private final Map<BufferedImage, BufferedImage> navy = new WeakHashMap<>();

	MapCanvas(MapModel model, MapTileCache tiles, Icons icons, Supplier<int[]> me)
	{
		this.model = model;
		this.tiles = tiles;
		this.icons = icons;
		this.me = me;
		setBackground(BG);
		setOpaque(true);
		MouseAdapter mouse = new MouseAdapter()
		{
			private int sx;
			private int sy;
			private double scx;
			private double scy;
			private boolean moved;
			private boolean boxing;
			private int bx;
			private int by;

			@Override
			public void mousePressed(MouseEvent e)
			{
				sx = e.getX();
				sy = e.getY();
				scx = cx;
				scy = cy;
				moved = false;
				boxing = e.isShiftDown();
				bx = tileX(e.getX());
				by = tileY(e.getY());
			}

			@Override
			public void mouseDragged(MouseEvent e)
			{
				int dx = e.getX() - sx;
				int dy = e.getY() - sy;
				if (Math.abs(dx) + Math.abs(dy) > 3)
				{
					moved = true;
				}
				if (!moved)
				{
					return;
				}
				if (boxing)
				{
					int x = tileX(e.getX());
					int y = tileY(e.getY());
					box = new int[]{Math.min(bx, x), Math.min(by, y), Math.max(bx, x), Math.max(by, y)};
				}
				else
				{
					cx = scx - dx / ppt();
					cy = scy + dy / ppt();
				}
				repaint();
			}

			@Override
			public void mouseReleased(MouseEvent e)
			{
				if (boxing && moved && box != null)
				{
					onBox.accept(box);
				}
				else if (!moved && zoomInOnGroup(e.getX(), e.getY()))
				{
					return;
				}
				else if (!moved)
				{
					selected = new int[]{tileX(e.getX()), tileY(e.getY())};
					onSelect.accept(selected);
				}
				repaint();
			}

			@Override
			public void mouseMoved(MouseEvent e)
			{
				int x = tileX(e.getX());
				int y = tileY(e.getY());
				hover = new int[]{x, y};
				String text = x + ", " + y;
				double v = model.valueAt(x, y);
				if (v > 0)
				{
					text += "  ·  " + MapWindow.format(model.metric, v);
				}
				for (int i = hits.size() - 1; i >= 0; i--)
				{
					if (((Rectangle) hits.get(i)[0]).contains(e.getPoint()))
					{
						text = (String) hits.get(i)[1];
						break;
					}
				}
				onHover.accept(text);
				if (zoom >= 9)
				{
					repaint();
				}
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				hover = null;
				onHover.accept(" ");
				repaint();
			}

			@Override
			public void mouseWheelMoved(MouseWheelEvent e)
			{
				double wx = worldX(e.getX());
				double wy = worldY(e.getY());
				zoom = Math.max(0, Math.min(ZOOMS.length - 1, zoom + (e.getWheelRotation() < 0 ? 1 : -1)));
				// keep the tile under the cursor where it is
				cx = wx - (e.getX() - getWidth() / 2.0) / ppt();
				cy = wy + (e.getY() - getHeight() / 2.0) / ppt();
				repaint();
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
		addMouseWheelListener(mouse);
	}

	double ppt()
	{
		return ZOOMS[zoom];
	}

	/** A click on a group of teleport icons zooms in on it. */
	private boolean zoomInOnGroup(int x, int y)
	{
		for (int i = hits.size() - 1; i >= 0; i--)
		{
			Object[] hit = hits.get(i);
			if (hit.length > 2 && ((Rectangle) hit[0]).contains(x, y))
			{
				double[] to = (double[]) hit[2];
				cx = to[0];
				cy = to[1];
				zoom = (int) to[2];
				repaint();
				return true;
			}
		}
		return false;
	}

	private double worldX(int sx)
	{
		return cx + (sx - getWidth() / 2.0) / ppt();
	}

	private double worldY(int sy)
	{
		return cy - (sy - getHeight() / 2.0) / ppt();
	}

	private int tileX(int sx)
	{
		return (int) Math.floor(worldX(sx));
	}

	private int tileY(int sy)
	{
		return (int) Math.floor(worldY(sy));
	}

	void goTo(int x, int y, int minZoom)
	{
		cx = x + 0.5;
		cy = y + 0.5;
		zoom = Math.max(zoom, minZoom);
		repaint();
	}

	/** Centres on a rectangle and zooms so it fits. */
	void fit(int x1, int y1, int x2, int y2)
	{
		cx = (x1 + x2 + 1) / 2.0;
		cy = (y1 + y2 + 1) / 2.0;
		double need = Math.min(Math.max(1, getWidth()) / (double) (x2 - x1 + 9), Math.max(1, getHeight()) / (double) (y2 - y1 + 9));
		int z = 0;
		while (z < 14 && ZOOMS[z + 1] <= need)
		{
			z++;
		}
		zoom = z;
		repaint();
	}

	// ---------------------------------------------------------------- route

	private static boolean sailKind(long kind)
	{
		return kind == 'o' || kind == 's';
	}

	void setRoute(List<long[]> rows)
	{
		route = rows;
		routeCum = new double[rows.size() + 1];
		for (int i = 0; i < rows.size(); i++)
		{
			routeCum[i + 1] = routeCum[i] + Math.max(1, rows.get(i)[4]) * 0.6;
		}
		routeTotal = routeCum[rows.size()];
		seek(routeTotal);
	}

	/** Where in the replay (seconds of play time) a moment falls, or -1 when the route doesn't cover it. */
	double routePosAt(long epochMs)
	{
		if (route.isEmpty())
		{
			return -1;
		}
		long sec = epochMs / 1000;
		long[] lastRow = route.get(route.size() - 1);
		if (sec < route.get(0)[0] || sec > lastRow[0] + (long) Math.ceil(Math.max(1, lastRow[4]) * 0.6))
		{
			return -1;
		}
		// the last row that started at or before that moment
		int lo = 0;
		int hi = route.size() - 1;
		while (lo < hi)
		{
			int mid = (lo + hi + 1) >>> 1;
			if (route.get(mid)[0] <= sec)
			{
				lo = mid;
			}
			else
			{
				hi = mid - 1;
			}
		}
		long[] row = route.get(lo);
		return routeCum[lo] + Math.min(Math.max(1, row[4]) * 0.6, sec - row[0]);
	}

	/** Walked and sailed parts of the route up to row {@code upTo}: {foot path, sail path}. */
	private Path2D[] routePaths(int upTo)
	{
		Path2D foot = new Path2D.Double();
		Path2D sail = new Path2D.Double();
		for (int i = 0; i <= upTo && i < route.size(); i++)
		{
			long[] r = route.get(i);
			char kind = (char) r[5];
			double x = r[1] + 0.5;
			double y = r[2] + 0.5;
			// a login or teleport starts a new line instead of drawing straight across the map
			boolean jump = i == 0 || kind == 'l' || kind == 't';
			boolean atSea = sailKind(kind) && i > 0 && sailKind(route.get(i - 1)[5]);
			Path2D on = atSea ? sail : foot;
			Path2D off = atSea ? foot : sail;
			if (i > 0 && !jump)
			{
				long[] p = route.get(i - 1);
				on.moveTo(p[1] + 0.5, p[2] + 0.5);
				on.lineTo(x, y);
			}
			off.moveTo(x, y);
		}
		return new Path2D[]{foot, sail};
	}

	void seek(double pos)
	{
		routePos = Math.max(0, Math.min(routeTotal, pos));
		int lo = 0;
		int hi = route.size() - 1;
		int idx = -1;
		while (lo <= hi)
		{
			int mid = (lo + hi) >>> 1;
			if (routeCum[mid] <= routePos)
			{
				idx = mid;
				lo = mid + 1;
			}
			else
			{
				hi = mid - 1;
			}
		}
		routeIdx = idx;
		repaint();
	}

	/** Keeps the replay marker on screen. */
	void follow()
	{
		if (routeIdx < 0)
		{
			return;
		}
		long[] r = route.get(routeIdx);
		double p = ppt();
		if (Math.abs(r[1] - cx) * p > getWidth() / 2.0 - 60 || Math.abs(r[2] - cy) * p > getHeight() / 2.0 - 60)
		{
			cx = r[1] + 0.5;
			cy = r[2] + 0.5;
		}
	}

	// -------------------------------------------------------------- drawing

	@Override
	protected void paintComponent(Graphics g)
	{
		super.paintComponent(g);
		paintMap((Graphics2D) g, getWidth(), getHeight());
	}

	/** Draws the whole map; also used for "Save map as image". */
	void paintMap(Graphics2D g, int w, int h)
	{
		g.setColor(BG);
		g.fillRect(0, 0, w, h);
		double p = ppt();
		double x0 = cx - w / 2.0 / p;
		double x1 = cx + w / 2.0 / p;
		double y0 = cy - h / 2.0 / p;
		double y1 = cy + h / 2.0 / p;

		if (showMap)
		{
			drawMapImages(g, w, h, p, x0, x1, y0, y1);
		}

		if (model.max > 0)
		{
			int level = p >= 1 ? 0 : Math.min(3, (int) Math.ceil(Math.log(1 / p) / Math.log(2)));
			Composite old = g.getComposite();
			g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			for (MapModel.Region r : model.regions().values())
			{
				if (r.max <= 0 || r.bx + 64 < x0 || r.bx > x1 || r.by + 64 < y0 || r.by > y1)
				{
					continue;
				}
				int l = sx(r.bx, w);
				int t = sy(r.by + 64, h);
				g.drawImage(model.heat(r, level), l, t, sx(r.bx + 64, w) - l, sy(r.by, h) - t, null);
			}
			g.setComposite(old);
		}

		if (grid && p >= 0.25)
		{
			g.setColor(new Color(255, 255, 255, 46));
			g.setStroke(new BasicStroke(1));
			for (int gx = (int) Math.ceil(x0 / 64) * 64; gx <= x1; gx += 64)
			{
				g.drawLine(sx(gx, w), 0, sx(gx, w), h);
			}
			for (int gy = (int) Math.ceil(y0 / 64) * 64; gy <= y1; gy += 64)
			{
				g.drawLine(0, sy(gy, h), w, sy(gy, h));
			}
		}

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		if (showTeleports && lineStyle != LINES_NONE && !teleports.isEmpty())
		{
			drawTeleportLines(g, w, h);
		}
		if (showRoute && !route.isEmpty())
		{
			drawRoute(g, w, h, p);
		}
		if (showAreas)
		{
			for (DataStore.Area a : areas)
			{
				rect(g, w, h, a.x1, a.y1, a.x2, a.y2, AREA, 1.5f, false, a.name);
			}
		}
		if (box != null)
		{
			rect(g, w, h, box[0], box[1], box[2], box[3], Color.WHITE, 1.5f, true, null);
		}

		hits.clear();
		drawMarkers(g, w, h, p, x0, x1, y0, y1);

		if (hover != null && p >= 3)
		{
			rect(g, w, h, hover[0], hover[1], hover[0], hover[1], new Color(255, 255, 255, 190), 1, false, null);
		}
		if (selected != null)
		{
			rect(g, w, h, selected[0], selected[1], selected[0], selected[1], Color.WHITE, 2, false, null);
		}
	}

	private int sx(double wx, int w)
	{
		return (int) Math.round((wx - cx) * ppt() + w / 2.0);
	}

	private int sy(double wy, int h)
	{
		return (int) Math.round(h / 2.0 - (wy - cy) * ppt());
	}

	private void drawMapImages(Graphics2D g, int w, int h, double p, double x0, double x1, double y0, double y1)
	{
		int best = Math.max(MapTileCache.MIN_Z, Math.min(MapTileCache.MAX_Z, (int) Math.ceil(Math.log(p) / Math.log(2))));
		int plane = Math.max(0, model.plane);
		// coarser images already in memory go underneath, so nothing is blank while sharper ones load
		for (int z = Math.max(MapTileCache.MIN_Z, best - 2); z <= best; z++)
		{
			double size = 256 / Math.pow(2, z);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, p <= Math.pow(2, z)
				? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
			int txMax = (int) Math.min(Math.floor(x1 / size), Math.floor(16383 / size));
			int tyMax = (int) Math.min(Math.floor(y1 / size), Math.floor(16383 / size));
			for (int tx = (int) Math.max(0, Math.floor(x0 / size)); tx <= txMax; tx++)
			{
				for (int ty = (int) Math.max(0, Math.floor(y0 / size)); ty <= tyMax; ty++)
				{
					BufferedImage img = tiles.get(z, plane, tx, ty, z == best);
					if (img != null)
					{
						if (mapStyle == MAP_NAVY)
						{
							img = navy.computeIfAbsent(img, MapCanvas::toNavy);
						}
						int l = sx(tx * size, w);
						int t = sy((ty + 1) * size, h);
						g.drawImage(img, l, t, sx((tx + 1) * size, w) - l, sy(ty * size, h) - t, null);
					}
				}
			}
		}
		if (mapStyle == MAP_DIM)
		{
			g.setColor(new Color(0, 0, 0, 120));
			g.fillRect(0, 0, w, h);
		}
	}

	/** A dark naval-chart version of a map picture: brightness mapped onto deep to light blue. */
	static BufferedImage toNavy(BufferedImage src)
	{
		int w = src.getWidth();
		int h = src.getHeight();
		int[] px = src.getRGB(0, 0, w, h, null, 0, w);
		for (int i = 0; i < px.length; i++)
		{
			int c = px[i];
			int a = c >>> 24;
			int r = (c >> 16) & 255;
			int gr = (c >> 8) & 255;
			int b = c & 255;
			double lum = (0.299 * r + 0.587 * gr + 0.114 * b) / 255;
			lum = Math.pow(lum, 0.9);
			// deep navy (6, 16, 38) to pale steel blue (120, 150, 190), with a hint of the original colour
			int nr = (int) (0.85 * (6 + 114 * lum) + 0.15 * r * 0.55);
			int ng = (int) (0.85 * (16 + 134 * lum) + 0.15 * gr * 0.55);
			int nb = (int) (0.85 * (38 + 152 * lum) + 0.15 * b * 0.55);
			px[i] = (a << 24) | (Math.min(255, nr) << 16) | (Math.min(255, ng) << 8) | Math.min(255, nb);
		}
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		out.setRGB(0, 0, w, h, px, 0, w);
		return out;
	}

	// ---------------------------------------------------------- teleport lines

	/** Line and glyph colour per teleport kind. */
	static Color kindColor(String kind)
	{
		switch (kind == null ? "" : kind)
		{
			case "ITEM":
				return new Color(255, 190, 60);
			case "SPELL":
				return new Color(110, 165, 255);
			case "MINIGAME":
				return new Color(120, 220, 110);
			case "TRAVEL":
				return new Color(80, 215, 215);
			case "SHORTCUT":
				return new Color(235, 140, 70);
			case "DEATH":
				return new Color(255, 90, 80);
			default:
				return new Color(175, 180, 190);
		}
	}

	/** Dungeons (y 6400+) and instance templates sit far north of the surface map; lines there cut across everything. */
	static boolean offSurface(int x, int y)
	{
		return y >= 4500;
	}

	private void drawTeleportLines(Graphics2D g, int w, int h)
	{
		int most = 1;
		for (DataStore.TpRoute r : teleports)
		{
			most = Math.max(most, r.count);
		}
		Stroke old = g.getStroke();
		for (DataStore.TpRoute r : teleports)
		{
			if (hideFarLines && (offSurface(r.fx, r.fy) || offSurface(r.tx, r.ty)))
			{
				continue;
			}
			boolean hi = highlight != null && highlight.equals(r.label());
			if (highlight != null && !hi)
			{
				continue;
			}
			drawLine(g, w, h, r, hi, most);
		}
		g.setStroke(old);
	}

	/** A curved (or straight) line that fades in from the start and ends in an arrowhead. */
	private void drawLine(Graphics2D g, int w, int h, DataStore.TpRoute r, boolean hi, int most)
	{
		double fx = sx(r.fx + 0.5, w);
		double fy = sy(r.fy + 0.5, h);
		double tx = sx(r.tx + 0.5, w);
		double ty = sy(r.ty + 0.5, h);
		double dx = tx - fx;
		double dy = ty - fy;
		double len = Math.hypot(dx, dy);
		if (len < 4)
		{
			return;
		}
		Color c = kindColor(r.kind);
		float use = (float) (Math.log1p(r.count) / Math.log1p(most));
		float width = hi ? 3.5f : 1.3f + 2.2f * use;
		int endAlpha = hi ? 255 : 150 + Math.round(90 * use);
		// control point to the left of the direction of travel, so A→B and B→A don't overlap
		double bend = lineStyle == LINES_CURVED ? Math.min(0.22 * len, 160) : 0;
		double cx1 = (fx + tx) / 2 - dy / len * bend;
		double cy1 = (fy + ty) / 2 + dx / len * bend;
		QuadCurve2D curve = new QuadCurve2D.Double(fx, fy, cx1, cy1, tx, ty);
		// dark edge under the line keeps it readable on light map areas
		g.setStroke(new BasicStroke(width + 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setPaint(new Color(0, 0, 0, 64));
		g.draw(curve);
		g.setPaint(new GradientPaint((float) fx, (float) fy, new Color(c.getRed(), c.getGreen(), c.getBlue(), 35),
			(float) tx, (float) ty, new Color(c.getRed(), c.getGreen(), c.getBlue(), endAlpha)));
		g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(curve);
		double ax = tx - cx1;
		double ay = ty - cy1;
		double al = Math.hypot(ax, ay);
		if (al > 0)
		{
			ax /= al;
			ay /= al;
			double size = 6 + width * 1.5;
			Path2D head = new Path2D.Double();
			head.moveTo(tx, ty);
			head.lineTo(tx - ax * size - ay * size * 0.55, ty - ay * size + ax * size * 0.55);
			head.lineTo(tx - ax * size + ay * size * 0.55, ty - ay * size - ax * size * 0.55);
			head.closePath();
			g.setPaint(new Color(c.getRed(), c.getGreen(), c.getBlue(), endAlpha));
			g.fill(head);
		}
	}

	// ----------------------------------------------------------------- markers

	/** Places icons so they don't overlap: the wanted spot if free, else the nearest free spot around it. */
	private final class Layout
	{
		private final List<Rectangle> used = new ArrayList<>();

		/** @return where to draw, or null when optional and there's no room */
		Rectangle place(int ax, int ay, int w, int h, boolean mandatory, boolean movable)
		{
			return place(ax, ay, w, h, mandatory, movable, 0);
		}

		/**
		 * Icons ({@code movable}) are moved to a free spot nearby when spreading is on, else drawn on
		 * their tile even when they overlap. Labels and captions only ever go where there's room,
		 * keeping {@code pad} pixels clear around them so they don't crowd each other.
		 */
		Rectangle place(int ax, int ay, int w, int h, boolean mandatory, boolean movable, int pad)
		{
			Rectangle r = new Rectangle(ax - w / 2, ay - h / 2, w, h);
			Rectangle room = pad == 0 ? r : new Rectangle(r.x - pad, r.y - pad, r.width + 2 * pad, r.height + 2 * pad);
			if (free(room))
			{
				used.add(room);
				return r;
			}
			if (movable && !spreadIcons)
			{
				used.add(r);
				return r;
			}
			if (movable)
			{
				int step = Math.max(w, h) + 3;
				for (int ring = 1; ring <= 3; ring++)
				{
					int n = 8 * ring;
					for (int k = 0; k < n; k++)
					{
						double a = 2 * Math.PI * k / n - Math.PI / 2;
						Rectangle c = new Rectangle(r);
						c.translate((int) Math.round(Math.cos(a) * step * ring), (int) Math.round(Math.sin(a) * step * ring));
						if (free(c))
						{
							used.add(c);
							return c;
						}
					}
				}
			}
			if (mandatory)
			{
				used.add(r);
				return r;
			}
			return null;
		}

		private boolean free(Rectangle r)
		{
			for (Rectangle u : used)
			{
				if (u.intersects(r))
				{
					return false;
				}
			}
			return true;
		}
	}

	/** Your position, teleport icons, loot markers, activity icons and place labels, in that order of priority. */
	private void drawMarkers(Graphics2D g, int w, int h, double p, double x0, double x1, double y0, double y1)
	{
		Layout layout = new Layout();
		int plane = model.plane;

		// you are here
		int[] pos = me == null ? null : me.get();
		if (pos != null && (plane < 0 || pos[2] == plane))
		{
			int ax = sx(pos[0] + 0.5, w);
			int ay = sy(pos[1] + 0.5, h);
			BufferedImage img = icons.sprite(YOU_ARE_HERE);
			Rectangle r = layout.place(ax, ay - 8, img != null ? img.getWidth() : 16, img != null ? img.getHeight() : 16, true, false);
			if (img != null)
			{
				g.drawImage(shadow(img), r.x + 1, r.y + 2, null);
				g.drawImage(img, r.x, r.y, null);
			}
			else
			{
				g.setColor(new Color(0, 0, 0, 160));
				g.fillOval(ax - 7, ay - 7, 14, 14);
				g.setColor(Color.WHITE);
				g.fillOval(ax - 5, ay - 5, 10, 10);
				g.setColor(new Color(255, 152, 31));
				g.fillOval(ax - 3, ay - 3, 6, 6);
			}
			hits.add(new Object[]{r, "You are here · " + pos[0] + ", " + pos[1]});
		}

		if (showLife && !life.isEmpty())
		{
			drawLife(g, w, h, layout, plane, p);
		}

		// teleports and shortcuts: one icon per starting point and method, with how often it was used.
		// Zoomed out, icons close together become one group (click it to zoom in on it).
		if (showTeleportIcons && !teleports.isEmpty())
		{
			Map<String, TeleSpot> spots = new LinkedHashMap<>();
			for (DataStore.TpRoute r : teleports)
			{
				if (highlight != null && !highlight.equals(r.label()))
				{
					continue;
				}
				if (showLife && "DEATH".equals(r.kind))
				{
					continue; // the gravestone / skull marks the spot instead; the line still shows
				}
				TeleSpot s = spots.computeIfAbsent(r.fx + "," + r.fy + "|" + r.kind + "|" + r.name, k -> new TeleSpot(r));
				s.uses += r.count;
				s.to.add(Places.describe(r.tx, r.ty));
			}
			List<TeleSpot> list = new ArrayList<>(spots.values());
			list.sort((a, b) -> Integer.compare(b.uses, a.uses));
			boolean group = groupTeleports && p < GROUP_UNTIL_PPT;
			List<TeleGroup> groups = new ArrayList<>();
			for (TeleSpot s : list)
			{
				int ax = sx(s.r.fx + 0.5, w);
				int ay = sy(s.r.fy + 0.5, h);
				if (ax < -60 || ay < -60 || ax > w + 60 || ay > h + 60)
				{
					continue;
				}
				TeleGroup into = null;
				if (group)
				{
					for (TeleGroup gr : groups)
					{
						if (Math.hypot(gr.ax - ax, gr.ay - ay) <= GROUP_RADIUS)
						{
							into = gr;
							break;
						}
					}
				}
				if (into == null)
				{
					into = new TeleGroup(ax, ay);
					groups.add(into);
				}
				into.add(s, ax, ay);
			}
			for (TeleGroup gr : groups)
			{
				drawTeleGroup(g, layout, gr);
			}
		}

		// notable drops, most valuable first; drops of one item on one tile share a marker
		if (showLoot && !drops.isEmpty())
		{
			Map<String, long[]> stacks = new HashMap<>();
			Map<String, DataStore.NotableDrop> latest = new HashMap<>();
			for (DataStore.NotableDrop d : drops)
			{
				if ((plane >= 0 && d.p != plane) || d.x < x0 - 2 || d.x > x1 + 2 || d.y < y0 - 2 || d.y > y1 + 2)
				{
					continue;
				}
				String key = d.x + "," + d.y + "|" + d.itemId;
				long[] s = stacks.computeIfAbsent(key, k -> new long[4]);
				s[0]++;
				s[1] += d.qty;
				s[2] += d.value;
				s[3] += d.ha;
				DataStore.NotableDrop l = latest.get(key);
				if (l == null || d.time > l.time)
				{
					latest.put(key, d);
				}
			}
			List<String> keys = new ArrayList<>(stacks.keySet());
			keys.sort((a, b) -> Long.compare(Math.max(stacks.get(b)[2], stacks.get(b)[3]), Math.max(stacks.get(a)[2], stacks.get(a)[3])));
			for (String key : keys.subList(0, Math.min(150, keys.size())))
			{
				DataStore.NotableDrop d = latest.get(key);
				long[] s = stacks.get(key);
				int ax = sx(d.x + 0.5, w);
				int ay = sy(d.y + 0.5, h);
				BufferedImage img = icons.item(d.itemId);
				int size = iconSize(img, 20);
				Rectangle at = layout.place(ax, ay, size, size, false, true);
				if (at == null)
				{
					continue;
				}
				leader(g, ax, ay, at);
				if (img != null)
				{
					drawIcon(g, img, at);
				}
				else
				{
					g.setColor(new Color(255, 215, 0));
					g.fillOval(at.x + 4, at.y + 4, at.width - 8, at.height - 8);
				}
				if (s[0] > 1)
				{
					badge(g, at, "×" + s[0]);
				}
				hits.add(new Object[]{at, (d.item == null ? "Item " + d.itemId : d.item) + " ×" + Fmt.num(s[1]) + "  ·  " + Fmt.num(s[2]) + " GE / "
					+ Fmt.num(s[3]) + " alch" + (d.source != null ? "  ·  from " + d.source : "") + "  ·  " + (s[0] > 1 ? s[0] + " drops, last " : "")
					+ WHEN.format(Instant.ofEpochMilli(d.time)) + "  ·  " + Places.describe(d.x, d.y)});
			}
		}

		// what you did where: the main skill of each busy patch of map
		if (showActivity && model.max >= 0)
		{
			int cell = 8;
			while (cell * p < 56 && cell < 512)
			{
				cell *= 2;
			}
			Font captionFont = new Font(Font.SANS_SERIF, Font.BOLD, 10);
			for (MapModel.Activity a : model.activity(cell))
			{
				if (a.x < x0 || a.x > x1 || a.y < y0 || a.y > y1)
				{
					continue;
				}
				String skill = a.topSkill();
				BufferedImage img = skill == null ? null : icons.skill(skill);
				if (img == null)
				{
					continue;
				}
				int ax = sx(a.x, w);
				int ay = sy(a.y, h);
				int size = iconSize(img, 20);
				Rectangle at = layout.place(ax, ay, size, size, false, true);
				if (at == null)
				{
					continue;
				}
				leader(g, ax, ay, at);
				drawIcon(g, img, at);
				String text = model.describe(a);
				hits.add(new Object[]{at, text});
				if (p >= 1.5)
				{
					// a short caption: the skill and what was gathered or fought
					String caption = model.caption(a);
					g.setFont(captionFont);
					FontMetrics fm = g.getFontMetrics();
					int tw = fm.stringWidth(caption);
					Rectangle cap = layout.place(at.x + at.width / 2, at.y + at.height + 8, tw + 4, fm.getHeight(), false, false);
					if (cap != null)
					{
						outlined(g, caption, cap.x + 2, cap.y + fm.getAscent(), new Color(235, 240, 250));
					}
				}
			}
		}

		// place names: the game's own map labels for the floor shown, bigger ones first. Zoomed out
		// only the regions and seas show; their towns appear as you zoom in, then the smaller places.
		if (showLabels)
		{
			int floor = Math.max(plane, 0);
			int pad = LABEL_PAD[labelAmount];
			for (Places.Place pl : Places.all())
			{
				if (!labelShown(pl.tier, p) || pl.plane != floor || pl.x < x0 - 40 || pl.x > x1 + 40 || pl.y < y0 - 40 || pl.y > y1 + 40)
				{
					continue;
				}
				g.setFont(pl.tier == 1 ? REGION_FONT : pl.water ? WATER_FONT : pl.tier == 2 ? TOWN_FONT : PLACE_FONT);
				FontMetrics fm = g.getFontMetrics();
				int tw = 0;
				for (String line : pl.lines)
				{
					tw = Math.max(tw, fm.stringWidth(line));
				}
				int lh = fm.getAscent() + fm.getDescent() - 1;
				int ax = sx(pl.x + 0.5, w);
				int ay = sy(pl.y + 0.5, h);
				Rectangle at = layout.place(ax, ay, tw + 6, lh * pl.lines.length + 2, false, false, pad);
				if (at != null)
				{
					Color c = pl.tier == 1 ? new Color(255, 214, 120, 230) : pl.water ? new Color(150, 200, 255)
						: pl.tier == 2 ? Color.WHITE : new Color(200, 215, 235);
					for (int i = 0; i < pl.lines.length; i++)
					{
						int lw = fm.stringWidth(pl.lines[i]);
						outlined(g, pl.lines[i], at.x + (at.width - lw) / 2, at.y + 1 + i * lh + fm.getAscent(), c);
					}
				}
			}
		}
	}

	private static final Font REGION_FONT = new Font(Font.SERIF, Font.BOLD | Font.ITALIC, 17);
	private static final Font TOWN_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 13);
	private static final Font WATER_FONT = new Font(Font.SERIF, Font.ITALIC, 13);
	private static final Font PLACE_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 11);

	/** How many labels: fewer, normal, more. */
	static final String[] LABEL_AMOUNTS = {"Fewer", "Normal", "More"};
	/** Zoom (pixels per tile) from which towns and seas show, per label amount. */
	private static final double[] TOWNS_FROM = {2, 1, 0.5};
	/** Zoom from which the smaller places show. */
	private static final double[] PLACES_FROM = {6, 3, 1.5};
	/** Room kept clear around each label. */
	private static final int[] LABEL_PAD = {14, 8, 3};

	static boolean labelShown(int tier, double p, int amount)
	{
		if (tier == 1)
		{
			// regions name the whole area while zoomed out, then make way for their towns
			return amount == 2 ? p <= 1 : p < TOWNS_FROM[amount];
		}
		return p >= (tier == 2 ? TOWNS_FROM[amount] : PLACES_FROM[amount]);
	}

	private boolean labelShown(int tier, double p)
	{
		return labelShown(tier, p, labelAmount);
	}

	// ------------------------------------------------------- deaths and player kills

	/** One kind of event at one spot (or, zoomed out, close together). */
	private static final class LifeGroup
	{
		final String type;
		final int ax;
		final int ay;
		final List<DataStore.LifeEvent> events = new ArrayList<>();

		LifeGroup(String type, int ax, int ay)
		{
			this.type = type;
			this.ax = ax;
			this.ay = ay;
		}
	}

	/** Gravestones where you died, player killer skulls where a player killed you, loot keys where you killed a player, the hardcore helmet where that status was lost. */
	private void drawLife(Graphics2D g, int w, int h, Layout layout, int plane, double p)
	{
		boolean group = groupTeleports && p < GROUP_UNTIL_PPT;
		List<LifeGroup> groups = new ArrayList<>();
		// hardcore first: it's the one that matters most
		List<DataStore.LifeEvent> ordered = new ArrayList<>(life);
		ordered.sort((a, b) -> Boolean.compare(DataStore.HARDCORE_LOST.equals(b.type), DataStore.HARDCORE_LOST.equals(a.type)));
		for (DataStore.LifeEvent e : ordered)
		{
			if (e.x < 0 || (plane >= 0 && e.p != plane))
			{
				continue;
			}
			int ax = sx(e.x + 0.5, w);
			int ay = sy(e.y + 0.5, h);
			if (ax < -40 || ay < -40 || ax > w + 40 || ay > h + 40)
			{
				continue;
			}
			LifeGroup into = null;
			for (LifeGroup gr : groups)
			{
				if (gr.type.equals(e.type) && !DataStore.HARDCORE_LOST.equals(e.type)
					&& (group ? Math.hypot(gr.ax - ax, gr.ay - ay) <= GROUP_RADIUS : gr.ax == ax && gr.ay == ay))
				{
					into = gr;
					break;
				}
			}
			if (into == null)
			{
				into = new LifeGroup(e.type, ax, ay);
				groups.add(into);
			}
			into.events.add(e);
		}
		for (LifeGroup gr : groups)
		{
			boolean hc = DataStore.HARDCORE_LOST.equals(gr.type);
			DataStore.LifeEvent last = gr.events.get(gr.events.size() - 1);
			BufferedImage img = lifeIcon(last);
			int size = hc ? 26 : 20;
			Rectangle at = layout.place(gr.ax, gr.ay, size, size, true, true);
			leader(g, gr.ax, gr.ay, at);
			if (hc)
			{
				// a red glow behind the helmet: it only happens once
				g.setColor(new Color(255, 60, 50, 90));
				g.fillOval(at.x - 5, at.y - 5, at.width + 10, at.height + 10);
			}
			if (img != null)
			{
				drawIcon(g, img, at);
			}
			else
			{
				lifeGlyph(g, gr.type, at);
			}
			if (gr.events.size() > 1)
			{
				badge(g, at, "×" + gr.events.size());
			}
			String text = lifeText(last) + "  ·  " + WHEN.format(Instant.ofEpochMilli(last.time)) + "  ·  " + Places.describe(last.x, last.y);
			if (gr.events.size() > 1)
			{
				text = gr.events.size() + (DataStore.PK_KILL.equals(gr.type) ? " player kills" : " deaths") + " here, the last: " + text;
			}
			hits.add(new Object[]{at, text});
		}
	}

	/** "Died to Vorkath (level 732)", "Killed by Zezima (level 126)", "Killed Zezima (level 126)", "Hardcore ironman status lost". */
	static String lifeText(DataStore.LifeEvent e)
	{
		String who = e.name == null ? null : e.name + (e.level > 0 ? " (level " + e.level + ")" : "");
		switch (e.type == null ? "" : e.type)
		{
			case DataStore.PK_DEATH:
				return "Killed by " + (who == null ? "a player" : who);
			case DataStore.PK_KILL:
				return "Killed " + (who == null ? "a player" : who);
			case DataStore.HARDCORE_LOST:
				return (e.name == null ? "Hardcore" : e.name) + " ironman status lost";
			default:
				return who == null ? "Died" : "Died to " + who;
		}
	}

	private BufferedImage lifeIcon(DataStore.LifeEvent e)
	{
		switch (e.type == null ? "" : e.type)
		{
			case DataStore.PK_DEATH:
				return icons.sprite(DataStore.PK_SKULL_SPRITE);
			case DataStore.PK_KILL:
				return icons.item(DataStore.LOOT_KEY_ITEM);
			case DataStore.HARDCORE_LOST:
				return icons.sprite("Group hardcore".equals(e.name) ? DataStore.GROUP_HARDCORE_SPRITE : DataStore.HARDCORE_SPRITE);
			default:
				return icons.sprite(DataStore.GRAVESTONE_SPRITE);
		}
	}

	/** Stand-ins while the game's pictures load: a headstone, a skull, a key, a helmet. */
	private static void lifeGlyph(Graphics2D g, String type, Rectangle at)
	{
		int x = at.x;
		int y = at.y;
		int s = Math.min(at.width, at.height);
		g.setColor(new Color(0, 0, 0, 150));
		g.fillRoundRect(x + 3, y + 3, s - 4, s - 4, s / 2, s / 2);
		Color c = DataStore.PK_DEATH.equals(type) ? new Color(240, 235, 220) : DataStore.PK_KILL.equals(type) ? new Color(255, 200, 70)
			: DataStore.HARDCORE_LOST.equals(type) ? new Color(200, 40, 40) : new Color(170, 175, 185);
		g.setColor(c);
		g.fillRoundRect(x + 2, y + 2, s - 4, s - 4, s / 2, s / 2);
	}

	/** Grouping stops here (8 pixels per tile): closer in, every icon sits on its own tile. */
	static final double GROUP_UNTIL_PPT = 8;
	/** Icons whose spots are closer than this on screen go into one group. */
	private static final int GROUP_RADIUS = 30;

	/** One starting point and method: all its uses, to wherever. */
	private static final class TeleSpot
	{
		final DataStore.TpRoute r;
		int uses;
		final Set<String> to = new LinkedHashSet<>();

		TeleSpot(DataStore.TpRoute r)
		{
			this.r = r;
		}
	}

	/** Spots drawn as one icon; the first (most used) spot decides who joins. */
	private static final class TeleGroup
	{
		final int ax;
		final int ay;
		final List<TeleSpot> spots = new ArrayList<>();
		long total;
		double sumX;
		double sumY;
		int minX = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;

		TeleGroup(int ax, int ay)
		{
			this.ax = ax;
			this.ay = ay;
		}

		void add(TeleSpot s, int x, int y)
		{
			spots.add(s);
			total += s.uses;
			sumX += (double) x * s.uses;
			sumY += (double) y * s.uses;
			minX = Math.min(minX, s.r.fx);
			maxX = Math.max(maxX, s.r.fx);
			minY = Math.min(minY, s.r.fy);
			maxY = Math.max(maxY, s.r.fy);
		}
	}

	private void drawTeleGroup(Graphics2D g, Layout layout, TeleGroup gr)
	{
		TeleSpot top = gr.spots.get(0);
		BufferedImage img = teleportIcon(top.r);
		int size = iconSize(img, ICON);
		if (gr.spots.size() == 1)
		{
			Rectangle at = layout.place(gr.ax, gr.ay, size, size, true, true);
			leader(g, gr.ax, gr.ay, at);
			drawTeleIcon(g, top.r, img, at);
			if (top.uses > 1)
			{
				badge(g, at, "×" + Fmt.num(top.uses));
			}
			hits.add(new Object[]{at, top.r.label() + "  ·  used " + Fmt.num(top.uses) + "×  ·  from " + Places.describe(top.r.fx, top.r.fy)
				+ " to " + String.join(", ", top.to)});
			return;
		}

		// a little stack: the next most used kind of icon peeks out behind the most used one
		int cx = (int) Math.round(gr.sumX / Math.max(1, gr.total));
		int cy = (int) Math.round(gr.sumY / Math.max(1, gr.total));
		Rectangle at = layout.place(cx, cy, size + 6, size + 6, true, true);
		TeleSpot second = gr.spots.get(1);
		for (TeleSpot s : gr.spots)
		{
			if (!(s.r.kind + s.r.name).equals(top.r.kind + top.r.name))
			{
				second = s;
				break;
			}
		}
		Composite old = g.getComposite();
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.75f));
		drawTeleIcon(g, second.r, teleportIcon(second.r), new Rectangle(at.x + 6, at.y, size, size));
		g.setComposite(old);
		Rectangle front = new Rectangle(at.x, at.y + 6, size, size);
		drawTeleIcon(g, top.r, img, front);
		badge(g, at, "×" + Fmt.num(gr.total));
		// how many spots are in the group, in a small dark circle
		String n = String.valueOf(gr.spots.size());
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 9));
		FontMetrics fm = g.getFontMetrics();
		int d = Math.max(12, fm.stringWidth(n) + 5);
		g.setColor(new Color(10, 16, 30, 225));
		g.fillOval(at.x - 4, at.y - 3, d, 12);
		g.setColor(new Color(255, 255, 255, 150));
		g.drawOval(at.x - 4, at.y - 3, d, 12);
		g.setColor(Color.WHITE);
		g.drawString(n, at.x - 4 + (d - fm.stringWidth(n)) / 2, at.y + 6);

		StringBuilder text = new StringBuilder(gr.spots.size() + " teleport spots here  ·  " + Fmt.num(gr.total) + " uses: ");
		int shown = Math.min(4, gr.spots.size());
		for (int i = 0; i < shown; i++)
		{
			TeleSpot s = gr.spots.get(i);
			text.append(i > 0 ? ", " : "").append(s.r.label()).append(" ×").append(Fmt.num(s.uses));
		}
		if (gr.spots.size() > shown)
		{
			text.append(", and ").append(gr.spots.size() - shown).append(" more");
		}
		text.append("  ·  click to zoom in");

		// clicking zooms in until the spots come apart (or grouping stops)
		double spread = Math.max(gr.maxX - gr.minX, gr.maxY - gr.minY);
		int z = Math.min(ZOOMS.length - 1, zoom + 1);
		// (spots on one tile only part at the grouping limit; others zoom until they are an icon apart)
		while (z < ZOOMS.length - 1 && ZOOMS[z] < 32 && (spread == 0 ? ZOOMS[z] < GROUP_UNTIL_PPT : spread * ZOOMS[z] < GROUP_RADIUS * 1.6))
		{
			z++;
		}
		hits.add(new Object[]{at, text.toString(), new double[]{(gr.minX + gr.maxX) / 2.0 + 0.5, (gr.minY + gr.maxY) / 2.0 + 0.5, z}});
	}

	private void drawTeleIcon(Graphics2D g, DataStore.TpRoute r, BufferedImage img, Rectangle at)
	{
		if (img != null)
		{
			drawIcon(g, img, at);
		}
		else
		{
			glyph(g, r, at);
		}
	}

	/** The picture for a teleport: the item or spell used, or for travel the transport's icon. */
	private BufferedImage teleportIcon(DataStore.TpRoute r)
	{
		if ("TRAVEL".equals(r.kind))
		{
			Transport t = transportOf(r);
			if (t.iconType == TransportIcons.ITEM)
			{
				return icons.item(t.iconId);
			}
			if (t.iconType == TransportIcons.SPRITE)
			{
				return icons.sprite(t.iconId);
			}
			return null;
		}
		if (r.itemId > 0)
		{
			return icons.item(r.itemId);
		}
		if (r.spriteId > 0)
		{
			return icons.sprite(r.spriteId);
		}
		return null;
	}

	static Transport transportOf(DataStore.TpRoute r)
	{
		if (r.transport != null)
		{
			try
			{
				return Transport.valueOf(r.transport);
			}
			catch (IllegalArgumentException e)
			{
				// fall through
			}
		}
		return Transport.ofName(r.name);
	}

	/** Small pictures (map symbols, 15 px) stay near their own size; item pictures are scaled to {@code max}. */
	private static int iconSize(BufferedImage img, int max)
	{
		if (img == null)
		{
			return 18;
		}
		int s = Math.max(img.getWidth(), img.getHeight());
		return s <= 20 ? Math.min(max, Math.max(16, s + 2)) : max;
	}

	private void drawIcon(Graphics2D g, BufferedImage img, Rectangle at)
	{
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		double s = Math.min(at.width / (double) img.getWidth(), at.height / (double) img.getHeight());
		int iw = (int) (img.getWidth() * s);
		int ih = (int) (img.getHeight() * s);
		int ix = at.x + (at.width - iw) / 2;
		int iy = at.y + (at.height - ih) / 2;
		g.drawImage(shadow(img), ix + 1, iy + 2, iw, ih, null);
		g.drawImage(img, ix, iy, iw, ih, null);
	}

	/** A thin line from where an icon belongs to where it was moved, when it was moved. */
	private static void leader(Graphics2D g, int ax, int ay, Rectangle at)
	{
		int cxr = at.x + at.width / 2;
		int cyr = at.y + at.height / 2;
		if (Math.abs(cxr - ax) + Math.abs(cyr - ay) < 6)
		{
			return;
		}
		Stroke old = g.getStroke();
		g.setStroke(new BasicStroke(2.5f));
		g.setColor(new Color(0, 0, 0, 110));
		g.drawLine(ax, ay, cxr, cyr);
		g.setStroke(new BasicStroke(1f));
		g.setColor(new Color(230, 235, 245, 200));
		g.drawLine(ax, ay, cxr, cyr);
		g.fillOval(ax - 2, ay - 2, 4, 4);
		g.setStroke(old);
	}

	/** A small count in the icon's corner. */
	private static void badge(Graphics2D g, Rectangle at, String text)
	{
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 9));
		FontMetrics fm = g.getFontMetrics();
		int tw = fm.stringWidth(text);
		outlined(g, text, at.x + at.width - tw + 2, at.y + at.height + 2, new Color(255, 235, 150));
	}

	/** Text with a dark outline, readable on any map colour. */
	private static void outlined(Graphics2D g, String text, int x, int y, Color c)
	{
		g.setColor(new Color(0, 0, 0, 200));
		for (int dx = -1; dx <= 1; dx++)
		{
			for (int dy = -1; dy <= 1; dy++)
			{
				if (dx != 0 || dy != 0)
				{
					g.drawString(text, x + dx, y + dy);
				}
			}
		}
		g.setColor(c);
		g.drawString(text, x, y);
	}

	/** A soft dark copy of an icon's shape, drawn under it so it stands out on any map colour. */
	private BufferedImage shadow(BufferedImage icon)
	{
		return shadows.computeIfAbsent(icon, img ->
		{
			BufferedImage s = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
			for (int y = 0; y < img.getHeight(); y++)
			{
				for (int x = 0; x < img.getWidth(); x++)
				{
					int a = img.getRGB(x, y) >>> 24;
					s.setRGB(x, y, (a * 150 / 255) << 24);
				}
			}
			return s;
		});
	}

	/** Drawn symbols for teleports without a picture: outlined, no background. */
	private static void glyph(Graphics2D g, DataStore.TpRoute r, Rectangle at)
	{
		String kind = r.kind == null ? "" : r.kind;
		Transport t = "TRAVEL".equals(kind) ? transportOf(r) : "SHORTCUT".equals(kind) ? Transport.SHORTCUT : null;
		Color c = t == Transport.PORTAL ? new Color(190, 120, 255) : kindColor(kind);
		int x = at.x;
		int y = at.y;
		int s = Math.min(at.width, at.height);
		int m = s / 2;
		Stroke old = g.getStroke();
		for (int pass = 0; pass < 2; pass++)
		{
			g.setStroke(new BasicStroke(pass == 0 ? 4f : 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.setColor(pass == 0 ? new Color(0, 0, 0, 150) : c);
			if (t == Transport.PORTAL)
			{
				g.drawOval(x + 3, y + 2, s - 6, s - 4);
				g.drawArc(x + 6, y + 6, s - 12, s - 12, 30, 250);
			}
			else if (t == Transport.STAIRS)
			{
				g.drawLine(x + 5, y + 3, x + 5, y + s - 3);
				g.drawLine(x + s - 5, y + 3, x + s - 5, y + s - 3);
				for (int k = 1; k <= 3; k++)
				{
					int yy = y + 3 + k * (s - 6) / 4;
					g.drawLine(x + 5, yy, x + s - 5, yy);
				}
			}
			else if (t != null)
			{
				g.drawLine(x + 4, y + m, x + s - 5, y + m);
				g.drawLine(x + s - 10, y + m - 5, x + s - 5, y + m);
				g.drawLine(x + s - 10, y + m + 5, x + s - 5, y + m);
			}
			else if ("DEATH".equals(kind))
			{
				g.drawLine(x + 5, y + 5, x + s - 5, y + s - 5);
				g.drawLine(x + s - 5, y + 5, x + 5, y + s - 5);
			}
			else if ("MINIGAME".equals(kind))
			{
				g.drawOval(x + 4, y + 4, s - 8, s - 8);
			}
			else
			{
				g.drawOval(x + 5, y + 5, s - 10, s - 10);
				g.drawLine(x + m, y + m - 1, x + m, y + m + 1);
			}
		}
		g.setStroke(old);
	}

	// ------------------------------------------------------------------ route

	private void drawRoute(Graphics2D g, int w, int h, double p)
	{
		Graphics2D r = (Graphics2D) g.create();
		r.translate(w / 2.0, h / 2.0);
		r.scale(p, -p);
		r.translate(-cx, -cy);
		Path2D[] all = routePaths(route.size() - 1);
		r.setStroke(new BasicStroke((float) (1.5 / p), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		r.setColor(new Color(255, 255, 255, 80));
		r.draw(all[0]);
		r.setColor(new Color(80, 215, 235, 90));
		r.draw(all[1]);
		if (routeIdx >= 0)
		{
			Path2D[] done = routePaths(routeIdx);
			r.setStroke(new BasicStroke((float) (2 / p), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			r.setColor(new Color(255, 255, 255, 230));
			r.draw(done[0]);
			r.setColor(new Color(80, 215, 235, 240));
			r.draw(done[1]);
		}
		r.dispose();
		if (routeIdx >= 0)
		{
			long[] row = route.get(routeIdx);
			int mx = sx(row[1] + 0.5, w);
			int my = sy(row[2] + 0.5, h);
			g.setColor(sailKind(row[5]) ? new Color(80, 215, 235) : new Color(255, 152, 31));
			g.fillOval(mx - 6, my - 6, 12, 12);
			g.setColor(Color.BLACK);
			g.drawOval(mx - 6, my - 6, 12, 12);
		}
	}

	private void rect(Graphics2D g, int w, int h, int x1, int y1, int x2, int y2, Color color, float width, boolean dashed, String label)
	{
		int l = sx(x1, w);
		int t = sy(y2 + 1, h);
		int rw = Math.max(3, sx(x2 + 1, w) - l);
		int rh = Math.max(3, sy(y1, h) - t);
		Stroke old = g.getStroke();
		g.setStroke(dashed ? new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6, 4}, 0) : new BasicStroke(width));
		g.setColor(color);
		g.drawRect(l, t, rw, rh);
		g.setStroke(old);
		if (label != null && rw > 40)
		{
			g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
			int tw = g.getFontMetrics().stringWidth(label);
			g.setColor(new Color(12, 14, 17, 215));
			g.fillRect(l, t - 17, tw + 8, 16);
			g.setColor(color);
			g.drawString(label, l + 4, t - 5);
		}
	}
}
