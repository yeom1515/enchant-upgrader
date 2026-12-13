package com.semp.enchantupgrader;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    private static final String GUI_TITLE_PLAIN = "인챈트 강화";
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + GUI_TITLE_PLAIN;
    private static final int MAX_LEVEL = 10;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.RED + "플레이어만 사용할 수 있습니다.");
            return true;
        }

        if (!command.getName().equalsIgnoreCase("강화") && !command.getName().equalsIgnoreCase("enchantupgrader")) {
            return false;
        }

        ItemStack handItem = player.getInventory().getItemInMainHand();
        List<Enchantment> enchants = getAvailableEnchants(handItem);
        if (enchants.isEmpty()) {
            player.sendMessage(ChatColor.RED + "손에 도끼, 검, 도구, 방어구 또는 네더의 별을 들어주세요!");
            return true;
        }

        openUpgradeGui(player, handItem, enchants);
        return true;
    }

    // 네더의 별 우클릭 시에도 반응하도록 추가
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
        List<Enchantment> enchants = getAvailableEnchants(handItem);
        if (!enchants.isEmpty()) {
            openUpgradeGui(player, handItem, enchants);
        }
    }

    public List<Enchantment> getAvailableEnchants(ItemStack item) {
        List<Enchantment> list = new ArrayList<>();
        if (item == null || item.getType() == Material.AIR) {
            return list;
        }

        Material type = item.getType();
        String name = type.name();

        if (type == Material.NETHER_STAR) {
            list.add(Enchantment.SHARPNESS);
            list.add(Enchantment.EFFICIENCY);
        } else if (name.endsWith("_SWORD")) {
            list.add(Enchantment.SHARPNESS);
        } else if (name.endsWith("_AXE")) {
            // 도끼: 날카로움 + 효율 모두 추가
            list.add(Enchantment.SHARPNESS);
            list.add(Enchantment.EFFICIENCY);
        } else if (name.endsWith("_PICKAXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE")) {
            list.add(Enchantment.EFFICIENCY);
        } else if (name.endsWith("_HELMET") || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS") || name.endsWith("_BOOTS")) {
            list.add(Enchantment.PROTECTION);
        }

        return list;
    }

    private void openUpgradeGui(Player player, ItemStack targetItem, List<Enchantment> enchants) {
        Inventory inv = Bukkit.createInventory(null, 27, GUI_TITLE);
        inv.setItem(11, targetItem.clone());

        int[] slots = {13, 15};
        for (int i = 0; i < enchants.size() && i < slots.length; i++) {
            Enchantment ench = enchants.get(i);
            int currentLv = targetItem.getEnchantmentLevel(ench);
            inv.setItem(slots[i], createEnchantButton(ench, currentLv));
        }

        player.openInventory(inv);
    }

    private ItemStack createEnchantButton(Enchantment ench, int currentLv) {
        ItemStack button = new ItemStack(Material.ENCHANTED_BOOK);
        ItemMeta meta = button.getItemMeta();
        if (meta != null) {
            String korName = getKoreanEnchantName(ench);
            int nextPreview = Math.min(MAX_LEVEL, currentLv + 1);
            meta.setDisplayName(ChatColor.GOLD + korName + " 강화 (" + currentLv + " -> " + nextPreview + ")");

            List<String> lore = new ArrayList<>();
            if (currentLv >= MAX_LEVEL) {
                lore.add(ChatColor.AQUA + "최대 레벨(" + MAX_LEVEL + ") 달성!");
            } else {
                int costDiamond = getDiamondCost(currentLv);
                int costExp = getExpCost(currentLv);
                double chance = getSuccessChance(currentLv);

                lore.add(ChatColor.YELLOW + "성공 확률: " + String.format("%.1f", chance) + "%");
                lore.add(ChatColor.WHITE + "필요 다이아: " + costDiamond + "개");
                lore.add(ChatColor.GREEN + "필요 경험치 레벨: " + costExp + "Lv");
                lore.add(ChatColor.GRAY + "실패 시 레벨이 1 떨어집니다(아이템 파괴 없음).");
            }
            meta.setLore(lore);
            button.setItemMeta(meta);
        }
        return button;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        String strippedTitle = ChatColor.stripColor(event.getView().getTitle());
        if (!GUI_TITLE_PLAIN.equals(strippedTitle)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= 27) {
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR || !clicked.hasItemMeta()) {
            return;
        }

        ItemStack handItem = player.getInventory().getItemInMainHand();
        List<Enchantment> enchants = getAvailableEnchants(handItem);
        if (enchants.isEmpty()) {
            player.sendMessage(ChatColor.RED + "손에 강화 가능한 아이템을 들어주세요!");
            return;
        }

        Enchantment ench = resolveEnchantmentFromClick(clicked, rawSlot, enchants);
        if (ench == null || !enchants.contains(ench)) {
            return;
        }

        int currentLv = handItem.getEnchantmentLevel(ench);
        String korName = getKoreanEnchantName(ench);

        if (currentLv >= MAX_LEVEL) {
            player.sendMessage(ChatColor.AQUA + korName + "은(는) 이미 최대 레벨(" + MAX_LEVEL + ")입니다!");
            return;
        }

        int costDiamond = getDiamondCost(currentLv);
        int costExp = getExpCost(currentLv);

        if (!player.getInventory().containsAtLeast(new ItemStack(Material.DIAMOND), costDiamond)) {
            player.sendMessage(ChatColor.RED + "다이아가 부족합니다! (필요: " + costDiamond + "개)");
            return;
        }

        if (player.getLevel() < costExp) {
            player.sendMessage(ChatColor.RED + "경험치 레벨이 부족합니다! (필요: " + costExp + "Lv)");
            return;
        }

        player.getInventory().removeItem(new ItemStack(Material.DIAMOND, costDiamond));
        player.setLevel(player.getLevel() - costExp);

        double chance = getSuccessChance(currentLv);
        double roll = ThreadLocalRandom.current().nextDouble(0.0, 100.0);

        if (roll < chance) {
            int nextLv = currentLv + 1;
            handItem.addUnsafeEnchantment(ench, nextLv);
            player.sendMessage(ChatColor.GREEN + "강화 성공! " + korName + " " + nextLv + "레벨이 되었습니다!");
        } else {
            int dropLv = Math.max(0, currentLv - 1);
            handItem.removeEnchantment(ench);
            if (dropLv > 0) {
                handItem.addUnsafeEnchantment(ench, dropLv);
            }
            player.sendMessage(ChatColor.RED + "강화 실패... " + korName + "이(가) " + dropLv + "레벨이 되었습니다.");
        }

        openUpgradeGui(player, handItem, enchants);
    }

    private Enchantment resolveEnchantmentFromClick(ItemStack clicked, int rawSlot, List<Enchantment> enchants) {
        ItemMeta meta = clicked.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String display = ChatColor.stripColor(meta.getDisplayName());
            if (display.contains("날카로움")) {
                return Enchantment.SHARPNESS;
            }
            if (display.contains("효율")) {
                return Enchantment.EFFICIENCY;
            }
            if (display.contains("보호")) {
                return Enchantment.PROTECTION;
            }
        }
        if (rawSlot == 13 && !enchants.isEmpty()) {
            return enchants.get(0);
        }
        if (rawSlot == 15 && enchants.size() > 1) {
            return enchants.get(1);
        }
        return null;
    }

    private String getKoreanEnchantName(Enchantment ench) {
        if (ench.equals(Enchantment.SHARPNESS)) return "날카로움";
        if (ench.equals(Enchantment.EFFICIENCY)) return "효율";
        if (ench.equals(Enchantment.PROTECTION)) return "보호";
        return ench.getKey().getKey();
    }

    private int getDiamondCost(int currentLv) {
        return currentLv + 1;
    }

    private int getExpCost(int currentLv) {
        return (currentLv + 1) * 3;
    }

    private double getSuccessChance(int currentLv) {
        return Math.max(15.0, 100.0 - currentLv * 9.0);
    }
}
