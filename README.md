![Servers](https://img.shields.io/bstats/servers/30568)
![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11%20%2F%2026.1.1%20%2F%2026.2%20%2F%2026.3-brightgreen)
![Java](https://img.shields.io/badge/Java-21%20%2F%2025-orange)
![Releases](https://img.shields.io/github/v/release/Braandn/Spawners)
![License](https://shields.io/github/license/Braandn/Spawners)

# Spawners

Spawners is a Paper and Folia plugin that turns mob spawners into stackable blocks. They produce loot and XP virtually, so there are no mobs and no entity lag. Players collect everything through a GUI.

Inspired by DonutSMP, not an official clone. Used on survival, lifesteal and SMP servers.

## Features

- Custom spawner items with a mob type and a packed amount
- Stacked spawners: matching spawners merge into one placed block with one owner, one storage and one XP pool
- Virtual loot per mob type, set in `drops.yml`
- Virtual XP with optional per-mob ranges
- GUI for storage, loot, XP and stack management
- Owner access modes: `normal`, `view-only` and `blocked`
- Removal behavior per cause (player break, explosion, entity change): protect, drop or destroy
- Crafting recipes that change a spawner's type
- Spawner data saved in SQLite
- Production only while the chunk is loaded, processed per chunk (region scheduler on Folia)

## Setup

See [SETUP.md](SETUP.md) for installation, configuration, commands and permissions.

## Compatibility

Folia is supported.

- Minecraft `1.21.11` with Paper `1.21.11-R0.1-SNAPSHOT` and Java `21`
- Minecraft `26.1.1` with Paper `26.1.1.build.14-alpha` and Java `25`
- Minecraft `26.2` with Paper `26.2.build.135-stable` and Java `25`
- Minecraft `26.3` with Paper `26.3.build.273-stable` and Java `25`

Keywords: DonutSMP spawner plugin, stacked spawners, virtual spawners, lifesteal, SMP.

## License

This project is licensed under the GNU General Public License v3.0.
See [LICENSE](LICENSE).
