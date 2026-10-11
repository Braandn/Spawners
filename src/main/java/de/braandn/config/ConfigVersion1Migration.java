package de.braandn.config;

import org.bukkit.configuration.file.YamlConfiguration;

public final class ConfigVersion1Migration implements ConfigMigration {

  @Override
  public int fromVersion() {
    return 0;
  }

  @Override
  public int toVersion() {
    return 1;
  }

  @Override
  public boolean apply(YamlConfiguration liveConfig, YamlConfiguration defaults) {
    return ConfigManager.copyMissingDefaults(liveConfig, defaults);
  }
}
