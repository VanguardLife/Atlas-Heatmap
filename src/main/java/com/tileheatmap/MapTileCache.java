package com.tileheatmap;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * World map images for the map window. Each image is downloaded once (only when the user has
 * allowed downloads) from the public mejrs/layers_osrs map project on GitHub and kept in
 * {@code <plugin data>/maptiles}, so the map works offline afterwards. Images that don't exist
 * (open sea, unmapped areas) are remembered with a small ".miss" marker.
 *
 * <p>Image z covers 256 / 2^z game tiles per side: z=3 is 32 tiles (8 px per tile), z=-2 is 1024 tiles.
 */
@Slf4j
class MapTileCache
{
	static final String URL = "https://raw.githubusercontent.com/mejrs/layers_osrs/master/mapsquares/-1/%d/%d_%d_%d.png";
	static final int MIN_Z = -2;
	static final int MAX_Z = 3;
	private static final long MISS_RETRY_MS = TimeUnit.DAYS.toMillis(7);
	private static final int MEMORY_IMAGES = 700;

	private final Supplier<Filepath> root;
	private final OkHttpClient http;
	private final ScheduledExecutorService io;
	private final BooleanSupplier downloadAllowed;
	private final Map<String, BufferedImage> memory = new LinkedHashMap<String, BufferedImage>(256, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest)
		{
			return size() > MEMORY_IMAGES;
		}
	};
	private final Set<String> pending = ConcurrentHashMap.newKeySet();
	private final Set<String> missing = ConcurrentHashMap.newKeySet();
	/** Called (on any thread) whenever a new image is available. */
	private volatile Runnable onLoaded = () -> { };

	MapTileCache(Supplier<Filepath> root, OkHttpClient http, ScheduledExecutorService io, BooleanSupplier downloadAllowed)
	{
		this.root = root;
		this.http = http;
		this.io = io;
		this.downloadAllowed = downloadAllowed;
	}

	void setOnLoaded(Runnable r)
	{
		onLoaded = r == null ? () -> { } : r;
	}

	private static String key(int z, int plane, int x, int y)
	{
		return z + "/" + plane + "_" + x + "_" + y;
	}

	/**
	 * @param load when not in memory: start loading it (from disk, or the internet if allowed)
	 * @return the image if it is in memory, else null
	 */
	BufferedImage get(int z, int plane, int x, int y, boolean load)
	{
		String key = key(z, plane, x, y);
		synchronized (memory)
		{
			BufferedImage img = memory.get(key);
			if (img != null || !load)
			{
				return img;
			}
		}
		if (!missing.contains(key) && pending.add(key))
		{
			io.execute(() -> load(z, plane, x, y, key));
		}
		return null;
	}

	private Filepath dir(int z)
	{
		Filepath r = root.get();
		return r == null ? null : r.join("maptiles", String.valueOf(z));
	}

	private void load(int z, int plane, int x, int y, String key)
	{
		try
		{
			Filepath dir = dir(z);
			if (dir == null)
			{
				pending.remove(key);
				return;
			}
			String name = plane + "_" + x + "_" + y;
			Filepath file = dir.joinSegment(name + ".png");
			if (file.isFile())
			{
				try (InputStream in = file.openInputStream())
				{
					store(key, ImageIO.read(in));
				}
				return;
			}
			Filepath miss = dir.joinSegment(name + ".miss");
			if (miss.exists() && System.currentTimeMillis() - miss.getLastModifiedTime().toMillis() < MISS_RETRY_MS)
			{
				missing.add(key);
				pending.remove(key);
				return;
			}
			if (!downloadAllowed.getAsBoolean())
			{
				pending.remove(key); // try again once downloads are allowed
				return;
			}
			download(z, plane, x, y, key, dir, name);
		}
		catch (Exception e)
		{
			log.debug("Unable to load map image {}", key, e);
			pending.remove(key);
		}
	}

	private void download(int z, int plane, int x, int y, String key, Filepath dir, String name)
	{
		Request request = new Request.Builder().url(String.format(URL, z, plane, x, y)).build();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				pending.remove(key);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (Response r = response)
				{
					ResponseBody body = r.body();
					dir.createDirectories();
					if (r.code() == 404)
					{
						Fs.write(dir.joinSegment(name + ".miss"), "");
						missing.add(key);
						pending.remove(key);
						return;
					}
					if (!r.isSuccessful() || body == null)
					{
						pending.remove(key);
						return;
					}
					byte[] bytes = body.bytes();
					// PNG signature check so an error page is never saved as an image
					if (bytes.length < 8 || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G')
					{
						pending.remove(key);
						return;
					}
					Filepath tmp = dir.joinSegment(name + ".png.tmp");
					tmp.write(bytes);
					tmp.moveTo(dir.joinSegment(name + ".png"), StandardCopyOption.REPLACE_EXISTING);
					store(key, ImageIO.read(new java.io.ByteArrayInputStream(bytes)));
				}
				catch (Exception e)
				{
					log.debug("Unable to save map image {}", key, e);
					pending.remove(key);
				}
			}
		});
	}

	private void store(String key, BufferedImage img)
	{
		if (img != null)
		{
			synchronized (memory)
			{
				memory.put(key, img);
			}
		}
		else
		{
			missing.add(key);
		}
		pending.remove(key);
		onLoaded.run();
	}

	/** Deletes every saved map image, so the map is downloaded fresh (after a game update). */
	void clear(Runnable done)
	{
		io.execute(() ->
		{
			try
			{
				Filepath r = root.get();
				if (r != null)
				{
					r.joinSegment("maptiles").deleteRecursively();
				}
			}
			catch (IOException e)
			{
				log.warn("Unable to delete saved map images", e);
			}
			synchronized (memory)
			{
				memory.clear();
			}
			missing.clear();
			pending.clear();
			if (done != null)
			{
				done.run();
			}
			onLoaded.run();
		});
	}

	/** Forgets in-memory "not available" results, e.g. after downloads were switched on. */
	void retry()
	{
		pending.clear();
	}
}
