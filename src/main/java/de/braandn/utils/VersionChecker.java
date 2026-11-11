package de.braandn.utils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import de.braandn.SpawnersPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public class VersionChecker {

  private static final String GITHUB_REPO = "Braandn/Majestic-Spawners";
  private static final String API_URL =
      "https://api.github.com/repos/" + GITHUB_REPO + "/releases/latest";

  private static final long CHECK_INTERVAL_HOURS = 24L;
  private static final String NOTIFY_PERMISSION = "majesticspawners.update-notify";

  private final SpawnersPlugin plugin;

  private volatile UpdateInfo availableUpdate = null;

  private record UpdateInfo(String version, String downloadUrl) {}

  public VersionChecker(SpawnersPlugin plugin) {
    this.plugin = plugin;
  }

  public void start() {
    Bukkit.getAsyncScheduler()
        .runAtFixedRate(
            plugin, task -> checkForUpdate(), 0L, CHECK_INTERVAL_HOURS, TimeUnit.HOURS);
  }

  private void checkForUpdate() {
    HttpURLConnection con = null;
    try {
      con = (HttpURLConnection) new URI(API_URL).toURL().openConnection();
      con.setRequestMethod("GET");
      con.setRequestProperty("Accept", "application/vnd.github+json");
      con.setConnectTimeout(5000);
      con.setReadTimeout(5000);

      int status = con.getResponseCode();
      if (status != 200) {
        plugin.getLogger().warning("GitHub API returned HTTP " + status);
        return;
      }

      StringBuilder response = new StringBuilder();
      try (BufferedReader br =
          new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
        String line;
        while ((line = br.readLine()) != null) {
          response.append(line);
        }
      }

      String json = response.toString();
      String tagName = extractJsonField(json, "tag_name");
      String htmlUrl = extractJsonField(json, "html_url");

      if (tagName == null || htmlUrl == null) {
        plugin.getLogger().warning("Could not parse GitHub release response.");
        return;
      }

      String latestVersion = tagName.startsWith("v") ? tagName.substring(1) : tagName;
      String currentVersion = plugin.getPluginMeta().getVersion();
      boolean updateAvailable = isNewer(latestVersion, currentVersion);
      availableUpdate = updateAvailable ? new UpdateInfo(latestVersion, htmlUrl) : null;

      if (updateAvailable) {
        plugin
            .getLogger()
            .warning(
                "A new version is available: "
                    + latestVersion
                    + " (current: "
                    + currentVersion
                    + ") -> "
                    + htmlUrl);
      } else {
        plugin.getLogger().info("Plugin is up to date (" + currentVersion + ").");
      }

    } catch (IOException | URISyntaxException e) {
      plugin.getLogger().warning("Failed to check for updates: " + e.getMessage());
    } finally {
      if (con != null) {
        con.disconnect();
      }
    }
  }

  public void notifyIfOutdated(Player player) {
    UpdateInfo update = availableUpdate;
    if (update == null || !player.hasPermission(NOTIFY_PERMISSION)) return;

    Component message =
        Component.text("[" + plugin.getName() + "] ", NamedTextColor.WHITE)
            .append(Component.text("Update available: ", NamedTextColor.GREEN))
            .append(Component.text(plugin.getPluginMeta().getVersion(), NamedTextColor.RED))
            .append(Component.text(" » ", NamedTextColor.WHITE))
            .append(Component.text(update.version(), NamedTextColor.GREEN))
            .append(Component.text(" - ", NamedTextColor.WHITE))
            .append(
                Component.text("[Download]", NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.openUrl(update.downloadUrl())));
    player.getScheduler().run(plugin, task -> player.sendMessage(message), null);
  }

  private boolean isNewer(String candidate, String current) {
    int[] c = parseVersion(candidate);
    int[] v = parseVersion(current);
    for (int i = 0; i < Math.max(c.length, v.length); i++) {
      int ci = i < c.length ? c[i] : 0;
      int vi = i < v.length ? v[i] : 0;
      if (ci > vi) return true;
      if (ci < vi) return false;
    }
    return false;
  }

  private int[] parseVersion(String version) {
    String[] parts = version.split("[.\\-]");
    int[] nums = new int[parts.length];
    for (int i = 0; i < parts.length; i++) {
      try {
        nums[i] = Integer.parseInt(parts[i]);
      } catch (NumberFormatException e) {
        nums[i] = 0;
      }
    }
    return nums;
  }

  private String extractJsonField(String json, String field) {
    String key = "\"" + field + "\"";
    int keyIndex = json.indexOf(key);
    if (keyIndex == -1) return null;

    int colonIndex = json.indexOf(':', keyIndex + key.length());
    if (colonIndex == -1) return null;

    int openQuote = json.indexOf('"', colonIndex + 1);
    if (openQuote == -1) return null;

    int closeQuote = json.indexOf('"', openQuote + 1);
    if (closeQuote == -1) return null;

    return json.substring(openQuote + 1, closeQuote);
  }
}
