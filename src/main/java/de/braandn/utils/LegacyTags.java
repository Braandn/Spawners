package de.braandn.utils;

import de.braandn.SpawnersPlugin;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Compatibility with the tags written while the plugin was still called MajesticSpawners. Item and
 * block data carrying {@code majesticspawners:<key>} is readable until it is copied to the current
 * keys by {@link #migrate(PersistentDataContainer)}.
 */
public final class LegacyTags {

  /** The only place that knows the pre-rename namespace. */
  private static final String LEGACY_NAMESPACE = "majesticspawners";

  private record Tag<T>(NamespacedKey current, NamespacedKey legacy, PersistentDataType<?, T> type) {

    static <T> Tag<T> of(NamespacedKey current, PersistentDataType<?, T> type) {
      return new Tag<>(current, parseLegacy(current), type);
    }

    boolean migrate(PersistentDataContainer pdc) {
      if (!pdc.has(legacy)) {
        return false;
      }
      if (!pdc.has(current)) {
        T value = readLegacy(pdc, legacy, type);
        if (value != null) {
          pdc.set(current, type, value);
        }
      }
      pdc.remove(legacy);
      return true;
    }
  }

  private static final class Tags {
    static final List<Tag<?>> ALL =
        List.of(
            Tag.of(SpawnersPlugin.SPAWNER_TYPE_KEY, PersistentDataType.STRING),
            Tag.of(SpawnersPlugin.SPAWNER_AMOUNT_KEY, PersistentDataType.INTEGER),
            Tag.of(SpawnersPlugin.PLACED_CUSTOM_KEY, PersistentDataType.BYTE),
            Tag.of(SpawnersPlugin.PLACED_OWNER_KEY, PersistentDataType.STRING));

    static final Map<NamespacedKey, NamespacedKey> LEGACY_BY_CURRENT =
        ALL.stream().collect(Collectors.toUnmodifiableMap(Tag::current, Tag::legacy));
  }

  private LegacyTags() {}

  private static NamespacedKey parseLegacy(NamespacedKey current) {
    return NamespacedKey.fromString(LEGACY_NAMESPACE + ":" + current.getKey());
  }

  private static NamespacedKey legacyOf(NamespacedKey current) {
    return Tags.LEGACY_BY_CURRENT.get(current);
  }

  private static <T> T readLegacy(
      PersistentDataContainer pdc, NamespacedKey key, PersistentDataType<?, T> type) {
    try {
      return pdc.get(key, type);
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  /** Reads the current key and falls back to its legacy counterpart. */
  public static <T> T get(
      PersistentDataContainer pdc, NamespacedKey current, PersistentDataType<?, T> type) {
    T value = pdc.get(current, type);
    return value != null ? value : readLegacy(pdc, legacyOf(current), type);
  }

  /** Checks the current key and its legacy counterpart. */
  public static boolean has(
      PersistentDataContainer pdc, NamespacedKey current, PersistentDataType<?, ?> type) {
    return pdc.has(current, type) || pdc.has(legacyOf(current), type);
  }

  public static boolean hasLegacy(PersistentDataContainer pdc) {
    for (Tag<?> tag : Tags.ALL) {
      if (pdc.has(tag.legacy())) {
        return true;
      }
    }
    return false;
  }

  /** Copies legacy values to the current keys and removes the legacy ones. */
  public static boolean migrate(PersistentDataContainer pdc) {
    boolean changed = false;
    for (Tag<?> tag : Tags.ALL) {
      changed |= tag.migrate(pdc);
    }
    return changed;
  }

  /** Migrates the item in place and returns whether it changed. */
  public static boolean migrate(ItemStack item) {
    if (item == null || item.getType() != Material.SPAWNER) {
      return false;
    }
    ItemMeta meta = item.getItemMeta();
    if (meta == null || !migrate(meta.getPersistentDataContainer())) {
      return false;
    }
    item.setItemMeta(meta);
    return true;
  }

  public static void migrate(Inventory inventory) {
    for (int slot = 0; slot < inventory.getSize(); slot++) {
      ItemStack item = inventory.getItem(slot);
      if (migrate(item)) {
        inventory.setItem(slot, item);
      }
    }
  }
}
