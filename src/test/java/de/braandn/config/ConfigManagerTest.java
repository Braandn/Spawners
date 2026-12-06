package de.braandn.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigManagerTest {

  private static final Logger LOGGER = Logger.getLogger(ConfigManagerTest.class.getName());

  @TempDir Path tempDir;

  @Test
  void createsFreshConfigAtCurrentVersion() throws Exception {
    ConfigManager manager = createManager(tempDir);

    manager.ensureMainConfigUpToDate();

    Path configPath = tempDir.resolve("config.yml");
    assertTrue(Files.exists(configPath));

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertTrue(
        Files.readString(configPath)
            .contains("# Config schema version used for automatic migrations."));
  }

  @Test
  void migratesVersionlessConfigAndPreservesUserValues() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        spawner:
          processing-interval-ticks: 40
          max-spawner-stack: 250
        messages:
          no-silktouch: "&7Custom silk touch requirement"
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertEquals(40, config.getInt("spawner.processing-interval-ticks"));
    assertEquals(250, config.getInt("spawner.max-spawner-stack"));
    assertEquals(
        "&7Custom silk touch requirement", config.getString("messages.no-silktouch"));
    assertTrue(config.getBoolean("spawner.collect-xp"));
    assertTrue(config.isSet("messages.commands.reload.success"));
    assertTrue(
        Files.readString(configPath)
            .contains("# Config schema version used for automatic migrations."));
  }

  @Test
  void treatsInvalidConfigVersionAsVersionZero() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        config-version: "banana"
        spawner:
          processing-interval-ticks: 30
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertEquals(30, config.getInt("spawner.processing-interval-ticks"));
    assertTrue(config.getBoolean("spawner.collect-xp"));
  }

  @Test
  void failsWhenConfigVersionIsNewerThanSupported() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    String original =
        """
        config-version: 99
        spawner:
          processing-interval-ticks: 20
        """;
    Files.writeString(configPath, original);

    ConfigManager manager = createManager(tempDir);
    IllegalStateException exception =
        assertThrows(IllegalStateException.class, manager::ensureMainConfigUpToDate);

    assertTrue(exception.getMessage().contains("newer config version 99"));
    assertEquals(original, Files.readString(configPath));
  }

  @Test
  void migratesVersionOneConfigAddingRemovalBehaviorAndPreservingUserValues() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        config-version: 1
        spawner:
          silktouch-needed: false
          max-spawner-stack: 250
        messages:
          no-silktouch: "&7Custom silk touch requirement"
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertEquals("protect", config.getString("spawner.removal-behavior.player-break"));
    assertEquals("protect", config.getString("spawner.removal-behavior.explosion"));
    assertEquals("protect", config.getString("spawner.removal-behavior.entity-change"));
    assertTrue(config.isSet("messages.spawner-destroyed"));
    assertEquals(false, config.getBoolean("spawner.silktouch-needed"));
    assertEquals(250, config.getInt("spawner.max-spawner-stack"));
    assertEquals(
        "&7Custom silk touch requirement", config.getString("messages.no-silktouch"));
    assertTrue(Files.readString(configPath).contains("# What happens to a custom spawner"));
  }

  @Test
  void versionTwoMigrationKeepsExistingRemovalBehaviorValues() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        config-version: 1
        spawner:
          removal-behavior:
            explosion: destroy
        messages:
          spawner-destroyed: "&7custom destroyed"
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertEquals("destroy", config.getString("spawner.removal-behavior.explosion"));
    assertEquals("protect", config.getString("spawner.removal-behavior.player-break"));
    assertEquals("protect", config.getString("spawner.removal-behavior.entity-change"));
    assertEquals("&7custom destroyed", config.getString("messages.spawner-destroyed"));
    assertTrue(!config.isSet("recipes"));
  }

  @Test
  void versionThreeMigrationRenamesOnlyUntouchedDefaultReloadMessages() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        config-version: 2
        messages:
          commands:
            reload:
              success: "&aMajesticSpawners reloaded successfully."
              failure: "&cMajesticSpawners broke, see console."
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(3, config.getInt("config-version"));
    assertEquals(
        "&aSpawners reloaded successfully.", config.getString("messages.commands.reload.success"));
    assertEquals(
        "&cMajesticSpawners broke, see console.",
        config.getString("messages.commands.reload.failure"));
  }

  @Test
  void versionThreeMigrationRenamesBothDefaultReloadMessages() throws Exception {
    Path configPath = tempDir.resolve("config.yml");
    Files.writeString(
        configPath,
        """
        config-version: 2
        messages:
          commands:
            reload:
              success: "&aMajesticSpawners reloaded successfully."
              failure: "&cFailed to reload MajesticSpawners. Check console."
        """);

    ConfigManager manager = createManager(tempDir);
    manager.ensureMainConfigUpToDate();

    YamlConfiguration config = loadYaml(configPath);
    assertEquals(
        "&aSpawners reloaded successfully.", config.getString("messages.commands.reload.success"));
    assertEquals(
        "&cFailed to reload Spawners. Check console.",
        config.getString("messages.commands.reload.failure"));
  }

  private static ConfigManager createManager(Path dataFolder) {
    return new ConfigManager(dataFolder.toFile(), bundledConfigSupplier(), LOGGER, 
        List.of(
            new ConfigVersion1Migration(),
            new ConfigVersion2Migration(),
            new ConfigVersion3Migration()));
  }

  private static Supplier<InputStream> bundledConfigSupplier() {
    return () -> ConfigManagerTest.class.getResourceAsStream("/config.yml");
  }

  private static YamlConfiguration loadYaml(Path file)
      throws IOException, InvalidConfigurationException {
    YamlConfiguration yaml = new YamlConfiguration();
    yaml.options().parseComments(true);
    yaml.load(file.toFile());
    return yaml;
  }
}
