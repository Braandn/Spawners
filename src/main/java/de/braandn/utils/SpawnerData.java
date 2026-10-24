package de.braandn.utils;

import de.braandn.storage.SpawnerRecord;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.inventory.ItemStack;

public class SpawnerData {

  private final String spawnerId;
  private final String world;
  private final int chunkX;
  private final int chunkZ;
  private final int blockX;
  private final int blockY;
  private final int blockZ;

  private String ownerUuid;
  private String spawnerType;
  private int amount;
  private long experience;
  private List<ItemStack> inventory;
  private int totalItemCount;

  private transient boolean dirty;
  private transient boolean removed;
  private transient Runnable dirtyListener;
  private transient long mutationVersion;
  private transient long persistedVersion;
  private transient long queuedPersistVersion;

  public SpawnerData(
      String spawnerId,
      String world,
      int chunkX,
      int chunkZ,
      int blockX,
      int blockY,
      int blockZ,
      String ownerUuid,
      String spawnerType,
      int amount,
      long experience,
      List<ItemStack> inventory) {
    this.spawnerId = spawnerId;
    this.world = world;
    this.chunkX = chunkX;
    this.chunkZ = chunkZ;
    this.blockX = blockX;
    this.blockY = blockY;
    this.blockZ = blockZ;
    this.ownerUuid = ownerUuid;
    this.spawnerType = spawnerType;
    this.amount = amount;
    this.experience = experience;
    this.inventory = sanitizeInventory(inventory);
    this.totalItemCount = computeTotalItemCount(this.inventory);
    this.dirty = false;
    this.mutationVersion = 0L;
    this.persistedVersion = 0L;
    this.queuedPersistVersion = -1L;
  }

  public record Payout(int amount, List<ItemStack> items, long experience, boolean removed) {}

  public static String buildId(String world, int x, int y, int z) {
    return world + ":" + x + ":" + y + ":" + z;
  }

  public String getSpawnerId() {
    return spawnerId;
  }

  public String getWorld() {
    return world;
  }

  public int getChunkX() {
    return chunkX;
  }

  public int getChunkZ() {
    return chunkZ;
  }

  public int getBlockX() {
    return blockX;
  }

  public int getBlockY() {
    return blockY;
  }

  public int getBlockZ() {
    return blockZ;
  }

  public synchronized String getOwnerUuid() {
    return ownerUuid;
  }

  public synchronized String getSpawnerType() {
    return spawnerType;
  }

  public synchronized int getAmount() {
    return amount;
  }

  public synchronized long getExperience() {
    return experience;
  }

  public synchronized List<ItemStack> getInventory() {
    return List.copyOf(inventory);
  }

  public synchronized void setOwnerUuid(String ownerUuid) {
    this.ownerUuid = ownerUuid;
    markDirtyInternal();
  }

  public synchronized void setSpawnerType(String spawnerType) {
    this.spawnerType = spawnerType;
    markDirtyInternal();
  }

  public synchronized void setAmount(int amount) {
    this.amount = amount;
    markDirtyInternal();
  }

  public synchronized void setExperience(long experience) {
    this.experience = experience;
    markDirtyInternal();
  }

  public synchronized void setInventory(List<ItemStack> inventory) {
    this.inventory = sanitizeInventory(inventory);
    this.totalItemCount = computeTotalItemCount(this.inventory);
    markDirtyInternal();
  }

  public synchronized void clearInventory() {
    if (inventory.isEmpty()) {
      return;
    }

    inventory = new ArrayList<>();
    totalItemCount = 0;
    markDirtyInternal();
  }

  public synchronized boolean isRemoved() {
    return removed;
  }

  public synchronized void markRemoved() {
    removed = true;
  }

  public synchronized void addExperience(long delta) {
    if (removed || delta <= 0) {
      return;
    }
    experience = Long.MAX_VALUE - experience < delta ? Long.MAX_VALUE : experience + delta;
    markDirtyInternal();
  }

  /**
   * Takes one spawner from the stack. Returns null when this spawner was already removed. When the
   * last spawner is taken, the stored items and experience are paid out and the data is marked
   * removed.
   */
  public synchronized Payout takeOne() {
    if (removed) {
      return null;
    }
    if (amount > 1) {
      setAmount(amount - 1);
      return new Payout(1, List.of(), 0L, false);
    }
    return takeAll();
  }

