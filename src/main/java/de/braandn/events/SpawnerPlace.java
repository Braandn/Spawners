package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import java.util.ArrayList;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;

public class SpawnerPlace implements Listener {

  private record Placement(String type, int amount) {}

  /** Validates the placement. Nothing is registered here because other plugins may still cancel. */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onBlockPlace(BlockPlaceEvent e) {
    Block block = e.getBlock();
    if (block.getType() != Material.SPAWNER) {
      return;
    }

    Placement placement = readPlacement(e.getItemInHand());
    if (placement == null) {
      return;
    }

    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    String spawnerId =
        SpawnerData.buildId(
            block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    if (placement.amount() > plugin.getMaxSpawnerStack()
        || plugin.getSpawnerCache().containsKey(spawnerId)) {
      e.setCancelled(true);
    }
  }

  /** Registers the spawner once the placement went through. */
  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onBlockPlaced(BlockPlaceEvent e) {
    Block block = e.getBlock();
    if (block.getType() != Material.SPAWNER || !e.canBuild()) {
      return;
    }

    Placement placement = readPlacement(e.getItemInHand());
    if (placement == null) {
      return;
    }

    String spawnerType = placement.type();
    int stackAmount = placement.amount();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    Player player = e.getPlayer();

    String world = block.getWorld().getName();
    int bx = block.getX();
    int by = block.getY();
    int bz = block.getZ();
    int chunkX = block.getChunk().getX();
    int chunkZ = block.getChunk().getZ();
    String spawnerId = SpawnerData.buildId(world, bx, by, bz);

    SpawnerData data =
        new SpawnerData(
            spawnerId,
            world,
            chunkX,
            chunkZ,
            bx,
            by,
            bz,
            player.getUniqueId().toString(),
            spawnerType,
            stackAmount,
            0L,
            new ArrayList<>());

    if (!plugin.registerSpawner(data)) {
      return;
    }

    Bukkit.getRegionScheduler()
        .runDelayed(
            plugin,
            block.getLocation(),
            task -> {
              if (block.getType() != Material.SPAWNER) {
                return;
              }

              try {
                CreatureSpawner spawner = (CreatureSpawner) block.getState();
                spawner.setSpawnedType(EntityType.valueOf(spawnerType));
                SpawnerItem.applyPlacedSpawnerData(
                    spawner, spawnerType, stackAmount, player.getUniqueId().toString());
                spawner.update(true);
              } catch (IllegalArgumentException ignored) {
              }
            },
            1L);

    plugin.startChunkTicker(block.getWorld(), chunkX, chunkZ);
  }

  private static Placement readPlacement(ItemStack hand) {
    if (!SpawnerItem.isCustomSpawner(hand)) {
      return null;
    }

    String spawnerType = SpawnerItem.getSpawnerType(hand);
    if (spawnerType == null) {
      return null;
    }
    return new Placement(spawnerType, SpawnerItem.getSpawnerAmount(hand));
  }
}
