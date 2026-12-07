package com.example.lagwatch;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public class LagWatchPlugin extends JavaPlugin {
   private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
   private static final DateTimeFormatter SHOW_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
   private double tpsThreshold;
   private long triggerMillis;
   private long cooldownMillis;
   private int topChunks;
   private boolean useSpark;
   private SparkHook spark;
   private final Deque<Double> samples = new ArrayDeque<>();
   private long lastSampleNanos;
   private long lowSince;
   private long lastAutoSnapshot;
   private List<LagWatchPlugin.ChunkInfo> lastTop = List.of();
   private List<String> lastSummary = List.of();

   public void onEnable() {
      this.saveDefaultConfig();
      this.loadSettings();
      new File(this.getDataFolder(), "snapshots").mkdirs();
      Bukkit.getScheduler().runTask(this, this::hookSpark);
      this.lastSampleNanos = System.nanoTime();
      Bukkit.getScheduler().runTaskTimer(this, this::sample, 20L, 20L);
   }

   private void loadSettings() {
      this.reloadConfig();
      this.tpsThreshold = this.getConfig().getDouble("tps-threshold", 15.0);
      this.triggerMillis = this.getConfig().getLong("trigger-seconds", 10L) * 1000L;
      this.cooldownMillis = this.getConfig().getLong("cooldown-minutes", 5L) * 60000L;
      this.topChunks = Math.max(1, this.getConfig().getInt("top-chunks", 10));
      this.useSpark = this.getConfig().getBoolean("use-spark", true);
   }

   private void hookSpark() {
      this.spark = this.useSpark ? SparkHook.tryCreate() : null;
      this.getLogger().info(this.spark != null ? "Using Spark for TPS/MSPT." : "Spark not found or disabled; using built-in TPS measurement.");
   }

   private void sample() {
      long now = System.nanoTime();
      double seconds = (now - this.lastSampleNanos) / 1.0E9;
      this.lastSampleNanos = now;
      this.samples.addLast(Math.min(20.0, 20.0 / seconds));

      while (this.samples.size() > 5) {
         this.samples.removeFirst();
      }

      double tps = this.currentTps();
      long wall = System.currentTimeMillis();
      if (tps < this.tpsThreshold) {
         if (this.lowSince == 0L) {
            this.lowSince = wall;
         }

         if (wall - this.lowSince >= this.triggerMillis && wall - this.lastAutoSnapshot >= this.cooldownMillis) {
            this.lastAutoSnapshot = wall;
            this.takeSnapshot("Automatic: TPS below " + this.tpsThreshold + " for " + this.triggerMillis / 1000L + "s", null);
         }
      } else {
         this.lowSince = 0L;
      }
   }

   private double builtInTps() {
      return this.samples.stream().mapToDouble(Double::doubleValue).average().orElse(20.0);
   }

   private double currentTps() {
      if (this.spark != null) {
         try {
            return Math.min(20.0, this.spark.tps());
         } catch (Throwable t) {
            this.getLogger().warning("Spark stopped responding; falling back to built-in TPS.");
            this.spark = null;
         }
      }

      return this.builtInTps();
   }

   private String msptText() {
      if (this.spark != null) {
         double[] m = this.spark.mspt();
         if (m != null) {
            return String.format("%.1f ms avg, %.1f ms max (Spark, last 10s)", m[0], m[1]);
         }
      }

      return String.format("%.1f ms avg (Paper, last 100 ticks)", Bukkit.getServer().getAverageTickTime());
   }

   private void takeSnapshot(String reason, CommandSender requester) {
      LocalDateTime time = LocalDateTime.now();
      double tps = this.currentTps();
      List<String> out = new ArrayList<>();
      out.add("LagWatch snapshot - " + time.format(SHOW_TIME));
      out.add("Reason: " + reason);
      out.add(String.format("TPS: %.2f   MSPT: %s", tps, this.msptText()));
      out.add("Source: " + (this.spark != null ? "Spark" : "built-in"));
      out.add("");
      List<LagWatchPlugin.ChunkInfo> chunks = new ArrayList<>();
      Map<String, Integer> entityTotals = new HashMap<>();
      Map<String, Integer> tileTotals = new HashMap<>();
      out.add("== Worlds ==");

      for (World world : Bukkit.getWorlds()) {
         Chunk[] loaded = world.getLoadedChunks();
         int worldEntities = 0;
         int worldTiles = 0;

         for (Chunk chunk : loaded) {
            Map<String, Integer> local = new HashMap<>();
            Location focus = null;
            Entity[] entities = chunk.getEntities();

            for (Entity e : entities) {
               String type = e.getType().name();
               local.merge(type, 1, Integer::sum);
               entityTotals.merge(type, 1, Integer::sum);
               if (focus == null && !(e instanceof Player)) {
                  focus = e.getLocation();
               }
            }

            BlockState[] tiles = chunk.getTileEntities(false);

            for (BlockState s : tiles) {
               String type = s.getType().name();
               local.merge(type, 1, Integer::sum);
               tileTotals.merge(type, 1, Integer::sum);
               if (focus == null) {
                  focus = s.getLocation().add(0.5, 1.0, 0.5);
               }
            }

            worldEntities += entities.length;
            worldTiles += tiles.length;
            if (entities.length + tiles.length > 0) {
               chunks.add(new LagWatchPlugin.ChunkInfo(world.getName(), chunk.getX(), chunk.getZ(), entities.length, tiles.length, topEntries(local, 4), focus));
            }
         }

         out.add(
            String.format(
               "%s: %d chunks, %d entities, %d tile entities, %d players", world.getName(), loaded.length, worldEntities, worldTiles, world.getPlayers().size()
            )
         );
      }

      out.add("");
      chunks.sort(Comparator.comparingInt(LagWatchPlugin.ChunkInfo::score).reversed());
      List<LagWatchPlugin.ChunkInfo> top = new ArrayList<>(chunks.subList(0, Math.min(this.topChunks, chunks.size())));
      out.add("== Busiest chunks (use /lagwatch tp <#>) ==");

      for (int i = 0; i < top.size(); i++) {
         LagWatchPlugin.ChunkInfo c = top.get(i);
         out.add(
            String.format(
               "#%d %s block %d, %d  -  %d entities, %d tiles  [%s]", i + 1, c.world(), c.x() * 16 + 8, c.z() * 16 + 8, c.entities(), c.tiles(), c.breakdown()
            )
         );
      }

      out.add("");
      out.add("== Most common entities ==");
      out.add(topEntries(entityTotals, 10));
      out.add("== Most common tile entities ==");
      out.add(topEntries(tileTotals, 10));
      out.add("");
      out.add("== Players online (" + Bukkit.getOnlinePlayers().size() + ") ==");

      for (Player p : Bukkit.getOnlinePlayers()) {
         Location l = p.getLocation();
         out.add(String.format("%s - %s %d, %d, %d - ping %dms", p.getName(), l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), p.getPing()));
      }

      out.add("");
      Map<String, Integer> tasks = new HashMap<>();

      for (BukkitTask t : Bukkit.getScheduler().getPendingTasks()) {
         tasks.merge(t.getOwner().getName(), 1, Integer::sum);
      }

      out.add("== Plugins with the most scheduled tasks (hint only - use /spark profiler for proof) ==");
      out.add(topEntries(tasks, 8));
      this.lastTop = top;
      this.lastSummary = this.buildSummary(time, tps, top);
      String fileName = time.format(FILE_TIME) + ".txt";
      File file = new File(new File(this.getDataFolder(), "snapshots"), fileName);
      Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
         try {
            Files.write(file.toPath(), out, StandardCharsets.UTF_8);
         } catch (IOException e) {
            this.getLogger().warning("Could not write snapshot: " + e.getMessage());
         }
      });
      String alert = ChatColor.GOLD
         + "[LagWatch] "
         + ChatColor.YELLOW
         + String.format("Snapshot saved (TPS %.1f): ", tps)
         + ChatColor.WHITE
         + fileName
         + ChatColor.GRAY
         + " - /lagwatch last";
      this.getLogger().info(String.format("Snapshot saved (TPS %.1f): %s", tps, fileName));

      for (Player p : Bukkit.getOnlinePlayers()) {
         if (p.hasPermission("lagwatch.admin")) {
            p.sendMessage(alert);
         }
      }

      if (requester != null && !(requester instanceof Player)) {
         requester.sendMessage(ChatColor.stripColor(alert));
      }
   }

   private List<String> buildSummary(LocalDateTime time, double tps, List<LagWatchPlugin.ChunkInfo> top) {
      List<String> s = new ArrayList<>();
      s.add(ChatColor.GOLD + "[LagWatch] " + ChatColor.YELLOW + "Snapshot from " + time.format(SHOW_TIME) + String.format(" - TPS %.1f", tps));
      int shown = Math.min(5, top.size());

      for (int i = 0; i < shown; i++) {
         LagWatchPlugin.ChunkInfo c = top.get(i);
         s.add(
            ChatColor.WHITE
               + "#"
               + (i + 1)
               + " "
               + ChatColor.AQUA
               + c.world()
               + " "
               + (c.x() * 16 + 8)
               + ", "
               + (c.z() * 16 + 8)
               + ChatColor.GRAY
               + " - "
               + c.entities()
               + " entities, "
               + c.tiles()
               + " tiles: "
               + c.breakdown()
         );
      }

      if (top.size() > shown) {
         s.add(ChatColor.GRAY + "...and " + (top.size() - shown) + " more in the snapshot file.");
      }

      return s;
   }

   private static String topEntries(Map<String, Integer> counts, int limit) {
      return counts.isEmpty()
         ? "none"
         : counts.entrySet()
            .stream()
            .sorted(Entry.<String, Integer>comparingByValue().reversed())
            .limit(limit)
            .map(e -> e.getKey() + " x" + e.getValue())
            .collect(Collectors.joining(", "));
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      String sub = args.length == 0 ? "" : args[0].toLowerCase();
      switch (sub) {
         case "":
            sender.sendMessage(ChatColor.GOLD + "[LagWatch] " + ChatColor.YELLOW + String.format("TPS %.2f, MSPT %s", this.currentTps(), this.msptText()));
            sender.sendMessage(
               ChatColor.GRAY
                  + "Source: "
                  + (this.spark != null ? "Spark" : "built-in")
                  + ". Auto-snapshot below "
                  + this.tpsThreshold
                  + " TPS for "
                  + this.triggerMillis / 1000L
                  + "s."
            );
            sender.sendMessage(ChatColor.GRAY + "Usage: /" + label + " [now|last|tp <number>|reload]");
            break;
         case "now":
            this.takeSnapshot("Manual (" + sender.getName() + ")", sender);
            break;
         case "last":
            if (this.lastSummary.isEmpty()) {
               sender.sendMessage(ChatColor.RED + "No snapshot taken since the server started. Use /" + label + " now.");
            } else {
               this.lastSummary.forEach(sender::sendMessage);
            }
            break;
         case "tp":
            this.teleport(sender, label, args);
            break;
         case "reload":
            this.loadSettings();
            this.hookSpark();
            sender.sendMessage(ChatColor.GREEN + "LagWatch config reloaded.");
            break;
         default:
            sender.sendMessage(ChatColor.RED + "Usage: /" + label + " [now|last|tp <number>|reload]");
      }

      return true;
   }

   private void teleport(CommandSender sender, String label, String[] args) {
      if (!(sender instanceof Player player)) {
         sender.sendMessage(ChatColor.RED + "Only players can teleport.");
      } else if (this.lastTop.isEmpty()) {
         sender.sendMessage(ChatColor.RED + "No snapshot yet. Use /" + label + " now first.");
      } else {
         int n;
         try {
            n = args.length > 1 ? Integer.parseInt(args[1]) : 1;
         } catch (NumberFormatException e) {
            sender.sendMessage(ChatColor.RED + "Usage: /" + label + " tp <number>");
            return;
         }

         if (n >= 1 && n <= this.lastTop.size()) {
            LagWatchPlugin.ChunkInfo c = this.lastTop.get(n - 1);
            World world = Bukkit.getWorld(c.world());
            if (world == null) {
               sender.sendMessage(ChatColor.RED + "World " + c.world() + " is not loaded.");
            } else {
               Location target;
               if (c.focus() != null && c.focus().getWorld() != null) {
                  target = c.focus().clone();
               } else {
                  int x = c.x() * 16 + 8;
                  int z = c.z() * 16 + 8;
                  target = new Location(world, x + 0.5, world.getHighestBlockYAt(x, z) + 1, z + 0.5);
               }

               player.teleport(target);
               player.sendMessage(ChatColor.GREEN + "Teleported to chunk #" + n + " (" + c.breakdown() + ").");
            }
         } else {
            sender.sendMessage(ChatColor.RED + "Pick a number from 1 to " + this.lastTop.size() + ".");
         }
      }
   }

   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      if (args.length == 1) {
         return List.of("now", "last", "tp", "reload").stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
      }

      if (args.length == 2 && args[0].equalsIgnoreCase("tp")) {
         List<String> nums = new ArrayList<>();

         for (int i = 1; i <= this.lastTop.size(); i++) {
            nums.add(String.valueOf(i));
         }

         return nums;
      } else {
         return List.of();
      }
   }

   private record ChunkInfo(String world, int x, int z, int entities, int tiles, String breakdown, Location focus) {
      int score() {
         return this.entities + this.tiles;
      }
   }
}
