package de.braandn.utils;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.logging.Logger;

/** Moves the data folder of the plugin's former name (MajesticSpawners) to the current one. */
public final class LegacyDataFolder {

  /** Name of the plugin before the rename; also the name of its data folder. */
  public static final String LEGACY_NAME = "MajesticSpawners";

  /** Outcome of {@link #migrate}; {@code BLOCKED} means legacy data exists but was not moved. */
  public enum Result {
    NOTHING_TO_MIGRATE,
    MOVED,
    BLOCKED
  }

  private static final String DATABASE_NAME = "spawners.db";
  private static final List<String> DATABASE_FILES =
      List.of(DATABASE_NAME, DATABASE_NAME + "-wal", DATABASE_NAME + "-shm");
  private static final String BACKUP_SUFFIX = ".bak";

  private LegacyDataFolder() {}

  /** Moves the legacy sibling of {@code dataFolder} into it when this is the first start. */
  public static Result migrate(Path dataFolder, Logger logger) {
    Path parent = dataFolder.toAbsolutePath().getParent();
    if (parent == null) {
      return Result.NOTHING_TO_MIGRATE;
    }
    return migrate(parent.resolve(LEGACY_NAME), dataFolder, logger);
  }

  static Result migrate(Path legacy, Path target, Logger logger) {
    try {
      if (!Files.isDirectory(legacy) || isEmptyDirectory(legacy)) {
        return Result.NOTHING_TO_MIGRATE;
      }
      if (Files.exists(target) && !isEmptyDirectory(target)) {
        logger.severe(
            "Found the old data folder "
                + legacy
                + " but "
                + target
                + " already has data, so nothing was moved.");
        return Result.BLOCKED;
      }
    } catch (IOException | RuntimeException ex) {
      logger.severe("Could not inspect the data folders " + legacy + " and " + target + ": " + ex);
      return Result.BLOCKED;
    }

    try {
      backupDatabase(legacy);
    } catch (IOException | RuntimeException ex) {
      logger.severe(
          "Could not back up the database in "
              + legacy
              + " ("
              + ex
              + "). The old data folder was left untouched and was not moved.");
      return Result.BLOCKED;
    }

    try {
      if (Files.exists(target)) {
        Files.delete(target);
      }
      Files.move(legacy, target);
      logger.info("Moved the data folder " + legacy + " to " + target + ".");
      if (Files.exists(target.resolve(DATABASE_NAME + BACKUP_SUFFIX))) {
        logger.info(
            "Backed up the database to " + target.resolve(DATABASE_NAME + BACKUP_SUFFIX) + ".");
      }
      return Result.MOVED;
    } catch (IOException | RuntimeException ex) {
      logger.severe(
          "Could not move the data folder "
              + legacy
              + " to "
              + target
              + " ("
              + ex
              + "). The old folder was left untouched.");
      return Result.BLOCKED;
    }
  }

  /** Copies the database and its sidecar files next to themselves as {@code .bak} files. */
  private static void backupDatabase(Path folder) throws IOException {
    for (String name : DATABASE_FILES) {
      Path source = folder.resolve(name);
      if (Files.isRegularFile(source)) {
        Files.copy(
            source, folder.resolve(name + BACKUP_SUFFIX), StandardCopyOption.REPLACE_EXISTING);
      }
    }
  }

  private static boolean isEmptyDirectory(Path path) throws IOException {
    if (!Files.isDirectory(path)) {
      return false;
    }
    try (DirectoryStream<Path> entries = Files.newDirectoryStream(path)) {
      return !entries.iterator().hasNext();
    }
  }
}
