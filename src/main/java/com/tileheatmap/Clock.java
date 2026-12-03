package com.tileheatmap;

import java.util.function.LongSupplier;

/** The time used for sessions and log rows. Replaceable so tests and the demo can simulate past play. */
final class Clock
{
	static volatile LongSupplier source = System::currentTimeMillis;

	private Clock()
	{
	}

	static long now()
	{
		return source.getAsLong();
	}
}
