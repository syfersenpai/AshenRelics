package com.ashen.relics;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AshenRelics extends JavaPlugin implements TabExecutor {

    /** Fixed id of the relic resource pack, so a changed url or sha1 replaces the old pack on the client. */
    public static final UUID PACK_ID = UUID.nameUUIDFromBytes("ashenrelics-pack".getBytes(StandardCharsets.UTF_8));

    private static final String[] ARROWS = {"⬆", "⬈", "➡", "⬊", "⬇", "⬋", "⬅", "⬉"};
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    public NamespacedKey keyRelic;
    public NamespacedKey keyCrown;
    public NamespacedKey keyPreview;
    private File dataFile;
    private YamlConfiguration data;

    private final Map<UUID, EnumMap<Relic, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, Ritual> rituals = new HashMap<>();
    private final Map<String, UUID> tableRituals = new HashMap<>();
    private final Map<UUID, Location> lastTable = new HashMap<>();
    public final Map<UUID, BukkitTask> veiled = new HashMap<>();
    private UUID crownHolder;

    private static class Ritual {
        Relic relic;
        UUID owner;
        String ownerName;
        Location start;          // the crafting table block
        String tableKey;
        LinkedHashMap<Material, Integer> ingredients;
        RitualScene scene;
        BukkitTask task;
        BossBar bar;
        int stage = -1;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onEnable() {
        saveDefaultConfig();
        keyRelic = new NamespacedKey(this, "relic");
        keyCrown = new NamespacedKey(this, "crown_id");
        keyPreview = new NamespacedKey(this, "ritual_preview");
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        getServer().getPluginManager().registerEvents(new RelicListener(this), this);
        PluginCommand cmd = getCommand("relic");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        startTicker();
        getLogger().info("AshenRelics enabled.");
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(veiled.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) endVeil(p);
        }
        for (UUID id : new ArrayList<>(rituals.keySet())) endRitual(id, REFUND_OWNER, false);
    }

    // ---------------------------------------------------------------- helpers

    public static Component c(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s);
    }

    public void msg(CommandSender s, String text) {
        s.sendMessage(c(getConfig().getString("prefix", "&8[&6Ashen&8] &7") + text));
    }

    public double num(Relic r, String key, double def) {
        return getConfig().getDouble("relics." + r.id + "." + key, def);
    }

    public boolean enabled(Relic r) {
        return getConfig().getBoolean("relics." + r.id + ".enabled", true);
    }

    /** Formats seconds as m:ss, for example 900 becomes 15:00. */
    private static String fmt(int s) {
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    private void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("Could not save data.yml: " + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- items

    public ItemStack createItem(Relic r) {
        ItemStack it = new ItemStack(r.material);
        ItemMeta m = it.getItemMeta();
        TextColor col = TextColor.fromHexString(r.hex);
        m.displayName(Component.text(r.display, col)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, true));
        List<Component> lore = new ArrayList<>();
        for (String l : r.lore) {
            lore.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.empty());
        lore.add(Component.text("Ashen Relic", col).decoration(TextDecoration.ITALIC, false));
        m.lore(lore);
        m.setEnchantmentGlintOverride(true);
        m.setMaxStackSize(1);
        if (getConfig().getBoolean("resource-pack.item-models", false)) {
            NamespacedKey model = NamespacedKey.fromString("ashenrelics:" + r.id);
            if (model != null) m.setItemModel(model);
        }
        m.getPersistentDataContainer().set(keyRelic, PersistentDataType.STRING, r.id);
        if (r == Relic.ASHEN_CROWN) {
            String id = UUID.randomUUID().toString();
            m.getPersistentDataContainer().set(keyCrown, PersistentDataType.STRING, id);
            data.set("crown-id", id);
            saveData();
        }
        it.setItemMeta(m);
        return it;
    }

    /** The fake result shown in the crafting table. It is not a real relic and cannot be taken. */
    public ItemStack previewItem(Relic r) {
        ItemStack it = new ItemStack(r.material);
        ItemMeta m = it.getItemMeta();
        TextColor col = TextColor.fromHexString(r.hex);
        m.displayName(Component.text(r.display, col)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, true));
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Click to begin the ritual", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        lore.add(Component.text("Lasts " + fmt(getConfig().getInt("ritual.seconds", 900)), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        lore.add(Component.empty());
        lore.add(Component.text("Ingredients (used up when it starts):", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        for (Map.Entry<Material, Integer> e : recipe(r).entrySet()) {
            lore.add(Component.text(" " + e.getValue() + "x " + prettyName(e.getKey()), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        }
        m.lore(lore);
        m.setEnchantmentGlintOverride(true);
        if (getConfig().getBoolean("resource-pack.item-models", false)) {
            NamespacedKey model = NamespacedKey.fromString("ashenrelics:" + r.id);
            if (model != null) m.setItemModel(model);
        }
        m.getPersistentDataContainer().set(keyPreview, PersistentDataType.STRING, r.id);
        it.setItemMeta(m);
        return it;
    }

    public Relic previewRelic(ItemStack it) {
        if (it == null || it.getType() == Material.AIR || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(keyPreview, PersistentDataType.STRING);
        return Relic.byId(id);
    }

    public boolean isPreview(ItemStack it) {
        return previewRelic(it) != null;
    }

    public Relic getRelic(ItemStack it) {
        if (it == null || it.getType() == Material.AIR || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(keyRelic, PersistentDataType.STRING);
        return Relic.byId(id);
    }

    public String crownIdOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(keyCrown, PersistentDataType.STRING);
    }

    public boolean crownExists() {
        return data.getString("crown-id") != null;
    }

    /** Only the first max-relics relics (in inventory order) are active. */
    public List<Relic> activeRelics(Player p) {
        int max = getConfig().getInt("max-relics", 2);
        int counted = 0;
        List<Relic> out = new ArrayList<>();
        for (ItemStack it : p.getInventory().getContents()) {
            Relic r = getRelic(it);
            if (r == null || !enabled(r)) continue;
            if (r.countsLimit) {
                if (counted >= max) continue;
                counted++;
            }
            out.add(r);
        }
        return out;
    }

    public boolean isActive(Player p, Relic r) {
        return activeRelics(p).contains(r);
    }

    /** Removes the first matching relic item from the inventory. */
    public boolean consume(Player p, Relic r) {
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) {
            if (getRelic(inv[i]) == r) {
                p.getInventory().setItem(i, null);
                return true;
            }
        }
        return false;
    }

    public String packUrl() {
        String u = getConfig().getString("resource-pack.url", "");
        return u == null ? "" : u.trim();
    }

    /** Sends the relic resource pack from resource-pack.url (with its sha1) to a player. */
    public void sendPack(Player p) {
        String url = packUrl();
        if (url.isEmpty()) return;
        String sha = getConfig().getString("resource-pack.sha1", "");
        byte[] hash = null;
        if (sha != null && sha.trim().length() == 40) {
            String h = sha.trim();
            byte[] b = new byte[20];
            try {
                for (int i = 0; i < 20; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
                hash = b;
            } catch (NumberFormatException ex) {
                getLogger().warning("resource-pack.sha1 is not a valid sha1, sending the pack without a hash.");
            }
        }
        boolean force = getConfig().getBoolean("resource-pack.required", false);
        p.setResourcePack(PACK_ID, url, hash, c("&6Ashen SMP &7relic textures"), force);
    }

    public void giveItem(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    // ---------------------------------------------------------------- cooldowns

    public long cooldownLeft(Player p, Relic r) {
        EnumMap<Relic, Long> m = cooldowns.get(p.getUniqueId());
        if (m == null) return 0;
        Long until = m.get(r);
        if (until == null) return 0;
        long left = (until - System.currentTimeMillis() + 999) / 1000;
        return Math.max(0, left);
    }

    private void setCooldown(Player p, Relic r) {
        double secs = num(r, "cooldown-seconds", 0);
        if (secs <= 0) return;
        cooldowns.computeIfAbsent(p.getUniqueId(), k -> new EnumMap<>(Relic.class))
                .put(r, System.currentTimeMillis() + (long) (secs * 1000));
    }

    // ---------------------------------------------------------------- abilities

    public void use(Player p, Relic r) {
        if (!enabled(r)) return;
        if (!isActive(p, r)) {
            msg(p, "&cOnly " + getConfig().getInt("max-relics", 2)
                    + " relics can be active at a time. This one is inactive right now.");
            return;
        }
        long left = cooldownLeft(p, r);
        if (left > 0) {
            p.sendActionBar(c("&c" + r.display + " cooldown: " + left + "s"));
            return;
        }
        boolean ok = false;
        switch (r) {
            case EMBER_HEART -> ok = emberRing(p);
            case CINDER_COMPASS -> ok = compass(p);
            case VEIL_OF_ASH -> ok = veil(p);
            case BLAST_CHARM -> ok = blast(p);
            default -> { }
        }
        if (ok) setCooldown(p, r);
    }

    private boolean emberRing(Player p) {
        final double radius = num(Relic.EMBER_HEART, "ring-radius", 4.0);
        final int fireTicks = (int) num(Relic.EMBER_HEART, "ring-fire-ticks", 60);
        final int total = (int) (num(Relic.EMBER_HEART, "ring-seconds", 5) * 2);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1f, 0.8f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || t >= total) {
                    cancel();
                    return;
                }
                Location center = p.getLocation();
                for (int i = 0; i < 28; i++) {
                    double a = 2 * Math.PI * i / 28.0;
                    Location l = center.clone().add(Math.cos(a) * radius, 0.2, Math.sin(a) * radius);
                    center.getWorld().spawnParticle(Particle.FLAME, l, 1, 0, 0, 0, 0);
                }
                for (Entity e : p.getNearbyEntities(radius, radius, radius)) {
                    if (!(e instanceof LivingEntity) || e instanceof ArmorStand) continue;
                    if (e instanceof Player && ((Player) e).getGameMode() == GameMode.SPECTATOR) continue;
                    e.setFireTicks(fireTicks);
                }
                t++;
            }
        }.runTaskTimer(this, 0L, 10L);
        return true;
    }

    private boolean compass(Player p) {
        double range = num(Relic.CINDER_COMPASS, "max-range", 0);
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player o : p.getWorld().getPlayers()) {
            if (o.equals(p) || o.getGameMode() == GameMode.SPECTATOR) continue;
            double d = o.getLocation().distance(p.getLocation());
            if (range > 0 && d > range) continue;
            if (d < bd) {
                bd = d;
                best = o;
            }
        }
        if (best == null) {
            msg(p, "&cNo players found nearby in this world.");
            return false;
        }
        final Player target = best;
        final int secs = (int) num(Relic.CINDER_COMPASS, "track-seconds", 10);
        msg(target, "&cSomeone is hunting you with a &6Cinder Compass&c!");
        new BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || !target.isOnline() || target.getWorld() != p.getWorld() || ticks >= secs * 2) {
                    cancel();
                    return;
                }
                Location a = p.getLocation();
                Location b = target.getLocation();
                double dx = b.getX() - a.getX();
                double dz = b.getZ() - a.getZ();
                double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
                double rel = targetYaw - a.getYaw();
                rel = ((rel % 360) + 540) % 360 - 180;
                int idx = (int) Math.round(rel / 45.0);
                idx = ((idx % 8) + 8) % 8;
                p.sendActionBar(c("&6" + ARROWS[idx] + " &7" + target.getName()
                        + " &8| &e" + (int) Math.hypot(dx, dz) + " blocks"));
                ticks++;
            }
        }.runTaskTimer(this, 0L, 10L);
        return true;
    }

    private boolean veil(Player p) {
        if (veiled.containsKey(p.getUniqueId())) return false;
        int secs = (int) num(Relic.VEIL_OF_ASH, "duration-seconds", 8);
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, secs * 20, 0, false, false, false));
        hideEquipment(p, true);
        p.getWorld().spawnParticle(Particle.ASH, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.01);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 1f, 0.6f);
        BukkitTask t = Bukkit.getScheduler().runTaskLater(this, () -> endVeil(p), secs * 20L);
        veiled.put(p.getUniqueId(), t);
        p.sendActionBar(c("&7Veil of Ash: invisible for " + secs + "s"));
        return true;
    }

    public void endVeil(Player p) {
        BukkitTask t = veiled.remove(p.getUniqueId());
        if (t == null) return;
        t.cancel();
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        if (p.isOnline()) hideEquipment(p, false);
    }

    private void hideEquipment(Player p, boolean hide) {
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.equals(p)) continue;
            for (EquipmentSlot s : SLOTS) {
                ItemStack it;
                if (hide) {
                    it = new ItemStack(Material.AIR);
                } else {
                    it = p.getInventory().getItem(s);
                    if (it == null) it = new ItemStack(Material.AIR);
                }
                o.sendEquipmentChange(p, s, it);
            }
        }
    }

    private boolean blast(Player p) {
        double r = num(Relic.BLAST_CHARM, "radius", 5.0);
        double strength = num(Relic.BLAST_CHARM, "strength", 1.6);
        Location l = p.getLocation();
        for (Entity e : p.getNearbyEntities(r, r, r)) {
            if (!(e instanceof LivingEntity) || e instanceof ArmorStand) continue;
            if (e instanceof Player && ((Player) e).getGameMode() == GameMode.SPECTATOR) continue;
            Vector v = e.getLocation().toVector().subtract(l.toVector());
            v.setY(0);
            if (v.lengthSquared() < 0.01) v = new Vector(0.1, 0, 0);
            v.normalize().multiply(strength);
            v.setY(0.45);
            e.setVelocity(v);
        }
        l.getWorld().spawnParticle(Particle.EXPLOSION, l.clone().add(0, 1, 0), 1);
        l.getWorld().spawnParticle(Particle.POOF, l.clone().add(0, 0.5, 0), 40, r / 3, 0.3, r / 3, 0.05);
        l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.2f);
        return true;
    }

    // ---------------------------------------------------------------- ticker (passive + crown)

    private void startTicker() {
        new BukkitRunnable() {
            @Override
            public void run() {
                String activeCrown = data.getString("crown-id");
                UUID newHolder = null;
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (activeRelics(p).contains(Relic.EMBER_HEART)) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 60, 0, true, false, true));
                    }
                    ItemStack[] inv = p.getInventory().getContents();
                    for (int i = 0; i < inv.length; i++) {
                        if (isPreview(inv[i])) {
                            p.getInventory().setItem(i, null);
                            continue;
                        }
                        if (getRelic(inv[i]) != Relic.ASHEN_CROWN) continue;
                        String id = crownIdOf(inv[i]);
                        if (activeCrown == null || !activeCrown.equals(id)) {
                            p.getInventory().setItem(i, null);
                            continue;
                        }
                        newHolder = p.getUniqueId();
                        p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0, true, false, false));
                    }
                }
                if (newHolder != null && !newHolder.equals(crownHolder)) {
                    Player h = Bukkit.getPlayer(newHolder);
                    if (h != null) {
                        Bukkit.broadcast(c("&6&l👑 " + h.getName() + " now holds the &e&lAshen Crown&6&l!"));
                    }
                }
                crownHolder = newHolder;
            }
        }.runTaskTimer(this, 20L, 20L);
    }

    // ---------------------------------------------------------------- rituals

    public LinkedHashMap<Material, Integer> recipe(Relic r) {
        LinkedHashMap<Material, Integer> m = new LinkedHashMap<>();
        for (String s : getConfig().getStringList("relics." + r.id + ".recipe")) {
            String[] a = s.split(":");
            Material mat = Material.matchMaterial(a[0].trim());
            if (mat == null) {
                getLogger().warning("Invalid material in recipe: " + s);
                continue;
            }
            int n = 1;
            if (a.length > 1) {
                try {
                    n = Integer.parseInt(a[1].trim());
                } catch (NumberFormatException ignored) {
                }
            }
            m.merge(mat, n, Integer::sum);
        }
        return m;
    }

    private int count(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && it.getType() == m && getRelic(it) == null) n += it.getAmount();
        }
        return n;
    }

    private boolean hasAll(Player p, Map<Material, Integer> rec) {
        for (Map.Entry<Material, Integer> e : rec.entrySet()) {
            if (count(p, e.getKey()) < e.getValue()) return false;
        }
        return true;
    }

    private void take(Player p, Material m, int n) {
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length && n > 0; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType() != m || getRelic(it) != null) continue;
            int t = Math.min(n, it.getAmount());
            n -= t;
            if (it.getAmount() - t <= 0) {
                p.getInventory().setItem(i, null);
            } else {
                ItemStack copy = it.clone();
                copy.setAmount(it.getAmount() - t);
                p.getInventory().setItem(i, copy);
            }
        }
    }

    // refund modes when a ritual ends
    private static final int REFUND_CONFIG = 0;
    private static final int REFUND_OWNER = 1;
    private static final int NO_REFUND = 2;

    /** Cancels a running ritual. The ingredients go back as set in the config. */
    public void cancelRitual(UUID id) {
        endRitual(id, REFUND_CONFIG, true);
    }

    private void endRitual(UUID id, int refund, boolean announce) {
        Ritual r = rituals.remove(id);
        if (r == null) return;
        if (r.task != null) r.task.cancel();
        if (r.tableKey != null) tableRituals.remove(r.tableKey);
        if (r.scene != null) r.scene.close(refund == NO_REFUND);
        if (r.bar != null) {
            for (Player o : Bukkit.getOnlinePlayers()) o.hideBossBar(r.bar);
            if (announce) {
                Bukkit.broadcast(c("&7The &6" + r.relic.display + " &7ritual was cancelled."));
            }
        }
        if (refund != NO_REFUND) refundIngredients(r, refund == REFUND_OWNER);
    }

    /** Gives the ingredients back: dropped at the crafting table or handed to the crafter. */
    private void refundIngredients(Ritual r, boolean toOwner) {
        Player owner = Bukkit.getPlayer(r.owner);
        boolean give = (toOwner || !getConfig().getBoolean("ritual.drop-ingredients-on-cancel", true))
                && owner != null && owner.isOnline();
        Location drop = r.start.clone().add(0.5, 1.2, 0.5);
        for (Map.Entry<Material, Integer> e : r.ingredients.entrySet()) {
            int left = e.getValue();
            int max = Math.max(1, e.getKey().getMaxStackSize());
            while (left > 0) {
                int amount = Math.min(left, max);
                left -= amount;
                ItemStack stack = new ItemStack(e.getKey(), amount);
                if (give) {
                    giveItem(owner, stack);
                } else {
                    r.start.getWorld().dropItemNaturally(drop, stack);
                }
            }
        }
    }

    private static String tableKey(Block b) {
        return b.getWorld().getUID() + ":" + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    public boolean isRitualTable(Block b) {
        return tableRituals.containsKey(tableKey(b));
    }

    /** Called when a crafting table is broken: a ritual running on it is cancelled. */
    public void onTableBroken(Block b) {
        UUID id = tableRituals.get(tableKey(b));
        if (id == null) return;
        Player owner = Bukkit.getPlayer(id);
        cancelRitual(id);
        if (owner != null) msg(owner, "&cYour ritual table was destroyed!");
    }

    public void rememberTable(Player p, Block b) {
        lastTable.put(p.getUniqueId(), b.getLocation());
    }

    /** Shows the boss bars of running rituals to a player who just joined. */
    public void showRitualBars(Player p) {
        for (Ritual r : rituals.values()) {
            if (r.bar != null) p.showBossBar(r.bar);
        }
    }

    private static String dimensionName(org.bukkit.World w) {
        return switch (w.getEnvironment()) {
            case NORMAL -> "Overworld";
            case NETHER -> "Nether";
            case THE_END -> "The End";
            default -> w.getName();
        };
    }

    /** Boss bar: only Y at the start, X and Y at xyAt seconds left, full X Y Z (also in chat) at fullAt seconds left. */
    private void updateRitualBar(Player p, Ritual rt, int left, int total, int xyAt, int fullAt, boolean showName) {
        int stage = left <= fullAt ? 2 : (left <= xyAt ? 1 : 0);
        Location s = rt.start;
        String where;
        if (stage == 0) {
            where = "&7Y: &e" + s.getBlockY();
        } else if (stage == 1) {
            where = "&7X: &e" + s.getBlockX() + " &7Y: &e" + s.getBlockY();
        } else {
            where = "&7X: &e" + s.getBlockX() + " &7Y: &e" + s.getBlockY() + " &7Z: &e" + s.getBlockZ();
        }
        rt.bar.name(c("&6&l" + rt.relic.display + " ritual &8| " + where + " &8| &f" + fmt(left)));
        float progress = total <= 0 ? 0f : (float) left / total;
        rt.bar.progress(Math.max(0f, Math.min(1f, progress)));
        if (stage != rt.stage) {
            rt.stage = stage;
            if (rt.scene != null && stage > 0) rt.scene.onStage(stage);
            rt.bar.color(stage == 0 ? BossBar.Color.YELLOW : (stage == 1 ? BossBar.Color.PINK : BossBar.Color.RED));
            if (stage == 2) {
                String who = showName ? "&e" + p.getName() + "&7's " : "&7A ";
                Bukkit.broadcast(c("&c&l⚠ " + who + "&6" + rt.relic.display
                        + " &7ritual is being performed at &eX: " + s.getBlockX() + " Y: " + s.getBlockY()
                        + " Z: " + s.getBlockZ() + " &7(" + dimensionName(s.getWorld()) + "). &f" + fmt(left) + " &7left!"));
            }
        }
    }

    public void onQuit(Player p) {
        cancelRitual(p.getUniqueId());
        endVeil(p);
    }

    private static String prettyName(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String w : m.name().toLowerCase().split("_")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.equals("of") ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return sb.toString();
    }

    /** Slots (0 to 8) of the 3x3 crafting grid used for n different ingredients. */
    public static int[] patternFor(int n) {
        switch (n) {
            case 1: return new int[]{4};
            case 2: return new int[]{3, 5};
            case 3: return new int[]{3, 4, 5};
            case 4: return new int[]{1, 3, 5, 7};
            case 5: return new int[]{0, 2, 4, 6, 8};
            case 6: return new int[]{0, 1, 2, 6, 7, 8};
            case 7: return new int[]{0, 1, 2, 4, 6, 7, 8};
            case 8: return new int[]{0, 1, 2, 3, 5, 6, 7, 8};
            case 9: return new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8};
            default: return null;
        }
    }

    /** Returns the relic whose ritual pattern is laid out in this crafting grid, or null. */
    public Relic matchRitual(ItemStack[] matrix) {
        if (matrix == null || matrix.length != 9) return null;
        for (Relic r : Relic.values()) {
            if (!enabled(r)) continue;
            List<Material> mats = new ArrayList<>(recipe(r).keySet());
            int[] pat = patternFor(mats.size());
            if (pat == null) continue;
            Material[] expected = new Material[9];
            for (int k = 0; k < pat.length; k++) expected[pat[k]] = mats.get(k);
            boolean ok = true;
            for (int i = 0; i < 9 && ok; i++) {
                ItemStack it = matrix[i];
                boolean empty = it == null || it.getType() == Material.AIR;
                if (expected[i] == null) {
                    if (!empty) ok = false;
                } else if (empty || it.getType() != expected[i] || getRelic(it) != null || isPreview(it)) {
                    ok = false;
                }
            }
            if (ok) return r;
        }
        return null;
    }

    private Block resolveTable(Player p, CraftingInventory inv) {
        Location loc = inv.getLocation();
        if (loc != null && loc.getBlock().getType() == Material.CRAFTING_TABLE) return loc.getBlock();
        Location last = lastTable.get(p.getUniqueId());
        if (last != null && last.getWorld() == p.getWorld()
                && last.getBlock().getType() == Material.CRAFTING_TABLE
                && last.distance(p.getLocation()) < 8) {
            return last.getBlock();
        }
        return null;
    }

    /** The player clicked the fake result in a crafting table: take the ingredients and start the ritual. */
    public void tryStartTableRitual(Player p, Relic r, CraftingInventory inv) {
        Block table = resolveTable(p, inv);
        if (table == null) {
            msg(p, "&cRituals can only be started at a placed crafting table.");
            return;
        }
        if (!enabled(r)) {
            msg(p, "&cThis relic is currently disabled.");
            return;
        }
        if (rituals.containsKey(p.getUniqueId())) {
            msg(p, "&cYou already have a ritual in progress.");
            return;
        }
        final String key = tableKey(table);
        if (tableRituals.containsKey(key)) {
            msg(p, "&cA ritual is already running on this crafting table.");
            return;
        }
        if (r == Relic.ASHEN_CROWN && crownExists()) {
            msg(p, "&cAn Ashen Crown already exists on the server, a second one cannot be made.");
            return;
        }
        final LinkedHashMap<Material, Integer> rec = recipe(r);
        final List<Material> mats = new ArrayList<>(rec.keySet());
        final int[] pat = patternFor(mats.size());
        if (pat == null) {
            msg(p, "&cThis recipe is misconfigured, it needs 1 to 9 different ingredients.");
            return;
        }
        // Ingredients count from the crafting grid and from the inventory together.
        ItemStack[] grid = inv.getMatrix();
        int[] inGrid = new int[mats.size()];
        StringBuilder missing = new StringBuilder();
        for (int k = 0; k < mats.size(); k++) {
            Material m = mats.get(k);
            ItemStack gi = grid[pat[k]];
            inGrid[k] = gi == null ? 0 : gi.getAmount();
            int need = rec.get(m);
            int have = inGrid[k] + count(p, m);
            if (have < need) {
                missing.append("&e").append(need - have).append("x &7").append(prettyName(m)).append("&8, ");
            }
        }
        if (missing.length() > 0) {
            msg(p, "&cYou are missing: " + missing.substring(0, missing.length() - 4));
            msg(p, "&7The crafting grid and your inventory both count. See &e/relic recipe " + r.id + "&7.");
            return;
        }

        // Use up the ingredients: first from the grid, then from the inventory.
        for (int k = 0; k < mats.size(); k++) {
            Material m = mats.get(k);
            int need = rec.get(m);
            int fromGrid = Math.min(inGrid[k], need);
            take(p, m, need - fromGrid);
            ItemStack gi = grid[pat[k]];
            if (gi != null) {
                if (gi.getAmount() > fromGrid) {
                    ItemStack rest = gi.clone();
                    rest.setAmount(gi.getAmount() - fromGrid);
                    grid[pat[k]] = rest;
                } else {
                    grid[pat[k]] = null;
                }
            }
        }
        inv.setMatrix(grid);
        inv.setResult(null);

        final Ritual rt = new Ritual();
        rt.relic = r;
        rt.owner = p.getUniqueId();
        rt.ownerName = p.getName();
        rt.start = table.getLocation();
        rt.tableKey = key;
        rt.ingredients = rec;
        rt.scene = new RitualScene(this, rt.start, previewItem(r), mats, r.display, r.hex);

        final int secs = getConfig().getInt("ritual.seconds", 900);
        final double maxd = getConfig().getDouble("ritual.max-move-distance", 8.0);
        final boolean reveal = getConfig().getBoolean("ritual.reveal.enabled", true);
        final int xyAt = getConfig().getInt("ritual.reveal.xy-at-seconds-left", 600);
        final int fullAt = getConfig().getInt("ritual.reveal.full-at-seconds-left", 300);
        final boolean showName = getConfig().getBoolean("ritual.reveal.show-player-name", true);
        final Location tableCenter = rt.start.clone().add(0.5, 0.5, 0.5);
        if (reveal) {
            rt.bar = BossBar.bossBar(c("&6&l" + r.display + " ritual"), 1.0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            for (Player o : Bukkit.getOnlinePlayers()) o.showBossBar(rt.bar);
        }
        rituals.put(p.getUniqueId(), rt);
        tableRituals.put(key, p.getUniqueId());
        msg(p, "&6" + r.display + " &7ritual started! Stay within &e" + (int) maxd
                + " &7blocks of the crafting table for &e" + fmt(secs) + "&7.");
        Bukkit.getScheduler().runTask(this, () -> p.closeInventory());

        rt.task = new BukkitRunnable() {
            int left = secs;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead()) {
                    cancelRitual(p.getUniqueId());
                    return;
                }
                if (rt.start.getBlock().getType() != Material.CRAFTING_TABLE) {
                    msg(p, "&cThe crafting table is gone, the ritual was cancelled.");
                    cancelRitual(p.getUniqueId());
                    return;
                }
                Location l = p.getLocation();
                if (l.getWorld() != tableCenter.getWorld() || l.distance(tableCenter) > maxd) {
                    msg(p, "&cYou walked too far from the crafting table, the ritual was cancelled.");
                    cancelRitual(p.getUniqueId());
                    return;
                }
                String t = fmt(left);
                rt.scene.update(t, secs <= 0 ? 0f : (float) left / secs);
                if (rt.bar != null) updateRitualBar(p, rt, left, secs, xyAt, fullAt, showName);
                if (left <= 0) {
                    finishRitual(p, rt);
                    return;
                }
                p.sendActionBar(c("&6Ritual: &e" + t));
                left--;
            }
        }.runTaskTimer(this, 0L, 20L);
    }

    private void finishRitual(Player p, Ritual rt) {
        Relic r = rt.relic;
        if (r == Relic.ASHEN_CROWN && crownExists()) {
            msg(p, "&cSomeone just created the Ashen Crown. Your ingredients were returned.");
            endRitual(p.getUniqueId(), REFUND_OWNER, false);
            return;
        }
        endRitual(p.getUniqueId(), NO_REFUND, false);
        giveItem(p, createItem(r));
        if (getConfig().getBoolean("ritual.broadcast-craft", true)) {
            Bukkit.broadcast(c("&6" + p.getName() + " &7forged the &e" + r.display + " &7through a ritual!"));
        } else {
            msg(p, "&a" + r.display + " has been forged!");
        }
    }

    private void printRecipe(CommandSender s, Relic r) {
        LinkedHashMap<Material, Integer> rec = recipe(r);
        List<Material> mats = new ArrayList<>(rec.keySet());
        int[] pat = patternFor(mats.size());
        msg(s, "&6" + r.display + " &7ritual recipe (crafting table):");
        if (pat == null) {
            s.sendMessage(c(" &cThis recipe is misconfigured."));
            return;
        }
        String[] cell = new String[9];
        for (int i = 0; i < 9; i++) cell[i] = "&8[ ]";
        for (int k = 0; k < pat.length; k++) cell[pat[k]] = "&e[" + (k + 1) + "]";
        for (int row = 0; row < 3; row++) {
            s.sendMessage(c("   " + cell[row * 3] + " " + cell[row * 3 + 1] + " " + cell[row * 3 + 2]));
        }
        for (int k = 0; k < mats.size(); k++) {
            s.sendMessage(c(" &e" + (k + 1) + " &8= &f" + rec.get(mats.get(k)) + "x &7" + prettyName(mats.get(k))));
        }
        s.sendMessage(c("&7Put the ingredients in the grid as shown (at least 1 of each, whole stacks are fine)."));
        s.sendMessage(c("&7Whatever does not fit can stay in your inventory. Then click the result."));
        s.sendMessage(c("&7Ritual time: &e" + fmt(getConfig().getInt("ritual.seconds", 900))));
    }

    // ---------------------------------------------------------------- commands

    private List<String> ids() {
        List<String> l = new ArrayList<>();
        for (Relic r : Relic.values()) l.add(r.id);
        return l;
    }

    private List<String> filter(List<String> in, String start) {
        List<String> out = new ArrayList<>();
        for (String s : in) if (s.toLowerCase().startsWith(start.toLowerCase())) out.add(s);
        return out;
    }

    private void help(CommandSender s) {
        msg(s, "&6Ashen Relics &7commands:");
        s.sendMessage(c("&e/relic list &7- list all relics"));
        s.sendMessage(c("&e/relic recipe <relic> &7- crafting table pattern and ingredients"));
        s.sendMessage(c("&e/relic crown &7- who holds the Crown"));
        s.sendMessage(c("&e/relic pack &7- (re)load the relic texture pack"));
        s.sendMessage(c("&7Relics are crafted at a crafting table, there is no craft command."));
        if (s.hasPermission("ashenrelics.admin")) {
            s.sendMessage(c("&c/relic give <player> <relic>"));
            s.sendMessage(c("&c/relic cancel <player>  /relic reload  /relic resetcrown  /relic info"));
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) {
            help(s);
            return true;
        }
        String sub = a[0].toLowerCase();
        switch (sub) {
            case "list" -> {
                msg(s, "&6Relics:");
                for (Relic r : Relic.values()) {
                    s.sendMessage(c(" &e" + r.id + " &8- &7" + r.lore[0]));
                }
            }
            case "recipe" -> {
                if (a.length < 2 || Relic.byId(a[1]) == null) {
                    msg(s, "&cUse: /relic recipe <relic>");
                    return true;
                }
                printRecipe(s, Relic.byId(a[1]));
            }
            case "craft" -> {
                msg(s, "&7Relics are crafted at a crafting table now. See &e/relic recipe <relic>&7.");
            }
            case "cancel" -> {
                if (!s.hasPermission("ashenrelics.admin")) {
                    msg(s, "&cYou do not have permission.");
                    return true;
                }
                if (a.length < 2) {
                    msg(s, "&cUse: /relic cancel <player>");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(a[1]);
                if (t == null || !rituals.containsKey(t.getUniqueId())) {
                    msg(s, "&7That player has no ritual in progress.");
                    return true;
                }
                cancelRitual(t.getUniqueId());
                msg(s, "&aRitual cancelled.");
            }
            case "pack" -> {
                if (!(s instanceof Player)) {
                    msg(s, "&cOnly players can use this.");
                    return true;
                }
                if (packUrl().isEmpty()) {
                    msg(s, "&cNo resource pack url is set in config.yml (resource-pack.url).");
                    return true;
                }
                sendPack((Player) s);
                msg(s, "&7Sending the Ashen relic texture pack...");
            }
            case "info" -> {
                if (!s.hasPermission("ashenrelics.admin")) {
                    msg(s, "&cYou do not have permission.");
                    return true;
                }
                msg(s, "&6Texture pack info:");
                s.sendMessage(c(" &7item-models: &e" + getConfig().getBoolean("resource-pack.item-models", false)));
                s.sendMessage(c(" &7send-on-join: &e" + getConfig().getBoolean("resource-pack.send-on-join", false)));
                s.sendMessage(c(" &7pack url set: &e" + !packUrl().isEmpty()));
                if (s instanceof Player) {
                    ItemStack held = ((Player) s).getInventory().getItemInMainHand();
                    Relic hr = getRelic(held);
                    String model = "none";
                    if (held != null && held.hasItemMeta()) {
                        NamespacedKey k = held.getItemMeta().getItemModel();
                        if (k != null) model = k.toString();
                    }
                    s.sendMessage(c(" &7held item: &e" + (hr == null ? "not a relic" : hr.display) + " &7| item model: &e" + model));
                }
            }
            case "crown" -> {
                if (crownHolder == null) {
                    msg(s, "&7Nobody online holds the Crown right now.");
                } else {
                    Player h = Bukkit.getPlayer(crownHolder);
                    msg(s, "&6Ashen Crown: &e" + (h == null ? "offline player" : h.getName()));
                }
            }
            case "give" -> {
                if (!s.hasPermission("ashenrelics.admin")) {
                    msg(s, "&cYou do not have permission.");
                    return true;
                }
                if (a.length < 3) {
                    msg(s, "&cUse: /relic give <player> <relic>");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(a[1]);
                Relic r = Relic.byId(a[2]);
                if (t == null || r == null) {
                    msg(s, "&cPlayer or relic not found.");
                    return true;
                }
                giveItem(t, createItem(r));
                msg(s, "&a" + r.display + " &7given to " + t.getName());
            }
            case "reload" -> {
                if (!s.hasPermission("ashenrelics.admin")) {
                    msg(s, "&cYou do not have permission.");
                    return true;
                }
                reloadConfig();
                msg(s, "&aConfig reloaded.");
            }
            case "resetcrown" -> {
                if (!s.hasPermission("ashenrelics.admin")) {
                    msg(s, "&cYou do not have permission.");
                    return true;
                }
                data.set("crown-id", null);
                saveData();
                crownHolder = null;
                msg(s, "&aCrown reset. Old crown items will be removed and a new one can be forged by ritual.");
            }
            default -> help(s);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        boolean admin = s.hasPermission("ashenrelics.admin");
        if (a.length == 1) {
            List<String> base = new ArrayList<>(List.of("list", "recipe", "crown", "pack"));
            if (admin) base.addAll(List.of("give", "cancel", "reload", "resetcrown", "info"));
            return filter(base, a[0]);
        }
        if (a.length == 2) {
            String sub = a[0].toLowerCase();
            if (sub.equals("recipe")) return filter(ids(), a[1]);
            if ((sub.equals("give") || sub.equals("cancel")) && admin) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
                return filter(names, a[1]);
            }
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("give") && admin) return filter(ids(), a[2]);
        return new ArrayList<>();
    }
}
