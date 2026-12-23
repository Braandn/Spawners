package de.braandn.events;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Vector;

import de.braandn.SpawnersPlugin;
import de.braandn.utils.ExperienceOrbs;
import de.braandn.utils.GUISession;
import de.braandn.utils.SpawnerData;
import de.braandn.utils.SpawnerItem;
import de.braandn.utils.SpawnerTypes;

public class SpawnerGUI implements Listener {

  private static final String ALL_SELECTION = "ALL";

  /** Mirrors the slots of the shipped config.yml for configs that lack a key. */
  private static final Map<String, Integer> DEFAULT_SLOTS =
      Map.ofEntries(
          Map.entry("main-gui.spawner", 11),
          Map.entry("main-gui.storage", 13),
          Map.entry("main-gui.experience", 15),
          Map.entry("storage-gui.close", 45),
          Map.entry("storage-gui.back", 48),
          Map.entry("storage-gui.collect", 49),
          Map.entry("storage-gui.next", 50),
          Map.entry("storage-gui.drop", 53),
          Map.entry("stack-gui.back", 0),
          Map.entry("stack-gui.take", 3),
          Map.entry("stack-gui.take-all", 5),
          Map.entry("confirm-gui.confirm", 11),
          Map.entry("confirm-gui.cancel", 15));

  public static void openMainGui(Player player, SpawnerData data, boolean isOwner) {
    flushOwnStorageSync(player);
    Inventory inv = Bukkit.createInventory(null, 27, buildMainTitle(data));
    renderMainInventory(inv, data);

    GUISession session = new GUISession(data.getSpawnerId(), isOwner, GUISession.Type.MAIN, inv);
    SpawnersPlugin.getInstance().trackGuiSession(player.getUniqueId(), session);
    player.openInventory(inv);
  }

