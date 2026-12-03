# Atlas Heatmap

A RuneLite plugin that records what happens on every tile you stand on (where you walk, train,
kill, loot, teleport, die and sail) and shows it all as heatmaps on a full world map in its own
window. Everything stays on your own PC.

## Getting started

1. Install **Atlas Heatmap** from the Plugin Hub and play as usual; tracking starts at login.
2. Click the heat icon in the RuneLite side panel and press **Open map window**.
3. Optional: press **Download map images** in that window to see the world map under the heatmap
   (see *Privacy and network* below). Without it the heatmap is shown on a dark background.

The game itself is left alone: nothing is drawn in the game unless you turn it on (see *In game*).

## What it records

Per tile:

- **Steps** – how many times you stepped on it (tiles you run *through* count too)
- **Time** – game ticks spent standing on it
- **XP** – every XP drop, split per skill, plus XP/hour while standing there
- **XP records** – biggest single XP drop, most XP in one uninterrupted stay, most XP in one session
- **Kills** – which NPCs you killed there, and how many
- **Loot** – every item, with its GE value *and* its high alchemy value, both saved at the moment it
  dropped (custom values you set replace the GE price, which is how untradeables get a value)
- **Resources gathered** – logs, ore, fish, gems, crops and hunter catches with their value,
  including items that go straight into a fish barrel, log basket, gem bag, coal bag or herb sack
- **GP/hour** – loot plus gathered value per hour on the tile
- **Damage** dealt and taken, **deaths**, and **teleports** – from where to where, and how: the
  item used, worn or from the inventory (ring, amulet, tablet, scroll, cape, ... with its destination
  when it can be seen; charges are ignored, so every ring of dueling is "Ring of dueling"), the
  spell, the minigame teleport, travel (boats such as to Tempoross, ladders, portals, fairy rings:
  kept short – just what was clicked), or a death respawn. Travel is sorted into fairy ring, spirit
  tree, mushtree, portal, minecart, glider, balloon, canoe, magic carpet, quetzal, boat / ship, agility
  shortcut, stairs & ladders, or "talked to an NPC", each with its own small icon
- **Agility shortcuts** – every use of a shortcut (walls, logs, stepping stones, pipes, rocks, ...),
  from where to where, kept with the teleports but not counted as teleports
- **Deaths** – where you died and to what ("Died to Vorkath"), or which player killed you; where you
  **killed another player**; and, for hardcore (group) ironmen, **where hardcore status was lost**
- **Messages sent** – where you said something in public, private, friends, clan or group chat
- **Sailing** – the tiles your ship sailed over (including the ones crossed mid-tick), kept apart
  from walking, and split into **your own ships** and **other players' ships**

Per account:

- **Sessions** – login to logout (a relog within 10 minutes continues the session): time, XP per
  skill, kills, GE and alch value of loot, deaths, teleports, messages, tiles sailed
- **Drop tables** – per monster / chest: kills, every item received, how often, GE and alch value
- **Notable drops** – every drop worth at least 10k (setting *Notable drop value*), with when,
  where and from what. Drops from before this list existed are filled in from the event logs.
- **Deaths & PvP** – every death with who or what did it, every player you killed, and the moment
  hardcore status was lost (also noticed at the next login when it happened while the plugin wasn't
  running). Deaths from before this list existed are filled in from the event logs.
- **Ships** – each of your ships by type, and other players' ships together: tiles sailed, time, last used
- **Route** and **event log** – daily CSV files with where you were every tick and every single XP
  drop, kill, loot item, gathered item, hit, death, teleport and shortcut, with timestamps

## Privacy and network

- Only your own character is tracked, and everything is saved in RuneLite's own folder on your PC
  (`.runelite/plugin-data/atlas-heatmap`). Nothing is uploaded or sent anywhere.
- Other players' names are only kept for your own deaths and kills: who killed you, and whom you
  killed. Chat messages are only counted per tile; what you wrote is never saved.
- GE prices come from the price list RuneLite already keeps; high alch values come from the game's
  item data. No price lookups are made.
- The only download is world map pictures for the map window, from GitHub
  (raw.githubusercontent.com, the public mejrs/layers_osrs map project). It is **off by default**
  and only happens after you allow it (with a warning); GitHub sees your IP address, nothing else
  is sent. Downloaded pictures are kept, so the map works offline afterwards.

## In game

The heatmap lives in the map window. The only thing added to the client is the side panel;
everything else is an opt-in setting under *In-game display*:

| Where | What |
| --- | --- |
| Side panel (heat icon) | Current session with XP/hour and GP/hour, account totals, *Open map window*, *Save now*, *Back up now* |
| World map heatmap | Heatmap drawn tile-exact over the game's world map (off by default) |
| Ground heatmap | Colours the tiles around you (off by default) |
| Minimap heatmap | The same on the minimap (off by default) |
| Current tile panel | Stats of the tile you're standing on (off by default) |
| Shift + right-click → *Tile stats* | Inspect any tile: its stats go in the tile panel for a minute and are printed in chat (off by default) |

