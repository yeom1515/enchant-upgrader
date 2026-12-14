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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    private static final String GUI_TITLE_PLAIN = "광물 포인트 인챈트 강화";
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + GUI_TITLE_PLAIN;

    // 장비 슬롯(10), 광물 슬롯(12), 포인트 충전 버튼(14), 포인트 아이템 인출/확인(16), 인챈트 강화 버튼들(20~24)
    private static final int SLOT_ITEM = 10;
    private static final int SLOT_MINERAL = 12;
    private static final int SLOT_CHARGE = 14;
    private static final int SLOT_POINTS_INFO = 16;
    private static final int[] ENCHANT_SLOTS = {20, 21, 22, 23, 24};

    // 업그레이드 1레벨 비용: 200P, 실물 포인트 아이템 1개당 가치: 10P
    private static final double UPGRADE_COST_POINTS = 200.0;
    private static final double POINT_ITEM_VALUE = 10.0;

    private NamespacedKey upgradeStarKey;
    private NamespacedKey upgradePointItemKey;
    private final Map<UUID, Double> playerPoints = new HashMap<>();
    private final Map<UUID, Inventory> openGuis = new HashMap<>();
    private File pointsFile;
    private FileConfiguration pointsConfig;

    @Override
    public void onEnable() {
        upgradeStarKey = new NamespacedKey(this, "upgrade_nether_star");
        upgradePointItemKey = new NamespacedKey(this, "upgrade_point_item");
        saveDefaultConfig();
        loadPointsAndHalveOnce();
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

    private void loadPointsAndHalveOnce() {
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

        boolean alreadyHalved = pointsConfig.getBoolean("halved-once", false);

        if (pointsConfig.isConfigurationSection("points")) {
            for (String key : pointsConfig.getConfigurationSection("points").getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    double raw = pointsConfig.getDouble("points." + key, 0.0);
                    double value = alreadyHalved ? Math.max(0.0, raw) : Math.max(0.0, raw / 2.0);
                    playerPoints.put(uuid, value);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        if (!alreadyHalved) {
            pointsConfig.set("halved-once", true);
            savePoints();
        }
    }

    private void savePoints() {
        if (pointsConfig == null || pointsFile == null) {
            return;
        }
        pointsConfig.set("points", null);
        for (Map.Entry<UUID, Double> entry : playerPoints.entrySet()) {
            pointsConfig.set("points." + entry.getKey().toString(), entry.getValue());
        }
        try {
            pointsConfig.save(pointsFile);
        } catch (IOException e) {
            getLogger().warning("points.yml 저장 실패: " + e.getMessage());
        }
    }

    public double getStoredPoints(UUID uuid) {
        return playerPoints.getOrDefault(uuid, 0.0);
    }

    public double getInventoryPointItemTotal(Player player) {
        double total = 0.0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (isUpgradePointItem(item)) {
                total += POINT_ITEM_VALUE * item.getAmount();
            }
        }
        return total;
    }

    public double getTotalAvailablePoints(Player player) {
        return getStoredPoints(player.getUniqueId()) + getInventoryPointItemTotal(player);
    }

    public void addStoredPoints(UUID uuid, double amount) {
        double next = Math.max(0.0, getStoredPoints(uuid) + amount);
        playerPoints.put(uuid, next);
        savePoints();
    }

    // 보관 포인트 + 인벤토리 포인트 아이템 합산 차감 (보관 포인트 우선 차감 후 부족분을 아이템에서 차감)
    public boolean consumeTotalPoints(Player player, double amount) {
        double total = getTotalAvailablePoints(player);
        if (total + 1e-9 < amount) {
            return false;
        }

        double stored = getStoredPoints(player.getUniqueId());
        double fromStored = Math.min(stored, amount);
        double remainingFromItems = Math.max(0.0, amount - fromStored);

        playerPoints.put(player.getUniqueId(), Math.max(0.0, stored - fromStored));
        savePoints();

        if (remainingFromItems > 1e-9) {
            int itemsToRemove = (int) Math.ceil((remainingFromItems - 1e-9) / POINT_ITEM_VALUE);
            int leftToRemove = itemsToRemove;
            ItemStack[] contents = player.getInventory().getContents();
            for (int i = 0; i < contents.length && leftToRemove > 0; i++) {
                ItemStack stack = contents[i];
                if (isUpgradePointItem(stack)) {
                    int amt = stack.getAmount();
                    if (amt <= leftToRemove) {
                        leftToRemove -= amt;
                        player.getInventory().setItem(i, null);
                    } else {
                        stack.setAmount(amt - leftToRemove);
                        leftToRemove = 0;
                    }
                }
            }
        }
        return true;
    }

    private String formatPoints(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    // 아이템형 강화 포인트 생성 (1개 = 10P)
    private ItemStack createUpgradePointItem(int amount) {
        ItemStack pointItem = new ItemStack(Material.AMETHYST_SHARD, Math.max(1, amount));
        ItemMeta meta = pointItem.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "강화 포인트");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GOLD + "가치: " + formatPoints(POINT_ITEM_VALUE) + "P");
            lore.add(ChatColor.GRAY + "인벤토리에 소지하거나 강화 시 자동 사용됩니다.");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(upgradePointItemKey, PersistentDataType.BYTE, (byte) 1);
            pointItem.setItemMeta(meta);
        }
        return pointItem;
    }

    private boolean isUpgradePointItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(upgradePointItemKey, PersistentDataType.BYTE);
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

    // 네더의 별 우클릭 시 강화창 오픈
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
        ItemMeta chargeMeta = chargeBtn.getItemMeta();
        if (chargeMeta != null) {
            chargeMeta.setDisplayName(ChatColor.GOLD + "광물로 강화 포인트 충전");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "왼쪽(12번 칸)에 광물을 넣고 클릭하세요.");
            lore.add(ChatColor.WHITE + "석탄·구리·철: 1.5P | 레드스톤: 2.5P | 금: 3.5P");
            lore.add(ChatColor.WHITE + "청금석: 4.5P | 에메랄드: 5.5P | 다이아: 6.5P");
            lore.add(ChatColor.LIGHT_PURPLE + "네더라이트: 20P (블록류도 지원)");
            chargeMeta.setLore(lore);
            chargeBtn.setItemMeta(chargeMeta);
        }
        inv.setItem(SLOT_CHARGE, chargeBtn);

        double storedPts = getStoredPoints(player.getUniqueId());
        double totalPts = getTotalAvailablePoints(player);
        ItemStack infoBtn = createPointsInfoButton(storedPts, totalPts);
        inv.setItem(SLOT_POINTS_INFO, infoBtn);

        refreshEnchantButtons(inv, keepItem, totalPts);

        openGuis.put(player.getUniqueId(), inv);
        player.openInventory(inv);
    }

    private ItemStack createPointsInfoButton(double storedPts, double totalPts) {
        ItemStack infoBtn = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta infoMeta = infoBtn.getItemMeta();
        if (infoMeta != null) {
            infoMeta.setDisplayName(ChatColor.LIGHT_PURPLE + "사용 가능 포인트: " + formatPoints(totalPts) + "P");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "보관 포인트: " + formatPoints(storedPts) + "P");
            lore.add(ChatColor.GRAY + "1레벨 강화 비용: " + formatPoints(UPGRADE_COST_POINTS) + "P");
            lore.add(ChatColor.YELLOW + "클릭 시 보관 포인트 10P당 '강화 포인트' 아이템 1개 인출");
            infoMeta.setLore(lore);
            infoBtn.setItemMeta(infoMeta);
        }
        return infoBtn;
    }

    private void refreshEnchantButtons(Inventory inv, ItemStack targetItem, double totalPts) {
        for (int slot : ENCHANT_SLOTS) {
            ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            ItemMeta paneMeta = pane.getItemMeta();
            if (paneMeta != null) {
                paneMeta.setDisplayName(" ");
                pane.setItemMeta(paneMeta);
            }
            inv.setItem(slot, pane);
        }

        if (targetItem == null || targetItem.getType() == Material.AIR || isMineral(targetItem.getType()) || isUpgradePointItem(targetItem)) {
            return;
        }

        List<Enchantment> enchants = getAvailableEnchants(targetItem);
        for (int i = 0; i < enchants.size() && i < ENCHANT_SLOTS.length; i++) {
            Enchantment ench = enchants.get(i);
            int maxLv = getMaxLevel(ench);
            int currentLv = getEnchantLevel(targetItem, ench);

            ItemStack btn = new ItemStack(Material.ENCHANTED_BOOK);
            ItemMeta meta = btn.getItemMeta();
            if (meta != null) {
                String korName = getKoreanName(ench);
                int nextLv = Math.min(maxLv, currentLv + 1);
                meta.setDisplayName(ChatColor.AQUA + korName + " (" + currentLv + " -> " + nextLv + ")");

                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "최대 레벨: " + maxLv);
                lore.add(ChatColor.LIGHT_PURPLE + "내 포인트: " + formatPoints(totalPts) + "P / 필요: " + formatPoints(UPGRADE_COST_POINTS) + "P");
                if (currentLv >= maxLv) {
                    lore.add(ChatColor.GREEN + "이미 최대 레벨입니다!");
                } else if (totalPts + 1e-9 < UPGRADE_COST_POINTS) {
                    double needed = Math.max(0.0, UPGRADE_COST_POINTS - totalPts);
                    lore.add(ChatColor.RED + "포인트가 부족합니다 (" + formatPoints(needed) + "P 더 필요)");
                } else {
                    lore.add(ChatColor.YELLOW + "클릭하여 " + formatPoints(UPGRADE_COST_POINTS) + "P로 강화하기");
                }
                meta.setLore(lore);
                btn.setItemMeta(meta);
            }
            inv.setItem(ENCHANT_SLOTS[i], btn);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        Inventory topInv = event.getView().getTopInventory();
        if (!ChatColor.stripColor(event.getView().getTitle()).equals(GUI_TITLE_PLAIN)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        boolean clickedTop = rawSlot >= 0 && rawSlot < topInv.getSize();

        if (clickedTop) {
            if (rawSlot != SLOT_ITEM && rawSlot != SLOT_MINERAL) {
                event.setCancelled(true);
            }
        } else {
            if (event.isShiftClick()) {
                event.setCancelled(true);
                return;
            }
        }

        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            Inventory currentTop = player.getOpenInventory().getTopInventory();
            if (!ChatColor.stripColor(player.getOpenInventory().getTitle()).equals(GUI_TITLE_PLAIN)) {
                return;
            }

            if (clickedTop && rawSlot == SLOT_CHARGE) {
                handleChargeMineral(player, currentTop);
            } else if (clickedTop && rawSlot == SLOT_POINTS_INFO) {
                handleWithdrawPointItem(player);
            } else if (clickedTop && isEnchantSlot(rawSlot)) {
                handleEnchantUpgrade(player, currentTop, rawSlot);
            }

            ItemStack itemInSlot = currentTop.getItem(SLOT_ITEM);
            double storedPts = getStoredPoints(player.getUniqueId());
            double totalPts = getTotalAvailablePoints(player);
            updatePointsInfoItem(currentTop, storedPts, totalPts);
            refreshEnchantButtons(currentTop, itemInSlot, totalPts);
        });
    }

    private void handleWithdrawPointItem(Player player) {
        double stored = getStoredPoints(player.getUniqueId());
        if (stored + 1e-9 < POINT_ITEM_VALUE) {
            player.sendMessage(ChatColor.RED + "인출할 보관 포인트가 부족합니다! (최소 " + formatPoints(POINT_ITEM_VALUE) + "P 필요)");
            return;
        }
        playerPoints.put(player.getUniqueId(), Math.max(0.0, stored - POINT_ITEM_VALUE));
        savePoints();

        HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(createUpgradePointItem(1));
        for (ItemStack drop : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), drop);
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.1f);
        player.sendMessage(ChatColor.LIGHT_PURPLE + "'강화 포인트' 아이템 1개(" + formatPoints(POINT_ITEM_VALUE) + "P)를 인출했습니다!");
    }

    private void handleChargeMineral(Player player, Inventory inv) {
        ItemStack mineralStack = inv.getItem(SLOT_MINERAL);
        if (mineralStack == null || mineralStack.getType() == Material.AIR) {
            player.sendMessage(ChatColor.RED + "광물 칸(12번)에 광물을 먼저 올려주세요!");
            return;
        }

        double unitPoints = getMineralPoints(mineralStack.getType());
        if (unitPoints <= 0.0) {
            player.sendMessage(ChatColor.RED + "등록되지 않은 광물입니다! (석탄·구리·철:1.5, 레드스톤:2.5, 금:3.5, 청금석:4.5, 에메랄드:5.5, 다이아:6.5, 네더라이트:20)");
            return;
        }

        int amount = mineralStack.getAmount();
        double gained = unitPoints * amount;
        inv.setItem(SLOT_MINERAL, null);
        addStoredPoints(player.getUniqueId(), gained);

        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        player.sendMessage(ChatColor.GREEN + getKoreanMaterialName(mineralStack.getType()) + " " + amount + "개 → "
                + ChatColor.LIGHT_PURPLE + "+" + formatPoints(gained) + "P " + ChatColor.GREEN + "보관 완료! (총 " + formatPoints(getTotalAvailablePoints(player)) + "P)");
    }

    private void handleEnchantUpgrade(Player player, Inventory inv, int slot) {
        ItemStack targetItem = inv.getItem(SLOT_ITEM);
        if (targetItem == null || targetItem.getType() == Material.AIR) {
            player.sendMessage(ChatColor.RED + "장비 칸(10번)에 강화할 장비를 올려주세요!");
            return;
        }

        List<Enchantment> enchants = getAvailableEnchants(targetItem);
        int index = -1;
        for (int i = 0; i < ENCHANT_SLOTS.length; i++) {
            if (ENCHANT_SLOTS[i] == slot) {
                index = i;
                break;
            }
        }
        if (index < 0 || index >= enchants.size()) {
            return;
        }

        Enchantment ench = enchants.get(index);
        int maxLv = getMaxLevel(ench);
        int currentLv = getEnchantLevel(targetItem, ench);
        String korName = getKoreanName(ench);

        if (currentLv >= maxLv) {
            player.sendMessage(ChatColor.AQUA + korName + "은(는) 이미 최대 레벨(" + maxLv + ")입니다!");
            return;
        }

        if (!consumeTotalPoints(player, UPGRADE_COST_POINTS)) {
            player.sendMessage(ChatColor.RED + "강화 포인트가 부족합니다! (필요: " + formatPoints(UPGRADE_COST_POINTS) + "P, 보유: " + formatPoints(getTotalAvailablePoints(player)) + "P)");
            return;
        }

        int nextLv = currentLv + 1;
        applyEnchantLevel(targetItem, ench, nextLv);

        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0f, 1.0f);
        player.sendMessage(ChatColor.GOLD + "강화 성공! " + korName + " " + nextLv + "레벨이 되었습니다! (-" + formatPoints(UPGRADE_COST_POINTS) + "P)");
    }

    private int getEnchantLevel(ItemStack item, Enchantment ench) {
        if (ench == null) {
            return getDisplayLungeLevel(item);
        }
        return item.getEnchantmentLevel(ench);
    }

    private void applyEnchantLevel(ItemStack item, Enchantment ench, int level) {
        if (ench != null) {
            item.addUnsafeEnchantment(ench, level);
        }
        if (isLungeEnchant(ench)) {
            setDisplayLungeLevel(item, level);
        }
    }

    private boolean isLungeEnchant(Enchantment ench) {
        return ench == null || ench.equals(resolveLungeEnchantment());
    }

    private int getDisplayLungeLevel(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasLore()) {
            for (String line : meta.getLore()) {
                String plain = ChatColor.stripColor(line);
                if (plain.startsWith("창 돌진 Lv.")) {
                    try {
                        return Integer.parseInt(plain.replace("창 돌진 Lv.", "").trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return 0;
    }

    private void setDisplayLungeLevel(ItemStack item, int level) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        lore.removeIf(line -> ChatColor.stripColor(line).startsWith("창 돌진 Lv."));
        if (level > 0) {
            lore.add(0, ChatColor.GRAY + "창 돌진 Lv." + level);
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
    }

    private Enchantment resolveLungeEnchantment() {
        String[] candidates = {"lunge", "spear_lunge", "dash", "창돌진", "창_돌진"};
        for (String keyName : candidates) {
            NamespacedKey key = NamespacedKey.minecraft(keyName);
            Enchantment found = Registry.ENCHANTMENT.get(key);
            if (found != null) {
                return found;
            }
        }
        for (Enchantment ench : Registry.ENCHANTMENT) {
            String keyStr = ench.getKey().getKey().toLowerCase();
            if (keyStr.contains("lunge")) {
                return ench;
            }
        }
        return null;
    }

    private void updatePointsInfoItem(Inventory inv, double storedPts, double totalPts) {
        ItemStack infoBtn = inv.getItem(SLOT_POINTS_INFO);
        if (infoBtn != null && infoBtn.hasItemMeta()) {
            ItemMeta meta = infoBtn.getItemMeta();
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "사용 가능 포인트: " + formatPoints(totalPts) + "P");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "보관 포인트: " + formatPoints(storedPts) + "P");
            lore.add(ChatColor.GRAY + "1레벨 강화 비용: " + formatPoints(UPGRADE_COST_POINTS) + "P");
            lore.add(ChatColor.YELLOW + "클릭 시 보관 포인트 10P당 '강화 포인트' 아이템 1개 인출");
            meta.setLore(lore);
            infoBtn.setItemMeta(meta);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        Inventory saved = openGuis.remove(player.getUniqueId());
        if (saved != null) {
            returnItemsToPlayer(player, saved);
        }
    }

    private void returnItemsToPlayer(Player player, Inventory inv) {
        int[] itemSlots = {SLOT_ITEM, SLOT_MINERAL};
        for (int slot : itemSlots) {
            ItemStack stack = inv.getItem(slot);
            if (stack != null && stack.getType() != Material.AIR) {
                HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
                for (ItemStack drop : leftover.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
                inv.setItem(slot, null);
            }
        }
    }

    private boolean isEnchantSlot(int slot) {
        for (int s : ENCHANT_SLOTS) {
            if (s == slot) return true;
        }
        return false;
    }

    private boolean isMineral(Material mat) {
        return getMineralPoints(mat) > 0.0;
    }

    private double getMineralPoints(Material mat) {
        return switch (mat) {
            case COAL, COPPER_INGOT, IRON_INGOT -> 1.5;
            case REDSTONE -> 2.5;
            case GOLD_INGOT -> 3.5;
            case LAPIS_LAZULI -> 4.5;
            case EMERALD -> 5.5;
            case DIAMOND -> 6.5;
            case COPPER_BLOCK, IRON_BLOCK -> 9.5;
            case REDSTONE_BLOCK -> 18.0;
            case NETHERITE_INGOT -> 20.0;
            case GOLD_BLOCK -> 27.0;
            case LAPIS_BLOCK -> 36.0;
            case EMERALD_BLOCK -> 45.0;
            case DIAMOND_BLOCK -> 54.0;
            case NETHERITE_BLOCK -> 180.0;
            default -> 0.0;
        };
    }

    private String getKoreanMaterialName(Material mat) {
        return switch (mat) {
            case COAL -> "석탄";
            case COPPER_INGOT -> "구리";
            case IRON_INGOT -> "철";
            case REDSTONE -> "레드스톤";
            case GOLD_INGOT -> "금";
            case LAPIS_LAZULI -> "청금석";
            case EMERALD -> "에메랄드";
            case DIAMOND -> "다이아";
            case COPPER_BLOCK -> "구리 블록";
            case IRON_BLOCK -> "철 블록";
            case REDSTONE_BLOCK -> "레드스톤 블록";
            case NETHERITE_INGOT -> "네더라이트";
            case GOLD_BLOCK -> "금 블록";
            case LAPIS_BLOCK -> "청금석 블록";
            case EMERALD_BLOCK -> "에메랄드 블록";
            case DIAMOND_BLOCK -> "다이아 블록";
            case NETHERITE_BLOCK -> "네더라이트 블록";
            default -> mat.name();
        };
    }

    public List<Enchantment> getAvailableEnchants(ItemStack item) {
        List<Enchantment> list = new ArrayList<>();
        if (item == null || item.getType() == Material.AIR) {
            return list;
        }
        String name = item.getType().name();

        if (name.endsWith("_SWORD")) {
            list.add(Enchantment.SHARPNESS);
            list.add(Enchantment.UNBREAKING);
        } else if (name.endsWith("_AXE")) {
            list.add(Enchantment.SHARPNESS);
            list.add(Enchantment.EFFICIENCY);
            list.add(Enchantment.FORTUNE);
            list.add(Enchantment.UNBREAKING);
        } else if (name.endsWith("_SPEAR") || name.equals("TRIDENT")) {
            list.add(resolveLungeEnchantment());
            list.add(Enchantment.UNBREAKING);
        } else if (name.endsWith("_PICKAXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE")) {
            list.add(Enchantment.EFFICIENCY);
            list.add(Enchantment.FORTUNE);
            list.add(Enchantment.UNBREAKING);
        } else if (name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")) {
            list.add(Enchantment.PROTECTION);
            list.add(Enchantment.UNBREAKING);
        }

        return list;
    }

    private int getMaxLevel(Enchantment ench) {
        if (isLungeEnchant(ench)) return 3;
        if (ench.equals(Enchantment.EFFICIENCY)) return 10;
        if (ench.equals(Enchantment.SHARPNESS)) return 10;
        if (ench.equals(Enchantment.PROTECTION)) return 10;
        if (ench.equals(Enchantment.FORTUNE)) return 4;
        if (ench.equals(Enchantment.UNBREAKING)) return 5;
        return 1;
    }

    private String getKoreanName(Enchantment ench) {
        if (isLungeEnchant(ench)) return "창 돌진";
        if (ench.equals(Enchantment.EFFICIENCY)) return "효율";
        if (ench.equals(Enchantment.SHARPNESS)) return "날카로움";
        if (ench.equals(Enchantment.PROTECTION)) return "보호";
        if (ench.equals(Enchantment.FORTUNE)) return "행운";
        if (ench.equals(Enchantment.UNBREAKING)) return "내구성";
        return ench.getKey().getKey();
    }
}
