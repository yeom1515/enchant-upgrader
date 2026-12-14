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
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.ClickType;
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
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    private static final String GUI_TITLE_PLAIN = "광물 포인트 인챈트 강화";
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + GUI_TITLE_PLAIN;

    private static final String COIN_TEXTURE_URL = "http://textures.minecraft.net/texture/538071721cc5b4cd406ce431a13f86083a8973e1064d2f8897869930ee6e5237";
    private static final UUID COIN_PROFILE_UUID = UUID.fromString("e3a1b2c4-5d6e-4f7a-8b9c-0d1e2f3a4b5c");

    private static final int SLOT_ITEM = 10;
    private static final int SLOT_MINERAL = 12;
    private static final int SLOT_CHARGE = 14;
    private static final int SLOT_POINTS_INFO = 16;
    private static final int[] ENCHANT_SLOTS = {20, 21, 22, 23, 24};

    private static final double UPGRADE_COST_POINTS = 200.0;
    private static final double POINT_ITEM_VALUE = 10.0;
    private static final double MINERAL_BLOCK_MULTIPLIER = 1.5;
    private static final double NON_MINERAL_DIVISOR = 4.0;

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
        String formatted = String.format(Locale.ROOT, "%.2f", value);
        while (formatted.contains(".") && (formatted.endsWith("0") || formatted.endsWith("."))) {
            formatted = formatted.substring(0, formatted.length() - 1);
        }
        return formatted;
    }

    private ItemStack createUpgradePointItem(int amount) {
        ItemStack coin = new ItemStack(Material.PLAYER_HEAD, Math.max(1, amount));
        ItemMeta rawMeta = coin.getItemMeta();
        if (rawMeta instanceof SkullMeta meta) {
            PlayerProfile profile = Bukkit.createPlayerProfile(COIN_PROFILE_UUID, "UpgradeCoin");
            PlayerTextures textures = profile.getTextures();
            try {
                textures.setSkin(URI.create(COIN_TEXTURE_URL).toURL());
                profile.setTextures(textures);
                meta.setOwnerProfile(profile);
            } catch (MalformedURLException ignored) {
            }

            meta.setDisplayName(ChatColor.GOLD + "" + ChatColor.BOLD + "강화 코인");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "가치: " + formatPoints(POINT_ITEM_VALUE) + "P");
            lore.add(ChatColor.GRAY + "인벤토리에 소지하면 강화 시 자동 사용됩니다.");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(upgradePointItemKey, PersistentDataType.BYTE, (byte) 1);
            coin.setItemMeta(meta);
        }
        return coin;
    }

    private boolean isUpgradePointItem(ItemStack item) {
        if (item == null || item.getType() != Material.PLAYER_HEAD || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(upgradePointItemKey, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isUpgradePointItem(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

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
            chargeMeta.setDisplayName(ChatColor.GOLD + "광물·광물블록·아이템 충전");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "왼쪽(12번 칸)에 충전할 아이템을 넣고 클릭하세요.");
            lore.add(ChatColor.WHITE + "석탄·구리·철: 1P | 레드스톤: 2P | 청금석: 3P");
            lore.add(ChatColor.WHITE + "금: 4P | 다이아·에메랄드: 5P | 네더라이트: 10P");
            lore.add(ChatColor.AQUA + "광물 블록 ×1.5배 | 기타 아이템 ÷4");
            lore.add(ChatColor.GRAY + "도구·장비·현수막·음반·치트템 제외 | L쉬프트 일괄 투입");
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
        ItemStack infoBtn = createUpgradePointItem(1);
        ItemMeta infoMeta = infoBtn.getItemMeta();
        if (infoMeta != null) {
            infoMeta.setDisplayName(ChatColor.GOLD + "사용 가능 포인트: " + formatPoints(totalPts) + "P");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "보관 포인트: " + formatPoints(storedPts) + "P");
            lore.add(ChatColor.GRAY + "1레벨 강화 비용: " + formatPoints(UPGRADE_COST_POINTS) + "P");
            lore.add(ChatColor.YELLOW + "클릭 시 코인 1개(" + formatPoints(POINT_ITEM_VALUE) + "P) 인출");
            lore.add(ChatColor.AQUA + "L쉬프트 + 클릭 시 가능한 코인 전부 일괄 인출");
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

        if (targetItem == null || targetItem.getType() == Material.AIR || isUpgradePointItem(targetItem)) {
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
        ClickType clickType = event.getClick();
        boolean isLeftShift = clickType == ClickType.SHIFT_LEFT;

        if (clickedTop) {
            if (rawSlot != SLOT_ITEM && rawSlot != SLOT_MINERAL) {
                event.setCancelled(true);
            }
        } else {
            if (isLeftShift) {
                ItemStack clickedStack = event.getCurrentItem();
                if (clickedStack != null && clickedStack.getType() != Material.AIR && isChargeableItem(clickedStack)) {
                    event.setCancelled(true);
                    bulkMoveMineralToSlot(player, topInv, clickedStack.getType());
                    scheduleGuiRefresh(player);
                    return;
                }
            }
            if (event.isShiftClick()) {
                event.setCancelled(true);
                return;
            }
        }

        if (clickedTop && rawSlot == SLOT_POINTS_INFO && isLeftShift) {
            handleWithdrawAllPointItems(player);
            scheduleGuiRefresh(player);
            return;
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
                handleWithdrawPointItem(player, 1);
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

    private void scheduleGuiRefresh(Player player) {
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            Inventory currentTop = player.getOpenInventory().getTopInventory();
            if (!ChatColor.stripColor(player.getOpenInventory().getTitle()).equals(GUI_TITLE_PLAIN)) {
                return;
            }
            ItemStack itemInSlot = currentTop.getItem(SLOT_ITEM);
            double storedPts = getStoredPoints(player.getUniqueId());
            double totalPts = getTotalAvailablePoints(player);
            updatePointsInfoItem(currentTop, storedPts, totalPts);
            refreshEnchantButtons(currentTop, itemInSlot, totalPts);
        });
    }

    private void bulkMoveMineralToSlot(Player player, Inventory topInv, Material targetMat) {
        ItemStack existingSlotItem = topInv.getItem(SLOT_MINERAL);
        int currentInSlot = 0;
        if (existingSlotItem != null && existingSlotItem.getType() != Material.AIR) {
            if (existingSlotItem.getType() != targetMat) {
                player.sendMessage(ChatColor.RED + "충전 칸에 이미 다른 아이템이 들어 있습니다!");
                return;
            }
            currentInSlot = existingSlotItem.getAmount();
        }

        int maxStack = targetMat.getMaxStackSize();
        int room = Math.max(0, maxStack - currentInSlot);
        if (room <= 0) {
            player.sendMessage(ChatColor.YELLOW + "충전 칸이 이미 가득 찼습니다 (" + maxStack + "개).");
            return;
        }

        int moved = 0;
        Inventory playerInv = player.getInventory();
        for (int i = 0; i < playerInv.getSize() && moved < room; i++) {
            ItemStack stack = playerInv.getItem(i);
            if (stack == null || stack.getType() != targetMat) {
                continue;
            }
            if (isUpgradePointItem(stack) || isUpgradeNetherStar(stack)) {
                continue;
            }
            int take = Math.min(stack.getAmount(), room - moved);
            moved += take;
            int left = stack.getAmount() - take;
            if (left <= 0) {
                playerInv.setItem(i, null);
            } else {
                stack.setAmount(left);
            }
        }

        if (moved > 0) {
            topInv.setItem(SLOT_MINERAL, new ItemStack(targetMat, currentInSlot + moved));
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
            player.sendMessage(ChatColor.GREEN + getKoreanMaterialName(targetMat) + " " + moved + "개를 충전 칸에 일괄 넣었습니다!");
        }
    }

    private void handleWithdrawAllPointItems(Player player) {
        double stored = getStoredPoints(player.getUniqueId());
        int maxCoins = (int) Math.floor((stored + 1e-9) / POINT_ITEM_VALUE);
        if (maxCoins <= 0) {
            player.sendMessage(ChatColor.RED + "인출할 보관 포인트가 부족합니다! (최소 " + formatPoints(POINT_ITEM_VALUE) + "P 필요)");
            return;
        }
        handleWithdrawPointItem(player, maxCoins);
    }

    private void handleWithdrawPointItem(Player player, int countToWithdraw) {
        double stored = getStoredPoints(player.getUniqueId());
        int maxPossible = (int) Math.floor((stored + 1e-9) / POINT_ITEM_VALUE);
        int actualCount = Math.min(countToWithdraw, maxPossible);
        if (actualCount <= 0) {
            player.sendMessage(ChatColor.RED + "인출할 보관 포인트가 부족합니다! (최소 " + formatPoints(POINT_ITEM_VALUE) + "P 필요)");
            return;
        }

        double deducted = actualCount * POINT_ITEM_VALUE;
        playerPoints.put(player.getUniqueId(), Math.max(0.0, stored - deducted));
        savePoints();

        int remaining = actualCount;
        while (remaining > 0) {
            int batch = Math.min(remaining, POINT_COIN_MATERIAL_MAX_STACK());
            remaining -= batch;
            HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(createUpgradePointItem(batch));
            for (ItemStack drop : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }

        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.1f);
        player.sendMessage(ChatColor.GOLD + "'강화 코인' " + actualCount + "개(" + formatPoints(deducted) + "P)를 인출했습니다!");
    }

    private int POINT_COIN_MATERIAL_MAX_STACK() {
        return Material.PLAYER_HEAD.getMaxStackSize();
    }

    private void handleChargeMineral(Player player, Inventory inv) {
        ItemStack mineralStack = inv.getItem(SLOT_MINERAL);
        if (mineralStack == null || mineralStack.getType() == Material.AIR) {
            player.sendMessage(ChatColor.RED + "충전 칸(12번)에 아이템이나 광물을 먼저 올려주세요!");
            return;
        }

        if (!isChargeableItem(mineralStack)) {
            player.sendMessage(ChatColor.RED + "충전할 수 없는 아이템입니다! (도구·장비·현수막·음반·치트템 제외)");
            return;
        }

        double unitPoints = getItemPoints(mineralStack.getType());
        if (unitPoints <= 0.0) {
            player.sendMessage(ChatColor.RED + "포인트로 전환할 수 없는 아이템입니다!");
            return;
        }

        int amount = mineralStack.getAmount();
        double gained = unitPoints * amount;
        inv.setItem(SLOT_MINERAL, null);
        addStoredPoints(player.getUniqueId(), gained);

        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        player.sendMessage(ChatColor.GREEN + getKoreanMaterialName(mineralStack.getType()) + " " + amount + "개 → "
                + ChatColor.GOLD + "+" + formatPoints(gained) + "P " + ChatColor.GREEN + "보관 완료! (총 " + formatPoints(getTotalAvailablePoints(player)) + "P)");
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
            meta.setDisplayName(ChatColor.GOLD + "사용 가능 포인트: " + formatPoints(totalPts) + "P");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "보관 포인트: " + formatPoints(storedPts) + "P");
            lore.add(ChatColor.GRAY + "1레벨 강화 비용: " + formatPoints(UPGRADE_COST_POINTS) + "P");
            lore.add(ChatColor.YELLOW + "클릭 시 코인 1개(" + formatPoints(POINT_ITEM_VALUE) + "P) 인출");
            lore.add(ChatColor.AQUA + "L쉬프트 + 클릭 시 가능한 코인 전부 일괄 인출");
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

    // 도구·무기·보호구 판정 (충전 대상에서 제외)
    private boolean isToolOrArmorOrWeapon(Material mat) {
        String name = mat.name();
        if (name.endsWith("_SWORD") || name.endsWith("_AXE") || name.endsWith("_SPEAR")
                || name.endsWith("_PICKAXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE")
                || name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")
                || name.endsWith("_HORSE_ARMOR") || name.equals("WOLF_ARMOR")) {
            return true;
        }
        return switch (mat) {
            case BOW, CROSSBOW, TRIDENT, SHIELD, ELYTRA, MACE,
                 FISHING_ROD, SHEARS, FLINT_AND_STEEL, COMPASS, RECOVERY_COMPASS,
                 CLOCK, SPYGLASS, BRUSH, CARROT_ON_A_STICK, WARPED_FUNGUS_ON_A_STICK,
                 BUNDLE, LEAD, NAME_TAG -> true;
            default -> false;
        };
    }

    // 현수막, 음반, 도구/장비, 치트/크리에이티브 전용 및 플러그인 특수 아이템 제외
    private boolean isExcludedMaterial(Material mat) {
        if (mat == null || mat == Material.AIR || !mat.isItem()) {
            return true;
        }
        String name = mat.name();

        if (name.endsWith("_BANNER") || name.startsWith("MUSIC_DISC_")) {
            return true;
        }

        if (isToolOrArmorOrWeapon(mat)) {
            return true;
        }

        return switch (mat) {
            case COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK,
                 COMMAND_BLOCK_MINECART, STRUCTURE_BLOCK, STRUCTURE_VOID,
                 JIGSAW, BARRIER, LIGHT, DEBUG_STICK, KNOWLEDGE_BOOK,
                 PETRIFIED_OAK_SLAB, SPAWNER, TRIAL_SPAWNER, VAULT,
                 DRAGON_EGG, DRAGON_HEAD, END_PORTAL_FRAME, BUDDING_AMETHYST,
                 INFESTED_STONE, INFESTED_COBBLESTONE,
                 INFESTED_CRACKED_STONE_BRICKS, INFESTED_CHISELED_STONE_BRICKS,
                 INFESTED_DEEPSLATE, FARMLAND, DIRT_PATH, FROSTED_ICE,
                 PLAYER_HEAD -> true;
            default -> false;
        };
    }

    private boolean isChargeableItem(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) {
            return false;
        }
        if (isUpgradePointItem(stack) || isUpgradeNetherStar(stack)) {
            return false;
        }
        return !isExcludedMaterial(stack.getType()) && getItemPoints(stack.getType()) > 0.0;
    }

    // 광물 단품 여부
    private boolean isOreMineral(Material mat) {
        return switch (mat) {
            case COAL, COPPER_INGOT, IRON_INGOT, REDSTONE, LAPIS_LAZULI,
                 GOLD_INGOT, EMERALD, DIAMOND, NETHERITE_INGOT -> true;
            default -> false;
        };
    }

    // 광물 블록 여부 (기존 포인트 × 1.5배)
    private boolean isMineralBlock(Material mat) {
        return switch (mat) {
            case COAL_BLOCK, COPPER_BLOCK, IRON_BLOCK, REDSTONE_BLOCK, LAPIS_BLOCK,
                 GOLD_BLOCK, EMERALD_BLOCK, DIAMOND_BLOCK, NETHERITE_BLOCK,
                 RAW_IRON_BLOCK, RAW_GOLD_BLOCK, RAW_COPPER_BLOCK, AMETHYST_BLOCK,
                 QUARTZ_BLOCK -> true;
            default -> false;
        };
    }

    private double getItemPoints(Material mat) {
        if (isExcludedMaterial(mat)) {
            return 0.0;
        }

        // 1. 핵심 광물 단품
        switch (mat) {
            case COAL, COPPER_INGOT, IRON_INGOT -> { return 1.0; }
            case REDSTONE -> { return 2.0; }
            case LAPIS_LAZULI -> { return 3.0; }
            case GOLD_INGOT -> { return 4.0; }
            case EMERALD, DIAMOND -> { return 5.0; }
            case NETHERITE_INGOT -> { return 10.0; }
            default -> {}
        }

        // 2. 광물 블록류 (× 1.5배)
        if (isMineralBlock(mat)) {
            double blockBase = switch (mat) {
                case COAL_BLOCK, COPPER_BLOCK, IRON_BLOCK, RAW_IRON_BLOCK, RAW_COPPER_BLOCK -> 1.0;
                case REDSTONE_BLOCK -> 2.0;
                case LAPIS_BLOCK -> 3.0;
                case GOLD_BLOCK, RAW_GOLD_BLOCK, QUARTZ_BLOCK, AMETHYST_BLOCK -> 4.0;
                case EMERALD_BLOCK, DIAMOND_BLOCK -> 5.0;
                case NETHERITE_BLOCK -> 10.0;
                default -> 1.0;
            };
            return blockBase * MINERAL_BLOCK_MULTIPLIER;
        }

        // 3. 그 외 아이템: 기존 등급 점수 산정 후 ÷ 4 적용 (1 -> 0.25)
        String name = mat.name();
        double baseBeforeDiv;

        if (name.contains("NETHERITE") || name.equals("TOTEM_OF_UNDYING")
                || name.equals("HEART_OF_THE_SEA") || name.equals("SHULKER_SHELL") || name.equals("BEACON")) {
            baseBeforeDiv = 8.0;
        } else if (name.contains("DIAMOND") || name.equals("ENDER_PEARL") || name.equals("BLAZE_ROD")
                || name.equals("GHAST_TEAR") || name.equals("ENCHANTED_GOLDEN_APPLE")) {
            baseBeforeDiv = 4.0;
        } else if (name.contains("GOLD") || name.contains("EMERALD") || name.contains("AMETHYST")
                || name.equals("SLIME_BALL") || name.equals("MAGMA_CREAM") || name.equals("GLOWSTONE_DUST")
                || name.equals("QUARTZ") || name.equals("GOLDEN_APPLE") || name.equals("SADDLE")) {
            baseBeforeDiv = 2.0;
        } else if (name.contains("IRON") || name.contains("COPPER") || name.contains("LEATHER")
                || name.contains("WOOL") || name.contains("COOKED_") || name.equals("APPLE")
                || name.equals("BREAD") || name.equals("CARROT") || name.equals("POTATO")
                || name.equals("WHEAT") || name.equals("SUGAR_CANE") || name.equals("GUNPOWDER")
                || name.equals("STRING") || name.equals("BONE") || name.equals("ARROW")) {
            baseBeforeDiv = 1.0;
        } else {
            baseBeforeDiv = 0.5;
        }

        return baseBeforeDiv / NON_MINERAL_DIVISOR;
    }

    private String getKoreanMaterialName(Material mat) {
        return switch (mat) {
            case COAL -> "석탄";
            case COPPER_INGOT -> "구리";
            case IRON_INGOT -> "철";
            case REDSTONE -> "레드스톤";
            case LAPIS_LAZULI -> "청금석";
            case GOLD_INGOT -> "금";
            case EMERALD -> "에메랄드";
            case DIAMOND -> "다이아";
            case NETHERITE_INGOT -> "네더라이트";

            case COAL_BLOCK -> "석탄 블록";
            case COPPER_BLOCK -> "구리 블록";
            case IRON_BLOCK -> "철 블록";
            case REDSTONE_BLOCK -> "레드스톤 블록";
            case LAPIS_BLOCK -> "청금석 블록";
            case GOLD_BLOCK -> "금 블록";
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