  public static void openStorageGui(Player player, SpawnerData data, boolean isOwner, int page) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    String rememberedFilter = plugin.getStoredStorageFilter(player.getUniqueId(), data.getSpawnerId());
    openStorageGui(
        player,
        data,
        isOwner,
        page,
        rememberedFilter != null ? rememberedFilter : ALL_SELECTION);
  }

  private static void openStorageGui(
      Player player, SpawnerData data, boolean isOwner, int page, String selectedStorageFilter) {
    flushOwnStorageSync(player);
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    int normalizedPage = normalizeStoragePage(data, page);
    String normalizedSelection = normalizeStorageSelection(selectedStorageFilter);
    Inventory inv = Bukkit.createInventory(null, 54, buildStorageTitle(data, normalizedPage));
    renderStorageInventory(inv, data, normalizedPage, normalizedSelection);
    plugin.rememberStorageFilter(player.getUniqueId(), data.getSpawnerId(), normalizedSelection);

    GUISession session = new GUISession(data.getSpawnerId(), isOwner, GUISession.Type.STORAGE, inv);
    session.setPage(normalizedPage);
    session.setSelectedStorageFilter(normalizedSelection);
    synchronized (data) {
      session.setStorageReadOnly(
          isStorageEditedByOther(plugin, player.getUniqueId(), data.getSpawnerId()));
      plugin.trackGuiSession(player.getUniqueId(), session);
    }
    player.openInventory(inv);
    if (player.getOpenInventory().getTopInventory() != inv) {
      plugin.clearGuiSession(player.getUniqueId());
    }
  }

  private static boolean isStorageEditedByOther(
      SpawnersPlugin plugin, UUID playerId, String spawnerId) {
    for (UUID viewerId : plugin.getGuiViewers(spawnerId)) {
      if (viewerId.equals(playerId)) continue;
      GUISession other = plugin.getGuiSession(viewerId);
      if (other == null
          || other.getType() != GUISession.Type.STORAGE
          || !other.getSpawnerId().equals(spawnerId)
          || !canModify(other, plugin)) {
        continue;
      }

      Player viewer = Bukkit.getPlayer(viewerId);
      if (viewer == null
          || (Bukkit.isOwnedByCurrentRegion(viewer)
              && viewer.getOpenInventory().getTopInventory() != other.getInventory())) {
        plugin.clearGuiSession(viewerId);
        continue;
      }
      return true;
    }
    return false;
  }

  /**
   * Whether every pending storage edit of this spawner can be written to its data right now. A
   * viewer owned by another region cannot be touched from here, so callers must back off.
   */
  public static boolean canFlushStorageSyncs(SpawnerData data) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    for (UUID viewerId : plugin.getGuiViewers(data.getSpawnerId())) {
      GUISession session = plugin.getGuiSession(viewerId);
      if (session == null
          || session.getType() != GUISession.Type.STORAGE
          || !session.isStorageSyncPending()) {
        continue;
      }

      Player viewer = Bukkit.getPlayer(viewerId);
      if (viewer != null && !Bukkit.isOwnedByCurrentRegion(viewer)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Writes every pending storage edit into the data. Must run before the data is paid out, or the
   * items an editor already took would be paid out a second time.
   */
  public static void flushStorageSyncs(SpawnerData data) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    for (UUID viewerId : plugin.getGuiViewers(data.getSpawnerId())) {
      GUISession session = plugin.getGuiSession(viewerId);
      if (session == null
          || session.getType() != GUISession.Type.STORAGE
          || !session.isStorageSyncPending()) {
        continue;
      }

      Player viewer = Bukkit.getPlayer(viewerId);
      if (viewer == null || !Bukkit.isOwnedByCurrentRegion(viewer)) {
        continue;
      }
      syncStoragePage(session, data);
      session.setStorageSyncPending(false);
    }
  }

  /**
   * Writes the pending edit of the player's current storage page. Must run before another screen
   * replaces the session: the close handler and the delayed sync only know the tracked session, so
   * the items the player already took would stay in the storage as well.
   */
  private static void flushOwnStorageSync(Player player) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    GUISession session = plugin.getGuiSession(player.getUniqueId());
    if (session == null
        || session.getType() != GUISession.Type.STORAGE
        || !session.isStorageSyncPending()) {
      return;
    }

    SpawnerData data = plugin.getSpawnerCache().get(session.getSpawnerId());
    if (data != null && syncStoragePage(session, data)) {
      refreshOpenSessions(data, player.getUniqueId());
    }
    session.setStorageSyncPending(false);
  }

  public static void openStackGui(Player player, SpawnerData data) {
    flushOwnStorageSync(player);
    boolean isOwner = player.getUniqueId().toString().equals(data.getOwnerUuid());
    String title =
        SpawnerItem.color(
            SpawnersPlugin.getInstance()
                .getConfig()
                .getString("stack-gui.title", "&b%type% &7Spawner Stack")
                .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()))
                .replace("%amount%", String.valueOf(data.getAmount())));

    Inventory inv = Bukkit.createInventory(null, 9, title);
    renderStackInventory(inv, data);

    GUISession session = new GUISession(data.getSpawnerId(), isOwner, GUISession.Type.STACK, inv);
    SpawnersPlugin.getInstance().trackGuiSession(player.getUniqueId(), session);
    player.openInventory(inv);
  }

  public static void openConfirmGui(Player player, SpawnerData data, int pendingAmount) {
    flushOwnStorageSync(player);
    boolean isOwner = player.getUniqueId().toString().equals(data.getOwnerUuid());
    int addableAmount = getAddableSpawnerAmount(data, pendingAmount);
    int previewAmount = getPreviewSpawnerAmount(data, pendingAmount);
    String title =
        SpawnerItem.color(
            SpawnersPlugin.getInstance()
                .getConfig()
                .getString("confirm-gui.title", "&eConfirm Stack")
                .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()))
                .replace("%amount%", String.valueOf(data.getAmount()))
                .replace("%new_amount%", String.valueOf(previewAmount))
                .replace("%add_amount%", String.valueOf(addableAmount)));

    Inventory inv = Bukkit.createInventory(null, 27, title);
    renderConfirmInventory(inv, data, pendingAmount);

    GUISession session = new GUISession(data.getSpawnerId(), isOwner, GUISession.Type.CONFIRM, inv);
    session.setPendingAmount(Math.max(1, pendingAmount));
    SpawnersPlugin.getInstance().trackGuiSession(player.getUniqueId(), session);
    player.openInventory(inv);
  }

  public static void refreshOpenSessions(SpawnerData data) {
    refreshOpenSessions(data, null);
  }

  private static void refreshOpenSessions(SpawnerData data, UUID exceptViewer) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();

    for (UUID viewerId : plugin.getGuiViewers(data.getSpawnerId())) {
      if (viewerId.equals(exceptViewer)) continue;
      Player player = Bukkit.getPlayer(viewerId);
      if (player == null) {
        plugin.clearGuiSession(viewerId);
        continue;
      }

      if (Bukkit.isOwnedByCurrentRegion(player)) {
        refreshViewer(plugin, player, data);
      } else {
        player.getScheduler().run(plugin, task -> refreshViewer(plugin, player, data), null);
      }
    }
  }

  private static void refreshViewer(SpawnersPlugin plugin, Player player, SpawnerData data) {
    UUID viewerId = player.getUniqueId();
    GUISession session = plugin.getGuiSession(viewerId);
    if (session == null || !session.getSpawnerId().equals(data.getSpawnerId())) {
      return;
    }
    if (player.getOpenInventory().getTopInventory() != session.getInventory()) {
      plugin.clearGuiSession(viewerId);
      return;
    }

    switch (session.getType()) {
      case MAIN -> renderMainInventory(session.getInventory(), data);
      case STORAGE -> {
        if (session.isStorageSyncPending()) {
          if (syncStoragePage(session, data)) {
            refreshOpenSessions(data, viewerId);
          }
          session.setStorageSyncPending(false);
        }
        int normalizedPage = normalizeStoragePage(data, session.getPage());
        String normalizedSelection = normalizeStorageSelection(session.getSelectedStorageFilter());
        session.setPage(normalizedPage);
        session.setSelectedStorageFilter(normalizedSelection);
        renderStorageInventory(session.getInventory(), data, normalizedPage, normalizedSelection);
      }
      case STACK -> renderStackInventory(session.getInventory(), data);
      case CONFIRM ->
          renderConfirmInventory(session.getInventory(), data, session.getPendingAmount());
    }
    player.updateInventory();
  }

  @EventHandler(priority = EventPriority.HIGH)
  public void onInventoryClick(InventoryClickEvent e) {
    if (!(e.getWhoClicked() instanceof Player)) return;
    Player player = (Player) e.getWhoClicked();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    GUISession session = plugin.getGuiSession(player.getUniqueId());
    if (session == null) return;

    if (e.getInventory() != session.getInventory()) {
      plugin.clearGuiSession(player.getUniqueId());
      return;
    }

    boolean storageSession = session.getType() == GUISession.Type.STORAGE;
    boolean clickTop = e.getClickedInventory() == session.getInventory();
    boolean controlRowClick = clickTop && e.getSlot() >= 45;
    boolean canModify = canModify(session, plugin);

    if (!storageSession || controlRowClick) {
      e.setCancelled(true);
    }

    SpawnerData data = plugin.getSpawnerCache().get(session.getSpawnerId());
    if (data == null) {
      e.setCancelled(true);
      player.closeInventory();
      return;
    }
    if (data.isRemoved()) {
      e.setCancelled(true);
      player.closeInventory();
      return;
    }

    if (storageSession && !canModify && !controlRowClick) {
      e.setCancelled(true);
      return;
    }

    if (storageSession && !controlRowClick) {
      scheduleStorageSync(player, session);
      return;
    }

    int slot = e.getSlot();
    switch (session.getType()) {
      case MAIN -> handleMainClick(player, session, data, slot);
      case STORAGE -> handleStorageClick(player, session, data, e);
      case STACK -> handleStackClick(player, session, data, slot);
      case CONFIRM -> handleConfirmClick(player, session, data, slot);
    }
  }

  @EventHandler(priority = EventPriority.HIGH)
  public void onInventoryDrag(InventoryDragEvent e) {
    if (!(e.getWhoClicked() instanceof Player)) return;
    Player player = (Player) e.getWhoClicked();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    GUISession session = plugin.getGuiSession(player.getUniqueId());
    if (session == null) return;
    if (e.getInventory() != session.getInventory()) return;

    if (session.getType() != GUISession.Type.STORAGE) {
      e.setCancelled(true);
      return;
    }

    if (!canModify(session, plugin)) {
      e.setCancelled(true);
      return;
    }

    for (int raw : e.getRawSlots()) {
      if (raw >= 45 && raw < 54) {
        e.setCancelled(true);
        return;
      }
    }

    scheduleStorageSync(player, session);
  }

  @EventHandler
  public void onInventoryClose(InventoryCloseEvent e) {
    if (!(e.getPlayer() instanceof Player)) return;
    Player player = (Player) e.getPlayer();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    GUISession session = plugin.getGuiSession(player.getUniqueId());
    if (session == null) return;
    if (e.getInventory() != session.getInventory()) return;

    if (session.getType() == GUISession.Type.STORAGE) {
      SpawnerData data = plugin.getSpawnerCache().get(session.getSpawnerId());
      if (data != null && syncStoragePage(session, data)) {
        refreshOpenSessions(data, player.getUniqueId());
      }
      session.setStorageSyncPending(false);
    }
    plugin.clearGuiSession(player.getUniqueId());
  }

  @EventHandler
  public void onPlayerQuit(PlayerQuitEvent e) {
    Player player = e.getPlayer();
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    GUISession session = plugin.getGuiSession(player.getUniqueId());
    if (session == null) return;

    if (session.getType() == GUISession.Type.STORAGE) {
      SpawnerData data = plugin.getSpawnerCache().get(session.getSpawnerId());
      if (data != null && syncStoragePage(session, data)) {
        refreshOpenSessions(data, player.getUniqueId());
      }
      session.setStorageSyncPending(false);
    }
    plugin.clearGuiSession(player.getUniqueId());
  }

  private void handleMainClick(Player player, GUISession session, SpawnerData data, int slot) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    int storageSlot = buttonSlot(plugin, "main-gui.storage");
    int spawnerSlot = buttonSlot(plugin, "main-gui.spawner");
    int xpSlot = buttonSlot(plugin, "main-gui.experience");

    if (slot == storageSlot) {
      openStorageGui(player, data, session.isOwner(), 0);
    } else if (slot == spawnerSlot) {
      openStackGui(player, data);
    } else if (slot == xpSlot && plugin.getConfig().getBoolean("spawner.collect-xp", true)) {
      if (!canModify(session, plugin)) {
        SpawnerItem.sendConfiguredMessage(player, "messages.view-only");
        return;
      }
      collectXp(player, data);
      openMainGui(player, data, session.isOwner());
    }
  }

  private void handleStorageClick(
      Player player, GUISession session, SpawnerData data, InventoryClickEvent event) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    if (syncStoragePage(session, data)) {
      refreshOpenSessions(data, player.getUniqueId());
    }
    String normalizedSelection = normalizeStorageSelection(session.getSelectedStorageFilter());
    session.setSelectedStorageFilter(normalizedSelection);
    int slot = event.getSlot();
    boolean closeButton = isButton(plugin, "storage-gui.close", slot);
    boolean backButton = isButton(plugin, "storage-gui.back", slot);
    boolean collectButton = isButton(plugin, "storage-gui.collect", slot);
    boolean nextButton = isButton(plugin, "storage-gui.next", slot);
    boolean dropButton = isButton(plugin, "storage-gui.drop", slot);

    if (closeButton) {
      openMainGui(player, data, session.isOwner());
      return;
    }
    if (backButton) {
      if (session.getPage() > 0)
        openStorageGui(
            player,
            data,
            session.isOwner(),
            session.getPage() - 1,
            session.getSelectedStorageFilter());
      return;
    }
    if (nextButton) {
      int total = Math.max(1, (int) Math.ceil(data.getInventory().size() / 45.0));
      if (session.getPage() < total - 1)
        openStorageGui(
            player,
            data,
            session.isOwner(),
            session.getPage() + 1,
            session.getSelectedStorageFilter());
      return;
    }

    if (!canModify(session, plugin)) {
      SpawnerItem.sendConfiguredMessage(player, "messages.view-only");
      return;
    }

    if ((collectButton || dropButton) && event.isRightClick()) {
      cycleStorageSelection(session, data);
      plugin.rememberStorageFilter(
          player.getUniqueId(), data.getSpawnerId(), session.getSelectedStorageFilter());
      renderStorageInventory(
          session.getInventory(), data, session.getPage(), session.getSelectedStorageFilter());
      player.updateInventory();
      return;
    }

    if (collectButton) {
      collectItems(player, data, session.getSelectedStorageFilter());
      openStorageGui(player, data, session.isOwner(), 0, session.getSelectedStorageFilter());
    } else if (dropButton) {
      dropItems(player, data, session.getSelectedStorageFilter());
      openStorageGui(player, data, session.isOwner(), 0, session.getSelectedStorageFilter());
    }
  }

  private void handleStackClick(Player player, GUISession session, SpawnerData data, int slot) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    boolean backButton = isButton(plugin, "stack-gui.back", slot);
    boolean takeButton = isButton(plugin, "stack-gui.take", slot);
    boolean takeAllButton = isButton(plugin, "stack-gui.take-all", slot);

    if (backButton) {
      openMainGui(player, data, session.isOwner());
      return;
    }

    if (!takeButton && !takeAllButton) return;

    if (!canModify(session, plugin)) {
      SpawnerItem.sendConfiguredMessage(player, "messages.view-only");
      return;
    }

    if (takeButton) {
      boolean removed = handleTake(player, data, plugin);
      if (!removed) openStackGui(player, data);
      return;
    }

    handleTakeAll(player, data, plugin);
  }

  private void handleConfirmClick(Player player, GUISession session, SpawnerData data, int slot) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    if (isButton(plugin, "confirm-gui.cancel", slot)) {
      openMainGui(player, data, session.isOwner());
      return;
    }
    if (!isButton(plugin, "confirm-gui.confirm", slot)) return;

    if (!canModify(session, plugin)) {
      SpawnerItem.sendConfiguredMessage(player, "messages.view-only");
      return;
    }

    if (handleAddFromHand(player, data, plugin)) {
      openMainGui(player, data, session.isOwner());
    }
  }

  private void collectXp(Player player, SpawnerData data) {
    long xp;
    synchronized (data) {
      xp = data.getExperience();
      if (xp <= 0) return;
      data.setExperience(0);
    }
    spawnXpOrbsAtPlayer(player, xp);
    refreshOpenSessions(data);

    SpawnerItem.sendConfiguredMessage(
        player, "messages.collected-xp", msg -> msg.replace("%amount%", String.valueOf(xp)));
  }

  private void collectItems(Player player, SpawnerData data, String selectedFilter) {
    synchronized (data) {
      FilteredInventory filteredInventory = splitInventoryBySelection(data, selectedFilter);
      if (filteredInventory.selectedItems().isEmpty()) {
        return;
      }

      List<ItemStack> remaining = new ArrayList<>(filteredInventory.remainingItems());
      for (ItemStack item : filteredInventory.selectedItems()) {
        if (item == null) {
          continue;
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(item.clone());
        if (!leftover.isEmpty()) {
          remaining.addAll(leftover.values());
        }
      }

      data.setInventory(remaining);
    }
    refreshOpenSessions(data);
  }

  private void dropItems(Player player, SpawnerData data, String selectedFilter) {
    synchronized (data) {
      FilteredInventory filteredInventory = splitInventoryBySelection(data, selectedFilter);
      if (filteredInventory.selectedItems().isEmpty()) {
        return;
      }

      for (ItemStack item : filteredInventory.selectedItems()) {
        if (item == null) continue;
        dropLikePlayerThrow(player, item);
      }
      data.setInventory(filteredInventory.remainingItems());
    }
    refreshOpenSessions(data);
  }

  private boolean handleTake(Player player, SpawnerData data, SpawnersPlugin plugin) {
    if (!isOwnedBySpawnerRegion(data)) {
      player.closeInventory();
      return true;
    }

    if (!canFlushStorageSyncs(data)) {
      player.closeInventory();
      return true;
    }
    flushStorageSyncs(data);
    SpawnerData.Payout payout = data.takeOne();
    if (payout == null) {
      player.closeInventory();
      return true;
    }

    ItemStack spawnerItem = SpawnerItem.buildSpawnerItem(data.getSpawnerType(), 1);
    Map<Integer, ItemStack> leftover = player.getInventory().addItem(spawnerItem);
    if (!leftover.isEmpty()) {
      leftover.values().forEach(it -> dropLikePlayerThrow(player, it));
    }

    if (payout.removed()) {
      player.closeInventory();
      releaseSpawner(data, payout, plugin);
    } else {
      updatePlacedAmount(data);
      refreshOpenSessions(data);
    }

    SpawnerItem.sendConfiguredMessage(
        player,
        "messages.spawner-taken",
        msg -> msg.replace("%type%", SpawnerItem.formatType(data.getSpawnerType())));
    return payout.removed();
  }

  private void handleTakeAll(Player player, SpawnerData data, SpawnersPlugin plugin) {
    if (!isOwnedBySpawnerRegion(data)) {
      player.closeInventory();
      return;
    }

    if (!canFlushStorageSyncs(data)) {
      player.closeInventory();
      return;
    }
    flushStorageSyncs(data);
    SpawnerData.Payout payout = data.takeAll();
    if (payout == null) {
      player.closeInventory();
      return;
    }

    int packedAmount = payout.amount();
    ItemStack packed = SpawnerItem.buildSpawnerItem(data.getSpawnerType(), packedAmount);
    Map<Integer, ItemStack> leftover = player.getInventory().addItem(packed);
    if (!leftover.isEmpty()) {
      leftover.values().forEach(it -> dropLikePlayerThrow(player, it));
    }

    player.closeInventory();
    releaseSpawner(data, payout, plugin);

    SpawnerItem.sendConfiguredMessage(
        player,
        "messages.spawner-taken-all",
        msg ->
            msg.replace("%amount%", String.valueOf(packedAmount))
                .replace("%type%", SpawnerItem.formatType(data.getSpawnerType())));
  }

  private boolean handleAddFromHand(Player player, SpawnerData data, SpawnersPlugin plugin) {
    ItemStack hand = player.getInventory().getItemInMainHand();
    if (!SpawnerItem.isCustomSpawner(hand)) {
      SpawnerItem.sendConfiguredMessage(player, "messages.wrong-type");
      return false;
    }

    String handType = SpawnerItem.getSpawnerType(hand);
    if (!SpawnerTypes.sameType(data.getSpawnerType(), handType)) {
      SpawnerItem.sendConfiguredMessage(player, "messages.wrong-type");
      return false;
    }

    int handAmount = SpawnerItem.getSpawnerAmount(hand);
    int addableAmount = data.tryAddAmount(handAmount, plugin.getMaxSpawnerStack());
    if (addableAmount <= 0) {
      return false;
    }

    consumeSpawnerFromHand(player, hand, handType, handAmount, addableAmount);
    updatePlacedAmount(data);
    refreshOpenSessions(data);

    SpawnerItem.sendConfiguredMessage(
        player,
        "messages.spawner-stacked",
        msg ->
            msg.replace("%amount%", String.valueOf(data.getAmount()))
                .replace("%type%", SpawnerItem.formatType(data.getSpawnerType())));

    return true;
  }

  private void consumeSpawnerFromHand(
      Player player,
      ItemStack hand,
      String handType,
      int handPackedAmount,
      int consumedPackedAmount) {
    if (consumedPackedAmount >= handPackedAmount) {
      if (hand.getAmount() > 1) {
        hand.setAmount(hand.getAmount() - 1);
      } else {
        player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
      }
      return;
    }

    int leftoverPackedAmount = handPackedAmount - consumedPackedAmount;
    ItemStack leftoverItem = SpawnerItem.buildSpawnerItem(handType, leftoverPackedAmount);

    if (hand.getAmount() <= 1) {
      player.getInventory().setItemInMainHand(leftoverItem);
      return;
    }

    ItemStack remainingOriginalItems = hand.clone();
    remainingOriginalItems.setAmount(hand.getAmount() - 1);
    player.getInventory().setItemInMainHand(leftoverItem);

    Map<Integer, ItemStack> overflow = player.getInventory().addItem(remainingOriginalItems);
    overflow.values().forEach(item -> dropLikePlayerThrow(player, item));
  }

  private boolean isOwnedBySpawnerRegion(SpawnerData data) {
    World world = Bukkit.getWorld(data.getWorld());
    return world == null || Bukkit.isOwnedByCurrentRegion(world, data.getChunkX(), data.getChunkZ());
  }

  private void releaseSpawner(SpawnerData data, SpawnerData.Payout payout, SpawnersPlugin plugin) {
    World world = Bukkit.getWorld(data.getWorld());
    if (world != null) {
      Location loc =
          new Location(world, data.getBlockX() + 0.5, data.getBlockY() + 0.5, data.getBlockZ() + 0.5);
      for (ItemStack item : payout.items()) {
        if (item != null) world.dropItemNaturally(loc, item);
      }
      if (payout.experience() > 0) {
        ExperienceOrbs.spawn(loc, payout.experience());
      }
      world.getBlockAt(data.getBlockX(), data.getBlockY(), data.getBlockZ()).setType(Material.AIR);
    }
    plugin.unregisterSpawner(data.getSpawnerId());
  }

  private void updatePlacedAmount(SpawnerData data) {
    World world = Bukkit.getWorld(data.getWorld());
    if (world == null) return;
    Bukkit.getRegionScheduler()
        .execute(
            SpawnersPlugin.getInstance(),
            world,
            data.getChunkX(),
            data.getChunkZ(),
            () ->
                SpawnerItem.updatePlacedSpawnerAmount(
                    world.getBlockAt(data.getBlockX(), data.getBlockY(), data.getBlockZ()),
                    data.getAmount()));
  }

  private void spawnXpOrbsAtPlayer(Player player, long totalXp) {
    if (totalXp <= 0) return;
    ExperienceOrbs.spawn(player.getLocation().add(0.0d, 0.25d, 0.0d), totalXp);
  }

  private void dropLikePlayerThrow(Player player, ItemStack item) {
    if (item == null || item.getType().isAir() || item.getAmount() <= 0) return;

    Location base = player.getLocation();
    double spawnY = player.getEyeLocation().getY() - 0.3d;
    Location spawnLoc = new Location(player.getWorld(), base.getX(), spawnY, base.getZ(), base.getYaw(), base.getPitch());

    Item dropped = player.getWorld().dropItem(spawnLoc, item.clone());
    dropped.setVelocity(buildNaturalDropVelocity(base.getYaw(), base.getPitch()));
    dropped.setPickupDelay(40);
    dropped.setThrower(player.getUniqueId());
  }

  private Vector buildNaturalDropVelocity(float yaw, float pitch) {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    double pitchRad = Math.toRadians(pitch);
    double yawRad = Math.toRadians(yaw);

    double sinPitch = Math.sin(pitchRad);
    double cosPitch = Math.cos(pitchRad);
    double sinYaw = Math.sin(yawRad);
    double cosYaw = Math.cos(yawRad);

    double theta = random.nextDouble(0.0d, Math.PI * 2.0d);
    double jitter = 0.02d * random.nextDouble();

    double x = (-sinYaw * cosPitch * 0.3d) + (Math.cos(theta) * jitter);
    double y = (-sinPitch * 0.3d) + 0.1d + ((random.nextDouble() - random.nextDouble()) * 0.1d);
    double z = (cosYaw * cosPitch * 0.3d) + (Math.sin(theta) * jitter);

    return new Vector(x, y, z);
  }

  private void scheduleStorageSync(Player player, GUISession expectedSession) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    expectedSession.setStorageSyncPending(true);
    player
        .getScheduler()
        .run(
            plugin,
            task -> {
              expectedSession.setStorageSyncPending(false);
              GUISession current = plugin.getGuiSession(player.getUniqueId());
              if (current == null || current != expectedSession) return;
              if (current.getType() != GUISession.Type.STORAGE) return;
              SpawnerData data = plugin.getSpawnerCache().get(current.getSpawnerId());
              if (data == null) return;
              if (syncStoragePage(current, data)) {
                refreshOpenSessions(data, player.getUniqueId());
              }
            },
            null);
  }

  private static boolean syncStoragePage(GUISession session, SpawnerData data) {
    if (session.getType() != GUISession.Type.STORAGE
        || !canModify(session, SpawnersPlugin.getInstance())) {
      return false;
    }

    int start = Math.max(0, session.getPage() * 45);
    synchronized (data) {
      List<ItemStack> current = data.getInventory();
      int prefixEnd = Math.min(start, current.size());
      int suffixStart = Math.min(start + 45, current.size());

      List<ItemStack> rebuilt = new ArrayList<>(current.size() + 45);
      for (int i = 0; i < prefixEnd; i++) {
        ItemStack item = current.get(i);
        if (item != null && !item.getType().isAir()) rebuilt.add(item.clone());
      }

      for (int slot = 0; slot < 45; slot++) {
        ItemStack item = session.getInventory().getItem(slot);
        if (item != null && !item.getType().isAir()) {
          rebuilt.add(item.clone());
        }
      }

      for (int i = suffixStart; i < current.size(); i++) {
        ItemStack item = current.get(i);
        if (item != null && !item.getType().isAir()) rebuilt.add(item.clone());
      }

      if (rebuilt.equals(current)) return false;
      data.setInventory(rebuilt);
      return true;
    }
  }

  private static boolean isButton(SpawnersPlugin plugin, String path, int slot) {
    return plugin.getConfig().getBoolean(path + ".enabled", true)
        && buttonSlot(plugin, path) == slot;
  }

  private static int buttonSlot(SpawnersPlugin plugin, String path) {
    return plugin.getConfig().getInt(path + ".slot", DEFAULT_SLOTS.getOrDefault(path, 0));
  }

  private static boolean canModify(GUISession session, SpawnersPlugin plugin) {
    if (session.isStorageReadOnly()) return false;
    if (session.isOwner()) return true;
    String access = plugin.getConfig().getString("spawner.non-owner-access", "normal");
    return access.equalsIgnoreCase("normal");
  }

  private static String buildMainTitle(SpawnerData data) {
    return SpawnerItem.color(
        SpawnersPlugin.getInstance()
            .getConfig()
            .getString("main-gui.title", "&b%amount%x &7%type% Spawner")
            .replace("%amount%", String.valueOf(data.getAmount()))
            .replace("%type%", SpawnerItem.formatType(data.getSpawnerType())));
  }

  private static String buildStorageTitle(SpawnerData data, int page) {
    int totalPages = Math.max(1, (int) Math.ceil(data.getInventory().size() / 45.0));
    int safePage = Math.max(0, Math.min(page, totalPages - 1));
    return SpawnerItem.color(
        SpawnersPlugin.getInstance()
            .getConfig()
            .getString("storage-gui.title", "&b%amount%x &7%type% | P%page%")
            .replace("%amount%", String.valueOf(data.getAmount()))
            .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()))
            .replace("%page%", String.valueOf(safePage + 1))
            .replace("%max_page%", String.valueOf(totalPages)));
  }

  private static void renderMainInventory(Inventory inv, SpawnerData data) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    ItemStack filler = buildItem(Material.GRAY_STAINED_GLASS_PANE, " ", Collections.emptyList());
    for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler.clone());

    int storageSlot = buttonSlot(plugin, "main-gui.storage");
    String storageName = plugin.getConfig().getString("main-gui.storage.name", "&bStorage");
    inv.setItem(storageSlot, buildItem(Material.CHEST, storageName, buildStorageLore(data)));

    int spawnerSlot = buttonSlot(plugin, "main-gui.spawner");
    String spawnerName = plugin.getConfig().getString("main-gui.spawner.name", "&dSpawner");
    List<String> spawnerLore =
        plugin.getConfig().getStringList("main-gui.spawner.lore").stream()
            .map(
                l ->
                    SpawnerItem.color(
                        l.replace("%amount%", String.valueOf(data.getAmount()))
                            .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()))))
            .collect(Collectors.toList());
    inv.setItem(spawnerSlot, buildItem(Material.SPAWNER, spawnerName, spawnerLore));

    int xpSlot = buttonSlot(plugin, "main-gui.experience");
    if (plugin.getConfig().getBoolean("spawner.collect-xp", true)) {
      String xpName = plugin.getConfig().getString("main-gui.experience.name", "&2Collect XP");
      List<String> xpLore =
          plugin.getConfig().getStringList("main-gui.experience.lore").stream()
              .map(
                  l ->
                      SpawnerItem.color(
                          l.replace("%amount%", String.valueOf(data.getExperience()))))
              .collect(Collectors.toList());
      inv.setItem(xpSlot, buildItem(Material.EXPERIENCE_BOTTLE, xpName, xpLore));
    } else {
      inv.setItem(xpSlot, filler.clone());
    }
  }

  private static void renderStorageInventory(
      Inventory inv, SpawnerData data, int page, String selectedStorageFilter) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();

    String fillStr =
        plugin.getConfig().getString("storage-gui.fill_item", "WHITE_STAINED_GLASS_PANE");
    Material fillMat = parseMaterial(fillStr, Material.WHITE_STAINED_GLASS_PANE);
    ItemStack filler = buildItem(fillMat, " ", Collections.emptyList());

    for (int i = 0; i < 45; i++) inv.setItem(i, null);
    for (int i = 45; i < 54; i++) inv.setItem(i, filler.clone());

    List<ItemStack> items = data.getInventory();
    int start = page * 45;
    for (int i = 0; i < 45 && (start + i) < items.size(); i++) {
      ItemStack item = items.get(start + i);
      if (item != null) inv.setItem(i, item.clone());
    }

    int totalPages = Math.max(1, (int) Math.ceil(items.size() / 45.0));
    boolean hasPreviousPage = page > 0;
    boolean hasNextPage = page < totalPages - 1;

    setButton(inv, "storage-gui.close", plugin, Material.BARRIER);
    setStorageNavButton(inv, "storage-gui.back", plugin, Material.PAPER, hasPreviousPage);
    setStorageNavButton(inv, "storage-gui.next", plugin, Material.PAPER, hasNextPage);
    setStorageActionButton(
        inv, "storage-gui.drop", plugin, Material.DROPPER, data, selectedStorageFilter);
    setStorageActionButton(
        inv, "storage-gui.collect", plugin, Material.CHEST, data, selectedStorageFilter);
  }

  private static void renderStackInventory(Inventory inv, SpawnerData data) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    ItemStack filler = buildItem(Material.GRAY_STAINED_GLASS_PANE, " ", Collections.emptyList());
    for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler.clone());

    setButton(inv, "stack-gui.back", plugin, Material.ARROW);
    setButton(inv, "stack-gui.take", plugin, Material.SPAWNER);
    setButton(inv, "stack-gui.take-all", plugin, Material.DROPPER);
  }

  private static void renderConfirmInventory(Inventory inv, SpawnerData data, int pendingAmount) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    int addableAmount = getAddableSpawnerAmount(data, pendingAmount);
    int previewAmount = getPreviewSpawnerAmount(data, pendingAmount);

    ItemStack filler = buildItem(Material.GRAY_STAINED_GLASS_PANE, " ", Collections.emptyList());
    for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler.clone());

    setButton(inv, "confirm-gui.confirm", plugin, Material.LIME_DYE);
    setButton(inv, "confirm-gui.cancel", plugin, Material.RED_DYE);

    int infoSlot = plugin.getConfig().getInt("confirm-gui.preview.slot", 13);
    String infoName =
        plugin.getConfig()
            .getString("confirm-gui.preview.name", "&bAdd &f%add_amount%x &7%type%")
            .replace("%add_amount%", String.valueOf(addableAmount))
            .replace("%amount%", String.valueOf(data.getAmount()))
            .replace("%new_amount%", String.valueOf(previewAmount))
            .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()));
    List<String> infoLore =
        plugin.getConfig().getStringList("confirm-gui.preview.lore").stream()
            .map(
                line ->
                    line.replace("%add_amount%", String.valueOf(addableAmount))
                        .replace("%amount%", String.valueOf(data.getAmount()))
                        .replace("%new_amount%", String.valueOf(previewAmount))
                        .replace("%type%", SpawnerItem.formatType(data.getSpawnerType())))
            .collect(Collectors.toList());
    inv.setItem(infoSlot, buildItem(Material.SPAWNER, infoName, infoLore));
  }

  private static int getAddableSpawnerAmount(SpawnerData data, int pendingAmount) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    int handAmount = Math.max(0, pendingAmount);
    int currentAmount = Math.max(0, data.getAmount());
    int remainingCapacity = Math.max(0, plugin.getMaxSpawnerStack() - currentAmount);
    return Math.min(handAmount, remainingCapacity);
  }

  private static int getPreviewSpawnerAmount(SpawnerData data, int pendingAmount) {
    return Math.max(0, data.getAmount()) + getAddableSpawnerAmount(data, pendingAmount);
  }

  private static ItemStack buildItem(Material mat, String name, List<String> lore) {
    ItemStack item = new ItemStack(mat);
    ItemMeta meta = item.getItemMeta();
    if (meta == null) return item;
    meta.setDisplayName(SpawnerItem.color(name));
    if (!lore.isEmpty()) {
      meta.setLore(lore.stream().map(SpawnerItem::color).collect(Collectors.toList()));
    }
    meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
    item.setItemMeta(meta);
    return item;
  }

  private static void setButton(
      Inventory inv, String path, SpawnersPlugin plugin, Material fallback) {
    if (!plugin.getConfig().getBoolean(path + ".enabled", true)) return;
    int slot = buttonSlot(plugin, path);
    String name = plugin.getConfig().getString(path + ".name", "");
    List<String> lore = plugin.getConfig().getStringList(path + ".lore");
    Material mat = parseMaterial(plugin.getConfig().getString(path + ".material", ""), fallback);
    inv.setItem(slot, buildItem(mat, name, lore));
  }

  private static void setStorageNavButton(
      Inventory inv, String path, SpawnersPlugin plugin, Material fallback, boolean hasTargetPage) {
    if (!plugin.getConfig().getBoolean(path + ".enabled", true)) return;

    if (!plugin.getConfig().getBoolean(path + ".show-always", false) && !hasTargetPage) {
      return;
    }

    setButton(inv, path, plugin, fallback);
  }

  private static void setStorageActionButton(
      Inventory inv,
      String path,
      SpawnersPlugin plugin,
      Material fallback,
      SpawnerData data,
      String selectedStorageFilter) {
    if (!plugin.getConfig().getBoolean(path + ".enabled", true)) return;

    int slot = buttonSlot(plugin, path);
    String name = plugin.getConfig().getString(path + ".name", "");
    Material mat = parseMaterial(plugin.getConfig().getString(path + ".material", ""), fallback);
    String normalizedSelection = normalizeStorageSelection(selectedStorageFilter);
    String selectedItemsLabel = formatSelectedItemsLabel(data, normalizedSelection);
    String selectedItemsLine =
        plugin
            .getConfig()
            .getString(
                path + ".selected_items_format",
                "&7Selected Item Types: &f%selected_items%")
            .replace("%selected_items%", selectedItemsLabel);
    String currentSyntax =
        plugin
            .getConfig()
            .getString(
                path + ".filter_syntax_current",
                "&a> &b%selected%");
    String otherSyntax =
        plugin
            .getConfig()
            .getString(
                path + ".filter_syntax_other",
                "&7> &b%other%");

    List<String> lore = new ArrayList<>();
    for (String line : plugin.getConfig().getStringList(path + ".lore")) {
      if ("%selected_items%".equals(line)) {
        lore.add(selectedItemsLine);
        continue;
      }
      if ("%filter_syntax%".equals(line)) {
        lore.addAll(buildFilterSyntaxLines(data, normalizedSelection, currentSyntax, otherSyntax));
        continue;
      }
      lore.add(line.replace("%selected_items%", selectedItemsLabel));
    }

    inv.setItem(slot, buildItem(mat, name, lore));
  }

  private static Material parseMaterial(String name, Material fallback) {
    try {
      return Material.valueOf(name.toUpperCase());
    } catch (IllegalArgumentException | NullPointerException e) {
      return fallback;
    }
  }

  private static List<String> buildStorageLore(SpawnerData data) {
    SpawnersPlugin plugin = SpawnersPlugin.getInstance();
    List<String> config = plugin.getConfig().getStringList("main-gui.storage.lore");
    String syntax =
        plugin.getConfig().getString("main-gui.storage.item_list_syntax", "&b%amount%x &7%item%");
    int total = data.getTotalItemCount();
    int max = plugin.getConfig().getInt("spawner.max-items-per-spawner", 15000);
    double pct = max > 0 ? (total * 100.0 / max) : 0.0;

    Map<String, Integer> counts = new LinkedHashMap<>();
    for (ItemStack item : data.getInventory()) {
      if (item == null) continue;
      String key =
          (item.hasItemMeta() && item.getItemMeta().hasDisplayName())
              ? item.getItemMeta().getDisplayName()
              : SpawnerItem.formatType(item.getType().name());
      counts.merge(key, item.getAmount(), Integer::sum);
    }

    List<String> result = new ArrayList<>();
    for (String line : config) {
      if (line.equals("%item_list%")) {
        counts.forEach(
            (name, amt) ->
                result.add(
                    SpawnerItem.color(
                        syntax.replace("%amount%", String.valueOf(amt)).replace("%item%", name))));
      } else {
        result.add(
            SpawnerItem.color(
                line.replace("%percentage%", String.format("%.1f%%", pct))
                    .replace("%amount%", String.valueOf(data.getAmount()))
                    .replace("%type%", SpawnerItem.formatType(data.getSpawnerType()))));
      }
    }
    return result;
  }

  private void cycleStorageSelection(GUISession session, SpawnerData data) {
    String currentSelection = normalizeStorageSelection(session.getSelectedStorageFilter());
    List<String> availableSelections = getStorageSelectionOrder(data, currentSelection);
    if (availableSelections.isEmpty()) {
      session.setSelectedStorageFilter(ALL_SELECTION);
      return;
    }

    int currentIndex = availableSelections.indexOf(currentSelection);
    int nextIndex = currentIndex < 0 ? 0 : (currentIndex + 1) % availableSelections.size();
    session.setSelectedStorageFilter(availableSelections.get(nextIndex));
  }

  private static String normalizeStorageSelection(String selectedStorageFilter) {
    if (selectedStorageFilter == null || selectedStorageFilter.isBlank()) {
      return ALL_SELECTION;
    }
    return selectedStorageFilter;
  }

  private static List<String> getStorageSelectionOrder(
      SpawnerData data, String selectedStorageFilter) {
    Set<String> itemTypes = new LinkedHashSet<>();
    for (ItemStack item : data.getInventory()) {
      String key = getStorageSelectionKey(item);
      if (key != null) {
        itemTypes.add(key);
      }
    }

    List<String> order = new ArrayList<>();
    order.add(ALL_SELECTION);
    if (!ALL_SELECTION.equals(selectedStorageFilter)
        && selectedStorageFilter != null
        && !selectedStorageFilter.isBlank()) {
      itemTypes.add(selectedStorageFilter);
    }
    order.addAll(itemTypes.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList());

    return order;
  }

  private static String formatSelectedItemsLabel(SpawnerData data, String selectedStorageFilter) {
    String normalized = normalizeStorageSelection(selectedStorageFilter);
    return ALL_SELECTION.equals(normalized) ? "ALL" : normalized;
  }

  private static List<String> buildFilterSyntaxLines(
      SpawnerData data, String selectedStorageFilter, String currentSyntax, String otherSyntax) {
    List<String> lines = new ArrayList<>();
    for (String option : getStorageSelectionOrder(data, selectedStorageFilter)) {
      if (option.equals(selectedStorageFilter)) {
        lines.add(currentSyntax.replace("%selected%", option));
      } else {
        lines.add(otherSyntax.replace("%other%", option));
      }
    }
    return lines;
  }

  private FilteredInventory splitInventoryBySelection(SpawnerData data, String selectedFilter) {
    String normalizedSelection = normalizeStorageSelection(selectedFilter);
    if (ALL_SELECTION.equals(normalizedSelection)) {
      return new FilteredInventory(new ArrayList<>(data.getInventory()), List.of());
    }

    List<ItemStack> selected = new ArrayList<>();
    List<ItemStack> remaining = new ArrayList<>();
    for (ItemStack item : data.getInventory()) {
      if (item == null) {
        continue;
      }

      if (normalizedSelection.equals(getStorageSelectionKey(item))) {
        selected.add(item.clone());
      } else {
        remaining.add(item.clone());
      }
    }
    return new FilteredInventory(selected, remaining);
  }

  private static String getStorageSelectionKey(ItemStack item) {
    if (item == null || item.getType().isAir()) {
      return null;
    }

    if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
      return item.getItemMeta().getDisplayName();
    }
    return SpawnerItem.formatType(item.getType().name());
  }

  private static int normalizeStoragePage(SpawnerData data, int page) {
    int totalPages = Math.max(1, (int) Math.ceil(data.getInventory().size() / 45.0));
    return Math.max(0, Math.min(page, totalPages - 1));
  }

  private record FilteredInventory(List<ItemStack> selectedItems, List<ItemStack> remainingItems) {}
}
