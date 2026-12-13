package com.semp.enchantupgrader;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    private static final String GUI_TITLE_PLAIN = "광물 포인트 인챈트 강화";
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + GUI_TITLE_PLAIN;

    // 장비 슬롯(10), 광물 슬롯(12), 포인트 충전 버튼(14), 포인트 보관/확인 표시(16), 인챈트 강화 버튼들(20~24)
    private static final int SLOT_ITEM = 10;
    private static final int SLOT_MINERAL = 12;
    private static final int SLOT_CHARGE = 14;
    private static final int SLOT_POINTS_INFO = 16;
    private static final int[] ENCHANT_SLOTS = {20, 21, 22, 23, 24};

    private static final int UPGRADE_COST_POINTS = 50;

    private NamespacedKey upgradeStarKey;
    private final Map<UUID, Integer> playerPoints = new HashMap<>();
    private final Map<UUID, Inventory> openGuis = new HashMap<>();
    private File pointsFile;
    private FileConfiguration pointsConfig;

    @Override
    public void onEnable() {
        upgradeStarKey = new NamespacedKey(this, "upgrade_nether_star");
        saveDefaultConfig();
        loadPoints();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Inventory inv = openGuis.remove(player.getUniqueId());
            if (inv != null) {
                returnItemsToPlayer(player, inv);
                player.closeInventory();
            }
        }
        savePoints();
    }

    private void loadPoints() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }
        pointsFile = new File(getDataFolder(), "points.yml");
        if (!pointsFile.exists()) {
            try {
                pointsFile.createNewFile();
            } catch (IOException e) {
                getLogger().warning("points.yml 생성 실패: " + e.getMessage());
            }
        }
        pointsConfig = YamlConfiguration.loadConfiguration(pointsFile);
        playerPoints.clear();
        if (pointsConfig.isConfigurationSection("points")) {
            for (String key : pointsConfig.getConfigurationSection("points").getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    playerPoints.put(uuid, pointsConfig.getInt("points." + key, 0));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private void savePoints() {
        if (pointsConfig == null || pointsFile == null) {
            return;
        }
        pointsConfig.set("points", null);
        for (Map.Entry<UUID, Integer> entry : playerPoints.entrySet()) {
            pointsConfig.set("points." + entry.getKey().toString(), entry.getValue());
        }
        try {
            pointsConfig.save(pointsFile);
        } catch (IOException e) {
            getLogger().warning("points.yml 저장 실패: " + e.getMessage());
        }
    }

    public int getPoints(UUID uuid) {
        return playerPoints.getOrDefault(uuid, 0);
    }

    public void addPoints(UUID uuid, int amount) {
        int next = Math.max(0, getPoints(uuid) + amount);
        playerPoints.put(uuid, next);
        savePoints();
    }

    public boolean spendPoints(UUID uuid, int amount) {
        int current = getPoints(uuid);
        if (current < amount) {
            return false;
        }
        playerPoints.put(uuid, current - amount);
        savePoints();
        return true;
    }

    // 전용 강화용 네더의 별 생성
    private ItemStack createUpgradeNetherStar() {
        ItemStack star = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = star.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "강화의 별");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "우클릭하여 인챈트 강화 창을 엽니다.");
            lore.add(ChatColor.RED + "※ 신호기 제작 재료로 사용할 수 없습니다.");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(upgradeStarKey, PersistentDataType.BYTE, (byte) 1);
            star.setItemMeta(meta);
        }
        return star;
    }

    private boolean isUpgradeNetherStar(ItemStack item) {
        if (item == null || item.getType() != Material.NETHER_STAR || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(upgradeStarKey, PersistentDataType.BYTE);
    }

    // 접속 시 강화의 별이 없으면 기본 지급
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        boolean hasStar = false;
        for (ItemStack item : player.getInventory().getContents()) {
            if (isUpgradeNetherStar(item)) {
                hasStar = true;
                break;
            }
        }
        if (!hasStar) {
            HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(createUpgradeNetherStar());
            for (ItemStack drop : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
            player.sendMessage(ChatColor.LIGHT_PURPLE + "[강화] 기본 아이템 '강화의 별'이 지급되었습니다!");
        }
    }

    // 전용 네더의 별로 신호기(BEACON) 제작 차단
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        ItemStack result = inv.getResult();
        if (result == null || result.getType() != Material.BEACON) {
            return;
        }
        for (ItemStack matrixItem : inv.getMatrix()) {
            if (isUpgradeNetherStar(matrixItem)) {
                inv.setResult(new ItemStack(Material.AIR));
                return;
            }
        }
    }

    // 네더의 별(강화의 별 또는 일반 네더의 별) 우클릭 시 강화창 오픈
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack handItem = player.getInventory().getItemInMainHand();
        if (handItem.getType() != Material.NETHER_STAR) {
            return;
        }

        event.setCancelled(true);
        openUpgradeGui(player, null, null);
    }

    private void openUpgradeGui(Player player, ItemStack keepItem, ItemStack keepMineral) {
        Inventory inv = Bukkit.createInventory(null, 27, GUI_TITLE);

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta paneMeta = pane.getItemMeta();
        if (paneMeta != null) {
            paneMeta.setDisplayName(" ");
            pane.setItemMeta(paneMeta);
        }
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, pane);
        }

        inv.setItem(SLOT_ITEM, keepItem);
        inv.setItem(SLOT_MINERAL, keepMineral);

        ItemStack chargeBtn = new ItemStack(Material.ANVIL);
        ItemMeta chargeMeta =
