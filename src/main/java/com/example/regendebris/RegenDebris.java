package com.example.regendebris;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class RegenDebris extends JavaPlugin implements Listener {

    private static final int PER_PAGE = 45;

    // Multi-block things that cannot be restored properly with a single setBlockData
    private static final Set<String> EXCLUDED = Set.of(
            "TALL_GRASS", "LARGE_FERN", "SUNFLOWER", "LILAC", "ROSE_BUSH", "PEONY",
            "TALL_SEAGRASS", "PITCHER_PLANT", "TALL_DRY_GRASS");

    private NamespacedKey key;
    private final Set<String> marked = new HashSet<>();
    private final List<Material> selectable = new ArrayList<>();

    /** Marker holder so we can recognise our menu. */
    private static class Menu implements InventoryHolder {
        final int page;
        Inventory inv;
        Menu(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inv; }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        key = new NamespacedKey(this, "regen");
        marked.addAll(getConfig().getStringList("blocks"));

        for (Material m : Material.values()) {
            if (m.isLegacy() || m.isAir() || !m.isBlock() || !m.isItem()) continue;
            String n = m.name();
            if (n.endsWith("_DOOR") || n.endsWith("_BED") || EXCLUDED.contains(n)) continue;
            selectable.add(m);
        }
        selectable.sort(Comparator.comparing(Enum::name));

        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        save();
    }

    private void save() {
        getConfig().set("blocks", new ArrayList<>(marked));
        saveConfig();
    }

    // ---------- Owner check ----------

    private boolean isOwner(Player p) {
        String uuid = getConfig().getString("owner-uuid", "");
        if (uuid != null && !uuid.isBlank()) {
            try { return p.getUniqueId().equals(UUID.fromString(uuid.trim())); }
            catch (IllegalArgumentException ignored) { return false; }
        }
        return p.getName().equalsIgnoreCase(getConfig().getString("owner-name", "xnervuv"));
    }

    // ---------- Helpers ----------

    private String id(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private boolean isMarked(Block b) {
        return marked.contains(id(b));
    }

    private ItemStack makeItem(Material mat, int amount) {
        ItemStack item = new ItemStack(mat, amount);
        ItemMeta meta = item.getItemMeta();
        meta.lore(List.of(Component.text("Regenerating block", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isRegenItem(ItemStack item) {
        if (item == null) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    private ItemStack button(Material mat, String name) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        item.setItemMeta(meta);
        return item;
    }

    // ---------- Menu ----------

    private void openMenu(Player p, int page) {
        int pages = Math.max(1, (int) Math.ceil(selectable.size() / (double) PER_PAGE));
        page = Math.max(0, Math.min(page, pages - 1));

        Menu menu = new Menu(page);
        Inventory inv = Bukkit.createInventory(menu, 54,
                Component.text("Regen Blocks  " + (page + 1) + "/" + pages));
        menu.inv = inv;

        int start = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && start + i < selectable.size(); i++) {
            ItemStack icon = new ItemStack(selectable.get(start + i));
            ItemMeta meta = icon.getItemMeta();
            meta.lore(List.of(
                    Component.text("Click: get 1", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Shift-click: get 64", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            icon.setItemMeta(meta);
            inv.setItem(i, icon);
        }

        if (page > 0) inv.setItem(48, button(Material.ARROW, "Previous page"));
        inv.setItem(49, button(Material.BARRIER, "Close"));
        if (page < pages - 1) inv.setItem(50, button(Material.ARROW, "Next page"));

        p.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);

        if (!(e.getWhoClicked() instanceof Player p) || !isOwner(p)) return;
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;

        int slot = e.getSlot();
        if (slot < PER_PAGE) {
            int idx = menu.page * PER_PAGE + slot;
            if (idx >= selectable.size() || e.getCurrentItem() == null) return;
            p.getInventory().addItem(makeItem(selectable.get(idx), e.isShiftClick() ? 64 : 1));
        } else if (slot == 48 && menu.page > 0) {
            Bukkit.getScheduler().runTask(this, () -> openMenu(p, menu.page - 1));
        } else if (slot == 50) {
            Bukkit.getScheduler().runTask(this, () -> openMenu(p, menu.page + 1));
        } else if (slot == 49) {
            Bukkit.getScheduler().runTask(this, () -> p.closeInventory());
        }
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    // ---------- Block events ----------

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (!isRegenItem(e.getItemInHand())) return;
        if (!isOwner(e.getPlayer())) {
            e.setCancelled(true);
            return;
        }
        marked.add(id(e.getBlockPlaced()));
        save();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!isMarked(b)) return;

        BlockData data = b.getBlockData(); // remember exact state (stairs direction, etc.)
        if (!getConfig().getBoolean("drops", true)) e.setDropItems(false);

        // Put it back on the very next tick
        Bukkit.getScheduler().runTask(this, () -> b.setBlockData(data, false));
    }

    // Protect marked blocks from explosions and pistons
    @EventHandler
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isMarked);
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isMarked);
    }

    @EventHandler
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (isMarked(b)) { e.setCancelled(true); return; }
        }
    }

    @EventHandler
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (isMarked(b)) { e.setCancelled(true); return; }
        }
    }

    // ---------- Command ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        if (!isOwner(p)) {
            p.sendMessage(Component.text("You can't use this.", NamedTextColor.RED));
            return true;
        }
        if (a.length == 0) {
            openMenu(p, 0);
            return true;
        }

        switch (a[0].toLowerCase()) {
            case "mark", "unmark" -> {
                Block t = p.getTargetBlockExact(6);
                if (t == null || t.getType().isAir()) {
                    p.sendMessage(Component.text("Look at a block.", NamedTextColor.RED));
                    return true;
                }
                boolean mark = a[0].equalsIgnoreCase("mark");
                if (mark) marked.add(id(t)); else marked.remove(id(t));
                save();
                p.sendMessage(Component.text(mark ? "Marked." : "Unmarked.", NamedTextColor.GREEN));
            }
            default -> { return false; }
        }
        return true;
    }
}
