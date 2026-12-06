package de.braandn.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LegacyDataFolderTest {

  private static final Logger LOGGER = Logger.getLogger(LegacyDataFolderTest.class.getName());

  @TempDir Path plugins;

  @Test
  void movesLegacyFolderWhenTargetIsMissing() throws Exception {
    Path legacy = legacyFolderWithData();
    Path target = plugins.resolve("Spawners");

    assertEquals(LegacyDataFolder.Result.MOVED, LegacyDataFolder.migrate(legacy, target, LOGGER));

    assertFalse(Files.exists(legacy));
    assertEquals("config", Files.readString(target.resolve("config.yml")));
    assertEquals("db", Files.readString(target.resolve("spawners.db")));
  }

  @Test
  void movesLegacyFolderWhenTargetIsEmpty() throws Exception {
    Path legacy = legacyFolderWithData();
    Path target = Files.createDirectory(plugins.resolve("Spawners"));

    LegacyDataFolder.migrate(legacy, target, LOGGER);

    assertFalse(Files.exists(legacy));
    assertTrue(Files.exists(target.resolve("config.yml")));
  }

  @Test
  void keepsBothFoldersWhenTargetHasData() throws Exception {
    Path legacy = legacyFolderWithData();
    Path target = Files.createDirectory(plugins.resolve("Spawners"));
    Files.writeString(target.resolve("config.yml"), "new");

    assertEquals(LegacyDataFolder.Result.BLOCKED, LegacyDataFolder.migrate(legacy, target, LOGGER));

    assertTrue(Files.exists(legacy.resolve("config.yml")));
    assertEquals("new", Files.readString(target.resolve("config.yml")));
  }

  @Test
  void backsUpDatabaseAndSidecarsIntoMovedFolder() throws Exception {
    Path legacy = legacyFolderWithData();
    Files.writeString(legacy.resolve("spawners.db-wal"), "wal");
    Path target = plugins.resolve("Spawners");

    LegacyDataFolder.migrate(legacy, target, LOGGER);

    assertEquals("db", Files.readString(target.resolve("spawners.db.bak")));
    assertEquals("wal", Files.readString(target.resolve("spawners.db-wal.bak")));
    assertFalse(Files.exists(target.resolve("spawners.db-shm.bak")));
    assertEquals("db", Files.readString(target.resolve("spawners.db")));
  }

  @Test
  void keepsLegacyFolderWhenBackupFails() throws Exception {
    Path legacy = legacyFolderWithData();
    Path blocker = Files.createDirectory(legacy.resolve("spawners.db.bak"));
    Files.writeString(blocker.resolve("keep"), "x");
    Path target = plugins.resolve("Spawners");

    assertEquals(LegacyDataFolder.Result.BLOCKED, LegacyDataFolder.migrate(legacy, target, LOGGER));

    assertFalse(Files.exists(target));
    assertEquals("db", Files.readString(legacy.resolve("spawners.db")));
  }

  @Test
  void doesNothingWithoutLegacyFolder() {
    Path target = plugins.resolve("Spawners");

    assertEquals(
        LegacyDataFolder.Result.NOTHING_TO_MIGRATE,
        LegacyDataFolder.migrate(plugins.resolve("MajesticSpawners"), target, LOGGER));

    assertFalse(Files.exists(target));
  }

  @Test
  void ignoresEmptyLegacyFolder() throws Exception {
    Path legacy = Files.createDirectory(plugins.resolve("MajesticSpawners"));
    Path target = Files.createDirectory(plugins.resolve("Spawners"));
    Files.writeString(target.resolve("config.yml"), "new");

    assertEquals(
        LegacyDataFolder.Result.NOTHING_TO_MIGRATE,
        LegacyDataFolder.migrate(legacy, target, LOGGER));
  }

  private Path legacyFolderWithData() throws Exception {
    Path legacy = Files.createDirectory(plugins.resolve("MajesticSpawners"));
    Files.writeString(legacy.resolve("config.yml"), "config");
    Files.writeString(legacy.resolve("spawners.db"), "db");
    return legacy;
  }
}
