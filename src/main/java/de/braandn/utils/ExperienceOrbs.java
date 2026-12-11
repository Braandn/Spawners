package de.braandn.utils;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ExperienceOrb;

public final class ExperienceOrbs {
  public static final int MAX_ORBS = 64;

  private static final int[] TIERS = {2477, 1237, 617, 307, 149, 73, 37, 17, 7, 3, 1};

  private ExperienceOrbs() {}

  /**
   * Spawns the given experience as vanilla sized orbs. At most {@link #MAX_ORBS} orbs are spawned;
   * the last one carries the remaining experience (up to the int range of a single orb).
   */
  public static void spawn(Location location, long totalXp) {
    World world = location.getWorld();
    if (world == null) {
      return;
    }
    long remaining = totalXp;
    for (int spawned = 0; remaining > 0; spawned++) {
      int value =
          spawned == MAX_ORBS - 1
              ? (int) Math.min(remaining, Integer.MAX_VALUE)
              : orbValue(remaining);
      world.spawn(location, ExperienceOrb.class, orb -> orb.setExperience(value));
      remaining -= value;
      if (spawned == MAX_ORBS - 1) {
        break;
      }
    }
  }

  private static int orbValue(long amount) {
    for (int tier : TIERS) {
      if (amount >= tier) {
        return tier;
      }
    }
    return 1;
  }
}
