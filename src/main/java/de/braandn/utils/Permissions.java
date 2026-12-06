package de.braandn.utils;

import org.bukkit.permissions.Permissible;

/** Permission nodes of the plugin, each also accepted under its pre-rename name. */
public final class Permissions {

  public static final String COMMAND = "spawners.command";
  public static final String GIVE = "spawners.give";
  public static final String RELOAD = "spawners.reload";
  public static final String UPDATE_NOTIFY = "spawners.update-notify";

  private static final String PREFIX = "spawners.";
  private static final String LEGACY_PREFIX = "majesticspawners.";

  private Permissions() {}

  /**
   * Checks the node. An explicit setting of the node wins, then an explicit setting of its legacy
   * {@code majesticspawners.*} counterpart (so legacy negations are honored), then the default.
   */
  public static boolean has(Permissible holder, String node) {
    if (holder.isPermissionSet(node)) {
      return holder.hasPermission(node);
    }
    String legacy = LEGACY_PREFIX + node.substring(PREFIX.length());
    if (holder.isPermissionSet(legacy)) {
      return holder.hasPermission(legacy);
    }
    return holder.hasPermission(node);
  }
}
