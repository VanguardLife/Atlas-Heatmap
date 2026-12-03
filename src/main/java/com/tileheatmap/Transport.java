package com.tileheatmap;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What kind of transport a "travel" teleport was, from what was clicked ("Spirit tree", "Fairy
 * ring", "Ferryman Sathwood", "Climb-down Ladder", ...), and which small icon shows it on the map.
 */
enum Transport
{
	FAIRY_RING("Fairy ring", TransportIcons.ITEM, 772, "fairy ring|zanaris"),
	SPIRIT_TREE("Spirit tree", TransportIcons.ITEM, 5317, "spirit tree"),
	MUSHTREE("Mushtree", TransportIcons.ITEM, 2970, "mushtree|magic mushtree"),
	PORTAL("Portal", TransportIcons.GLYPH, 0, "portal|nexus|teleport crystal|obelisk|jewellery box|ornate|teleport platform|pedestal"),
	MINECART("Minecart", TransportIcons.SPRITE, Transport.TRANSPORTATION, "minecart|mine cart|cart conductor|train cart|keldagrim"),
	GLIDER("Gnome glider", TransportIcons.SPRITE, Transport.TRANSPORTATION, "glider|captain errdo|captain dalbur|captain bleemadge|captain klemfoodle|captain ninto|captain daerkin"),
	BALLOON("Balloon", TransportIcons.SPRITE, Transport.TRANSPORTATION, "balloon|assistant (serf|marrow|le smith|stan|brock)|auguste"),
	CANOE("Canoe", TransportIcons.SPRITE, Transport.TRANSPORTATION, "canoe"),
	CARPET("Magic carpet", TransportIcons.SPRITE, Transport.TRANSPORTATION, "rug merchant|magic carpet"),
	QUETZAL("Quetzal", TransportIcons.SPRITE, Transport.TRANSPORTATION, "quetzal|renu"),
	BOAT("Boat", TransportIcons.SPRITE, Transport.TRANSPORTATION,
		"boat|ship|ferry|ferryman|gangplank|captain|sailor|charter|trader crew|customs officer|monk of entrana|row|barge|skiff|sloop|raft|lady of the waves|veos|cabin boy|pirate|jetty|dock|lumdo|waydar|bentley|squire|cap'n"),
	SHORTCUT("Agility shortcut", TransportIcons.SPRITE, Transport.AGILITY_SHORTCUT,
		"shortcut|squeeze|crawl|jump|vault|balance|swing|climb-over|cross|rope swing|stepping stone|log balance|monkeybars|pipe|crevice|rocks|wall|fence|stile|strange floor"),
	STAIRS("Ladder / stairs", TransportIcons.GLYPH, 0,
		"ladder|stair|staircase|trapdoor|trap door|rope|climb|cave|entrance|tunnel|hole|passage|exit|door|gate|well|chasm|steps|lift|elevator|winch|mine|dungeon|crack|pit|tomb|crypt|hatch|manhole"),
	NPC("NPC", TransportIcons.SPRITE, Transport.TRANSPORTATION, ""),
	OTHER("Travel", TransportIcons.SPRITE, Transport.TRANSPORTATION, "");

	/** Game world-map icon "Transportation" (an arrow). */
	static final int TRANSPORTATION = 1504;
	/** Game world-map icon "Agility shortcut" (a green curved arrow). */
	static final int AGILITY_SHORTCUT = 1518;

	final String label;
	/** {@link TransportIcons#ITEM}, {@link TransportIcons#SPRITE} or {@link TransportIcons#GLYPH}. */
	final int iconType;
	/** Item id or sprite id, depending on {@link #iconType}. */
	final int iconId;
	private final Pattern words;

	Transport(String label, int iconType, int iconId, String words)
	{
		this.label = label;
		this.iconType = iconType;
		this.iconId = iconId;
		this.words = words.isEmpty() ? null : Pattern.compile("\\b(" + words + ")");
	}

	/**
	 * @param target what was clicked (object or NPC name)
	 * @param option the menu option ("Travel", "Climb-down", ...), may be empty
	 * @param npc    whether an NPC was clicked
	 */
	static Transport classify(String target, String option, boolean npc)
	{
		String t = TeleportTracker.clean(target).toLowerCase(Locale.ROOT);
		String o = TeleportTracker.clean(option).toLowerCase(Locale.ROOT);
		// the thing clicked decides first; the option only when the name says nothing
		for (Transport tr : values())
		{
			if (tr.words != null && tr != SHORTCUT && tr.words.matcher(t).find())
			{
				return tr;
			}
		}
		if (SHORTCUT.words.matcher(o).find() && !o.startsWith("climb-up") && !o.startsWith("climb-down") && !o.startsWith("climb "))
		{
			return SHORTCUT;
		}
		if (STAIRS.words.matcher(o).find())
		{
			return STAIRS;
		}
		return npc ? NPC : OTHER;
	}

	/** Same, from a stored route name (when the option and NPC flag are no longer known). */
	static Transport ofName(String name)
	{
		return classify(name, "", false);
	}
}

/** Kinds of transport icon. Kept outside the enum so the enum constants can use them. */
final class TransportIcons
{
	static final int ITEM = 0;
	static final int SPRITE = 1;
	static final int GLYPH = 2;

	private TransportIcons()
	{
	}
}
