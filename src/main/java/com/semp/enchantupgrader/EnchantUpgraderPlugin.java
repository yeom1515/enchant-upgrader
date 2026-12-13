package com.semp.enchantupgrader;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public class EnchantUpgraderPlugin extends JavaPlugin implements Listener {

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    // 손에 든 아이템으로 강화 가능한 인챈트 목록 가져오기
    public List<Enchantment> getAvailableEnchants(ItemStack item) {
        List<Enchantment> list = new ArrayList<>();
        if (item == null || item.getType() == Material.AIR) {
            return list;
        }

        Material type = item.getType();
        String name = type.name();

        if (name.endsWith("_SWORD")) {
            list.add(Enchantment.SHARPNESS);
        } else if (name.endsWith("_AXE")) {
            // 도끼: 날카로움 + 효율 둘 다 가능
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

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack current = event.getCurrentItem();
        if (current == null || current.getType() == Material.AIR) {
            return;
        }
        // 기존 GUI 클릭/강화 로직을 여기에 연결해 사용하세요.
    }
}
