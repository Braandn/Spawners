package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.RemovalMode;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.ItemStack;

/** Handles custom spawners that are removed by explosions or by entities changing the block. */
public class SpawnerRemoval implements Listener {

  private static final String EXPLOSION_PATH = "spawner.removal-behavior.explosion";
  private static final String ENTITY_CHANGE_PATH = "spawner.removal-behavior.entity-change";

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromBlockExplode(BlockExplodeEvent e) {
    protectFromExplosion(e.blockList());
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromEntityExplode(EntityExplodeEvent e) {
    protectFromExplosion(e.blockList());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnBlockExplode(BlockExplodeEvent e) {
    releaseExplodedSpawners(e.blockList());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnEntityExplode(EntityExplodeEvent e) {
    releaseExplodedSpawners(e.blockList());
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromEntityChangeBlock(EntityChangeBlockEvent e) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    Block block = e.getBlock();
    if (findRemovableData(plugin, block, e.getTo()) == null) {
      return;
    }

    if (shouldProtect(RemovalMode.fromConfig(plugin.getConfig(), ENTITY_CHANGE_PATH), block)) {
      e.setCancelled(true);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnEntityChangeBlock(EntityChangeBlockEvent e) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    Block block = e.getBlock();
    SpawnerData data = findRemovableData(plugin, block, e.getTo());
    if (data == null) {
      return;
    }

    switch (RemovalMode.fromConfig(plugin.getConfig(), ENTITY_CHANGE_PATH)) {
      case DROP -> release(plugin, block, data, true);
      case DESTROY -> release(plugin, block, data, false);
      case PROTECT -> {}
    }
  }

  private void protectFromExplosion(List<Block> blocks) {
    if (blocks.isEmpty()) {
      return;
    }

    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    RemovalMode mode = RemovalMode.fromConfig(plugin.getConfig(), EXPLOSION_PATH);
    blocks.removeIf(
        block ->
            findRemovableData(plugin, block, Material.AIR) != null && shouldProtect(mode, block));
  }

  private void releaseExplodedSpawners(List<Block> blocks) {
    if (blocks.isEmpty()) {
      return;
    }

    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    RemovalMode mode = RemovalMode.fromConfig(plugin.getConfig(), EXPLOSION_PATH);
    if (mode == RemovalMode.PROTECT) {
      return;
    }

    for (Block block : blocks) {
      SpawnerData data = findRemovableData(plugin, block, Material.AIR);
      if (data != null) {
        release(plugin, block, data, mode == RemovalMode.DROP);
      }
    }
  }

  /**
   * Protect keeps the block as is. Drop needs the block's region to spawn the loot, so a block
   * owned by another region is protected instead.
   */
  private static boolean shouldProtect(RemovalMode mode, Block block) {
    return mode == RemovalMode.PROTECT
        || (mode == RemovalMode.DROP && !Bukkit.isOwnedByCurrentRegion(block.getLocation()));
  }

  /** Returns the live data of a custom spawner block that is about to become {@code newType}. */
  private static SpawnerData findRemovableData(
      SpawnersPlugin plugin, Block block, Material newType) {
    if (block.getType() != Material.SPAWNER || newType == Material.SPAWNER) {
      return null;
    }
    return findActiveData(plugin, block);
  }

  private static SpawnerData findActiveData(SpawnersPlugin plugin, Block block) {
    String spawnerId =
        SpawnerData.buildId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    SpawnerData data = plugin.getSpawnerCache().get(spawnerId);
    return data == null || data.isRemoved() ? null : data;
  }

  /**
   * Takes the spawner data atomically and unregisters it. When {@code drop} is set the stack item,
   * stored loot and experience are dropped at the block; otherwise they are lost. The block itself
   * is removed by the surrounding event.
   */
  private static void release(
      SpawnersPlugin plugin, Block block, SpawnerData data, boolean drop) {
    SpawnerData.Payout payout = data.takeAll();
    if (payout == null) {
      return;
    }

    if (drop) {
      World world = block.getWorld();
      Location loc = block.getLocation().add(0.5, 0.5, 0.5);
      world.dropItemNaturally(loc, SpawnerItem.buildSpawnerItem(data.getSpawnerType(), payout.amount()));
      dropPayout(world, loc, payout);
    }
    plugin.unregisterSpawner(data.getSpawnerId());
  }

  /** Drops the stored items and experience of a payout at the given location. */
  static void dropPayout(World world, Location loc, SpawnerData.Payout payout) {
    for (ItemStack item : payout.items()) {
      if (item != null) {
        world.dropItemNaturally(loc, item);
      }
    }

    if (payout.experience() > 0) {
      int xp = (int) Math.min(payout.experience(), Integer.MAX_VALUE);
      world.spawn(loc, ExperienceOrb.class, orb -> orb.setExperience(xp));
    }
  }
}
