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
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiModes extends JavaPlugin implements CommandExecutor, Listener {

    private final Set<UUID> godPlayers = new HashSet<>();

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
                setGodState(p, false);
            }
        }
        godPlayers.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent e) {
        String msg = e.getMessage().trim();
        String[] parts = msg.split("\\s+");
        if (parts.length == 0) return;

        String rawCmd = parts[0].toLowerCase();
        if (rawCmd.contains(":")) {
            rawCmd = rawCmd.substring(rawCmd.indexOf(':') + 1);
        }

        if (rawCmd.equals("/fly") || rawCmd.equals("/efly")) {
            e.setCancelled(true);
            handleFly(e.getPlayer());
            return;
        }
        if (rawCmd.equals("/god") || rawCmd.equals("/egod")) {
            e.setCancelled(true);
            handleGod(e.getPlayer());
            return;
        }

        // Фикс /rg i и /rg info для RealPermissions (выдача точного права на текущий и указанный регион на 1 тик)
        if ((rawCmd.equals("/rg") || rawCmd.equals("/region") || rawCmd.equals("/regions"))
                && parts.length >= 2 && (parts[1].equalsIgnoreCase("i") || parts[1].equalsIgnoreCase("info"))) {
            Player p = e.getPlayer();
            if (p.hasPermission("worldguard.region.info")) {
                PermissionAttachment att = p.addAttachment(this, 2);
                String worldName = p.getWorld().getName();
                att.setPermission("worldguard.region.info." + worldName + ".__global__", true);
                if (parts.length >= 3) {
                    att.setPermission("worldguard.region.info." + worldName + "." + parts[2], true);
                }
                grantCurrentRegionsInfo(p, att);
            }
        }
    }

    // Через рефлексию достаём все регионы на координатах игрока из WorldGuard и даём право на /rg i
    private void grantCurrentRegionsInfo(Player p, PermissionAttachment att) {
        try {
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object wgInstance = wgClass.getMethod("getInstance").invoke(null);
            Object platform = wgClass.getMethod("getPlatform").invoke(wgInstance);
            Object container = platform.getClass().getMethod("getRegionContainer").invoke(platform);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object weWorld = adapterClass.getMethod("adapt", org.bukkit.World.class).invoke(null, p.getWorld());
            Object weLoc = adapterClass.getMethod("asBlockVector", org.bukkit.Location.class).invoke(null, p.getLocation());

            Object manager = container.getClass().getMethod("get", Class.forName("com.sk89q.worldedit.world.World")).invoke(container, weWorld);
            if (manager != null) {
                Object regSet = manager.getClass().getMethod("getApplicableRegions", Class.forName("com.sk89q.worldedit.math.BlockVector3")).invoke(manager, weLoc);
                Iterable<?> regions = (Iterable<?>) regSet.getClass().getMethod("getRegions").invoke(regSet);
                String worldName = p.getWorld().getName();
                for (Object region : regions) {
                    String id = (String) region.getClass().getMethod("getId").invoke(region);
                    att.setPermission("worldguard.region.info." + worldName + "." + id, true);
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Команда доступна только игрокам!");
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("fly")) {
            handleFly(p);
        } else if (cmd.getName().equalsIgnoreCase("god")) {
            handleGod(p);
        }
        return true;
    }

    private void handleFly(Player p) {
        if (!p.hasPermission("nosmimodes.fly")) {
            p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/fly&c!"));
            return;
        }
        if (isInExternalCombat(p) && !p.hasPermission("nosmimodes.bypass")) {
            p.sendMessage(color("&#FF3333✖ &cНельзя использовать &f/fly &cво время PvP-режима!"));
            return;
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
    }

    private void handleGod(Player p) {
        if (!p.hasPermission("nosmimodes.god")) {
            p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/god&c!"));
            return;
        }
        if (isInExternalCombat(p) && !p.hasPermission("nosmimodes.bypass")) {
            p.sendMessage(color("&#FF3333✖ &cНельзя использовать &f/god &cво время PvP-режима!"));
            return;
        }

        UUID id = p.getUniqueId();
        if (godPlayers.contains(id)) {
            godPlayers.remove(id);
            setGodState(p, false);
            p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Бога &#FF5555&lВЫКЛЮЧЕН&f!"));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 0.8f);
        } else {
            godPlayers.add(id);
            setGodState(p, true);
            p.setHealth(p.getMaxHealth());
            p.setFoodLevel(20);
            p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Бога &#55FF55&lВКЛЮЧЕН&f! &7(Вы не можете бить)"));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onGodAttack(EntityDamageByEntityEvent e) {
        Player attacker = resolveAttacker(e.getDamager());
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

        if (e.getEntity() instanceof Player target && godPlayers.contains(target.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRealPvpHit(EntityDamageByEntityEvent e) {
        if (e.getFinalDamage() <= 0) return;
        Player attacker = resolveAttacker(e.getDamager());
        if (attacker != null && e.getEntity() instanceof Player target && !attacker.equals(target)) {
            disableFlyInCombat(attacker);
            disableFlyInCombat(target);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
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
            setGodState(p, false);
        }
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

    private void setGodState(Player p, boolean state) {
        p.setInvulnerable(state);
        try {
            Plugin ess = Bukkit.getPluginManager().getPlugin("Essentials");
            if (ess != null && ess.isEnabled()) {
                Method getUser = ess.getClass().getMethod("getUser", Player.class);
                Object user = getUser.invoke(ess, p);
                if (user != null) {
                    Method setGodModeEnabled = user.getClass().getMethod("setGodModeEnabled", boolean.class);
                    setGodModeEnabled.invoke(user, state);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private boolean isInExternalCombat(Player p) {
        for (String key : new String[]{"pvp", "combat", "inCombat", "nosmipvp", "antirelog"}) {
            if (p.hasMetadata(key)) {
                for (MetadataValue mv : p.getMetadata(key)) {
                    if (mv.asBoolean()) return true;
                }
            }
        }
        try {
            Plugin nosmiPvp = Bukkit.getPluginManager().getPlugin("NosmiPvP");
            if (nosmiPvp != null && nosmiPvp.isEnabled()) {
                for (String methodName : new String[]{"isInCombat", "isInPvp", "hasCombat", "isTagged"}) {
                    try {
                        Method m = nosmiPvp.getClass().getMethod(methodName, Player.class);
                        Object res = m.invoke(nosmiPvp, p);
                        if (res instanceof Boolean b && b) return true;
                    } catch (NoSuchMethodException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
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
