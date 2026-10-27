package de.braandn.config;

import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;

public final class ConfigVersion2Migration implements ConfigMigration {

  private static final List<String> NEW_PATHS =
      List.of("spawner.removal-behavior", "messages.spawner-destroyed");

  @Override
  public int fromVersion() {
    return 1;
  }

  @Override
  public int toVersion() {
    return 2;
  }

  @Override
  public boolean apply(YamlConfiguration liveConfig, YamlConfiguration defaults) {
    boolean changed = false;
    for (String path : NEW_PATHS) {
      changed |= ConfigManager.copyMissingPath(liveConfig, defaults, path);
    }
    return changed;
  }
}
