package de.braandn.config;

import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;

/** Renames the plugin in the default reload messages, leaving customized messages alone. */
public final class ConfigVersion3Migration implements ConfigMigration {

  private static final Map<String, String> OLD_DEFAULTS =
      Map.of(
          "messages.commands.reload.success", "&aMajesticSpawners reloaded successfully.",
          "messages.commands.reload.failure",
              "&cFailed to reload MajesticSpawners. Check console.");

  @Override
  public int fromVersion() {
    return 2;
  }

  @Override
  public int toVersion() {
    return 3;
  }

  @Override
  public boolean apply(YamlConfiguration liveConfig, YamlConfiguration defaults) {
    boolean changed = false;
    for (Map.Entry<String, String> entry : OLD_DEFAULTS.entrySet()) {
      String path = entry.getKey();
      String newDefault = defaults.getString(path);
      if (newDefault != null && entry.getValue().equals(liveConfig.getString(path))) {
        liveConfig.set(path, newDefault);
        changed = true;
      }
    }
    return changed;
  }
}
