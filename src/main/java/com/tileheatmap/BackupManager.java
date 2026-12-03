package com.tileheatmap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

/**
 * Zip backups of a profile: {@code <root>/backups/<profile>/backup-yyyyMMdd-HHmmss.zip}.
 * Each backup holds every region file, the name tables, sessions, drops, teleports, areas and
 * today's two logs, and is read back (CRC checked) before it is accepted.
 */
@Slf4j
final class BackupManager
{
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	private BackupManager()
	{
	}

	/**
	 * @param root the plugin's data folder
	 * @param keep number of backups to keep for this profile, 0 = unlimited
	 * @return the backup file
	 */
	static Filepath backup(DataStore store, Filepath root, int keep) throws IOException
	{
		Filepath outDir = root.join("backups", store.getProfileId());
		outDir.createDirectories();
		String stamp = LocalDateTime.now().format(STAMP);
		Filepath out = outDir.joinSegment("backup-" + stamp + ".zip");
		Filepath tmp = outDir.joinSegment("backup-" + stamp + ".zip.tmp");

		Filepath base = store.getDir();
		int written = 0;
		try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(tmp.openOutputStream())))
		{
			for (String name : new String[]{"profile.json", "names.json", "sessions.json", "drops.json", "teleports.json", "areas.json", "notable-drops.json", "ships.json", "deaths.json"})
			{
				written += add(zos, base.joinSegment(name), name);
			}
			for (Filepath p : Fs.list(base.joinSegment("regions"), ".json"))
			{
				written += add(zos, p, "regions/" + p.getFileName());
			}
			String today = LocalDate.now() + ".csv";
			written += add(zos, base.join("events", today), "events/" + today);
			written += add(zos, base.join("routes", today), "routes/" + today);
		}

		// read the whole archive back; a damaged zip fails its CRC check here
		int verified = 0;
		byte[] buf = new byte[65536];
		try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(tmp.openInputStream())))
		{
			while (zis.getNextEntry() != null)
			{
				while (zis.read(buf) != -1)
				{
					// drain
				}
				verified++;
			}
		}
		if (verified != written)
		{
			tmp.deleteIfExists();
			throw new IOException("backup verification failed: wrote " + written + " files, read back " + verified);
		}

		tmp.moveTo(out, StandardCopyOption.REPLACE_EXISTING);
		prune(outDir, keep);
		return out;
	}

	private static int add(ZipOutputStream zos, Filepath file, String entryName) throws IOException
	{
		if (!file.isFile())
		{
			return 0;
		}
		zos.putNextEntry(new ZipEntry(entryName));
		try (InputStream in = file.openInputStream())
		{
			in.transferTo(zos);
		}
		zos.closeEntry();
		return 1;
	}

	private static void prune(Filepath outDir, int keep)
	{
		if (keep <= 0)
		{
			return;
		}
		try
		{
			List<Filepath> backups = Fs.list(outDir, ".zip"); // timestamped names sort oldest first
			backups.removeIf(p -> !p.getFileName().startsWith("backup-"));
			for (int i = 0; i < backups.size() - keep; i++)
			{
				backups.get(i).deleteIfExists();
			}
		}
		catch (IOException e)
		{
			log.warn("Unable to prune old backups in {}", outDir, e);
		}
	}
}
