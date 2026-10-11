package de.braandn.config;

import org.bukkit.configuration.file.YamlConfiguration;

public interface ConfigMigration {

  int fromVersion();

  int toVersion();

  boolean apply(YamlConfiguration liveConfig, YamlConfiguration defaults);
}
