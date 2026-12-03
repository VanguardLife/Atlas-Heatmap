package com.tileheatmap;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.client.util.Filepath;

/**
 * File helpers on top of RuneLite's {@link Filepath}, which keeps every access inside the
 * plugin's own data folder. All text is UTF-8.
 */
final class Fs
{
	private Fs()
	{
	}

	static String read(Filepath file) throws IOException
	{
		try (InputStream in = file.openInputStream())
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	static BufferedReader reader(Filepath file) throws IOException
	{
		return new BufferedReader(new InputStreamReader(file.openInputStream(), StandardCharsets.UTF_8));
	}

	static void write(Filepath file, String text) throws IOException
	{
		file.write(text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
	}

	static void append(Filepath file, String text) throws IOException
	{
		try (OutputStream out = file.openOutputStream(StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE))
		{
			out.write(text.getBytes(StandardCharsets.UTF_8));
		}
	}

	/** The files directly inside a folder whose names end with {@code suffix}, sorted by name. */
	static List<Filepath> list(Filepath dir, String suffix) throws IOException
	{
		if (!dir.isDirectory())
		{
			return Collections.emptyList();
		}
		try (Stream<Filepath> s = dir.walk(1))
		{
			List<Filepath> out = s.filter(p -> !p.equals(dir) && p.isFile() && p.getFileName().endsWith(suffix))
				.sorted()
				.collect(Collectors.toCollection(ArrayList::new));
			return out;
		}
	}

	/** The folders directly inside {@code dir}, by name; empty when it doesn't exist. */
	static List<Filepath> listDirs(Filepath dir) throws IOException
	{
		if (!dir.isDirectory())
		{
			return Collections.emptyList();
		}
		try (Stream<Filepath> s = dir.walk(1))
		{
			return s.filter(p -> !p.equals(dir) && p.isDirectory())
				.sorted()
				.collect(Collectors.toCollection(ArrayList::new));
		}
	}

	static Filepath sibling(Filepath file, String suffix)
	{
		return file.getParent().joinSegment(file.getFileName() + suffix);
	}

	/**
	 * Writes to a temp file first, keeps the previous version as .bak, then swaps the new file in
	 * atomically - a crash or power cut mid-write can never leave a half-written data file behind.
	 */
	static void writeSafely(Filepath target, String content) throws IOException
	{
		Filepath tmp = sibling(target, ".tmp");
		write(tmp, content);
		if (target.exists())
		{
			target.copyTo(sibling(target, ".bak"), StandardCopyOption.REPLACE_EXISTING);
		}
		try
		{
			tmp.moveTo(target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (AtomicMoveNotSupportedException e)
		{
			tmp.moveTo(target, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
