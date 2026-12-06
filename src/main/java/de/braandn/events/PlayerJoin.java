package de.braandn.events;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.LegacyTags;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

public class PlayerJoin implements Listener {

  @EventHandler
  public void onPlayerJoin(PlayerJoinEvent e) {
    LegacyTags.migrate(e.getPlayer().getInventory());
    SpawnersPlugin.getInstance().getVersionChecker().notifyIfOutdated(e.getPlayer());
  }

}
