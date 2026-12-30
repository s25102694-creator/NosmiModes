package ru.nosmiworld.nosmimodes;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiModes extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private final Set<UUID> godPlayers = new HashSet<>();
    private final Set<UUID> creativePlayers = new HashSet<>();
    private final Map<UUID, ItemStack[]> savedInventories = new HashMap<>();
    private final Map<UUID, ItemStack[]> savedArmor = new HashMap<>();
    private NamespacedKey gmBlocksKey;

    private static final Set<Material> BLOCKED_PLACE_MATS = EnumSet.of(
            Material.SHULKER_BOX, Material.WHITE_SHULKER_BOX, Material.ORANGE_SHULKER_BOX,
            Material.MAGENTA_SHULKER_BOX, Material.LIGHT_BLUE_SHULKER_BOX, Material.YELLOW_SHULKER_BOX,
            Material.LIME_SHULKER_BOX, Material.PINK_SHULKER_BOX, Material.GRAY_SHULKER_BOX,
            Material.LIGHT_GRAY_SHULKER_BOX, Material.CYAN_SHULKER_BOX, Material.PURPLE_SHULKER_BOX,
            Material.BLUE_SHULKER_BOX, Material.BROWN_SHULKER_BOX, Material.GREEN_SHULKER_BOX,
            Material.RED_SHULKER_BOX, Material.BLACK_SHULKER_BOX,
            Material.CHEST, Material.TRAPPED_CHEST, Material.BARREL, Material.ENDER_CHEST,
            Material.HOPPER, Material.DROPPER, Material.DISPENSER, Material.FURNACE,
            Material.BLAST_FURNACE, Material.SMOKER, Material.BREWING_STAND, Material.BEACON,
            Material.SPAWNER, Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK,
            Material.REPEATING_COMMAND_BLOCK, Material.STRUCTURE_BLOCK, Material.JIGSAW,
            Material.BARRIER, Material.LIGHT, Material.DRAGON_EGG, Material.END_CRYSTAL,
            Material.ARMOR_STAND, Material.ITEM_FRAME, Material.GLOW_ITEM_FRAME
    );

    private static final Set<String> BLOCKED_GM_COMMANDS = Set.of(
            "/kit", "/kits", "/ekit", "/ekits", "/ec", "/enderchest", "/eenderchest",
            "/ah", "/auc", "/auction", "/trade", "/pay", "/epay", "/invsee", "/einvsee",
            "/trash", "/disposal", "/anvil", "/workbench", "/craft", "/hat", "/rename",
            "/give", "/egive", "/i", "/item", "/clear", "/eclear"
    );

    @Override
    public void onEnable() {
        gmBlocksKey = new NamespacedKey(this, "nosmi_gm_blocks");
        if (getCommand("fly") != null) getCommand("fly").setExecutor(this);
        if (getCommand("god") != null) getCommand("god").setExecutor(this);
        if (getCommand("gm") != null) {
            getCommand("gm").setExecutor(this);
            getCommand("gm").setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (UUID uuid : new HashSet<>(creativePlayers)) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                exitCreativeMode(p, true);
            }
        }
        creativePlayers.clear();
        savedInventories.clear();
        savedArmor.clear();

        for (UUID uuid : godPlayers) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null) {
                setGodState(p, false);
            }
        }
        godPlayers.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String msg = e.getMessage().trim();
        String[] parts = msg.split("\\s+");
        if (parts.length == 0) return;

        String rawCmd = parts[0].toLowerCase(Locale.ROOT);
        if (rawCmd.contains(":")) {
            rawCmd = rawCmd.substring(rawCmd.indexOf(':') + 1);
        }

        // Блокировка /kits, /ec, /ah, /trade и других команд в креативе
        if (isRestrictedCreative(p) && BLOCKED_GM_COMMANDS.contains(rawCmd)) {
            e.setCancelled(true);
            p.sendMessage(color("&#FF3333✖ &cЭта команда недоступна в режиме Креатива!"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        if (rawCmd.equals("/fly") || rawCmd.equals("/efly")) {
            e.setCancelled(true);
            handleFly(p);
            return;
        }
        if (rawCmd.equals("/god") || rawCmd.equals("/egod")) {
            e.setCancelled(true);
            handleGod(p);
            return;
        }
        if (rawCmd.equals("/gm") || rawCmd.equals("/gamemode") || rawCmd.equals("/egamemode")) {
            e.setCancelled(true);
            String[] cmdArgs = parts.length > 1 ? Arrays.copyOfRange(parts, 1, parts.length) : new String[0];
            handleGm(p, cmdArgs);
            return;
        }

        // Фикс /rg i и /rg info для RealPermissions
        if ((rawCmd.equals("/rg") || rawCmd.equals("/region") || rawCmd.equals("/regions"))
                && parts.length >= 2 && (parts[1].equalsIgnoreCase("i") || parts[1].equalsIgnoreCase("info"))) {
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

    private void grantCurrentRegionsInfo(Player p, PermissionAttachment att) {
        try {
            Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
            Object wgInstance = wgClass.getMethod("getInstance").invoke(null);
            Object platform = wgClass.getMethod("getPlatform").invoke(wgInstance);
            Object container = platform.getClass().getMethod("getRegionContainer").invoke(platform);

            Class<?> adapterClass = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
            Object weWorld = adapterClass.getMethod("adapt", World.class).invoke(null, p.getWorld());
            Object weLoc = adapterClass.getMethod("asBlockVector", Location.class).invoke(null, p.getLocation());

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
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("fly")) {
            handleFly(p);
        } else if (name.equals("god")) {
            handleGod(p);
        } else if (name.equals("gm")) {
            handleGm(p, args);
        }
        return true;
    }

    private void handleGm(Player p, String[] args) {
        if (!p.hasPermission("nosmimodes.gm")) {
            p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/gm&c!"));
            return;
        }
        if (isInExternalCombat(p) && !p.hasPermission("nosmimodes.bypass")) {
            p.sendMessage(color("&#FF3333✖ &cНельзя менять игровой режим во время PvP!"));
            return;
        }

        GameMode targetMode;
        if (args.length == 0) {
            targetMode = (p.getGameMode() == GameMode.CREATIVE) ? GameMode.SURVIVAL : GameMode.CREATIVE;
        } else {
            String arg = args[0].toLowerCase(Locale.ROOT);
            if (arg.equals("1") || arg.equals("c") || arg.equals("creative")) {
                targetMode = GameMode.CREATIVE;
            } else if (arg.equals("0") || arg.equals("s") || arg.equals("survival")) {
                targetMode = GameMode.SURVIVAL;
            } else {
                p.sendMessage(color("&#FF6A00&l[Nosmi] &fИспользование: &e/gm 0 &7или &e/gm 1"));
                return;
            }
        }

        if (targetMode == GameMode.CREATIVE) {
            if (p.getGameMode() == GameMode.CREATIVE && creativePlayers.contains(p.getUniqueId())) {
                p.sendMessage(color("&#FF6A00&l[Nosmi] &7Вы уже находитесь в режиме Креатива."));
                return;
            }
            enterCreativeMode(p);
        } else {
            if (p.getGameMode() == GameMode.SURVIVAL && !creativePlayers.contains(p.getUniqueId())) {
                p.sendMessage(color("&#FF6A00&l[Nosmi] &7Вы уже находитесь в режиме Выживания."));
                return;
            }
exitCreativeMode(p, false);
}
}
private void enterCreativeMode(Player p) {
UUID id = p.getUniqueId();
if (!creativePlayers.contains(id)) {
savedInventories.put(id, cloneItems(p.getInventory().getStorageContents()));
savedArmor.put(id, cloneItems(p.getInventory().getArmorContents()));
creativePlayers.add(id);
}
p.closeInventory();
p.getInventory().clear();
p.getInventory().setArmorContents(new ItemStack[4]);
p.getInventory().setItemInOffHand(null);
p.setItemOnCursor(null);
p.setGameMode(GameMode.CREATIVE);
p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Креатива &#55FF55&lВКЛЮЧЕН&f! &7(Отдельный инвентарь, вещи не сохранятся)"));
p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
}
private void exitCreativeMode(Player p, boolean silent) {
UUID id = p.getUniqueId();
p.closeInventory();
p.setItemOnCursor(null);
p.getInventory().clear();
p.getInventory().setArmorContents(new ItemStack[4]);
p.getInventory().setItemInOffHand(null);
if (creativePlayers.remove(id)) {
ItemStack[] storage = savedInventories.remove(id);
ItemStack[] armor = savedArmor.remove(id);
if (storage != null) p.getInventory().setStorageContents(storage);
if (armor != null) p.getInventory().setArmorContents(armor);
}
p.setGameMode(GameMode.SURVIVAL);
p.setFlying(false);
p.setAllowFlight(false);
if (!silent) {
p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Выживания &#55FF55&lВКЛЮЧЕН&f! &7(Ваш основной инвентарь возвращён)"));
p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 0.8f);
}
}
private ItemStack[] cloneItems(ItemStack[] source) {
ItemStack[] copy = new ItemStack[source.length];
for (int i = 0; i < source.length; i++) {
copy[i] = (source[i] != null) ? source[i].clone() : null;
}
return copy;
}
private void handleFly(Player p) {
if (!p.hasPermission("nosmimodes.fly")) {
p.sendMessage(color("&#FF3333✖ &cУ вас нет прав на использование &f/fly&c!"));
return;
}
if (isRestrictedCreative(p)) {
p.sendMessage(color("&#FF3333✖ &cВ режиме Креатива полёт уже включён!"));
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
p.sendMessage(color("&#FF6A00&l[Nosmi] &fРежим Бога &#55FF55&lВКЛЮЧЕН&f! &7(Вы не можете бить и подбирать вещи)"));
p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
}
}
// ==================== ЗАЩИТА ОТ ДЮПА В КРЕАТИВЕ ====================
private boolean isRestrictedCreative(Player p) {
if (p.hasPermission("nosmimodes.bypass")) return false;
return p.getGameMode() == GameMode.CREATIVE || creativePlayers.contains(p.getUniqueId());
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeDrop(PlayerDropItemEvent e) {
if (isRestrictedCreative(e.getPlayer())) {
e.setCancelled(true);
e.getPlayer().sendMessage(color("&#FF3333✖ &cНельзя выбрасывать вещи в Креативе!"));
}
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeOpenContainer(InventoryOpenEvent e) {
if (e.getPlayer() instanceof Player p && isRestrictedCreative(p)) {
if (e.getInventory().getType() != InventoryType.PLAYER && e.getInventory().getType() != InventoryType.CREATIVE) {
e.setCancelled(true);
p.sendMessage(color("&#FF3333✖ &cНельзя открывать сундуки, бочки и другие меню в Креативе!"));
}
}
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeInteract(PlayerInteractEvent e) {
Player p = e.getPlayer();
if (!isRestrictedCreative(p)) return;
if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null) {
Block b = e.getClickedBlock();
Material type = b.getType();
if (b.getState() instanceof Container
|| type == Material.ENDER_CHEST
|| type == Material.ANVIL || type == Material.CHIPPED_ANVIL || type == Material.DAMAGED_ANVIL
|| type == Material.CRAFTING_TABLE || type == Material.ENCHANTING_TABLE
|| type == Material.GRINDSTONE || type == Material.LOOM || type == Material.SMITHING_TABLE
|| type == Material.CARTOGRAPHY_TABLE || type == Material.STONECUTTER
|| type == Material.BEACON || type == Material.LECTERN || type == Material.COMPOSTER
|| type == Material.DECORATED_POT || type == Material.CHISELED_BOOKSHELF
|| type == Material.RESPAWN_ANCHOR || type == Material.JUKEBOX) {
e.setCancelled(true);
p.sendMessage(color("&#FF3333✖ &cНельзя использовать этот блок в Креативе!"));
return;
}
}
if (e.getItem() != null && BLOCKED_PLACE_MATS.contains(e.getItem().getType())) {
e.setCancelled(true);
p.sendMessage(color("&#FF3333✖ &cЭтот предмет запрещено использовать в Креативе!"));
}
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeInteractEntity(PlayerInteractEntityEvent e) {
if (isRestrictedCreative(e.getPlayer())) {
e.setCancelled(true);
e.getPlayer().sendMessage(color("&#FF3333✖ &cНельзя взаимодействовать с сущностями, рамками и вагонетками в Креативе!"));
}
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeInteractAtEntity(PlayerInteractAtEntityEvent e) {
if (isRestrictedCreative(e.getPlayer())) {
e.setCancelled(true);
}
}
@EventHandler(priority = EventPriority.LOWEST)
public void onCreativeInventoryClick(InventoryClickEvent e) {
if (!(e.getWhoClicked() instanceof Player p) || !isRestrictedCreative(p)) return;
if (e.getClickedInventory() != null && e.getClickedInventory().getType() != InventoryType.PLAYER) {
e.setCancelled(true);
return;
}
if (e.getClick() == ClickType.DROP || e.getClick() == ClickType.CONTROL_DROP || e.getSlotType() == InventoryType.SlotType.OUTSIDE) {
e.setCancelled(true);
}
}
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
public void onCreativeBlockPlace(BlockPlaceEvent e) {
Player p = e.getPlayer();
if (!isRestrictedCreative(p)) return;
Block b = e.getBlockPlaced();
if (BLOCKED_PLACE_MATS.contains(b.getType()) || b.getState() instanceof Container) {
e.setCancelled(true);
p.sendMessage(color("&#FF3333✖ &cНельзя ставить контейнеры и специальные блоки в Креативе!"));
return;
}
markGmBlock(b, true);
}
@EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
public void onBlockBreak(BlockBreakEvent e) {
Block b = e.getBlock();
if (isGmBlock(b)) {
markGmBlock(b, false);
e.setDropItems(false);
e.setExpToDrop(0);
}
}
@EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
public void onEntityExplode(EntityExplodeEvent e) {
e.blockList().removeIf(b -> {
if (isGmBlock(b)) {
markGmBlock(b, false);
b.setType(Material.AIR);
return true;
}
return false;
});
}
@EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
public void onBlockExplode(BlockExplodeEvent e) {
e.blockList().removeIf(b -> {
if (isGmBlock(b)) {
markGmBlock(b, false);
b.setType(Material.AIR);
return true;
}
return false;
});
}
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
public void onPistonExtend(BlockPistonExtendEvent e) {
for (Block b : e.getBlocks()) {
if (isGmBlock(b)) {
e.setCancelled(true);
return;
}
}
}
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
public void onPistonRetract(BlockPistonRetractEvent e) {
for (Block b : e.getBlocks()) {
if (isGmBlock(b)) {
e.setCancelled(true);
return;
}
}
}
private void markGmBlock(Block b, boolean placed) {
PersistentDataContainer pdc = b.getChunk().getPersistentDataContainer();
String existing = pdc.getOrDefault(gmBlocksKey, PersistentDataType.STRING, "");
String token = (b.getX() & 15) + "," + b.getY() + "," + (b.getZ() & 15) + ";";
if (placed) {
if (!existing.contains(token)) {
pdc.set(gmBlocksKey, PersistentDataType.STRING, existing + token);
}
} else if (existing.contains(token)) {
String updated = existing.replace(token, "");
if (updated.isEmpty()) {
pdc.remove(gmBlocksKey);
} else {
pdc.set(gmBlocksKey, PersistentDataType.STRING, updated);
}
}
}
private boolean isGmBlock(Block b) {
String existing = b.getChunk().getPersistentDataContainer().get(gmBlocksKey, PersistentDataType.STRING);
if (existing == null || existing.isEmpty()) return false;
String token = (b.getX() & 15) + "," + b.getY() + "," + (b.getZ() & 15) + ";";
return existing.contains(token);
}
// ==================== ФИКС ПОДБОРА В GOD, FLY И GM 1 ====================
private boolean cannotPickupItems(Player p) {
if (p.hasPermission("nosmimodes.bypass")) return false;
if (godPlayers.contains(p.getUniqueId())) return true;
if (isRestrictedCreative(p)) return true;
return p.getGameMode() == GameMode.SURVIVAL && (p.getAllowFlight() || p.isFlying());
}
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
public void onItemPickup(EntityPickupItemEvent e) {
if (e.getEntity() instanceof Player p && cannotPickupItems(p)) {
e.setCancelled(true);
}
}
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
public void onArrowPickup(PlayerPickupArrowEvent e) {
if (cannotPickupItems(e.getPlayer())) {
e.setCancelled(true);
}
}
// ==================== БОЕВЫЕ ОГРАНИЧЕНИЯ (GOD, FLY, GM 1) ====================
@EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
public void onAttackRestriction(EntityDamageByEntityEvent e) {
Player attacker = resolveAttacker(e.getDamager());
if (attacker != null && !attacker.hasPermission("nosmimodes.bypass")) {
if (isRestrictedCreative(attacker)) {
e.setCancelled(true);
attacker.sendMessage(color("&#FF3333✖ &cВ режиме Креатива нельзя бить игроков и мобов!"));
attacker.playSound(attacker.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
return;
}
if (godPlayers.contains(attacker.getUniqueId())) {
e.setCancelled(true);
attacker.sendTitle(
color("&#FF2A2A&lВЫ В РЕЖИМЕ БОГА!"),
color("&fПока вы в &e/god&f, вы не можете бить!"),
5, 35, 10
);
attacker.playSound(attacker.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
return;
}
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
if (creativePlayers.contains(p.getUniqueId())) {
exitCreativeMode(p, true);
}
if (godPlayers.remove(p.getUniqueId())) {
setGodState(p, false);
}
}
@EventHandler
public void onGameModeChange(PlayerGameModeChangeEvent e) {
Player p = e.getPlayer();
if (e.getNewGameMode() != GameMode.CREATIVE && creativePlayers.contains(p.getUniqueId())) {
UUID id = p.getUniqueId();
creativePlayers.remove(id);
p.getInventory().clear();
p.getInventory().setArmorContents(new ItemStack[4]);
p.getInventory().setItemInOffHand(null);
ItemStack[] storage = savedInventories.remove(id);
ItemStack[] armor = savedArmor.remove(id);
if (storage != null) p.getInventory().setStorageContents(storage);
if (armor != null) p.getInventory().setArmorContents(armor);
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
@Override
public List onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
if (cmd.getName().equalsIgnoreCase("gm") && sender.hasPermission("nosmimodes.gm") && args.length == 1) {
return List.of("0", "1");
}
return List.of();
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
