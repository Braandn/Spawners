package de.braandn;

import de.braandn.config.ConfigManager;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

import de.braandn.utils.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.LootContext;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.LootTables;
import org.bukkit.plugin.java.JavaPlugin;

import de.braandn.commands.SpawnersCommand;
import de.braandn.events.ChunksLoading;
import de.braandn.events.LegacyItemMigration;
import de.braandn.events.PlayerJoin;
import de.braandn.events.SpawnerBreak;
import de.braandn.events.SpawnerGUI;
import de.braandn.events.SpawnerInteract;
import de.braandn.events.SpawnerPlace;
import de.braandn.events.SpawnerRemoval;
import de.braandn.events.SpawnerSpawnControl;
import de.braandn.services.DropCatalogService;
import de.braandn.services.SpawnerRecipeService;
import de.braandn.storage.DatabaseStorage;
import de.braandn.storage.SpawnerPersistenceService;
import de.braandn.storage.SpawnerRecord;

public class SpawnersPlugin extends JavaPlugin {

  private static final String OLD_JAR_MESSAGE =
      "The old MajesticSpawners plugin is still installed. Delete its jar from the plugins folder "
          + "and restart; both plugins must not run together. Disabling.";

  private static SpawnersPlugin instance;
  private String startupBlocker;
  private VersionChecker versionChecker;
  private ConfigManager configManager;

  public static NamespacedKey SPAWNER_TYPE_KEY;
  public static NamespacedKey SPAWNER_AMOUNT_KEY;
  public static NamespacedKey PLACED_CUSTOM_KEY;
  public static NamespacedKey PLACED_OWNER_KEY;

  private Map<String, SpawnerData> spawnerCache;
  private Map<ChunkKey, Set<String>> chunkIndex;
  private Map<String, Optional<LootTable>> lootTableCache;
  private Metrics metrics;
  private volatile Map<String, IntRange> xpRangeCache;
  private Set<String> fallbackLootTypes;
  private Set<String> warnedLootTypes;
  private Map<UUID, GUISession> guiSessions;
  private Map<String, Set<UUID>> guiSessionsBySpawner;
  private Map<UUID, Map<String, String>> storageFilterPreferences;
  private Set<String> dirtySpawners;
  private final Map<ChunkKey, ScheduledTask> chunkTasks = new ConcurrentHashMap<>();
  private DropCatalogService dropCatalogService;
  private SpawnerRecipeService spawnerRecipeService;
  private volatile SpawnerPersistenceService persistenceService;
  private volatile ScheduledTask saveTask;

  public static SpawnersPlugin getInstance() {
    return instance;
  }

  @Override
  public void onLoad() {
    if (isLegacyPluginLoaded()) {
      startupBlocker = OLD_JAR_MESSAGE;
      return;
    }

    if (LegacyDataFolder.migrate(getDataFolder().toPath(), getLogger())
        == LegacyDataFolder.Result.BLOCKED) {
      startupBlocker =
          "The data folder of the old MajesticSpawners plugin could not be moved to "
              + getDataFolder()
              + " (see the messages above). Move or merge it by hand, then restart. Disabling so "
              + "the plugin does not start with empty data.";
    }
  }

  private boolean isLegacyPluginLoaded() {
    return Bukkit.getPluginManager().getPlugin(LegacyDataFolder.LEGACY_NAME) != null;
  }

  private static boolean isFolia() {
    try {
      Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
      return true;
    } catch (ClassNotFoundException e) {
      return false;
    }
  }

