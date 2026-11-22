package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.RemovalMode;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public class SpawnerBreak implements Listener {

  /**
   * Decides whether the break goes ahead and shapes the vanilla drops. Nothing irreversible happens
   * here: other plugins can still cancel the event, so the stack is only paid out at MONITOR.
   */
  @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
  public void onBlockBreak(BlockBreakEvent e) {
    Block block = e.getBlock();
    if (block.getType() != Material.SPAWNER) {
      return;
    }

    Player player = e.getPlayer();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    boolean unsafe = isUnsafeBreak(plugin, player);
    SpawnerData data = findData(plugin, block);

    if (data != null && data.isRemoved()) {
      e.setCancelled(true);
      return;
    }

    if (unsafe && data == null) {
      e.setDropItems(false);
      e.setExpToDrop(0);
      return;
    }

    if (removalMode(plugin, unsafe) == RemovalMode.PROTECT) {
      e.setCancelled(true);
      SpawnerItem.sendConfiguredMessage(player, "messages.no-silktouch");
      return;
    }

    e.setDropItems(false);
    e.setExpToDrop(0);
  }

  /** Pays out or destroys the spawner once no other plugin cancelled the break. */
  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onBlockBreakApplied(BlockBreakEvent e) {
    Block block = e.getBlock();
    if (block.getType() != Material.SPAWNER) {
      return;
    }

    Player player = e.getPlayer();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    boolean unsafe = isUnsafeBreak(plugin, player);
    SpawnerData data = findData(plugin, block);

    if (unsafe && data == null) {
      SpawnerItem.sendConfiguredMessage(player, "messages.no-silktouch");
      return;
    }

    RemovalMode mode = removalMode(plugin, unsafe);
    if (mode == RemovalMode.PROTECT) {
      return;
    }

    SpawnerData.Payout payout = null;
    if (data != null) {
      payout = data.takeAll();
      if (payout == null) {
        return;
      }
    }

    if (mode == RemovalMode.DESTROY) {
      plugin.unregisterSpawner(data.getSpawnerId());
      SpawnerItem.sendConfiguredMessage(player, "messages.spawner-destroyed");
      return;
    }

    CreatureSpawner state =
        needsBlockState(data) && block.getState() instanceof CreatureSpawner cs ? cs : null;
    String spawnerType = resolveSpawnerType(state, data);
    int packedAmount = resolvePackedAmount(state, data);
    Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);

    block.getWorld().dropItemNaturally(dropLoc, SpawnerItem.buildSpawnerItem(spawnerType, packedAmount));

    if (payout != null) {
      SpawnerRemoval.dropPayout(block.getWorld(), dropLoc, payout);
      plugin.unregisterSpawner(data.getSpawnerId());
    }
  }

  private boolean isUnsafeBreak(SpawnersPlugin plugin, Player player) {
    boolean silkNeeded = plugin.getConfig().getBoolean("spawner.silktouch-needed", true);
    boolean creative = player.getGameMode() == GameMode.CREATIVE;
    boolean hasSilk = hasSilkTouch(player.getInventory().getItemInMainHand());
    return silkNeeded && !creative && !hasSilk;
  }

  private RemovalMode removalMode(SpawnersPlugin plugin, boolean unsafe) {
    return unsafe
        ? RemovalMode.fromConfig(plugin.getConfig(), "spawner.removal-behavior.player-break")
        : RemovalMode.DROP;
  }

  private SpawnerData findData(SpawnersPlugin plugin, Block block) {
    String spawnerId =
        SpawnerData.buildId(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    return plugin.getSpawnerCache().get(spawnerId);
  }

  private boolean needsBlockState(SpawnerData data) {
    return data == null || data.getSpawnerType() == null || data.getSpawnerType().isEmpty();
  }

  private String resolveSpawnerType(CreatureSpawner cs, SpawnerData data) {
    if (data != null && data.getSpawnerType() != null && !data.getSpawnerType().isEmpty()) {
      return data.getSpawnerType();
    }

    if (cs != null) {
      String pdcType =
          cs.getPersistentDataContainer()
              .get(SpawnersPlugin.SPAWNER_TYPE_KEY, PersistentDataType.STRING);
      if (pdcType != null && !pdcType.isEmpty()) {
        return pdcType;
      }
      if (cs.getSpawnedType() != null) {
        return cs.getSpawnedType().name();
      }
    }

    return "PIG";
  }

  private int resolvePackedAmount(CreatureSpawner cs, SpawnerData data) {
    if (data != null) {
      return Math.max(1, data.getAmount());
    }

    if (cs != null) {
      Integer pdcAmount =
          cs.getPersistentDataContainer()
              .get(SpawnersPlugin.SPAWNER_AMOUNT_KEY, PersistentDataType.INTEGER);
      if (pdcAmount != null) {
        return Math.max(1, pdcAmount);
      }
    }

    return 1;
  }

  private boolean hasSilkTouch(ItemStack tool) {
    if (tool == null || tool.getType() == Material.AIR) {
      return false;
    }
    return tool.containsEnchantment(Enchantment.SILK_TOUCH);
  }
}
