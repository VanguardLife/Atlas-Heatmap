package com.tileheatmap;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.ConcurrentLinkedQueue;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * Append-only CSV log with one file per day ({@code <dir>/2026-11-23.csv}). Rows are queued by
 * the game thread and written by {@link #flush()} on the IO thread.
 */
@Slf4j
class DailyCsvLog
{
	private static final class Row
	{
		final long epochMs;
		final String line;

		Row(long epochMs, String line)
		{
			this.epochMs = epochMs;
			this.line = line;
		}
	}

	private static final String NL = System.lineSeparator();

	private final Filepath dir;
	private final String header;
	private final ConcurrentLinkedQueue<Row> pending = new ConcurrentLinkedQueue<>();
	private LocalDate verified;

	DailyCsvLog(Filepath dir, String header)
	{
		this.dir = dir;
		this.header = header;
	}

	static LocalDate dateOf(long epochMs)
	{
		return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate();
	}

	static Filepath file(Filepath dir, LocalDate date)
	{
		return dir.joinSegment(date + ".csv");
	}

	void add(long epochMs, String line)
	{
		pending.add(new Row(epochMs, line));
	}

	synchronized void flush()
	{
		Row row = pending.poll();
		if (row == null)
		{
			return;
		}
		try
		{
			dir.createDirectories();
			while (row != null)
			{
				LocalDate date = dateOf(row.epochMs);
				Filepath file = file(dir, date);
				prepare(file, date);
				// keep collecting rows for this file until one belongs to another day
				StringBuilder sb = new StringBuilder();
				while (row != null && dateOf(row.epochMs).equals(date))
				{
					sb.append(row.line).append(NL);
					row = pending.poll();
				}
				Fs.append(file, sb.toString());
			}
		}
		catch (IOException e)
		{
			log.warn("Unable to write log in {}", dir, e);
		}
	}

	/** Makes sure the day's file exists and starts with the current header; an older format is moved aside. */
	private void prepare(Filepath file, LocalDate date) throws IOException
	{
		if (date.equals(verified) && file.exists())
		{
			return;
		}
		if (file.exists())
		{
			String first;
			try (BufferedReader r = Fs.reader(file))
			{
				first = r.readLine();
			}
			if (!header.equals(first))
			{
				file.moveTo(dir.joinSegment(date + ".old-" + System.currentTimeMillis() + ".csv"), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		if (!file.exists())
		{
			Fs.write(file, header + NL);
		}
		verified = date;
	}

	static String csv(String s)
	{
		if (s == null)
		{
			return "";
		}
		if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0)
		{
			return '"' + s.replace("\"", "\"\"") + '"';
		}
		return s;
	}
}
