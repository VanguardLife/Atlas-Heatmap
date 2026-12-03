package com.tileheatmap;

final class Fmt
{
	private Fmt()
	{
	}

	static String num(long v)
	{
		return String.format("%,d", v);
	}

	/** Formats a number of game ticks (0.6s) as a duration. */
	static String duration(long ticks)
	{
		long totalSeconds = Math.round(ticks * 0.6);
		long h = totalSeconds / 3600;
		long m = (totalSeconds % 3600) / 60;
		long s = totalSeconds % 60;
		if (h > 0)
		{
			return String.format("%dh %02dm", h, m);
		}
		if (m > 0)
		{
			return String.format("%dm %02ds", m, s);
		}
		return s + "s";
	}

	static String value(Metric metric, double v)
	{
		return metric == Metric.TIME ? duration((long) v) : num((long) v);
	}
}
