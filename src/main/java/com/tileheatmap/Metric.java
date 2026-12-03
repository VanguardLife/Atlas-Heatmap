package com.tileheatmap;

public enum Metric
{
	STEPS("Steps", false),
	TIME("Time spent", false),
	XP_TOTAL("XP (all skills)", false),
	XP_SKILL("XP (selected skill)", false),
	XP_PER_HOUR("XP per hour", true),
	KILLS("Kills", false),
	LOOT_VALUE("Loot value (GE)", false),
	LOOT_HA("Loot value (high alch)", false),
	GATHERED("Resources gathered", false),
	GP_PER_HOUR("GP per hour (loot + gathered)", true),
	DAMAGE_DEALT("Damage dealt", false),
	DAMAGE_TAKEN("Damage taken", false),
	DEATHS("Deaths", false),
	TELEPORTS("Teleports", false),
	MESSAGES("Messages sent", false),
	SAILING("Sailing (all ships)", false),
	SAILING_OWN("Sailing (your ships)", false),
	SAILING_OTHER("Sailing (other ships)", false),
	MOVEMENT("Movement (on foot + sailing)", false),
	BEST_XP_DROP("Biggest single XP drop", true),
	BEST_VISIT_XP("Most XP in one stay", true),
	BEST_SESSION_XP("Most XP in one session", true);

	private final String label;
	/** Peak metrics (rates, records) are combined across planes with max instead of being added up. */
	final boolean peak;

	Metric(String label, boolean peak)
	{
		this.label = label;
		this.peak = peak;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
