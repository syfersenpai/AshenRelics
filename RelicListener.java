package com.ashen.relics;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RelicListener implements Listener {

    private final AshenRelics pl;
    private final Map<UUID, List<ItemStack>> kept = new HashMap<>();

    public RelicListener(AshenRelics pl) {
        this.pl = pl;
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (a == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType() == Material.CRAFTING_TABLE) {
            pl.rememberTable(e.getPlayer(), e.getClickedBlock());
        }
        Player p = e.getPlayer();
        Relic r = pl.getRelic(p.getInventory().getItemInMainHand());
        if (r == null) return;
        if (r != Relic.EMBER_HEART && r != Relic.CINDER_COMPASS
                && r != Relic.VEIL_OF_ASH && r != Relic.BLAST_CHARM) return;
        if (e.getClickedBlock() != null && e.getClickedBlock().getType().isInteractable() && !p.isSneaking()) return;
        if (r == Relic.VEIL_OF_ASH && !p.isSneaking()) return;
        e.setCancelled(true);
        pl.use(p, r);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player p = (Player) e.getEntity();

        // Phoenix Feather: cancel a big fall and bounce
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && pl.isActive(p, Relic.PHOENIX_FEATHER)) {
            double min = pl.num(Relic.PHOENIX_FEATHER, "min-fall-damage", 4.0);
            if (e.getFinalDamage() >= min && pl.consume(p, Relic.PHOENIX_FEATHER)) {
                e.setCancelled(true);
                p.setFallDistance(0f);
                p.setVelocity(new Vector(0, pl.num(Relic.PHOENIX_FEATHER, "bounce-velocity", 1.1), 0));
                p.getWorld().spawnParticle(Particle.FLAME, p.getLocation(), 40, 0.4, 0.2, 0.4, 0.05);
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1f, 1.5f);
                pl.msg(p, "&eThe Phoenix Feather saved you!");
                return;
            }
        }

        // Ashen Totem: save from a fatal hit
        if (p.getHealth() - e.getFinalDamage() > 0) return;
        if (!pl.isActive(p, Relic.ASHEN_TOTEM)) return;
        if (!pl.consume(p, Relic.ASHEN_TOTEM)) return;
        e.setCancelled(true);
        AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
        double max = mh == null ? 20.0 : mh.getValue();
        double hp = Math.min(max, pl.num(Relic.ASHEN_TOTEM, "revive-hearts", 3) * 2);
        p.setHealth(Math.max(1.0, hp));
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.3);
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 1f, 1f);
        Bukkit.broadcast(AshenRelics.c("&7" + p.getName() + " was saved from death by an &8Ashen Totem&7. It crumbled to ash."));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile) {
            Projectile pr = (Projectile) d;
            if (pr.getShooter() instanceof Player) d = (Player) pr.getShooter();
        }
        if (d instanceof Player) {
            Player p = (Player) d;
            if (pl.veiled.containsKey(p.getUniqueId())) pl.endVeil(p);
        }
    }

    // ---- Soulbound Ash Shard

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (e.getKeepInventory()) return;
        if (!pl.isActive(p, Relic.SOUL_SHARD)) return;
        int others = (int) pl.num(Relic.SOUL_SHARD, "protect-other-relics", 1);
        boolean shardKept = false;
        List<ItemStack> keep = new ArrayList<>();
        Iterator<ItemStack> it = e.getDrops().iterator();
        while (it.hasNext()) {
            ItemStack d = it.next();
            Relic r = pl.getRelic(d);
            if (r == null || r == Relic.ASHEN_CROWN) continue;
            if (r == Relic.SOUL_SHARD) {
                if (!shardKept) {
                    shardKept = true;
                    keep.add(d);
                    it.remove();
                }
            } else if (others > 0) {
                others--;
                keep.add(d);
                it.remove();
            }
        }
        if (!keep.isEmpty()) kept.put(p.getUniqueId(), keep);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        final Player p = e.getPlayer();
        if (!kept.containsKey(p.getUniqueId())) return;
        Bukkit.getScheduler().runTaskLater(pl, () -> returnKept(p), 2L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        pl.showRitualBars(e.getPlayer());
        returnKept(e.getPlayer());
    }

    private void returnKept(Player p) {
        List<ItemStack> l = kept.remove(p.getUniqueId());
        if (l == null || !p.isOnline()) return;
        for (ItemStack it : l) pl.giveItem(p, it);
        pl.msg(p, "&7Your Soulbound Shard kept your relics safe.");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pl.onQuit(e.getPlayer());
    }

    // ---- Crown on the ground: never despawns

    // ---- Ritual at the crafting table

    /** Shows the fake ritual result when the right ingredients are laid out in the grid. */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        CraftingInventory inv = e.getInventory();
        Relic r = pl.matchRitual(inv.getMatrix());
        if (r != null) inv.setResult(pl.previewItem(r));
    }

    /** Clicking the fake result starts the ritual instead of giving an item. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onResultClick(InventoryClickEvent e) {
        if (!(e.getInventory() instanceof CraftingInventory)) return;
        if (e.getSlotType() != InventoryType.SlotType.RESULT) return;
        Relic r = pl.previewRelic(e.getCurrentItem());
        if (r == null) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        pl.tryStartTableRitual(p, r, (CraftingInventory) e.getInventory());
        p.updateInventory();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        pl.onTableBroken(e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(pl::isRitualTable);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(pl::isRitualTable);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (pl.isRitualTable(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (pl.isRitualTable(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onItemSpawn(ItemSpawnEvent e) {
        Item item = e.getEntity();
        if (pl.getRelic(item.getItemStack()) == Relic.ASHEN_CROWN) {
            item.setUnlimitedLifetime(true);
            item.setInvulnerable(true);
            item.setGlowing(true);
        }
    }
}
