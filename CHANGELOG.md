# Changelog

## [Unreleased]

### Changes

- Ship one jar, `Spawners-<version>.jar`, for Minecraft 1.21.11, 26.1.1, 26.2 and 26.3 instead of one jar per Minecraft version. Delete the old `Spawners-<mc version>.jar` before starting.
- Log the detected Minecraft version, server software and Java version at startup.

## [2.0.0] - 2026-12-11

### Breaking changes

- Renamed the plugin to Spawners; plugins that `depend` or `softdepend` on `MajesticSpawners` must update.
- Renamed the jar to `Spawners-<mc version>.jar`.
- Delete the old MajesticSpawners jar before starting.
- Moved the data folder to `plugins/Spawners` automatically.
- Changed the main command to `/spawners`; the old aliases still work.
- Changed permissions to `spawners.*`; `majesticspawners.*` is still accepted.
- Changed the `spawner.removal-behavior` default to protect for custom spawners.
- Limited spawner storage editing to one player at a time.
- Made spawner placing and breaking respect cancellations by other plugins.

### Changes

- Added Folia support.
- Added Minecraft 26.2 and 26.3 support.
- Added versioned `config.yml` migration (config version `3`).
- Added migration of old item and block tags, the data folder (with database backup) and default messages.
- Added `spawner.removal-behavior` to choose protect, drop or destroy per cause.
- Fixed storage GUI item duplication and stale GUIs.
- Fixed spawner stack and storage duplication cases.
- Fixed orphaned spawner data after unsafe breaks, explosions and Wither damage.
- Fixed spawner data loss on failed database reads and writes.
- Fixed spawner XP values to match vanilla and split XP payouts into capped orb batches.
- Fixed smaller GUI, config and update check issues.
- Improved performance of spawner ticking, placing, breaking and chunk loading.

## [1.0.2] - 2026-04-04

- Added support for Minecraft `26.1.1` / Paper `26.1.1.build.14-alpha`.
- Added bStats metrics reporting support.
- Removed the deprecated `HIDE_ITEM_SPECIFICS` item flag because it is no longer available on newer Paper builds.

## [1.0.1] - 2026-03-29

- Added a GitHub release version checker that periodically looks for newer plugin versions.
- Added join-time update notifications for server operators with a direct download link when an update is available.

## [1.0.0] - 2026-03-27

- First release of Majestic-Spawners.
