package de.braandn.utils;

import java.util.Locale;
import org.bukkit.configuration.ConfigurationSection;

public enum RemovalMode {
  PROTECT,
  DROP,
  DESTROY;

  /** Reads a mode from the config; missing or unknown values fall back to {@link #PROTECT}. */
  public static RemovalMode fromConfig(ConfigurationSection config, String path) {
    String raw = config.getString(path);
    if (raw == null) {
      return PROTECT;
    }
    try {
      return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ignored) {
      return PROTECT;
    }
  }
}
