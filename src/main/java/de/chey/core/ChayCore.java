package de.chey.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.*;
import org.bukkit.scoreboard.numbers.NumberFormat;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class ChayCore extends JavaPlugin implements Listener {

    private static final int LINES = 8;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private final Map<UUID, Long> money = new HashMap<>();
    private final Map<UUID, Long> points = new HashMap<>();
    private final Map<UUID, Long> playSeconds = new HashMap<>();
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    private File dataFile;
    private YamlConfiguration data;
    private int keyAllLeft; // Sekunden bis zum nächsten KeyAll
    private int saveCounter = 0;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        loadData();
        keyAllLeft = data.getInt("keyall-left", getConfig().getInt("keyall.interval-minutes", 60) * 60);

        Bukkit.getPluginManager().registerEvents(this, this);
        for (Player p : Bukkit.getOnlinePlayers()) setupBoard(p);

        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        saveData();
    }

    // ---------- Daten ----------
    private void loadData() {
        var sec = data.getConfigurationSection("players");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            UUID id = UUID.fromString(key);
            money.put(id, sec.getLong(key + ".money"));
            points.put(id, sec.getLong(key + ".points"));
            playSeconds.put(id, sec.getLong(key + ".playSeconds"));
        }
    }

    private void saveData() {
        Set<UUID> all = new HashSet<>(money.keySet());
        all.addAll(points.keySet());
        all.addAll(playSeconds.keySet());
        for (UUID id : all) {
            data.set("players." + id + ".money", money.getOrDefault(id, 0L));
            data.set("players." + id + ".points", points.getOrDefault(id, 0L));
            data.set("players." + id + ".playSeconds", playSeconds.getOrDefault(id, 0L));
        }
        data.set("keyall-left", keyAllLeft);
        try {
            data.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("Konnte data.yml nicht speichern: " + e.getMessage());
        }
    }

    private long getMoney(UUID id) { return money.getOrDefault(id, 0L); }
    private long getPoints(UUID id) { return points.getOrDefault(id, 0L); }

    // ---------- Timer ----------
    private void tick() {
        int perHour = getConfig().getInt("points.per-hour", 100);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            long secs = playSeconds.merge(id, 1L, Long::sum);
            if (secs % 3600 == 0) {
                points.merge(id, (long) perHour, Long::sum);
                p.sendMessage(mm.deserialize("<#ff69b4>+" + perHour + " Points <gray>für eine Stunde Spielzeit!"));
            }
        }

        keyAllLeft--;
        if (keyAllLeft <= 0) {
            String cmd = getConfig().getString("keyall.command", "");
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!cmd.isBlank())
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", p.getName()));
            }
            Bukkit.broadcast(mm.deserialize("<#ff69b4><bold>KeyAll!</bold> <gray>Alle Spieler haben einen Key bekommen."));
            keyAllLeft = getConfig().getInt("keyall.interval-minutes", 60) * 60;
        }

        for (Player p : Bukkit.getOnlinePlayers()) updateBoard(p);

        if (++saveCounter >= 300) { // alle 5 Minuten speichern
            saveCounter = 0;
            saveData();
        }
    }

    // ---------- Scoreboard ----------
    private void setupBoard(Player p) {
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective obj = sb.registerNewObjective("chey", Criteria.DUMMY, titleComponent());
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        obj.numberFormat(NumberFormat.blank()); // rote Zahlen rechts ausblenden
        for (int i = 0; i < LINES; i++) {
            String entry = "§" + Integer.toHexString(i);
            Team t = sb.registerNewTeam("l" + i);
            t.addEntry(entry);
            obj.getScore(entry).setScore(LINES - i);
        }
        boards.put(p.getUniqueId(), sb);
        p.setScoreboard(sb);
        updateBoard(p);
    }

    private Component titleComponent() {
        String name = getConfig().getString("server-name", "CHEY");
        return mm.deserialize("<bold><gradient:#ff69b4:#ff1493>" + name + "</gradient></bold>");
    }

    private void updateBoard(Player p) {
        Scoreboard sb = boards.get(p.getUniqueId());
        if (sb == null) return;
        Objective obj = sb.getObjective("chey");
        if (obj != null) obj.displayName(titleComponent());

        UUID id = p.getUniqueId();
        long secs = playSeconds.getOrDefault(id, 0L);
        String playtime = (secs / 3600) + "h " + ((secs % 3600) / 60) + "m";
        int keyMin = (int) Math.ceil(keyAllLeft / 60.0);

        String[] lines = {
                "<dark_gray><strikethrough>                    ",
                "<#ff69b4>▸ <gray>Geld: <green>" + String.format("%,d", getMoney(id)) + " $",
                "<#ff69b4>▸ <gray>Spielzeit: <aqua>" + playtime,
                "<#ff69b4>▸ <gray>Points: <gold>" + String.format("%,d", getPoints(id)),
                "",
                "<#ff69b4>▸ <gray>KeyAll in: <white>" + keyMin + " Min",
                "<dark_gray><strikethrough>                    ",
                "<#ff69b4><bold>" + getConfig().getString("ip", "play.chey.de")
        };
        for (int i = 0; i < LINES; i++) {
            Team t = sb.getTeam("l" + i);
            if (t != null) t.prefix(lines[i].isEmpty() ? Component.empty() : mm.deserialize(lines[i]));
        }
    }

    // ---------- Events ----------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) { setupBoard(e.getPlayer()); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        boards.remove(e.getPlayer().getUniqueId());
        saveData();
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer == null || killer.equals(e.getEntity())) return;
        int perKill = getConfig().getInt("points.per-kill", 10);
        points.merge(killer.getUniqueId(), (long) perKill, Long::sum);
        killer.sendMessage(mm.deserialize("<#ff69b4>+" + perKill + " Points <gray>für den Kill!"));
        updateBoard(killer);
    }

    // ---------- Commands ----------
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        boolean result = handle(s, cmd, a);
        for (Player p : Bukkit.getOnlinePlayers()) updateBoard(p); // sofort aktualisieren
        return result;
    }

    private boolean handle(CommandSender s, Command cmd, String[] a) {
        switch (cmd.getName().toLowerCase()) {
            case "money" -> {
                if (a.length >= 1) {
                    OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
                    msg(s, "<gray>" + a[0] + " hat <green>" + String.format("%,d", getMoney(t.getUniqueId())) + " $");
                } else if (s instanceof Player p) {
                    msg(s, "<gray>Du hast <green>" + String.format("%,d", getMoney(p.getUniqueId())) + " $");
                }
            }
            case "pay" -> {
                if (!(s instanceof Player p)) { msg(s, "<red>Nur für Spieler."); return true; }
                if (a.length < 2) { msg(s, "<red>/pay <Spieler> <Betrag>"); return true; }
                Player t = Bukkit.getPlayerExact(a[0]);
                Long amount = parse(a[1]);
                if (t == null) { msg(s, "<red>Spieler nicht online."); return true; }
                if (amount == null || amount <= 0) { msg(s, "<red>Ungültiger Betrag."); return true; }
                if (t.equals(p)) { msg(s, "<red>Du kannst dir nicht selbst Geld senden."); return true; }
                if (getMoney(p.getUniqueId()) < amount) { msg(s, "<red>Du hast nicht genug Geld."); return true; }
                money.merge(p.getUniqueId(), -amount, Long::sum);
                money.merge(t.getUniqueId(), amount, Long::sum);
                msg(p, "<gray>Du hast <green>" + amount + " $ <gray>an <white>" + t.getName() + " <gray>gesendet.");
                msg(t, "<gray>Du hast <green>" + amount + " $ <gray>von <white>" + p.getName() + " <gray>erhalten.");
            }
            case "points" -> {
                if (a.length >= 1) {
                    OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
                    msg(s, "<gray>" + a[0] + " hat <gold>" + String.format("%,d", getPoints(t.getUniqueId())) + " Points");
                } else if (s instanceof Player p) {
                    msg(s, "<gray>Du hast <gold>" + String.format("%,d", getPoints(p.getUniqueId())) + " Points");
                }
            }
            case "paypoints" -> {
                if (!(s instanceof Player p)) { msg(s, "<red>Nur für Spieler."); return true; }
                if (a.length < 2) { msg(s, "<red>/paypoints <Spieler> <Betrag>"); return true; }
                Player t = Bukkit.getPlayerExact(a[0]);
                Long amount = parse(a[1]);
                if (t == null) { msg(s, "<red>Spieler nicht online."); return true; }
                if (amount == null || amount <= 0) { msg(s, "<red>Ungültiger Betrag."); return true; }
                if (t.equals(p)) { msg(s, "<red>Du kannst dir nicht selbst Points senden."); return true; }
                if (getPoints(p.getUniqueId()) < amount) { msg(s, "<red>Du hast nicht genug Points."); return true; }
                points.merge(p.getUniqueId(), -amount, Long::sum);
                points.merge(t.getUniqueId(), amount, Long::sum);
                msg(p, "<gray>Du hast <gold>" + amount + " Points <gray>an <white>" + t.getName() + " <gray>gesendet.");
                msg(t, "<gray>Du hast <gold>" + amount + " Points <gray>von <white>" + p.getName() + " <gray>erhalten.");
            }
            case "eco" -> {
                if (a.length < 3) { msg(s, "<red>/eco <give|take|set|givepoints|takepoints|setpoints> <Spieler> <Betrag>"); return true; }
                OfflinePlayer t = Bukkit.getOfflinePlayer(a[1]);
                Long amount = parse(a[2]);
                if (amount == null || amount < 0) { msg(s, "<red>Ungültiger Betrag."); return true; }
                UUID id = t.getUniqueId();
                switch (a[0].toLowerCase()) {
                    case "give" -> money.merge(id, amount, Long::sum);
                    case "take" -> money.put(id, Math.max(0, getMoney(id) - amount));
                    case "set" -> money.put(id, amount);
                    case "givepoints" -> points.merge(id, amount, Long::sum);
                    case "takepoints" -> points.put(id, Math.max(0, getPoints(id) - amount));
                    case "setpoints" -> points.put(id, amount);
                    default -> { msg(s, "<red>/eco <give|take|set|givepoints|takepoints|setpoints> <Spieler> <Betrag>"); return true; }
                }
                msg(s, "<gray>" + a[1] + " hat jetzt <green>" + getMoney(id) + " $ <gray>und <gold>" + getPoints(id) + " Points");
            }
            case "setip" -> {
                if (a.length < 1) { msg(s, "<red>/setip <Text>"); return true; }
                getConfig().set("ip", String.join(" ", a));
                saveConfig();
                msg(s, "<gray>IP geändert auf <#ff69b4>" + String.join(" ", a));
            }
            case "setname" -> {
                if (a.length < 1) { msg(s, "<red>/setname <Text>"); return true; }
                getConfig().set("server-name", String.join(" ", a));
                saveConfig();
                msg(s, "<gray>Servername geändert auf <#ff69b4>" + String.join(" ", a));
            }
        }
        return true;
    }

    private void msg(CommandSender s, String text) { s.sendMessage(mm.deserialize(text)); }

    private Long parse(String str) {
        try { return Long.parseLong(str); } catch (NumberFormatException e) { return null; }
    }
}
