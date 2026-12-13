package com.semp.enchantupgrader;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    private static final int GUI_SIZE = 27;
    private static final int SLOT_EQUIPMENT = 11;
    private static final int SLOT_ENCHANT_SELECTOR = 13;
    private static final int SLOT_APPLY = 15;
    private static final int SLOT_DEPOSIT = 17;
    private static final int SLOT_INFO = 4;
    private static final int[] MATERIAL_SLOTS = {19, 20, 21, 22, 23, 24, 25};
    private static final long HALF_POINTS_PER_LEVEL = 200L;

    // 철 0.5P, 금 1P, 다이아 3P, 네더라이트 15P
    // 소수점 오차 방지를 위해 0.5P 단위로 저장
    private int maxProtection = 10;
    private int maxEfficiency = 10;
    private int maxUnbreaking = 5;
    private int maxFortune = 4;
    private int maxSharpness = 10;
    private int maxLunge = 3;

    private final Map<UUID, Inventory> openGuis = new HashMap<>();
    private final Map<UUID, Integer> selectedEnchantIndexes = new HashMap<>();

    private File pointsFile;
    private YamlConfiguration pointsData;
    private File playerDataFile;
    private YamlConfiguration playerData;

    private static final class UpgradeGuiHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        loadDataFiles();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("EnchantUpgrader 2.2.2 enabled: deterministic equipment enchantment points.");
    }

    @Override
    public void onDisable() {
        saveDataFiles();
        openGuis.clear();
        selectedEnchantIndexes.clear();
    }

    private void loadSettings() {
        maxProtection = Math.max(1, getConfig().getInt("max-enchant-levels.protection", 10));
        maxEfficiency = Math.max(1, getConfig().getInt("max-enchant-levels.efficiency", 10));
        maxUnbreaking = Math.max(1, getConfig().getInt("max-enchant-levels.unbreaking", 5));
        maxFortune = Math.max(1, getConfig().getInt("max-enchant-levels.fortune", 4));
        maxSharpness = Math.max(1, getConfig().getInt("max-enchant-levels.sharpness", 10));
        maxLunge = Math.max(1, getConfig().getInt("max-enchant-levels.lunge", 3));
    }

    private void loadDataFiles() {
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().severe("Could not create plugin data folder.");
        }

        pointsFile = new File(getDataFolder(), "points.yml");
        playerDataFile = new File(getDataFolder(), "players.yml");
        pointsData = YamlConfiguration.loadConfiguration(pointsFile);
        playerData = YamlConfiguration.loadConfiguration(playerDataFile);
    }

    private void saveDataFiles() {
        saveYaml(pointsData, pointsFile, "points.yml");
        saveYaml(playerData, playerDataFile, "players.yml");
    }

    private void saveYaml(YamlConfiguration yaml, File file, String name) {
        if (yaml == null || file == null) return;
        try {
            yaml.save(file);
        } catch (IOException exception) {
            getLogger().severe("Failed to save " + name + ": " + exception.getMessage());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> tryGiveStarterStar(player));
    }

    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(this, () -> tryGiveStarterStar(player));
    }

    private void tryGiveStarterStar(Player player) {
        if (!player.isOnline()) return;
        String base = "players." + player.getUniqueId();
        if (playerData.getBoolean(base + ".starter-star-issued", false)) return;

        // 이미 네더의 별이 있으면 중복 지급하지 않음
        if (countNetherStars(player.getInventory()) > 0) {
            playerData.set(base + ".starter-star-issued", true);
            playerData.set(base + ".starter-star-pending", false);
            saveYaml(playerData, playerDataFile, "players.yml");
            return;
        }

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(
                new ItemStack(Material.NETHER_STAR, 1)
        );

        if (leftovers.isEmpty()) {
            playerData.set(base + ".starter-star-issued", true);
            playerData.set(base + ".starter-star-pending", false);
            saveYaml(playerData, playerDataFile, "players.yml");

            player.sendMessage(Component.text(
                    "강화용 네더의 별을 지급받았습니다! 우클릭하여 강화 창을 여세요.",
                    NamedTextColor.LIGHT_PURPLE
            ));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.2f);
        } else {
            // 인벤토리가 가득 차면 바닥에 떨어뜨리지 않고 대기
            playerData.set(base + ".starter-star-pending", true);
            saveYaml(playerData, playerDataFile, "players.yml");

            player.sendMessage(Component.text(
                    "인벤토리가 가득 찼습니다. 빈 칸이 생기면 네더의 별을 지급합니다.",
                    NamedTextColor.YELLOW
            ));
        }
    }

    private int countNetherStars(PlayerInventory inventory) {
        int count = 0;
        for (ItemStack stack : inventory.getContents()) {
            if (stack != null && stack.getType() == Material.NETHER_STAR) {
                count += stack.getAmount();
            }
        }
        return count;
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Iterator<ItemStack> iterator = event.getDrops().iterator();

        while (iterator.hasNext()) {
            ItemStack drop = iterator.next();

            if (drop != null && drop.getType() == Material.NETHER_STAR) {
                iterator.remove();
                event.getItemsToKeep().add(drop);
            }
        }
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;

        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack hand = player.getInventory().getItemInMainHand();

        if (hand == null || hand.getType() != Material.NETHER_STAR) return;

        event.setCancelled(true);
        openUpgradeGui(player);
    }

    private void openUpgradeGui(Player player) {
        UpgradeGuiHolder holder = new UpgradeGuiHolder();

        Inventory inventory = Bukkit.createInventory(
                holder,
                GUI_SIZE,
                Component.text("장비 인챈트 강화", NamedTextColor.DARK_PURPLE)
        );

        holder.setInventory(inventory);

        ItemStack filler = namedItem(
                Material.GRAY_STAINED_GLASS_PANE,
                " ",
                NamedTextColor.GRAY,
                List.of()
        );

        for (int slot = 0; slot < GUI_SIZE; slot++) {
            inventory.setItem(slot, filler);
        }

        inventory.setItem(SLOT_INFO, null);
        inventory.setItem(SLOT_EQUIPMENT, null);
        inventory.setItem(SLOT_ENCHANT_SELECTOR, null);
        inventory.setItem(SLOT_APPLY, null);
        inventory.setItem(SLOT_DEPOSIT, null);

        for (int slot : MATERIAL_SLOTS) {
            inventory.setItem(slot, null);
        }

        openGuis.put(player.getUniqueId(), inventory);
        selectedEnchantIndexes.put(player.getUniqueId(), 0);

        updateGui(player, inventory);
        player.openInventory(inventory);

        player.playSound(
                player.getLocation(),
                Sound.BLOCK_ENCHANTMENT_TABLE_USE,
                1.0f,
                1.1f
        );
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;

        Player player = (Player) event.getWhoClicked();
        Inventory top = event.getView().getTopInventory();

        // 대기 중인 네더의 별 지급 재시도
        Bukkit.getScheduler().runTask(this, () -> tryGiveStarterStar(player));

        if (!(top.getHolder() instanceof UpgradeGuiHolder)) return;

        int rawSlot = event.getRawSlot();

        ClickType click = event.getClick();

        // Shift 클릭, 숫자키 교체, 보조 손 교체, 더블클릭 방지
        if (click.isShiftClick()
                || click == ClickType.NUMBER_KEY
                || click == ClickType.SWAP_OFFHAND
                || click == ClickType.DOUBLE_CLICK) {
            event.setCancelled(true);
            return;
        }

        if (rawSlot >= 0 && rawSlot < GUI_SIZE) {

            if (rawSlot == SLOT_ENCHANT_SELECTOR) {
                event.setCancelled(true);
                cycleSelectedEnchantment(player, top);
                updateGui(player, top);
                return;
            }

            if (rawSlot == SLOT_APPLY) {
                event.setCancelled(true);
                applyPoints(player, top);
                return;
            }

            if (rawSlot == SLOT_DEPOSIT) {
                event.setCancelled(true);
                depositPoints(player, top);
                return;
            }

            if (rawSlot == SLOT_EQUIPMENT || isMaterialSlot(rawSlot)) {
                if (click != ClickType.LEFT && click != ClickType.RIGHT) {
                    event.setCancelled(true);
                    return;
                }

                ItemStack cursor = event.getCursor();

                if (cursor != null
                        && !cursor.getType().isAir()
                        && !isAllowedInSlot(cursor, rawSlot)) {

                    event.setCancelled(true);

                    player.sendMessage(Component.text(
                            rawSlot == SLOT_EQUIPMENT
                                    ? "강화할 수 있는 장비만 올릴 수 있습니다."
                                    : "철·금괴·다이아몬드·네더라이트 주괴만 넣을 수 있습니다.",
                            NamedTextColor.RED
                    ));

                    return;
                }

                Bukkit.getScheduler().runTask(this, () -> updateGui(player, top));
                return;
            }

            event.setCancelled(true);
            return;
        }

        // 플레이어 인벤토리에서 Shift 클릭으로 GUI에 아이템 이동 방지
        if (rawSlot >= GUI_SIZE && click.isShiftClick()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();

        if (!(top.getHolder() instanceof UpgradeGuiHolder)) return;

        ItemStack cursor = event.getOldCursor();

        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < GUI_SIZE && !isAllowedInSlot(cursor, rawSlot)) {
                event.setCancelled(true);
                return;
            }
        }

        if (event.getWhoClicked() instanceof Player) {
            Player player = (Player) event.getWhoClicked();

            Bukkit.getScheduler().runTask(this, () -> updateGui(player, top));
        }
    }

    private boolean isAllowedInSlot(ItemStack item, int slot) {
        if (item == null || item.getType().isAir()) return true;

        if (slot == SLOT_EQUIPMENT) {
            return !resolveEnchantments(item.getType()).isEmpty();
        }

        if (isMaterialSlot(slot)) {
            return pointsPerItemHalfUnits(item.getType()) > 0;
        }

        return false;
    }

    private boolean isMaterialSlot(int slot) {
        for (int materialSlot : MATERIAL_SLOTS) {
            if (materialSlot == slot) return true;
        }
        return false;
    }

    private void cycleSelectedEnchantment(Player player, Inventory inventory) {
        ItemStack equip = inventory.getItem(SLOT_EQUIPMENT);

        if (equip == null || equip.getType().isAir()) return;

        List<Enchantment> choices = resolveEnchantments(equip.getType());

        if (choices.size() <= 1) return;

        UUID uuid = player.getUniqueId();

        int next = (selectedEnchantIndexes.getOrDefault(uuid, 0) + 1) % choices.size();

        selectedEnchantIndexes.put(uuid, next);

        player.playSound(
                player.getLocation(),
                Sound.UI_BUTTON_CLICK,
                0.8f,
                1.2f
        );
    }

    private void updateGui(Player player, Inventory inventory) {
        if (inventory == null
                || !(inventory.getHolder() instanceof UpgradeGuiHolder)) return;

        UUID uuid = player.getUniqueId();

        long banked = getBankedHalfPoints(uuid);
        long inputPoints = calculateMaterialHalfPoints(inventory);
        long total = safeAdd(banked, inputPoints);

        inventory.setItem(
                SLOT_INFO,
                namedItem(
                        Material.PAPER,
                        "강화 포인트",
                        NamedTextColor.GOLD,
                        List.of(
                                lore("보유 포인트: " + formatPoints(banked) + "P", NamedTextColor.YELLOW),
                                lore("투입 재료: " + formatPoints(inputPoints) + "P", NamedTextColor.AQUA),
                                lore("사용 가능: " + formatPoints(total) + "P", NamedTextColor.GREEN),
                                lore("철 0.5P | 금괴 1P", NamedTextColor.GRAY),
                                lore("다이아 3P | 네더라이트 주괴 15P", NamedTextColor.GRAY),
                                lore("100P = 인챈트 +1레벨", NamedTextColor.WHITE),
                                lore("[포인트 적립]으로 모으거나 바로 사용할 수 있습니다.", NamedTextColor.GRAY)
                        )
                )
        );

        ItemStack equip = inventory.getItem(SLOT_EQUIPMENT);

        List<Enchantment> choices =
                equip == null || equip.getType().isAir()
                        ? List.of()
                        : resolveEnchantments(equip.getType());

        if (choices.isEmpty()) {
            inventory.setItem(
                    SLOT_ENCHANT_SELECTOR,
                    namedItem(
                            Material.ENCHANTED_BOOK,
                            "강화할 장비를 먼저 올려주세요",
                            NamedTextColor.RED,
                            List.of()
                    )
            );
        } else {
            int index = Math.floorMod(
                    selectedEnchantIndexes.getOrDefault(uuid, 0),
                    choices.size()
            );

            selectedEnchantIndexes.put(uuid, index);

            Enchantment selected = choices.get(index);

            ItemMeta equipMeta = equip.getItemMeta();

            int current = equipMeta == null
                    ? 0
                    : equipMeta.getEnchantLevel(selected);

            int max = getMaxLevelForEnchantment(selected);

            List<Component> selectorLore = new ArrayList<>();

            selectorLore.add(lore(
                    "현재 레벨: " + current + " / 최대 " + max,
                    NamedTextColor.YELLOW
            ));

            selectorLore.add(lore(
                    "클릭하면 다음 인챈트로 변경",
                    NamedTextColor.GRAY
            ));

            selectorLore.add(lore(
                    "적용 가능 포인트: 100P당 +1레벨",
                    NamedTextColor.AQUA
            ));

            inventory.setItem(
                    SLOT_ENCHANT_SELECTOR,
                    namedItem(
                            Material.ENCHANTED_BOOK,
                            "강화 대상: " + enchantLabel(selected),
                            NamedTextColor.LIGHT_PURPLE,
                            selectorLore
                    )
            );
        }

        int availableLevels = levelsAvailable(total);
        int applicableLevels = 0;

        if (equip != null
                && !equip.getType().isAir()
                && !choices.isEmpty()) {

            int index = Math.floorMod(
                    selectedEnchantIndexes.getOrDefault(uuid, 0),
                    choices.size()
            );

            Enchantment selected = choices.get(index);

            ItemMeta equipMeta = equip.getItemMeta();

            int current = equipMeta == null
                    ? 0
                    : equipMeta.getEnchantLevel(selected);

            int remainingToMax = Math.max(
                    0,
                    getMaxLevelForEnchantment(selected) - current
            );

            applicableLevels = Math.min(
                    availableLevels,
                    remainingToMax
            );
        }

        List<Component> applyLore = new ArrayList<>();

        applyLore.add(lore(
                "보유 + 투입 포인트를 사용합니다.",
                NamedTextColor.GRAY
        ));

        applyLore.add(lore(
                "현재 사용 가능: " + formatPoints(total) + "P",
                NamedTextColor.YELLOW
        ));

        applyLore.add(lore(
                "이번에 적용 가능: +" + applicableLevels + "레벨",
                NamedTextColor.GREEN
        ));

        applyLore.add(lore(
                "사용 후 남은 포인트는 보관됩니다.",
                NamedTextColor.AQUA
        ));

        inventory.setItem(
                SLOT_APPLY,
                namedItem(
                        Material.ANVIL,
                        "강화 포인트 사용",
                        NamedTextColor.GREEN,
                        applyLore
                )
        );

        List<Component> depositLore = new ArrayList<>();

        depositLore.add(lore(
                "아래 재료를 포인트로 바꿔 보관합니다.",
                NamedTextColor.GRAY
        ));

        depositLore.add(lore(
                "현재 투입: " + formatPoints(inputPoints) + "P",
                NamedTextColor.YELLOW
        ));

        inventory.setItem(
                SLOT_DEPOSIT,
                namedItem(
                        Material.CHEST,
                        "포인트 적립",
                        NamedTextColor.GOLD,
                        depositLore
                )
        );
    }

    private void depositPoints(Player player, Inventory inventory) {
        long amount = calculateMaterialHalfPoints(inventory);

        if (amount <= 0) {
            player.sendMessage(Component.text(
                    "적립할 재료를 먼저 넣어주세요.",
                    NamedTextColor.RED
            ));
            return;
        }

        long updated = safeAdd(
                getBankedHalfPoints(player.getUniqueId()),
                amount
        );

        setBankedHalfPoints(player.getUniqueId(), updated);

        clearMaterialSlots(inventory);

        player.playSound(
                player.getLocation(),
                Sound.ENTITY_EXPERIENCE_ORB_PICKUP,
                1.0f,
                1.2f
        );

        player.sendMessage(Component.text(
                "강화 포인트 " + formatPoints(amount)
                        + "P를 적립했습니다. 총 보유: "
                        + formatPoints(updated) + "P",
                NamedTextColor.GREEN
        ));

        updateGui(player, inventory);
    }

    private void applyPoints(Player player, Inventory inventory) {
        ItemStack equipment = inventory.getItem(SLOT_EQUIPMENT);

        if (equipment == null || equipment.getType().isAir()) {
            player.sendMessage(Component.text(
                    "강화할 장비를 왼쪽 슬롯에 올려주세요.",
                    NamedTextColor.RED
            ));
            return;
        }

        List<Enchantment> choices = resolveEnchantments(equipment.getType());

        if (choices.isEmpty()) {
            player.sendMessage(Component.text(
                    "이 장비는 강화 대상이 아닙니다.",
                    NamedTextColor.RED
            ));
            return;
        }

        int selectedIndex = Math.floorMod(
                selectedEnchantIndexes.getOrDefault(player.getUniqueId(), 0),
                choices.size()
        );

        Enchantment target = choices.get(selectedIndex);

        ItemMeta meta = equipment.getItemMeta();

        if (meta == null) return;

        int current = meta.getEnchantLevel(target);
        int max = getMaxLevelForEnchantment(target);

        if (current >= max) {
            player.sendMessage(Component.text(
                    enchantLabel(target) + "은(는) 이미 최대 레벨입니다. (" + max + ")",
                    NamedTextColor.GOLD
            ));
            return;
        }

        long banked = getBankedHalfPoints(player.getUniqueId());
        long input = calculateMaterialHalfPoints(inventory);
        long total = safeAdd(banked, input);

        long availableLevels = levelsAvailable(total);

        if (availableLevels < 1) {
            player.sendMessage(Component.text(
                    "강화에는 100P가 필요합니다. 현재 "
                            + formatPoints(total) + "P입니다.",
                    NamedTextColor.RED
            ));
            return;
        }

        int gain = (int) Math.min(
                (long) (max - current),
                availableLevels
        );

        long consumed = (long) gain * HALF_POINTS_PER_LEVEL;
        long remaining = total - consumed;

        if (!meta.addEnchant(target, current + gain, true)) {
            player.sendMessage(Component.text(
                    "인챈트 적용에 실패했습니다. 포인트는 차감되지 않았습니다.",
                    NamedTextColor.RED
            ));
            return;
        }

        if (!equipment.setItemMeta(meta)) {
            player.sendMessage(Component.text(
                    "아이템에 인챈트를 적용할 수 없습니다. 포인트는 차감되지 않았습니다.",
                    NamedTextColor.RED
            ));
            return;
        }

        setBankedHalfPoints(player.getUniqueId(), remaining);

        clearMaterialSlots(inventory);

        player.playSound(
                player.getLocation(),
                Sound.ENTITY_PLAYER_LEVELUP,
                1.0f,
                1.2f
        );

        player.sendMessage(Component.text(
                "강화 완료! " + enchantLabel(target) + " "
                        + current + " → " + (current + gain)
                        + "레벨. 남은 포인트: "
                        + formatPoints(remaining) + "P",
                NamedTextColor.GREEN
        ));

        updateGui(player, inventory);
    }

    private void clearMaterialSlots(Inventory inventory) {
        for (int slot : MATERIAL_SLOTS) {
            inventory.setItem(slot, null);
        }
    }

    private int levelsAvailable(long halfPoints) {
        long levels = Math.max(0L, halfPoints) / HALF_POINTS_PER_LEVEL;

        return (int) Math.min(
                Integer.MAX_VALUE,
                levels
        );
    }

    private long calculateMaterialHalfPoints(Inventory inventory) {
        long total = 0;

        for (int slot : MATERIAL_SLOTS) {
            ItemStack stack = inventory.getItem(slot);

            if (stack == null || stack.getType().isAir()) continue;

            long each = pointsPerItemHalfUnits(stack.getType());

            if (each <= 0) continue;

            long amount = stack.getAmount();

            if (amount > Long.MAX_VALUE / each) {
                return Long.MAX_VALUE;
            }

            total = safeAdd(total, each * amount);
        }

        return total;
    }

    private long pointsPerItemHalfUnits(Material material) {
        if (material == Material.IRON_INGOT) return 1L;
        if (material == Material.GOLD_INGOT) return 2L;
        if (material == Material.DIAMOND) return 6L;
        if (material == Material.NETHERITE_INGOT) return 30L;

        return 0L;
    }

    private long safeAdd(long left, long right) {
        if (Long.MAX_VALUE - left < right) {
            return Long.MAX_VALUE;
        }

        return left + right;
    }

    private String formatPoints(long halfPoints) {
        if (halfPoints < 0) halfPoints = 0;

        long whole = halfPoints / 2L;

        return (halfPoints % 2L == 0L)
                ? String.valueOf(whole)
                : (whole + ".5");
    }

    private long getBankedHalfPoints(UUID uuid) {
        return Math.max(
                0L,
                pointsData.getLong("balances." + uuid, 0L)
        );
    }

    private void setBankedHalfPoints(UUID uuid, long halfPoints) {
        pointsData.set(
                "balances." + uuid,
                Math.max(0L, halfPoints)
        );

        saveYaml(pointsData, pointsFile, "points.yml");
    }

    private ItemStack namedItem(
            Material material,
            String name,
            NamedTextColor color,
            List<Component> lore
    ) {
        ItemStack item = new ItemStack(material, 1);

        ItemMeta meta = item.getItemMeta();

        if (meta != null) {
            meta.displayName(
                    Component.text(name, color)
                            .decoration(TextDecoration.ITALIC, false)
            );

            List<Component> cleanLore = new ArrayList<>();

            for (Component line : lore) {
                cleanLore.add(
                        line.decoration(TextDecoration.ITALIC, false)
                );
            }

            meta.lore(cleanLore);
            item.setItemMeta(meta);
        }

        return item;
    }

    private Component lore(String text, NamedTextColor color) {
        return Component.text(text, color)
                .decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player)) return;

        Player player = (Player) event.getPlayer();
        Inventory inventory = event.getInventory();

        if (!(inventory.getHolder() instanceof UpgradeGuiHolder)) return;

        openGuis.remove(player.getUniqueId());
        selectedEnchantIndexes.remove(player.getUniqueId());

        ItemStack equipment = inventory.getItem(SLOT_EQUIPMENT);

        if (equipment != null && !equipment.getType().isAir()) {
            giveOrDrop(player, equipment);
        }

        for (int slot : MATERIAL_SLOTS) {
            ItemStack material = inventory.getItem(slot);

            if (material != null && !material.getType().isAir()) {
                giveOrDrop(player, material);
            }
        }
    }

    private void giveOrDrop(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftovers =
                player.getInventory().addItem(item);

        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(
                    player.getLocation(),
                    leftover
            );
        }
    }

    private List<Enchantment> resolveEnchantments(Material material) {
        String name = material.name();

        List<Enchantment> result = new ArrayList<>();

        // 검, 도끼: 날카로움, 내구도
        if (name.endsWith("_SWORD") || name.endsWith("_AXE")) {
            result.add(Enchantment.SHARPNESS);
            result.add(Enchantment.UNBREAKING);
            return result;
        }

        // 창, 삼지창: 돌진(lunge), 내구도
        if (name.contains("SPEAR") || name.equals("TRIDENT")) {
            Enchantment lunge = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("lunge"));
            if (lunge != null) {
                result.add(lunge);
            }
            result.add(Enchantment.UNBREAKING);
            return result;
        }

        // 곡괭이, 삽, 괭이: 효율, 내구도, 행운
        if (name.endsWith("_PICKAXE")
                || name.endsWith("_SHOVEL")
                || name.endsWith("_HOE")) {

            result.add(Enchantment.EFFICIENCY);
            result.add(Enchantment.UNBREAKING);
            result.add(Enchantment.FORTUNE);

            return result;
        }

        // 방어구 및 보호구(방패, 거북 등껍질 등): 보호, 내구도
        if (name.endsWith("_HELMET")
                || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS")
                || name.endsWith("_BOOTS")
                || name.equals("SHIELD")
                || name.equals("TURTLE_HELMET")) {

            result.add(Enchantment.PROTECTION);
            result.add(Enchantment.UNBREAKING);
        }

        return result;
    }

    private int getMaxLevelForEnchantment(Enchantment enchantment) {
        if (enchantment == Enchantment.PROTECTION) return maxProtection;
        if (enchantment == Enchantment.EFFICIENCY) return maxEfficiency;
        if (enchantment == Enchantment.UNBREAKING) return maxUnbreaking;
        if (enchantment == Enchantment.FORTUNE) return maxFortune;
        if (enchantment == Enchantment.SHARPNESS) return maxSharpness;
        if (enchantment.getKey().equals(NamespacedKey.minecraft("lunge"))) return maxLunge;

        return 10;
    }

    private String enchantLabel(Enchantment enchantment) {
        if (enchantment == Enchantment.EFFICIENCY) return "효율";
        if (enchantment == Enchantment.PROTECTION) return "보호";
        if (enchantment == Enchantment.UNBREAKING) return "내구도";
        if (enchantment == Enchantment.FORTUNE) return "행운";
        if (enchantment == Enchantment.SHARPNESS) return "날카로움";
        if (enchantment.getKey().equals(NamespacedKey.minecraft("lunge"))) return "돌진";

        return enchantment.getKey().getKey();
    }

    // 명령어 없이 네더의 별 우클릭으로 GUI 사용
    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        return false;
    }
}