*Heatmap shows* in the settings picks what the heatmaps are coloured by: time, steps, XP (all or
one skill), XP/hour, kills, loot (GE or high alch), gathered, GP/hour, damage dealt or taken,
deaths, teleports, messages sent, sailing (all / your ships / other ships), movement (walking +
sailing), or one of the XP records.

## Map window

*Open map window* in the side panel opens a separate window with the heatmap on a full world map.
It opens centred on where you are standing (marked with the "you are here" arrow); *Go to my
position* jumps back there.

**Character** (at the top of the window) lists every character with data on this computer, most
recently played first, with the one you're logged in on marked. Pick another to see its heatmap,
sessions, loot, teleports and deaths, even while you play a different character or are logged
out. Each account is kept apart by the game's own account id, so a name change doesn't split its
data, and special game modes (Leagues, Deadman, ...) are listed as separate characters.

- **Map** – pick the *Period* (all time, today, last 7 / 30 days, or one session), what to show
  (with a skill / monster / item filter), the plane and the colour scale; click a tile for its full
  breakdown; *Hottest tiles*; *Save map as image*. *Map style*: **Navy** (default – the map in dark
  blues so the heatmap colours stand out), original colours, or dimmed. Switches for world map
  pictures, region grid, saved areas, teleport lines, teleport icons, the route, and:
  - **Place labels** (on by default) – the game's own world map labels (over 1,000: regions, seas,
    towns, landmarks, and dungeon areas on their own floors). Zoomed out only the regions and seas
    are named; as you zoom in they make way for their towns, then the smaller places. *Labels*
    (Fewer / Normal / More) sets how soon each appears and how much room they keep around them.
  - **Deaths & PvP** – the game's gravestone where you died, the player-killer skull where a player
    killed you, a loot key where you killed a player, and the red hardcore helmet where that status
    was lost; deaths close together are grouped like teleport icons. Hover for who, when and where.
  - **Activity icons** – where you earned a fair amount of XP, a skill icon with what you did there
    ("Woodcutting · Willow logs") and, on hover, the XP, XP/hour and items or kills
  - **Loot markers** – the item icon where each notable drop was received; hover for when, from
    what, and its GE and alch value
  - **Group teleport icons** – zoomed out, teleport and shortcut icons close together become one
    icon: the most used one with the next peeking out behind, a small circle with how many spots
    it holds and a **×N** for their uses together. Hover for what's in it; click it to zoom in until
    they come apart. From 8 pixels per tile up, every icon sits on its own tile.
  - **Spread out icons** – icons that would cover each other are moved apart, with a thin line back
    to their tile (turn off to keep every icon exactly on its tile)
- **Route + replay** – for a period: the path you walked (white) and sailed (cyan), with play /
  pause, speed and a scrubber. With *Mark deaths* on, deaths, player kills and the loss of hardcore
  status show as small icons under the scrubber; click one to replay from just before it.
- **Sessions** – every session, sortable by newest / most XP / best XP per hour / most GP /
  longest. Click one to map only that session and replay it. A session where hardcore status was
  lost says so in red.
- **Loot** – *Notable drops* of the period, newest first (click one to see where on the map); *All
  loot*; then per monster or chest: kills, GE and alch, GE per kill, every item with quantity, drop
  rate, GE and alch value. Sort by GE, high alch, best of the two, "alch beats GE by most" or
  quantity; the higher of GE and alch is green.
- **Teleports** – *How*: every teleport method with how often it was used and how many uses went to
  each destination. *Where*: every destination with its number of uses and the most used way of
  getting there (click one to go there on the map). Switches per kind (items, spells, minigames,
  travel, shortcuts, death, other). The icon of the item, spell or kind of transport sits where you left from,
  with a **×N** badge for how often it was used, and shows whether or not lines are drawn. Lines
  are gently curved (or straight, or hidden), coloured by kind – items gold, spells blue, minigames
  green, travel teal, shortcuts orange, deaths red, other grey – fade in from where you left and end in an arrow;
  busier routes are thicker. Lines to dungeons and instances (which sit far off the surface map) are
  hidden by default.
- **Sailing** – show where you sailed on your own ships, on other players' ships, both, or sailing
  together with walking, plus a table of your ships.
- **Areas** – hold **Shift** and drag on the map to select a rectangle and get everything
  recorded inside it; name and save areas. Also ranks the 64×64 map regions.

**Map pictures.** The plugin can't use the game's own map images, so the pictures come from the
public mejrs/layers_osrs map project on GitHub. They are only downloaded after you allow it (the
*Download map images* button in the window, or the setting *Map window → Download map images*),
one picture the first time you look at an area, and are then kept in the plugin's data folder so
the map works offline. After a game update changes the map, *Update map images* deletes them so
they download fresh as you look around. Without them the window shows the heatmap on a dark background.

## Settings worth knowing

- **Custom item values** – one per line: `Ancient shard = 50k`, `Clue scroll (hard) = 150000`,
  `21034 = 1.2m` (item id). Overrides the GE price; this is how untradeables get a value.
