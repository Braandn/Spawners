# Spawners Setup Guide

Overview: [README](README.md).

## Requirements

- Paper or Folia: `1.21.11` (Java 21), or `26.1.1`, `26.2`, `26.3` (Java 25)

## Installation

1. Download or build `Spawners-<version>.jar` (one jar for every supported Minecraft version) and put it in `plugins/`.
2. Start the server once to generate the files.
3. Edit `config.yml` and `drops.yml`.
4. Run `/spawners reload`, or restart.
5. Give spawners: `/spawners give Steve ZOMBIE` or `/spawners give Alex WITHER_SKELETON 25`.

The plugin checks GitHub for new releases every 24 hours and tells players with `spawners.update-notify` on join. It also reports anonymous bStats metrics.

### Upgrading from MajesticSpawners

The data folder, spawner items and permissions migrate automatically. Plugins that depend on the name `MajesticSpawners` must be updated to `Spawners`.

## How it works

- A placed custom spawner has an owner, mob type, stack size, storage and XP pool. It spawns no mobs.
- Spawners only produce while their chunk is loaded.
- Right-click opens the GUI to collect loot and XP, add a matching spawner, or take spawners out of the stack.
- A stack is one block with one owner, one storage and one XP pool.
- When the last spawner is removed, stored items and XP are dropped.
- `spawners.db` stores location, owner, type, stack size, XP and storage.

## Config

All files are in `plugins/Spawners/`: `config.yml`, `drops.yml` and `spawners.db` (spawner data, generated).

### config.yml

```yml
config-version: 3          # migrated automatically, do not edit
spawner:
  processing-interval-ticks: 20   # how often each loaded chunk is processed
  tick-interval-ticks: 400        # ticks per spawn cycle per spawner, higher is slower
  save-interval-seconds: 60       # how often changed spawners are saved
  max-items-per-spawner: 15000    # stored items, extra loot is discarded
  max-spawner-stack: 500          # max stack size of one placed spawner
  silktouch-needed: true          # Silk Touch required to mine a custom spawner
  removal-behavior:
    player-break: protect
    explosion: protect
    entity-change: protect
  collect-xp: true                # show the XP button in the GUI
  non-owner-access: "normal"      # normal, view-only or blocked
  xp-ranges: {}
```

`non-owner-access`: `normal` is full access, `view-only` lets others browse, `blocked` stops them opening it.

`removal-behavior` applies to custom spawners that are removed without a normal Silk Touch break:

- `player-break`: a player breaks it without Silk Touch (only used when `silktouch-needed` is true)
- `explosion`: TNT, creepers, beds, respawn anchors and other explosions
- `entity-change`: an entity changes the block, such as a Wither

Each cause takes one value:

- `protect`: the block stays and nothing changes
- `drop`: the spawner item (full stack), stored loot and XP drop
- `destroy`: the block is removed and the stack, loot and XP are lost

Vanilla spawners are not affected.

Other sections in `config.yml`: `spawner-item`, `messages`, `main-gui`, `storage-gui`, `confirm-gui` and `stack-gui`. They hold item names, messages and GUI layouts (slots, names, lore, materials). Colour codes use `&`.

### XP ranges

`spawner.xp-ranges` accepts `5`, `"3-6"`, `[3, 6]` or `{ min: 3, max: 6 }`:

```yml
spawner:
  xp-ranges:
    ZOMBIE: "3-6"
    BLAZE: [6, 10]
    WITHER: 50
```

### drops.yml

```yml
drops:
  ZOMBIE:
    - material: ROTTEN_FLESH
      amount: "0-2"
    - material: IRON_INGOT
      amount: 1
      chance: 2.5
```

- `amount`: `2`, `"1-3"`, `"1..3"`, `[1, 3]` or `{ min: 1, max: 3 }`
- `chance` (optional, percent): `35`, `"35"`, `"35%"` or `0.35`. Values from `0` to `1` are multiplied by 100, so `0.35` is 35% and `1` is 100%. Without `chance` the drop is always rolled. A `chance` of 0 or less removes the entry.
- Mob type missing: the Paper loot table is used, with hardcoded fallback drops for some types.
- Mob type set to `[]`: no item drops, so the spawner only gives XP.

### Recipes

`recipes.type-change` lets players convert a base spawner into a typed spawner. Default:

```yml
recipes:
  type-change:
    enabled: true
    allow-base-input: "VANILLA_OR_SINGLE_CUSTOM"
    main:
      enabled: true
      shape: ["XEX", "NSN", "XNX"]
      ingredients:
        X: "AIR"
        E: "ANY_SPAWN_EGG"
        N: "NETHER_STAR"
        S: "SPAWNER_BASE"
```

- `ANY_SPAWN_EGG` sets the result type from the egg. `SPAWNER_BASE` is the spawner being converted.
- `allow-base-input`: `VANILLA_ONLY` accepts only vanilla spawners, `VANILLA_OR_SINGLE_CUSTOM` also accepts a custom spawner with amount 1, `CUSTOM_ONLY` accepts only a custom spawner with amount 1.
- `overrides` define a separate recipe for one type with `result-type`, `shape` and `ingredients`. The default has one for `WITHER_SKELETON` using a Wither Skeleton Skull.

## Commands and permissions

`/spawners` has the aliases `/majesticspawners` and `/mspawners`.

- `/spawners reload` reloads `config.yml` (including migration), `drops.yml`, XP ranges, recipes, the processing and save tasks and open GUIs.
- `/spawners give <player> <type> [amount]` gives a custom spawner. The player must be online, `amount` defaults to 1 and must be from 1 to `spawner.max-spawner-stack`. A full inventory drops the item at the player's feet.

| Permission | Default | Note |
| --- | --- | --- |
| `spawners.command` | op | Grants `spawners.give` and `spawners.reload` |
| `spawners.give` | false | `/spawners give` |
| `spawners.reload` | false | `/spawners reload` |
| `spawners.update-notify` | op | Update message on join |

The old `majesticspawners.*` nodes are still accepted.

## Spawner types

Every living `EntityType` is accepted except `PLAYER` and `UNKNOWN`. The aliases `MUSHROOM_COW` (`MOOSHROOM`), `PIG_ZOMBIE` (`ZOMBIFIED_PIGLIN`) and `SNOWMAN` (`SNOW_GOLEM`) also work.

## Building

Java 21 (Gradle provisions it automatically if missing; the wrapper is included). The build compiles against the oldest supported Paper API (1.21.11) to Java 21 bytecode, so the jar runs on every supported version:

```bash
./gradlew clean build
```

Output: `build/libs/Spawners-<version>.jar`. `-Prevision=` sets the plugin version.

To check the sources against a newer Paper API (CI does this for every supported version), override the API and use Java 25. The jar still targets Java 21:

```bash
./gradlew clean build -PpaperVersion=26.3.build.273-stable -PjavaVersion=25
```

## Troubleshooting

- Not producing: the chunk is not loaded, the item was a plain vanilla spawner, the mob is set to `[]` in `drops.yml`, or storage is full.
- Player cannot break a spawner: `spawner.silktouch-needed` is on and they have no Silk Touch pickaxe, or `removal-behavior.player-break` is `protect`.
- Non-owner cannot open a spawner: `spawner.non-owner-access` is `blocked`.
- Non-owner can only browse: `spawner.non-owner-access` is `view-only`.
