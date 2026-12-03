package com.tileheatmap;

final class HeatColors
{
	// blue -> cyan -> green -> yellow -> red
	private static final int[][] STOPS = {
		{40, 70, 255},
		{0, 220, 255},
		{40, 230, 80},
		{255, 235, 40},
		{255, 40, 30},
	};

	private HeatColors()
	{
	}

	/** Maps a value onto 0..1 using a log scale so a few very hot tiles don't wash out the rest. */
	static double normalize(double value, double max)
	{
		if (value <= 0 || max <= 0)
		{
			return 0;
		}
		double t = Math.log1p(value) / Math.log1p(max);
		return Math.max(0, Math.min(1, t));
	}

	/** @param t 0..1 */
	static int argb(double t, int alpha)
	{
		double pos = Math.max(0, Math.min(1, t)) * (STOPS.length - 1);
		int i = (int) Math.min(STOPS.length - 2, Math.floor(pos));
		double f = pos - i;
		int r = (int) Math.round(STOPS[i][0] + (STOPS[i + 1][0] - STOPS[i][0]) * f);
		int g = (int) Math.round(STOPS[i][1] + (STOPS[i + 1][1] - STOPS[i][1]) * f);
		int b = (int) Math.round(STOPS[i][2] + (STOPS[i + 1][2] - STOPS[i][2]) * f);
		return (alpha & 0xFF) << 24 | r << 16 | g << 8 | b;
	}
}