  /**
   * Takes the whole stack with its stored items and experience and marks the data removed. Returns
   * null when this spawner was already removed.
   */
  public synchronized Payout takeAll() {
    if (removed) {
      return null;
    }
    removed = true;
    Payout payout = new Payout(Math.max(1, amount), List.copyOf(inventory), experience, true);
    clearInventory();
    setExperience(0L);
    return payout;
  }

  /** Adds up to {@code requested} spawners without exceeding {@code max}; returns the amount added. */
  public synchronized int tryAddAmount(int requested, int max) {
    if (removed) {
      return 0;
    }
    int added = Math.min(Math.max(0, requested), Math.max(0, max - Math.max(0, amount)));
    if (added > 0) {
      setAmount(amount + added);
    }
    return added;
  }

  public synchronized boolean isDirty() {
    return dirty;
  }

  public synchronized void setDirtyListener(Runnable dirtyListener) {
    this.dirtyListener = dirtyListener;
  }

  public synchronized void markDirty() {
    markDirtyInternal();
  }

  public synchronized void clearDirty() {
    persistedVersion = mutationVersion;
    queuedPersistVersion = persistedVersion;
    dirty = false;
  }

  public synchronized void markPersisted(long version) {
    persistedVersion = Math.max(persistedVersion, version);
    if (mutationVersion <= persistedVersion) {
      dirty = false;
      queuedPersistVersion = persistedVersion;
    } else {
      dirty = true;
    }
  }

  public synchronized boolean shouldQueuePersistence() {
    return dirty && queuedPersistVersion < mutationVersion;
  }

  public synchronized void markQueuedForPersistence(long version) {
    queuedPersistVersion = Math.max(queuedPersistVersion, version);
  }

  public synchronized long getMutationVersion() {
    return mutationVersion;
  }

  public synchronized int getTotalItemCount() {
    return totalItemCount;
  }

  public synchronized int addDrops(List<ItemStack> drops, int maxItems) {
    if (removed || drops == null || drops.isEmpty()) {
      return 0;
    }

    int currentTotal = totalItemCount;
    int limit = maxItems > 0 ? maxItems : Integer.MAX_VALUE;
    int overflow = 0;
    boolean addedAny = false;

    for (ItemStack drop : drops) {
      if (drop == null || drop.getType().isAir() || drop.getAmount() <= 0) {
        continue;
      }

      int remaining = drop.getAmount();

      for (int i = 0; i < inventory.size(); i++) {
        ItemStack existing = inventory.get(i);
        if (remaining <= 0) {
          break;
        }
        if (existing == null || !existing.isSimilar(drop)) {
          continue;
        }

        int maxStack = existing.getMaxStackSize();
        int free = Math.max(0, maxStack - existing.getAmount());
        if (free <= 0) {
          continue;
        }

        int add = Math.min(remaining, free);
        int space = limit - currentTotal;
        if (space <= 0) {
          overflow += remaining;
          remaining = 0;
          break;
        }

        add = Math.min(add, space);
        if (add <= 0) {
          continue;
        }

        ItemStack merged = existing.clone();
        merged.setAmount(existing.getAmount() + add);
        inventory.set(i, merged);
        currentTotal += add;
        remaining -= add;
        addedAny = true;
      }

      while (remaining > 0) {
        int space = limit - currentTotal;
        if (space <= 0) {
          overflow += remaining;
          break;
        }

        int maxStack = drop.getMaxStackSize();
        int add = Math.min(remaining, Math.min(maxStack, space));
        ItemStack toStore = drop.clone();
        toStore.setAmount(add);
        inventory.add(toStore);

        currentTotal += add;
        remaining -= add;
        addedAny = true;
      }
    }

    if (addedAny) {
      totalItemCount = currentTotal;
      markDirtyInternal();
    }
    return overflow;
  }

  public synchronized SpawnerRecord snapshot() {
    return SpawnerRecord.fromData(this);
  }

  private synchronized void markDirtyInternal() {
    dirty = true;
    mutationVersion++;
    if (dirtyListener != null) {
      dirtyListener.run();
    }
  }

  private List<ItemStack> sanitizeInventory(List<ItemStack> source) {
    List<ItemStack> sanitized = new ArrayList<>();
    if (source == null || source.isEmpty()) {
      return sanitized;
    }

    for (ItemStack item : source) {
      if (item == null || item.getType().isAir() || item.getAmount() <= 0) {
        continue;
      }
      sanitized.add(item.clone());
    }
    return sanitized;
  }

  private int computeTotalItemCount(List<ItemStack> items) {
    int total = 0;
    for (ItemStack stack : items) {
      if (stack != null) {
        total += stack.getAmount();
      }
    }
    return total;
  }
}
