package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.LegacyTags;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Moves spawner items carrying pre-rename tags to the current keys when players meet them. */
public class LegacyItemMigration implements Listener {

  private final SpawnersPlugin plugin;

  public LegacyItemMigration(SpawnersPlugin plugin) {
    this.plugin = plugin;
  }

  @EventHandler(ignoreCancelled = true)
  public void onInventoryOpen(InventoryOpenEvent e) {
    Inventory inventory = e.getInventory();
    if (isMigratableByThisThread(inventory, e.getPlayer())
        && inventory.contains(Material.SPAWNER)) {
      LegacyTags.migrate(inventory);
    }
  }

  /** The item entity is left alone; the player's inventory is migrated after the pickup. */
  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onPickup(EntityPickupItemEvent e) {
    if (!(e.getEntity() instanceof Player player)
        || e.getItem().getItemStack().getType() != Material.SPAWNER) {
      return;
    }

    player
        .getScheduler()
        .runDelayed(plugin, task -> LegacyTags.migrate(player.getInventory()), null, 1L);
  }

  /** Only container blocks of this region and the viewer's own ender chest; never plugin GUIs. */
  private static boolean isMigratableByThisThread(Inventory inventory, InventoryHolder viewer) {
    InventoryHolder holder = inventory.getHolder(false);
    if (inventory.getType() == InventoryType.ENDER_CHEST) {
      return viewer instanceof Player player
          && (player.equals(holder) || inventory.equals(player.getEnderChest()));
    }

    if (holder instanceof BlockState || holder instanceof DoubleChest) {
      Location location = inventory.getLocation();
      return location != null && Bukkit.isOwnedByCurrentRegion(location);
    }
    return false;
  }
}
