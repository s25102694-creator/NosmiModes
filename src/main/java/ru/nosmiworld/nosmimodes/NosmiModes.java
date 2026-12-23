package ru.nosmiworld.nosmimodes;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiModes extends JavaPlugin implements CommandExecutor, Listener {

    private final Set<UUID> godPlayers = new HashSet<>();
    private final Map<UUID, Long> combatEndMap = new HashMap<>();
    private static final long COMBAT_DURATION_MS = 30_000L;

    @Override
    public void onEnable() {
        getCommand("fly").setExecutor(this);
        getCommand("god").setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (UUID uuid : godPlayers) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                p.setInvulnerable(false);
            }
        }
        godPlayers.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Команда доступна только игрокам!");
            return true;
        }

        if (cmd.getName().equalsIgnoreCase("fly")) {
            if (!p.hasPermission("nosmimodes.fly")) {
                p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/fly&c!"));
                return true;
            }
            if (isInCombat(p) && !p.hasPermission("nosmimodes.bypass")) {
                long rem = (combatEndMap.get(p.getUniqueId()) - System.currentTimeMillis()) / 1000L + 1;
                p.sendMessage(color("&#FF3333✖ &cНельзя включить полёт в PvP! Подождите &#FFD700" + rem + " сек."));
                return true;
            }

            boolean newState = !p.getAllowFlight();
            p.setAllowFlight(newState);
            if (!newState && p.getGameMode() == GameMode.SURVIVAL) {
                p.setFlying(false);
            }
            p.sendMessage(newState
                    ? color("&#FF6A00&l[Nosmi] &fРежим полёта &#55FF55&lВКЛЮЧЕН&f!")
                    : color("&#FF6A00&l[Nosmi] &fРежим полёта &#FF5555&lВЫКЛЮЧЕН&f!"));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, newState ? 1.3f : 0.8f);
            return true;
        }

        if (cmd.getName().equalsIgnoreCase("god")) {
            if (!p.hasPermission("nosmimodes.god")) {
                p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/god&c!"));
                return true;
            }
            if (isInCombat(p) && !p.hasPermission("nosmimodes.bypass")) {
                long rem = (combatEndMap.get(p.getUniqueId()) - System.currentTimeMillis()) / 1000L + 1;
                p.sendMessage(color("&#FF3333✖ &cНельзя включить режим Бога в PvP! Подождите &#FFD700" + rem + " сек."));
                return true;
            }

            UUID id = p.getUniqueId();
            if (godPlayers.contains(id)) {
                godPlayers.remove(id);
                p.setInvulnerable(false);
                p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Бога &#FF5555&lВЫКЛЮЧЕН&f!"));
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 0.8f);
            } else {
                godPlayers.add(id);
                p.setInvulnerable(true);
                p.setHealth(p.getMaxHealth());
                p.setFoodLevel(20);
                p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Бога &#55FF55&lВКЛЮЧЕН&f! &7(Вы не можете бить)"));
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
            }
            return true;
        }

        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        Player attacker = resolveAttacker(e.getDamager());
        Entity victim = e.getEntity();

        // 1. Запрет бить в /god + вывод на весь экран
        if (attacker != null && godPlayers.contains(attacker.getUniqueId()) && !attacker.hasPermission("nosmimodes.bypass")) {
            e.setCancelled(true);
            attacker.sendTitle(
                    color("&#FF2A2A&lВЫ В РЕЖИМЕ БОГА!"),
                    color("&fПока вы в &e/god&f, вы не можете бить!"),
                    5, 35, 10
            );
            attacker.playSound(attacker.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        // 2. Если оба — игроки, запускаем PvP-КД и сбиваем /fly
        if (attacker != null && victim instanceof Player target && !attacker.equals(target)) {
            if (godPlayers.contains(target.getUniqueId())) {
                e.setCancelled(true);
                return;
            }

            tagCombat(attacker);
            tagCombat(target);

            disableFlyInCombat(attacker);
            disableFlyInCombat(target);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAnyDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && godPlayers.contains(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && godPlayers.contains(p.getUniqueId())) {
            e.setCancelled(true);
            p.setFoodLevel(20);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (godPlayers.remove(p.getUniqueId())) {
            p.setInvulnerable(false);
        }
        combatEndMap.remove(p.getUniqueId());
    }

    private void disableFlyInCombat(Player p) {
        if (p.hasPermission("nosmimodes.bypass")) return;
        if (p.getGameMode() == GameMode.SURVIVAL && (p.getAllowFlight() || p.isFlying())) {
            p.setFlying(false);
            p.setAllowFlight(false);
            p.sendMessage(color("&#FF3333⚠ &cРежим полёта отключён из-за начала PvP!"));
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 0.8f);
        }
    }

    private void tagCombat(Player p) {
        combatEndMap.put(p.getUniqueId(), System.currentTimeMillis() + COMBAT_DURATION_MS);
    }

    private boolean isInCombat(Player p) {
        Long end = combatEndMap.get(p.getUniqueId());
        if (end == null) return false;
        if (System.currentTimeMillis() >= end) {
            combatEndMap.remove(p.getUniqueId());
            return false;
        }
        return true;
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    public static String color(String text) {
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder rep = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                rep.append('§').append(c);
            }
            matcher.appendReplacement(sb, rep.toString());
        }
        matcher.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }
}