  @Override
  public void onEnable() {
    if (startupBlocker == null && isLegacyPluginLoaded()) {
      startupBlocker = OLD_JAR_MESSAGE;
    }
    if (startupBlocker != null) {
      getLogger().severe(startupBlocker);
      Bukkit.getPluginManager().disablePlugin(this);
      return;
    }

    instance = this;
    getLogger()
        .info(
            "Detected Minecraft "
                + Bukkit.getMinecraftVersion()
                + " on "
                + (isFolia() ? "Folia" : "Paper")
                + ", Java "
                + Runtime.version().feature()
                + ".");
    configManager = new ConfigManager(this);
    try {
      configManager.ensureMainConfigUpToDate();
      reloadConfig();
    } catch (Exception ex) {
      getLogger().severe("Could not load or migrate config.yml - disabling plugin.");
      ex.printStackTrace();
      Bukkit.getPluginManager().disablePlugin(this);
      return;
    }
    saveDefaultDrops();

    SPAWNER_TYPE_KEY = new NamespacedKey(this, "spawner_type");
    SPAWNER_AMOUNT_KEY = new NamespacedKey(this, "spawner_amount");
    PLACED_CUSTOM_KEY = new NamespacedKey(this, "placed_custom");
    PLACED_OWNER_KEY = new NamespacedKey(this, "placed_owner");

    dropCatalogService = new DropCatalogService(this);
    dropCatalogService.load();
    spawnerRecipeService = new SpawnerRecipeService(this);

    spawnerCache = new ConcurrentHashMap<>();
    chunkIndex = new ConcurrentHashMap<>();
    lootTableCache = new ConcurrentHashMap<>();
    xpRangeCache = buildXpRangeCache();
    fallbackLootTypes = ConcurrentHashMap.newKeySet();
    warnedLootTypes = ConcurrentHashMap.newKeySet();
    guiSessions = new ConcurrentHashMap<>();
    guiSessionsBySpawner = new ConcurrentHashMap<>();
    storageFilterPreferences = new ConcurrentHashMap<>();
    dirtySpawners = ConcurrentHashMap.newKeySet();
    persistenceService = new SpawnerPersistenceService(this);

    if (!loadPersistedSpawners()) {
      getLogger().severe("Could not open database - disabling plugin.");
      Bukkit.getPluginManager().disablePlugin(this);
      return;
    }

    Bukkit.getPluginManager().registerEvents(new PlayerJoin(), this);
    Bukkit.getPluginManager().registerEvents(new LegacyItemMigration(this), this);
    Bukkit.getPluginManager().registerEvents(new ChunksLoading(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerBreak(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerPlace(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerRemoval(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerInteract(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerGUI(), this);
    Bukkit.getPluginManager().registerEvents(new SpawnerSpawnControl(), this);
    Bukkit.getPluginManager().registerEvents(spawnerRecipeService, this);

    if (getCommand("spawners") != null) {
      SpawnersCommand command = new SpawnersCommand(this);
      getCommand("spawners").setExecutor(command);
      getCommand("spawners").setTabCompleter(command);
    }

    spawnerRecipeService.registerConfiguredRecipes();
    activateSpawnersInLoadedChunks();
    scheduleSaveTask();

    versionChecker = new VersionChecker(this);
    versionChecker.start();

    metrics = new Metrics(this, 30568);
  }

  @Override
  public void onDisable() {
    cancelChunkTasks();
    cancelSaveTask();
    Bukkit.getAsyncScheduler().cancelTasks(this);
    if (metrics != null) {
      metrics.shutdown();
      metrics = null;
    }

    if (persistenceService != null) {
      List<SpawnerRecord> finalSnapshots = new ArrayList<>();
      snapshotDirtySpawners(true, finalSnapshots::add);
      persistenceService.shutdownAndFlush(finalSnapshots);
      persistenceService = null;
    }
  }

  private void saveDefaultDrops() {
    if (!new File(getDataFolder(), "drops.yml").exists()) {
      saveResource("drops.yml", false);
    }
  }

  public void startChunkTicker(World world, int chunkX, int chunkZ) {
    ChunkKey key = new ChunkKey(world.getName(), chunkX, chunkZ);
    if (!chunkIndex.containsKey(key)) {
      return;
    }

    chunkTasks.computeIfAbsent(key, k -> scheduleChunkTask(world, k));
  }

  public void stopWorldTickers(String worldName) {
    for (ChunkKey key : List.copyOf(chunkTasks.keySet())) {
      if (key.world().equals(worldName)) {
        stopChunkTicker(worldName, key.chunkX(), key.chunkZ());
      }
    }
  }

  public void stopChunkTicker(String worldName, int chunkX, int chunkZ) {
    ScheduledTask task = chunkTasks.remove(new ChunkKey(worldName, chunkX, chunkZ));
    if (task != null) {
      task.cancel();
    }
  }

  public void reloadPluginState() {
    try {
      configManager.ensureMainConfigUpToDate();
    } catch (Exception ex) {
      throw new IllegalStateException("Could not migrate config.yml.", ex);
    }
    reloadConfig();
    saveDefaultDrops();

    lootTableCache.clear();
    fallbackLootTypes.clear();
    warnedLootTypes.clear();
    xpRangeCache = buildXpRangeCache();
    dropCatalogService.load();
    spawnerRecipeService.registerConfiguredRecipes();

    restartChunkTickers();
    scheduleSaveTask();
    refreshOpenSessionsFromConfig();
  }

  public void flushDirty() {
    // Runs on the save thread; onDisable may clear the field meanwhile.
    SpawnerPersistenceService service = persistenceService;
    if (service == null) {
      return;
    }

    snapshotDirtySpawners(false, service::queueUpsert);
  }

  public Map<String, SpawnerData> getSpawnerCache() {
    return spawnerCache;
  }

  public Map<UUID, GUISession> getGUISessions() {
    return guiSessions;
  }

  public GUISession getGuiSession(UUID playerId) {
    return guiSessions.get(playerId);
  }

  public void trackGuiSession(UUID playerId, GUISession session) {
    GUISession previous = guiSessions.put(playerId, session);
    if (previous != null) {
      unindexGuiSession(playerId, previous);
    }
    guiSessionsBySpawner.compute(
        session.getSpawnerId(),
        (key, viewers) -> {
          Set<UUID> updated = viewers != null ? viewers : ConcurrentHashMap.<UUID>newKeySet();
          updated.add(playerId);
          return updated;
        });
  }

  public void clearGuiSession(UUID playerId) {
    GUISession removed = guiSessions.remove(playerId);
    if (removed != null) {
      unindexGuiSession(playerId, removed);
    }
  }

  public Set<UUID> getGuiViewers(String spawnerId) {
    Set<UUID> viewers = guiSessionsBySpawner.get(spawnerId);
    if (viewers == null || viewers.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(viewers);
  }

  public String getStoredStorageFilter(UUID playerId, String spawnerId) {
    Map<String, String> perSpawner = storageFilterPreferences.get(playerId);
    if (perSpawner == null) {
      return null;
    }
    return perSpawner.get(spawnerId);
  }

  public void rememberStorageFilter(UUID playerId, String spawnerId, String selectedFilter) {
    if (playerId == null || spawnerId == null || spawnerId.isBlank()) {
      return;
    }

    storageFilterPreferences
        .computeIfAbsent(playerId, key -> new ConcurrentHashMap<>())
        .put(spawnerId, selectedFilter);
  }

  public int getMaxSpawnerStack() {
    return Math.max(1, getConfig().getInt("spawner.max-spawner-stack", 500));
  }

  public boolean registerSpawner(SpawnerData data) {
    if (data == null) {
      return false;
    }

    attachSpawner(data);
    SpawnerData existing = spawnerCache.putIfAbsent(data.getSpawnerId(), data);
    if (existing != null) {
      return false;
    }

    indexSpawner(data);
    if (persistenceService != null) {
      persistenceService.queueUpsert(data.snapshot());
    }
    return true;
  }

  public void unregisterSpawner(String spawnerId) {
    dirtySpawners.remove(spawnerId);

    SpawnerData removed = spawnerCache.remove(spawnerId);
    if (removed != null) {
      synchronized (removed) {
        removed.markRemoved();
        queueDelete(spawnerId);
      }
      unindexSpawner(removed);
    } else {
      queueDelete(spawnerId);
    }

    for (Map<String, String> perSpawner : storageFilterPreferences.values()) {
      perSpawner.remove(spawnerId);
    }

    closeGuiViewers(spawnerId);
  }

  private void closeGuiViewers(String spawnerId) {
    for (UUID viewerId : getGuiViewers(spawnerId)) {
      Player viewer = Bukkit.getPlayer(viewerId);
      if (viewer == null) {
        clearGuiSession(viewerId);
        continue;
      }

      Runnable close =
          () -> {
            GUISession session = getGuiSession(viewerId);
            if (session != null && session.getSpawnerId().equals(spawnerId)) {
              viewer.closeInventory();
            }
          };
      if (Bukkit.isOwnedByCurrentRegion(viewer)) {
        close.run();
      } else {
        viewer.getScheduler().run(this, task -> close.run(), null);
      }
    }
  }

  private void queueDelete(String spawnerId) {
    if (persistenceService != null) {
      persistenceService.queueDelete(spawnerId);
    }
  }

  public List<SpawnerData> getSpawnersInChunk(String world, int chunkX, int chunkZ) {
    Set<String> spawnerIds = chunkIndex.get(new ChunkKey(world, chunkX, chunkZ));
    if (spawnerIds == null || spawnerIds.isEmpty()) {
      return List.of();
    }

    List<SpawnerData> result = new ArrayList<>(spawnerIds.size());
    for (String spawnerId : spawnerIds) {
      SpawnerData data = spawnerCache.get(spawnerId);
      if (data != null) {
        result.add(data);
      }
    }
    return result;
  }

  public void flushSpawner(SpawnerData data) {
    if (data == null || persistenceService == null) {
      return;
    }

    synchronized (data) {
      if (data.isRemoved() || !data.isDirty() || !data.shouldQueuePersistence()) {
        return;
      }
      SpawnerRecord snapshot = data.snapshot();
      data.markQueuedForPersistence(snapshot.version());
      persistenceService.queueUpsert(snapshot);
    }
  }

  public void markPersisted(String spawnerId, long version) {
    SpawnerData data = spawnerCache.get(spawnerId);
    if (data == null) {
      return;
    }

    synchronized (data) {
      if (version > data.getMutationVersion()) {
        return;
      }
      data.markPersisted(version);
      if (!data.isDirty()) {
        dirtySpawners.remove(spawnerId);
      }
    }
  }

  private boolean loadPersistedSpawners() {
    try (Connection connection = DatabaseStorage.openConnection(getDataFolder(), getLogger())) {
      if (connection == null) {
        return false;
      }

      Map<String, SpawnerData> loaded = DatabaseStorage.readAllSpawners(connection);
      spawnerCache.putAll(loaded);
      for (SpawnerData data : loaded.values()) {
        attachSpawner(data);
        indexSpawner(data);
      }
      return true;
    } catch (SQLException ex) {
      getLogger().log(Level.SEVERE, "Could not read spawners from the database.", ex);
      return false;
    }
  }

  private void attachSpawner(SpawnerData data) {
    data.setDirtyListener(() -> dirtySpawners.add(data.getSpawnerId()));
  }

  private void indexSpawner(SpawnerData data) {
    chunkIndex.compute(
        new ChunkKey(data.getWorld(), data.getChunkX(), data.getChunkZ()),
        (key, spawnerIds) -> {
          Set<String> ids = spawnerIds != null ? spawnerIds : ConcurrentHashMap.<String>newKeySet();
          ids.add(data.getSpawnerId());
          return ids;
        });
  }

  private void unindexSpawner(SpawnerData data) {
    chunkIndex.computeIfPresent(
        new ChunkKey(data.getWorld(), data.getChunkX(), data.getChunkZ()),
        (key, spawnerIds) -> {
          spawnerIds.remove(data.getSpawnerId());
          return spawnerIds.isEmpty() ? null : spawnerIds;
        });
  }

  private void activateSpawnersInLoadedChunks() {
    for (ChunkKey key : chunkIndex.keySet()) {
      World world = Bukkit.getWorld(key.world());
      if (world != null && world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
        startChunkTicker(world, key.chunkX(), key.chunkZ());
      }
    }
  }

  private long getProcessingInterval() {
    return Math.max(1L, getConfig().getLong("spawner.processing-interval-ticks", 20L));
  }

  private ScheduledTask scheduleChunkTask(World world, ChunkKey key) {
    long interval = getProcessingInterval();
    long initialDelay = ThreadLocalRandom.current().nextLong(1L, interval + 1L);
    return Bukkit.getRegionScheduler()
        .runAtFixedRate(
            this,
            world,
            key.chunkX(),
            key.chunkZ(),
            task -> tickChunk(world, key, interval),
            initialDelay,
            interval);
  }

  private void restartChunkTickers() {
    for (ChunkKey key : List.copyOf(chunkTasks.keySet())) {
      World world = Bukkit.getWorld(key.world());
      chunkTasks.computeIfPresent(
          key,
          (k, previous) -> {
            previous.cancel();
            return world != null ? scheduleChunkTask(world, k) : null;
          });
    }
  }

  private void cancelChunkTasks() {
    for (ChunkKey key : List.copyOf(chunkTasks.keySet())) {
      ScheduledTask task = chunkTasks.remove(key);
      if (task != null) {
        task.cancel();
      }
    }
  }

  private void tickChunk(World world, ChunkKey key, long elapsedTicks) {
    if (Bukkit.getWorld(key.world()) != world || !world.isChunkLoaded(key.chunkX(), key.chunkZ())) {
      stopChunkTicker(key.world(), key.chunkX(), key.chunkZ());
      return;
    }

    List<SpawnerData> spawners = getSpawnersInChunk(key.world(), key.chunkX(), key.chunkZ());
    if (spawners.isEmpty()) {
      chunkTasks.computeIfPresent(
          key,
          (k, current) -> {
            if (chunkIndex.containsKey(k)) {
              return current;
            }
            current.cancel();
            return null;
          });
      return;
    }

    for (SpawnerData data : spawners) {
      tickSpawner(world, data, elapsedTicks);
    }
  }

  private void tickSpawner(World world, SpawnerData data, long elapsedTicks) {
    if (data == null) {
      return;
    }

    int stackAmount = data.getAmount();
    if (stackAmount <= 0) {
      return;
    }

    Block block = world.getBlockAt(data.getBlockX(), data.getBlockY(), data.getBlockZ());
    if (block.getType() != Material.SPAWNER) {
      return;
    }

    String spawnerType = SpawnerTypes.canonicalType(data.getSpawnerType());
    if (spawnerType.isBlank()) {
      return;
    }

    ThreadLocalRandom random = ThreadLocalRandom.current();
    long configuredSpawnInterval =
        Math.max(1L, getConfig().getLong("spawner.tick-interval-ticks", 400L));
    double expectedAttempts =
        stackAmount * (Math.max(1L, elapsedTicks) / (double) configuredSpawnInterval);
    int attempts = samplePoisson(expectedAttempts, random);
    if (attempts <= 0) {
      return;
    }

    LootTable lootTable = resolveLootTable(spawnerType);
    IntRange xpRange = resolveXpRange(spawnerType);
    LootContext[] lootContext = new LootContext[1];
    Supplier<LootContext> lootContextSupplier =
        () -> {
          if (lootContext[0] == null) {
            lootContext[0] =
                new LootContext.Builder(block.getLocation().add(0.5, 0.5, 0.5)).build();
          }
          return lootContext[0];
        };

    int maxItems = getConfig().getInt("spawner.max-items-per-spawner", 15000);
    long gainedXp = 0L;
    long overflow = 0L;
    boolean itemsAdded = false;

    for (int i = 0; i < attempts; i++) {
      gainedXp = addSaturated(gainedXp, xpRange.roll(random));
      if (maxItems > 0 && data.getTotalItemCount() >= maxItems) {
        continue;
      }

      Collection<ItemStack> drops = generateDrops(spawnerType, lootTable, lootContextSupplier, random);
      if (drops == null || drops.isEmpty()) {
        continue;
      }

      int before = data.getTotalItemCount();
      overflow += data.addDrops(new ArrayList<>(drops), maxItems);
      if (data.getTotalItemCount() > before) {
        itemsAdded = true;
      }
    }

    if (gainedXp > 0) {
      data.addExperience(gainedXp);
    }

    if (itemsAdded || gainedXp > 0) {
      SpawnerGUI.refreshOpenSessions(data);
    }

    if (overflow > 0 && getConfig().getBoolean("spawner.debug", false)) {
      getLogger()
          .info("[tick] " + data.getSpawnerId() + " - full, " + overflow + " item(s) discarded.");
    }
  }

  private int samplePoisson(double lambda, ThreadLocalRandom random) {
    if (lambda <= 0.0d) {
      return 0;
    }

    if (lambda > 30.0d) {
      double gaussian = random.nextGaussian();
      int rounded = (int) Math.round(lambda + gaussian * Math.sqrt(lambda));
      return Math.max(0, rounded);
    }

    double limit = Math.exp(-lambda);
    int k = 0;
    double product = 1.0d;
    do {
      k++;
      product *= random.nextDouble();
    } while (product > limit);
    return k - 1;
  }

  private Collection<ItemStack> generateDrops(
      String spawnerType,
      LootTable lootTable,
      Supplier<LootContext> lootContext,
      ThreadLocalRandom random) {
    Collection<ItemStack> configuredDrops = dropCatalogService.generateDrops(spawnerType, random);
    if (configuredDrops != null) {
      return configuredDrops;
    }

    String normalizedType = SpawnerTypes.canonicalType(spawnerType);
    if (fallbackLootTypes.contains(normalizedType)) {
      return fallbackDrops(normalizedType, random);
    }

    if (lootTable == null) {
      return fallbackDrops(normalizedType, random);
    }

    try {
      return lootTable.populateLoot(random, lootContext.get());
    } catch (IllegalArgumentException ex) {
      fallbackLootTypes.add(normalizedType);
      if (warnedLootTypes.add(normalizedType)) {
        getLogger()
            .warning(
                "Loot table for "
                    + normalizedType
                    + " requires unsupported context on this server; using fallback drops.");
      }
      return fallbackDrops(normalizedType, random);
    }
  }

  private Collection<ItemStack> fallbackDrops(String normalizedType, ThreadLocalRandom random) {
    List<ItemStack> drops = new ArrayList<>();
    switch (normalizedType) {
      case "ZOMBIE", "HUSK", "DROWNED", "ZOMBIE_VILLAGER" ->
          drops.add(new ItemStack(Material.ROTTEN_FLESH, random.nextInt(1, 3)));
      case "SKELETON", "STRAY", "BOGGED" -> {
        drops.add(new ItemStack(Material.BONE, random.nextInt(1, 3)));
        drops.add(new ItemStack(Material.ARROW, random.nextInt(0, 3)));
      }
      case "WITHER_SKELETON" -> {
        drops.add(new ItemStack(Material.BONE, random.nextInt(1, 3)));
        if (random.nextInt(100) < 33) {
          drops.add(new ItemStack(Material.COAL, 1));
        }
        if (random.nextInt(1000) < 25) {
          drops.add(new ItemStack(Material.WITHER_SKELETON_SKULL, 1));
        }
      }
      case "SPIDER", "CAVE_SPIDER" -> {
        drops.add(new ItemStack(Material.STRING, random.nextInt(0, 3)));
        if (random.nextInt(100) < 33) {
          drops.add(new ItemStack(Material.SPIDER_EYE, 1));
        }
      }
      case "CREEPER" -> drops.add(new ItemStack(Material.GUNPOWDER, random.nextInt(0, 3)));
      case "BLAZE" -> drops.add(new ItemStack(Material.BLAZE_ROD, random.nextInt(0, 2)));
      case "ENDERMAN" -> {
        if (random.nextInt(100) < 50) {
          drops.add(new ItemStack(Material.ENDER_PEARL, 1));
        }
      }
      case "WITCH" -> {
        Material[] pool = {
          Material.REDSTONE,
          Material.GLOWSTONE_DUST,
          Material.SUGAR,
          Material.GUNPOWDER,
          Material.SPIDER_EYE,
          Material.GLASS_BOTTLE,
          Material.STICK
        };
        drops.add(new ItemStack(pool[random.nextInt(pool.length)], random.nextInt(1, 3)));
      }
      case "SLIME" -> drops.add(new ItemStack(Material.SLIME_BALL, random.nextInt(0, 3)));
      case "MAGMA_CUBE" -> drops.add(new ItemStack(Material.MAGMA_CREAM, random.nextInt(0, 2)));
      case "PIG" -> drops.add(new ItemStack(Material.PORKCHOP, random.nextInt(1, 4)));
      case "COW", "MOOSHROOM" -> {
        drops.add(new ItemStack(Material.BEEF, random.nextInt(1, 4)));
        drops.add(new ItemStack(Material.LEATHER, random.nextInt(0, 3)));
      }
      case "SHEEP" -> {
        drops.add(new ItemStack(Material.MUTTON, random.nextInt(1, 3)));
        drops.add(new ItemStack(Material.WHITE_WOOL, 1));
      }
      case "CHICKEN" -> {
        drops.add(new ItemStack(Material.CHICKEN, random.nextInt(1, 3)));
        drops.add(new ItemStack(Material.FEATHER, random.nextInt(0, 3)));
      }
      case "RABBIT" -> {
        drops.add(new ItemStack(Material.RABBIT, random.nextInt(0, 2)));
        if (random.nextInt(100) < 10) {
          drops.add(new ItemStack(Material.RABBIT_FOOT, 1));
        }
      }
      default -> {}
    }
    return drops;
  }

  private LootTable resolveLootTable(String spawnerType) {
    return lootTableCache
        .computeIfAbsent(SpawnerTypes.canonicalType(spawnerType), this::lookupLootTable)
        .orElse(null);
  }

  private Optional<LootTable> lookupLootTable(String normalizedType) {
    String lookup = SpawnerTypes.lootTableType(normalizedType);
    try {
      return Optional.ofNullable(LootTables.valueOf(lookup).getLootTable());
    } catch (IllegalArgumentException ex) {
      return Optional.empty();
    }
  }

  private IntRange resolveXpRange(String spawnerType) {
    IntRange range = xpRangeCache.get(SpawnerTypes.canonicalType(spawnerType));
    return range != null ? range : IntRange.ZERO;
  }

  private Map<String, IntRange> buildXpRangeCache() {
    Map<String, IntRange> ranges = new HashMap<>(defaultXpRanges());
    ConfigurationSection section = getConfig().getConfigurationSection("spawner.xp-ranges");
    if (section == null) {
      return Map.copyOf(ranges);
    }

    for (String key : section.getKeys(false)) {
      IntRange parsed = parseRange(section.get(key));
      if (parsed != null) {
        ranges.put(SpawnerTypes.canonicalType(key), parsed);
      }
    }
    return Map.copyOf(ranges);
  }

  private IntRange parseRange(Object raw) {
    if (raw instanceof Number number) {
      int value = Math.max(0, number.intValue());
      return new IntRange(value, value);
    }

    if (raw instanceof ConfigurationSection section) {
      Integer min = readInt(section.get("min"));
      Integer max = readInt(section.get("max"));
      if (min != null || max != null) {
        int low = min != null ? min : (max != null ? max : 0);
        int high = max != null ? max : low;
        return new IntRange(low, high);
      }
      return null;
    }

    if (raw instanceof Map<?, ?> map) {
      Integer min = readInt(map.get("min"));
      Integer max = readInt(map.get("max"));
      if (min != null || max != null) {
        int low = min != null ? min : (max != null ? max : 0);
        int high = max != null ? max : low;
        return new IntRange(low, high);
      }
      return null;
    }

    if (raw instanceof List<?> list && !list.isEmpty()) {
      Integer min = readInt(list.get(0));
      Integer max = list.size() > 1 ? readInt(list.get(1)) : min;
      if (min != null && max != null) {
        return new IntRange(min, max);
      }
      return null;
    }

    if (raw instanceof String string) {
      String value = string.trim();
      if (value.isEmpty()) {
        return null;
      }

      if (value.contains("-")) {
        String[] parts = value.split("-", 2);
        Integer min = readInt(parts[0]);
        Integer max = readInt(parts[1]);
        if (min != null && max != null) {
          return new IntRange(min, max);
        }
      }

      if (value.contains("..")) {
        String[] parts = value.split("\\.\\.", 2);
        Integer min = readInt(parts[0]);
        Integer max = readInt(parts[1]);
        if (min != null && max != null) {
          return new IntRange(min, max);
        }
      }

      Integer single = readInt(value);
      if (single != null) {
        return new IntRange(single, single);
      }
    }

    return null;
  }

  private Integer readInt(Object raw) {
    if (raw instanceof Number number) {
      return Math.max(0, number.intValue());
    }

    if (raw instanceof String string) {
      try {
        return Math.max(0, Integer.parseInt(string.trim()));
      } catch (NumberFormatException ignored) {
        return null;
      }
    }

    return null;
  }

  private void scheduleSaveTask() {
    cancelSaveTask();
    long saveIntervalSecs = getConfig().getLong("spawner.save-interval-seconds", 60L);
    long period = Math.max(1L, saveIntervalSecs);
    saveTask =
        Bukkit.getAsyncScheduler()
            .runAtFixedRate(this, task -> flushDirty(), period, period, TimeUnit.SECONDS);
  }

  private void cancelSaveTask() {
    ScheduledTask task = saveTask;
    if (task != null) {
      task.cancel();
      saveTask = null;
    }
  }

  private void snapshotDirtySpawners(boolean includeQueued, Consumer<SpawnerRecord> sink) {
    if (dirtySpawners.isEmpty()) {
      return;
    }

    for (String spawnerId : new LinkedHashSet<>(dirtySpawners)) {
      SpawnerData data = spawnerCache.get(spawnerId);
      if (data == null) {
        dirtySpawners.remove(spawnerId);
        continue;
      }

      synchronized (data) {
        if (data.isRemoved() || !data.isDirty()) {
          dirtySpawners.remove(spawnerId);
          continue;
        }

        if (!includeQueued && !data.shouldQueuePersistence()) {
          continue;
        }

        SpawnerRecord snapshot = data.snapshot();
        data.markQueuedForPersistence(snapshot.version());
        sink.accept(snapshot);
      }
    }
  }

  private void refreshOpenSessionsFromConfig() {
    Set<String> refreshed = new HashSet<>(guiSessionsBySpawner.keySet());
    for (String spawnerId : refreshed) {
      SpawnerData data = spawnerCache.get(spawnerId);
      if (data != null) {
        SpawnerGUI.refreshOpenSessions(data);
      }
    }
  }

  private void unindexGuiSession(UUID playerId, GUISession session) {
    guiSessionsBySpawner.computeIfPresent(
        session.getSpawnerId(),
        (key, viewers) -> {
          viewers.remove(playerId);
          return viewers.isEmpty() ? null : viewers;
        });
  }

  private long addSaturated(long base, long delta) {
    if (delta <= 0) {
      return base;
    }
    if (Long.MAX_VALUE - base < delta) {
      return Long.MAX_VALUE;
    }
    return base + delta;
  }

  private Map<String, IntRange> defaultXpRanges() {
    Map<String, IntRange> ranges = new HashMap<>();

    IntRange passive = new IntRange(1, 3);
    IntRange hostile = new IntRange(5, 5);

    putRange(
        ranges,
        passive,
        "ARMADILLO",
        "AXOLOTL",
        "BEE",
        "CAMEL",
        "CAMEL_HUSK",
        "CAT",
        "CHICKEN",
        "COD",
        "COW",
        "DOLPHIN",
        "DONKEY",
        "FOX",
        "FROG",
        "GLOW_SQUID",
        "GOAT",
        "HAPPY_GHAST",
        "HORSE",
        "LLAMA",
        "MOOSHROOM",
        "MULE",
        "NAUTILUS",
        "OCELOT",
        "PANDA",
        "PARROT",
        "PIG",
        "POLAR_BEAR",
        "PUFFERFISH",
        "RABBIT",
        "SALMON",
        "SHEEP",
        "SKELETON_HORSE",
        "SNIFFER",
        "SQUID",
        "STRIDER",
        "TRADER_LLAMA",
        "TROPICAL_FISH",
        "TURTLE",
        "WOLF",
        "ZOMBIE_HORSE",
        "ZOMBIE_NAUTILUS");

    putRange(
        ranges,
        IntRange.ZERO,
        "ALLAY",
        "BAT",
        "COPPER_GOLEM",
        "CREAKING",
        "IRON_GOLEM",
        "SNOW_GOLEM",
        "TADPOLE",
        "VILLAGER",
        "WANDERING_TRADER");

    putRange(ranges, new IntRange(1, 4), "SLIME", "MAGMA_CUBE");
    putRange(ranges, new IntRange(3, 3), "ENDERMITE");

    putRange(
        ranges,
        hostile,
        "BOGGED",
        "CAVE_SPIDER",
        "CREEPER",
        "DROWNED",
        "ENDERMAN",
        "GHAST",
        "HOGLIN",
        "HUSK",
        "ILLUSIONER",
        "PARCHED",
        "PHANTOM",
        "PIGLIN",
        "PILLAGER",
        "SHULKER",
        "SILVERFISH",
        "SKELETON",
        "SPIDER",
        "STRAY",
        "VEX",
        "VINDICATOR",
        "WARDEN",
        "WITCH",
        "WITHER_SKELETON",
        "ZOGLIN",
        "ZOMBIE",
        "ZOMBIE_VILLAGER",
        "ZOMBIFIED_PIGLIN");

    putRange(
        ranges,
        new IntRange(10, 10),
        "BLAZE",
        "BREEZE",
        "ELDER_GUARDIAN",
        "EVOKER",
        "GUARDIAN");

    putRange(ranges, new IntRange(20, 20), "PIGLIN_BRUTE", "RAVAGER");
    putRange(ranges, new IntRange(50, 50), "WITHER");
    putRange(ranges, new IntRange(500, 500), "ENDER_DRAGON");

    return ranges;
  }

  private void putRange(Map<String, IntRange> ranges, IntRange range, String... types) {
    for (String type : types) {
      ranges.put(SpawnerTypes.canonicalType(type), range);
    }
  }

  private static final class IntRange {
    private static final IntRange ZERO = new IntRange(0, 0);

    private final int min;
    private final int max;

    private IntRange(int min, int max) {
      int low = Math.max(0, Math.min(min, max));
      int high = Math.max(low, Math.max(min, max));
      this.min = low;
      this.max = high;
    }

    private long roll(ThreadLocalRandom random) {
      if (max <= min) {
        return min;
      }
      return min + random.nextInt(max - min + 1);
    }
  }

  public VersionChecker getVersionChecker() {
    return versionChecker;
  }
}