- **Only track listed items** – ignore all loot that isn't in that list.
- **Kill/loot tile** – record kills on the tile you stand on (default) or the tile the NPC is on.
- **Session gap** – how long a logout may last before the next login counts as a new session.
- **Log every hit** – turn off to keep damage totals but not write each hit to the event log.
- **Log unknown gathering** – writes chat lines it couldn't match to an item to
  `unmatched-gathering.txt`, so unusual gathering messages can be added.
- **Track messages** / **Track sailing** – turn either off to stop recording it.
- **Notable drop value** – drops worth at least this much (GE or alch) go on the notable drops list
  and the map.
- Loot from chests, pickpocketing, clues etc. comes from RuneLite's *Loot Tracker* plugin, so keep that enabled.

## Data files

Everything is in `.runelite/plugin-data/atlas-heatmap`, as plain JSON and CSV files you can open
yourself:

```
profiles/<account>/
  profile.json            account name
  names.json              npc and item names, high alch values
  sessions.json           one entry per session
  drops.json              drop tables
  teleports.json          teleports: from -> to, by method, with counts
  areas.json              areas saved in the map window
  notable-drops.json      drops above the notable value, with time and tile
  ships.json              tiles sailed and time per ship
  deaths.json             deaths (and who did it), player kills, loss of hardcore status
  regions/12850.json      one file per 64x64 map region, all tiles in it (+ .bak = previous version)
  events/2026-11-23.csv   every single event, one file per day
  routes/2026-11-23.csv   where you were, one row per stay on a tile
backups/<account>/backup-20261123-183000.zip
maptiles/                 world map pictures (only when downloads are allowed)
```

- `events/*.csv`: `time,epochMs,tick,world,session,type,x,y,plane,id,name,amount,value,source`
  with type XP, KILL, LOOT, GATHER, DMG_DEALT, DMG_TAKEN, DEATH, PK_KILL, HC_LOST, TP_OUT, TP_IN or
  MSG (the channel is in `name`; what you wrote is not saved). DEATH rows name the killer, with
  their combat level as the id and PLAYER or NPC as the source.
- `routes/*.csv`: `epochSec,x,y,plane,ticks,kind` with kind w (walked onto), r (ran through),
  t (teleported in), l (logged in here), c (still standing here), o (sailed over on your own
  ship), s (sailed over on another player's ship).

## Safety

- Changed files are written every 60 s (configurable), on logout / world hop, and when the client closes.
- Files are written to a temp file and swapped in, and the previous version is kept as `.bak`.
  A file that fails to load is moved to `profiles/<account>/corrupt/` and the `.bak` is used instead.
- Every 30 minutes (configurable) the account's data and today's two logs are zipped into
  `backups/` and the zip is read back to verify it. Backups are only made when something changed.
  The newest 200 are kept by default (0 = keep all).

**Restoring a backup:** close RuneLite, then unzip the chosen backup over `profiles/<account>/`.

## Limits

- Running covers two tiles per tick; the in-between tile is worked out from the start and end tile,
  so on an L-shaped move it can be one tile off.
- A kill is counted when an NPC you damaged dies (or drops loot for you). Bosses that don't "die"
  in the normal way are only counted through their loot.
- Gathering combines items entering your inventory with gathering XP and the game's gathering
  messages ("You catch some shrimps.", "You get some oak logs.", ...). A message whose item didn't
  reach the inventory counts as gone into a storage container (marked `storage` in the event log).
  Gathering with neither an inventory change nor a message (dense essence, for example) isn't counted.
- A teleport is any jump of 10 or more tiles in one tick, so entering or leaving an instance counts too.
  How it happened comes from the last thing you clicked before it (up to 18 seconds before, or after
  choosing a destination in a dialog). A destination picked with a number key instead of a click is
  missed, so the item is shown without its destination.
- Per-hour rates need at least a minute on the tile.
- Loot and gathered value is the price at the moment you got the item.
- Transport icons are the item that works it (a dramen staff for fairy rings, a spirit seed for
  spirit trees), the game's own map symbol, or a small drawn symbol. NPC head pictures can't be
  loaded by plugins, so travel by talking to an NPC uses the map's transport arrow.
- Place labels are the game's own world map labels, read once from the game cache and built into
  the plugin (`places.tsv`), so labels added by later game updates appear after the list is refreshed.
- An agility shortcut counts when, after clicking it, you move next to it while doing an agility
  move (an animation or a pose other than walking or running), or hop 3+ tiles at once; it ends
  when you stand still or walk on. Long shortcuts that move you 10+ tiles at once are caught like
  teleports. Shortcuts are recognised from RuneLite's own list of agility shortcuts.
- Who killed you is whoever was attacking you in the last ~10 seconds (a player before an NPC), so
  in a crowded multi-combat fight it's a best guess. A player kill is a player you hit in the last
  ~30 seconds dying. Hardcore status loss is read from the game's account type changing from
  hardcore to plain ironman.
- Sailing is followed through the ship you're standing on; whether a ship is yours comes from the
  game's ship ownership. Ships are told apart by type, so two of your ships of the same type are
  counted together.

## Building from source

Needs JDK 11. `./gradlew build` builds and tests the plugin; `./gradlew run` starts RuneLite in
developer mode with the plugin loaded.

## License

BSD 2-Clause, see [LICENSE](LICENSE).
