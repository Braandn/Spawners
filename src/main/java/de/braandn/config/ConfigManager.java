package de.braandn.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public class ConfigManager {

  static final String CONFIG_FILE_NAME = "config.yml";
  static final String CONFIG_VERSION_PATH = "config-version";

  private final File dataFolder;
  private final Supplier<InputStream> defaultConfigSupplier;
  private final Logger logger;
  private final Map<Integer, ConfigMigration> migrations;
  private final int currentVersion;

  public ConfigManager(JavaPlugin plugin) {
    this(
        plugin.getDataFolder(),
        () -> plugin.getResource(CONFIG_FILE_NAME),
        plugin.getLogger(),
        List.of(
            new ConfigVersion1Migration(),
            new ConfigVersion2Migration(),
            new ConfigVersion3Migration()));
  }

  ConfigManager(
      File dataFolder,
      Supplier<InputStream> defaultConfigSupplier,
      Logger logger,
      List<ConfigMigration> migrations) {
    this.dataFolder = Objects.requireNonNull(dataFolder, "dataFolder");
    this.defaultConfigSupplier =
        Objects.requireNonNull(defaultConfigSupplier, "defaultConfigSupplier");
    this.logger = Objects.requireNonNull(logger, "logger");
    List<ConfigMigration> configuredMigrations =
        List.copyOf(Objects.requireNonNull(migrations, "migrations"));
    this.migrations = Map.copyOf(buildMigrationMap(configuredMigrations));
    this.currentVersion =
        configuredMigrations.stream().mapToInt(ConfigMigration::toVersion).max().orElse(0);
  }

  public void ensureMainConfigUpToDate() throws IOException, InvalidConfigurationException {
    File configFile = new File(dataFolder, CONFIG_FILE_NAME);
    if (!configFile.exists()) {
      copyBundledConfig(configFile);
      logger.info("Created default " + CONFIG_FILE_NAME + ".");
      return;
    }

    YamlConfiguration liveConfig = loadYaml(configFile);
    YamlConfiguration defaultConfig = loadBundledDefaults();
    int detectedVersion = detectVersion(liveConfig);

    if (detectedVersion > currentVersion) {
      throw new IllegalStateException(
          CONFIG_FILE_NAME
              + " uses newer config version "
              + detectedVersion
              + " than this plugin supports ("
              + currentVersion
              + ").");
    }

    boolean changed = false;
    while (detectedVersion < currentVersion) {
      ConfigMigration migration = migrations.get(detectedVersion);
      if (migration == null) {
        throw new IllegalStateException(
            "No migration available for "
                + CONFIG_FILE_NAME
                + " version "
                + detectedVersion
                + ".");
      }

      logger.info(
          "Migrating "
              + CONFIG_FILE_NAME
              + " from version "
              + migration.fromVersion()
              + " to "
              + migration.toVersion()
              + ".");

      changed |= migration.apply(liveConfig, defaultConfig);
      setConfigVersion(liveConfig, defaultConfig, migration.toVersion());
      detectedVersion = migration.toVersion();
      changed = true;
    }

    if (changed) {
      liveConfig.save(configFile);
      logger.info("Updated " + CONFIG_FILE_NAME + " to config version " + detectedVersion + ".");
    }
  }

  static boolean copyMissingDefaults(
      ConfigurationSection targetSection, ConfigurationSection defaultSection) {
    boolean changed = false;

    for (String key : defaultSection.getKeys(false)) {
      Object defaultValue = defaultSection.get(key);
      if (defaultValue instanceof ConfigurationSection defaultChildSection) {
        Object existingValue = targetSection.get(key);
        ConfigurationSection targetChildSection = targetSection.getConfigurationSection(key);

        if (existingValue == null) {
          targetChildSection = targetSection.createSection(key);
          copyPathComments(targetSection, defaultSection, key);
          changed = true;
        }

        if (targetChildSection != null) {
          changed |= copyMissingDefaults(targetChildSection, defaultChildSection);
        }
        continue;
      }

      if (targetSection.isSet(key)) {
        continue;
      }

      targetSection.set(key, defaultValue);
      copyPathComments(targetSection, defaultSection, key);
      changed = true;
    }

    return changed;
  }

  /** Copies the default value or section at {@code path} unless the target already has it. */
  static boolean copyMissingPath(
      ConfigurationSection targetSection, ConfigurationSection defaultSection, String path) {
    Object defaultValue = defaultSection.get(path);
    if (defaultValue == null) {
      return false;
    }

    if (defaultValue instanceof ConfigurationSection defaultChildSection) {
      boolean changed = false;
      if (targetSection.get(path) == null) {
        targetSection.createSection(path);
        copyPathComments(targetSection, defaultSection, path);
        changed = true;
      }

      ConfigurationSection targetChildSection = targetSection.getConfigurationSection(path);
      if (targetChildSection != null) {
        changed |= copyMissingDefaults(targetChildSection, defaultChildSection);
      }
      return changed;
    }

    if (targetSection.isSet(path)) {
      return false;
    }

    targetSection.set(path, defaultValue);
    copyPathComments(targetSection, defaultSection, path);
    return true;
  }

  private static Map<Integer, ConfigMigration> buildMigrationMap(List<ConfigMigration> migrations) {
    Map<Integer, ConfigMigration> migrationMap = new HashMap<>();
    for (ConfigMigration migration : migrations) {
      if (migration.toVersion() <= migration.fromVersion()) {
        throw new IllegalArgumentException(
            "Migration target version must be higher than source version.");
      }

      ConfigMigration previous = migrationMap.put(migration.fromVersion(), migration);
      if (previous != null) {
        throw new IllegalArgumentException(
            "Duplicate migration for version " + migration.fromVersion() + ".");
      }
    }
    return migrationMap;
  }

  private void copyBundledConfig(File configFile) throws IOException {
    Files.createDirectories(configFile.getParentFile().toPath());
    try (InputStream input = openBundledConfig()) {
      Files.copy(input, configFile.toPath());
    }
  }

  private YamlConfiguration loadBundledDefaults() throws IOException, InvalidConfigurationException {
    try (InputStream input = openBundledConfig()) {
      return loadYaml(input);
    }
  }

  private InputStream openBundledConfig() {
    InputStream input = defaultConfigSupplier.get();
    if (input == null) {
      throw new IllegalStateException("Bundled " + CONFIG_FILE_NAME + " resource is missing.");
    }
    return input;
  }

  private int detectVersion(YamlConfiguration config) {
    if (!config.isSet(CONFIG_VERSION_PATH)) {
      logger.info(CONFIG_FILE_NAME + " has no config-version; treating it as version 0.");
      return 0;
    }

    Object rawVersion = config.get(CONFIG_VERSION_PATH);
    if (rawVersion instanceof Number number) {
      int version = number.intValue();
      if (version >= 0) {
        return version;
      }
    } else if (rawVersion instanceof String text) {
      try {
        int version = Integer.parseInt(text.trim());
        if (version >= 0) {
          return version;
        }
      } catch (NumberFormatException ignored) {
        // Fall through to the warning below.
      }
    }

    logger.warning(
        CONFIG_FILE_NAME
            + " has an invalid config-version '"
            + rawVersion
            + "'; treating it as version 0.");
    return 0;
  }

  private void setConfigVersion(
      ConfigurationSection liveConfig, ConfigurationSection defaultConfig, int version) {
    liveConfig.set(CONFIG_VERSION_PATH, version);
    copyPathComments(liveConfig, defaultConfig, CONFIG_VERSION_PATH);
  }

  private static void copyPathComments(
      ConfigurationSection targetSection, ConfigurationSection defaultSection, String path) {
    targetSection.setComments(path, defaultSection.getComments(path));
    targetSection.setInlineComments(path, defaultSection.getInlineComments(path));
  }

  private static YamlConfiguration loadYaml(File file)
      throws IOException, InvalidConfigurationException {
    YamlConfiguration yaml = new YamlConfiguration();
    yaml.options().parseComments(true);
    yaml.load(file);
    return yaml;
  }

  private static YamlConfiguration loadYaml(InputStream input)
      throws IOException, InvalidConfigurationException {
    YamlConfiguration yaml = new YamlConfiguration();
    yaml.options().parseComments(true);
    yaml.loadFromString(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    return yaml;
  }
}
