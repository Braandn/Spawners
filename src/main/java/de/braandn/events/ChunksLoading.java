package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import java.util.List;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

public class ChunksLoading implements Listener {

  @EventHandler
  public void chunkLoad(ChunkLoadEvent event) {
    Chunk chunk = event.getChunk();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    List<SpawnerData> spawnersInChunk =
        plugin.getSpawnersInChunk(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());

    plugin.startChunkTicker(chunk.getWorld(), chunk.getX(), chunk.getZ());
    for (SpawnerData data : spawnersInChunk) {
      syncPlacedSpawnerPdc(chunk, data);
    }
  }

  @EventHandler
  public void chunkUnload(ChunkUnloadEvent event) {
    Chunk chunk = event.getChunk();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    List<SpawnerData> spawnersInChunk =
        plugin.getSpawnersInChunk(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());

    plugin.stopChunkTicker(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
    for (SpawnerData data : spawnersInChunk) {
      plugin.flushSpawner(data);
    }
  }

  @EventHandler
  public void worldUnload(WorldUnloadEvent event) {
    SpawnersPlugin.getInstance().stopWorldTickers(event.getWorld().getName());
  }

  private void syncPlacedSpawnerPdc(Chunk chunk, SpawnerData data) {
    Block block = chunk.getWorld().getBlockAt(data.getBlockX(), data.getBlockY(), data.getBlockZ());
    if (block.getType() != Material.SPAWNER) {
      return;
    }
    if (!(block.getState() instanceof CreatureSpawner spawner)) {
      return;
    }

    SpawnerItem.applyPlacedSpawnerData(
        spawner, data.getSpawnerType(), data.getAmount(), data.getOwnerUuid());
    spawner.update(true);
  }
}
