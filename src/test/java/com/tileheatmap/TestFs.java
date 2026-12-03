package com.tileheatmap;

import java.nio.file.Path;
import net.runelite.client.util.Filepath;

/** Tests work with temporary folders; the plugin works with RuneLite's Filepath. */
final class TestFs
{
	private TestFs()
	{
	}

	static Filepath fp(Path path)
	{
		return Filepath.Unchecked.getRooted(path);
	}

	static Path path(Filepath file)
	{
		return Filepath.Unchecked.getPath(file);
	}
}
