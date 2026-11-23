package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.RemovalMode;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.event.Event;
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

  /**
   * The mode is read once per event at HIGHEST and reused at MONITOR, so a config reload between
   * the two cannot leave a destroyed block behind with orphaned data.
   */
  private final Map<Event, RemovalMode> decisions = Collections.synchronizedMap(new WeakHashMap<>());

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromBlockExplode(BlockExplodeEvent e) {
    protectFromExplosion(e, e.blockList());
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromEntityExplode(EntityExplodeEvent e) {
    protectFromExplosion(e, e.blockList());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnBlockExplode(BlockExplodeEvent e) {
    releaseExplodedSpawners(e, e.getExplosionResult(), e.blockList());
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnEntityExplode(EntityExplodeEvent e) {
    releaseExplodedSpawners(e, e.getExplosionResult(), e.blockList());
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void protectFromEntityChangeBlock(EntityChangeBlockEvent e) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    Block block = e.getBlock();
    SpawnerData data = findRemovableData(plugin, block, e.getTo());
    if (data == null) {
      return;
    }

    if (shouldProtect(decide(e, plugin, ENTITY_CHANGE_PATH), block, data)) {
      e.setCancelled(true);
    }
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void releaseOnEntityChangeBlock(EntityChangeBlockEvent e) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    RemovalMode recorded = decisions.remove(e);
    Block block = e.getBlock();
    SpawnerData data = findRemovableData(plugin, block, e.getTo());
    if (data == null) {
      return;
    }

    release(plugin, block, data, releaseMode(recorded) == RemovalMode.DROP);
  }

  private void protectFromExplosion(Event event, List<Block> blocks) {
    if (blocks.isEmpty()) {
      return;
    }

    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    blocks.removeIf(
        block -> {
          SpawnerData data = findRemovableData(plugin, block, Material.AIR);
          return data != null
              && shouldProtect(decide(event, plugin, EXPLOSION_PATH), block, data);
        });
  }

  private void releaseExplodedSpawners(
      Event event, ExplosionResult result, List<Block> blocks) {
    RemovalMode recorded = decisions.remove(event);
    if (blocks.isEmpty()
        || (result != ExplosionResult.DESTROY && result != ExplosionResult.DESTROY_WITH_DECAY)) {
      return;
    }

    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    boolean drop = releaseMode(recorded) == RemovalMode.DROP;
    for (Block block : blocks) {
      SpawnerData data = findRemovableData(plugin, block, Material.AIR);
      if (data != null) {
        release(plugin, block, data, drop);
      }
    }
  }

  private RemovalMode decide(Event event, SpawnersPlugin plugin, String path) {
    return decisions.computeIfAbsent(event, key -> RemovalMode.fromConfig(plugin.getConfig(), path));
  }

  /**
   * A block that is really being removed must never keep its data, so a protect decision that no
   * longer holds (another plugin re-added the block) falls back to dropping.
   */
  private static RemovalMode releaseMode(RemovalMode recorded) {
    return recorded == RemovalMode.DESTROY ? RemovalMode.DESTROY : RemovalMode.DROP;
  }

  /**
   * Protect keeps the block as is. Drop needs the block's region to spawn the loot and the
   * region of every storage editor to flush their pending edits, so otherwise it is protected.
   */
  private static boolean shouldProtect(RemovalMode mode, Block block, SpawnerData data) {
    return mode == RemovalMode.PROTECT
        || (mode == RemovalMode.DROP
            && (!Bukkit.isOwnedByCurrentRegion(block.getLocation())
                || !SpawnerGUI.canFlushStorageSyncs(data)));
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
    SpawnerGUI.flushStorageSyncs(data);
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
