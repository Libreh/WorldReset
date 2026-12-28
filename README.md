# World Reset

Reset the server world without closing the server, using command, timer or custom predicate.
The timer can be stopped using /worldreset stop or a stop predicate.

Make world spawn be set near a specific biome or structure, fine-tune player state resets, and change world pool size.

Optionally run each world as a speedrun: a timer that starts on first input, shared lives, game over and victory screens, and spectator deaths.

Integrates with [Fabric Permissions API](https://github.com/lucko/fabric-permissions-api) (used by [LuckPerms](https://modrinth.com/plugin/luckperms), [PlayerRoles](https://modrinth.com/mod/player-roles)), [Predicate API](https://github.com/Patbox/PredicateAPI) for custom predicates, and [Placeholder API](https://placeholders.pb4.eu/) for placeholders.

## Commands and permissions

| Command | Permission | Description                                                              |
|---|---|--------------------------------------------------------------------------|
| /worldreset reset [seed] | worldreset.reset | Resets the world (optional seed, "random" supported). A given seed is built first, then the reset follows |
| /worldreset reload | worldreset.reload | Reloads configuration                                                    |
| /worldreset timer <duration> | worldreset.timer | Sets the reset timer (e.g. "5m", "300s")                                 |
| /worldreset stop | worldreset.stop | Stops the timer                                                          |
| /worldreset seed <seed> | worldreset.seed | Sets the seed (supports "random")                                        |
| /worldreset spawn none | worldreset.spawn | Disables spawn near                                                      |
| /worldreset spawn structure <id> | worldreset.spawn | Spawns near a structure (e.g. "minecraft:stronghold")                    |
| /worldreset spawn biome <id> | worldreset.spawn | Spawns near a biome (e.g. "minecraft:plains")                            |
| /worldreset spawn offset <blocks> | worldreset.spawn | Block offset from the target location                                    |
| /worldreset spawn require_surface <bool> | worldreset.spawn | Requires a surface block for spawning                                    |
| /worldreset triggers list [stop\|reset] | worldreset.triggers | Lists triggers (default: both)                                           |
| /worldreset triggers clear [stop\|reset] | worldreset.triggers | Clears triggers (default: both)                                          |
| /worldreset triggers remove <stop\|reset> <index> | worldreset.triggers | Removes a trigger by index                                               |
| /worldreset triggers add <stop\|reset> portal <block> [from] [to] [require_all_players] | worldreset.triggers | Adds a portal enter trigger (from/to: dimensions, e.g. minecraft:overworld) |
| /worldreset triggers add <stop\|reset> death <entity> [count] [per_player] | worldreset.triggers | Adds an entity death trigger (count: deaths needed, default 1)            |
| /worldreset triggers add <stop\|reset> item <item> [count] [require_all_players] | worldreset.triggers | Adds an item collected trigger (count: items needed, default 1)          |
| /worldreset triggers add <stop\|reset> advancement <id> [require_all_players] | worldreset.triggers | Adds an advancement trigger                                              |
| /worldreset start | worldreset.start | Ends the current run and starts a new one in a fresh world |
| /worldreset backup list | worldreset.backup | Lists the backups of past worlds, newest first |
| /worldreset backup restore <name> | worldreset.backup | Swaps the current world for a copy of a backup |
| /worldreset lives <count> | worldreset.lives | Sets the shared lives per run (0 disables lives) |
| /reset [seed] | worldreset.reset | Alias for /worldreset reset                                              |

`/wr` is an alias for `/worldreset`. All permissions default to operator level 2.

Durations support seconds (`15`/`15s`), minutes (`3m`), hours (`2h`), days (`7d`), and combinations (`1h30m`).

### Restoring backups

Restoring works like a reset: players are moved to the restored world's spawn, `reset_on_load` applies, and the speedrun timer starts over. The backup itself is kept. Only the worlds are backed up, not inventories, advancements or statistics.

## Configuration

```json5
{
  // Don't touch!
  "config_version": 12,
  // The worlds a reset creates
  "world": {
    // Supports long, string, or "random" seed
    "seed": "random",
    // Configure spawn location
    "spawn_near": {
      // Type of spawn: "none", "structure", or "biome"
      "type": "none",
      // Target structure or biome (e.g. "minecraft:stronghold", "minecraft:plains")
      "target": "",
      // Block offset from the target location
      "offset": 0,
      // Whether to require a surface block for spawning
      "require_surface": false
    },
    // Spoofs custom worldreset:dimension id to show vanilla minecraft:dimension id
    // This is useful for compatibility with shaders which rely on vanilla dimensions ids
    // If enabled players are teleported to worldreset:lobby to avoid chunks bleeding into eachother
    // If disabled players are immediately teleported to next pooled world which is slightly faster
    "spoof_dimension": true
  },
  // Worlds generated ahead of time, so a reset is instant
  "pool": {
    // Number of worlds kept preloaded for instant resets. If 0, each world is built once a reset is asked for
    "size": 1,
    // Generate pooled worlds on fewer threads while someone is playing, so the current world stays smooth.
    // The next world takes longer to be ready; a queued reset lifts it
    "throttle": true,
    // Chunk radius to preload per world (number, or percentage of view distance e.g. "50%")
    "preload_distance": "4",
    // Make a queued reset wait until all of that terrain is loaded. If false it goes ahead once the area around
    // spawn is loaded, and players may see terrain loading in further out
    "finish_preload_before_reset": false
  },
  // Copies of past worlds in <world>/backups
  "backups": {
    // How many past resets to keep in <world>/backups, each with all three dimensions. The oldest are deleted
    // first (0 disables backups)
    "limit": 10,
    // Runs shorter than this are deleted instead of backed up (e.g. "90s", "5m"; "0s" backs up every run)
    "min_time": "1m"
  },
  // What happens during a run and how it ends
  "run": {
    // Show a speedrun timer on the action bar. It starts once any player moves or looks around after a reset
    // and stops on a stop trigger. The time is always tracked for placeholders, this only toggles the display
    "speedrun_timer": false,
    // "vanilla": normal death screen and respawn
    // "spectator": no death screen, the player drops their items and spectates until the next reset
    "death_handling": "vanilla",
    // Shared lives per run, every player death uses one and the run ends as game over at 0 (0 disables lives)
    "lives": 0,
    // Triggers that stop the countdown timer early
    "stop_triggers": [
      {
        "type": "worldreset:portal_enter",
        "block": "minecraft:end_portal",
        "from": "minecraft:the_end",
        "require_all_players": false
      },
      {
        "type": "worldreset:advancement",
        "advancement": "minecraft:nether/uneasy_alliance",
        "require_all_players": false
      }
    ],
    // Shown when a reset trigger fires or lives run out. Title and subtitle support Placeholder API
    // placeholders and Text Placeholder formatting (e.g. "<red><bold>")
    "game_over": {
      "enabled": false,
      "title": "<red><bold>Game Over!",
      "subtitle": "%worldreset:final_time%",
      // Switch every player in the game worlds to spectator
      "spectator": true
    },
    // When enabled, a stop trigger ends the run as a victory instead of only stopping the timers
    "victory": {
      "enabled": false,
      "title": "<gold><bold>Victory!",
      "subtitle": "%worldreset:final_time%",
      "spectator": false
    }
  },
  // When the next reset happens
  "reset": {
    // Reset automatically once a run ends; if false, players wait until someone runs /worldreset start
    "auto_reset": true,
    // Seconds to count down before the automatic reset (0 resets immediately)
    "auto_reset_delay": 0,
    // Triggers that immediately reset the world
    "reset_triggers": [
      {
        "type": "worldreset:entity_death",
        "entity": "minecraft:player",
        "filter": {
          "type": "entity",
          "value": {
            "minecraft:type_specific/player": {
              "gamemode": ["survival"]
            }
          }
        }
      }
    ],
    // Enable timer countdown sounds
    "countdown_sounds": true,
    // Enable restart chat message
    "restart_message": true
  },
  // Reset player state on world reset
  "reset_on_load": {
    // Remove all potion effects
    "effects": true,
    // Reset health, air supply, fire, and velocity
    "health": true,
    // Reset food level and saturation
    "hunger": true,
    // Reset all game statistics
    "statistics": true,
    // Reset all advancements
    "advancements": true,
    // Reset XP levels, points, and score
    "experience": true,
    // Clear inventory and ender chest contents
    "inventory": true,
    // Reset recipe knowledge
    "recipes": true,
    // Reset player attributes (health boost, speed, etc.)
    "attributes": true,
    // Gamemode applied to each player after reset (overrides hardcore spectator lock); "none" to skip
    "gamemode": "survival",
    // Set time of day in game ticks (0-24000, -1 to disable)
    "time_of_day": 1000,
    // Reset weather to clear
    "clear_weather": true,
    // Remove every scoreboard objective on reset (includes objectives owned by datapacks and other mods)
    "clear_scoreboard": true,
    // Remove every team on reset, along with their members, colors and options
    "clear_teams": false
  }
}
```

Trigger types (used in both `stop_triggers` and `reset_triggers`):
- `worldreset:portal_enter` - triggers when a player enters a portal block
  - `block`: optional, the portal block identifier (e.g. `minecraft:end_portal`); any portal block if omitted
  - `from`: optional, the dimension the player leaves (e.g. `minecraft:overworld` for stronghold portal, `minecraft:the_end` for exit portal)
  - `to`: optional, the dimension the player arrives in. The end credits portal has no destination yet when it fires, so use `from` to match beating the game
  - `require_all_players`: if true, all players must enter; if false, any player (default: false)
  - `filter`: optional [Predicate API](https://github.com/Patbox/PredicateAPI) predicate for player-level matching
- `worldreset:entity_death` - triggers when an entity dies
  - `entity`: the entity type identifier (e.g. `minecraft:ender_dragon`)
  - `count`: optional, how many matching deaths are needed (default: 1)
  - `per_player`: if true, `count` is per player instead of a server-wide total (default: false). Only meaningful for players, since other entities die once
  - `filter`: optional Predicate API predicate for entity-level matching
- `worldreset:item` - triggers when a player has collected an item, by any means (pickup, crafting, `/give`)
  - `item`: the item identifier (e.g. `minecraft:diamond`)
  - `count`: optional, how many of the item the player must hold at once (default: 1)
  - `require_all_players`: if true, all players must collect it; if false, any player (default: false)
  - `filter`: optional Predicate API predicate for player-level matching
- `worldreset:advancement` - triggers when a player earns an advancement
  - `advancement`: the advancement identifier (e.g. `minecraft:end/kill_dragon`)
  - `require_all_players`: if true, all players must earn it; if false, any player (default: false)
  - `filter`: optional Predicate API predicate for player-level matching

Example with a filter (only counts survival players entering the end portal):
```json5
{
  "type": "worldreset:portal_enter",
  "block": "minecraft:end_portal",
  "require_all_players": true,
  "filter": {
    "type": "entity",
    "value": {
      "condition": "minecraft:entity_properties",
      "predicate": { "gamemode": "survival" }
    }
  }
}
```

## Placeholders

Available anywhere [Placeholder API](https://placeholders.pb4.eu/) is supported (scoreboards, tab lists, chat), as well as in the game over and victory titles:

| Placeholder | Value |
|---|---|
| `%worldreset:time%` | Speedrun time of the current run (`HH:MM:SS`) |
| `%worldreset:final_time%` | Time the run ended at, empty while it is still going |
| `%worldreset:deaths%` | Player deaths this run |
| `%worldreset:lives%` | Configured lives, empty when lives are disabled |
| `%worldreset:lives_left%` | Lives remaining this run, empty when lives are disabled |
| `%worldreset:countdown%` | Time until the next reset (`MM:SS`), empty when no countdown is running |
| `%worldreset:state%` | `waiting`, `running`, `game_over` or `victory` |

Lives are counted separately from `reset_triggers`. The default player death reset trigger ends the run on the first death, so remove it when using lives.
The speedrun timer is not saved, so after a server restart it waits for input again.

## Credits
- [The World Resets every 5 Minutes, Can we beat it?](https://www.youtube.com/watch?v=--IQ56rqYhE) [inspiration]
- [WorldReset (Bukkit plugin)](https://modrinth.com/plugin/worldreset) [inspiration]
