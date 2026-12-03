package com.tileheatmap;

import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Compact JSON for {@link TileData}: zero and empty fields are not written, and unknown fields
 * are skipped when reading, so old and new files stay readable in both directions.
 */
class TileDataAdapter extends TypeAdapter<TileData>
{
	@Override
	public void write(JsonWriter out, TileData t) throws IOException
	{
		if (t == null)
		{
			out.nullValue();
			return;
		}
		out.beginObject();
		out.name("x").value(t.x);
		out.name("y").value(t.y);
		out.name("p").value(t.p);
		num(out, "steps", t.steps);
		num(out, "ticks", t.ticks);
		if (t.xp != null && !t.xp.isEmpty())
		{
			out.name("xp").beginObject();
			for (Map.Entry<String, Long> e : t.xp.entrySet())
			{
				out.name(e.getKey()).value(e.getValue());
			}
			out.endObject();
		}
		if (t.kills != null && !t.kills.isEmpty())
		{
			out.name("kills").beginObject();
			for (Map.Entry<Integer, Integer> e : t.kills.entrySet())
			{
				out.name(String.valueOf(e.getKey())).value(e.getValue());
			}
			out.endObject();
		}
		items(out, "loot", t.loot);
		num(out, "lootValue", t.lootValue);
		items(out, "lootVal", t.lootVal);
		num(out, "lootHa", t.lootHa);
		items(out, "gathered", t.gathered);
		num(out, "gatherValue", t.gatherValue);
		num(out, "deaths", t.deaths);
		num(out, "dmgDealt", t.dmgDealt);
		num(out, "dmgTaken", t.dmgTaken);
		num(out, "tpIn", t.tpIn);
		num(out, "tpOut", t.tpOut);
		num(out, "msgs", t.msgs);
		num(out, "sailOwn", t.sailOwn);
		num(out, "sailOther", t.sailOther);
		num(out, "sailTicks", t.sailTicks);
		num(out, "maxDrop", t.maxDrop);
		if (t.maxDropSkill != null)
		{
			out.name("maxDropSkill").value(t.maxDropSkill);
		}
		num(out, "bestVisit", t.bestVisit);
		num(out, "bestSession", t.bestSession);
		num(out, "sid", t.sid);
		num(out, "sx", t.sx);
		out.endObject();
	}

	private static void num(JsonWriter out, String name, long value) throws IOException
	{
		if (value != 0)
		{
			out.name(name).value(value);
		}
	}

	private static void items(JsonWriter out, String name, Map<Integer, Long> map) throws IOException
	{
		if (map == null || map.isEmpty())
		{
			return;
		}
		out.name(name).beginObject();
		for (Map.Entry<Integer, Long> e : map.entrySet())
		{
			out.name(String.valueOf(e.getKey())).value(e.getValue());
		}
		out.endObject();
	}

	@Override
	public TileData read(JsonReader in) throws IOException
	{
		if (in.peek() == JsonToken.NULL)
		{
			in.nextNull();
			return null;
		}
		TileData t = new TileData();
		in.beginObject();
		while (in.hasNext())
		{
			switch (in.nextName())
			{
				case "x":
					t.x = in.nextInt();
					break;
				case "y":
					t.y = in.nextInt();
					break;
				case "p":
					t.p = in.nextInt();
					break;
				case "steps":
					t.steps = in.nextInt();
					break;
				case "ticks":
					t.ticks = in.nextLong();
					break;
				case "xp":
					t.xp = new HashMap<>();
					in.beginObject();
					while (in.hasNext())
					{
						t.xp.put(in.nextName(), in.nextLong());
					}
					in.endObject();
					break;
				case "kills":
					t.kills = new HashMap<>();
					in.beginObject();
					while (in.hasNext())
					{
						t.kills.put(Integer.parseInt(in.nextName()), in.nextInt());
					}
					in.endObject();
					break;
				case "loot":
					t.loot = readItems(in);
					break;
				case "lootValue":
					t.lootValue = in.nextLong();
					break;
				case "lootVal":
					t.lootVal = readItems(in);
					break;
				case "lootHa":
					t.lootHa = in.nextLong();
					break;
				case "gathered":
					t.gathered = readItems(in);
					break;
				case "gatherValue":
					t.gatherValue = in.nextLong();
					break;
				case "deaths":
					t.deaths = in.nextInt();
					break;
				case "dmgDealt":
					t.dmgDealt = in.nextLong();
					break;
				case "dmgTaken":
					t.dmgTaken = in.nextLong();
					break;
				case "tpIn":
					t.tpIn = in.nextInt();
					break;
				case "tpOut":
					t.tpOut = in.nextInt();
					break;
				case "msgs":
					t.msgs = in.nextInt();
					break;
				case "sailOwn":
					t.sailOwn = in.nextInt();
					break;
				case "sailOther":
					t.sailOther = in.nextInt();
					break;
				case "sailTicks":
					t.sailTicks = in.nextLong();
					break;
				case "maxDrop":
					t.maxDrop = in.nextLong();
					break;
				case "maxDropSkill":
					t.maxDropSkill = in.nextString();
					break;
				case "bestVisit":
					t.bestVisit = in.nextLong();
					break;
				case "bestSession":
					t.bestSession = in.nextLong();
					break;
				case "sid":
					t.sid = in.nextInt();
					break;
				case "sx":
					t.sx = in.nextLong();
					break;
				default:
					in.skipValue();
					break;
			}
		}
		in.endObject();
		return t;
	}

	private static Map<Integer, Long> readItems(JsonReader in) throws IOException
	{
		Map<Integer, Long> map = new HashMap<>();
		in.beginObject();
		while (in.hasNext())
		{
			map.put(Integer.parseInt(in.nextName()), in.nextLong());
		}
		in.endObject();
		return map;
	}
}
