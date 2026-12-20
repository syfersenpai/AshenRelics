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
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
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
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AshenRelics extends JavaPlugin implements TabExecutor {

    private static final String[] ARROWS = {"⬆", "⬈", "➡", "⬊", "⬇", "⬋", "⬅", "⬉"};
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    public NamespacedKey keyRelic;
    public NamespacedKey keyCrown;
    private File dataFile;
    private YamlConfiguration data;

    private final Map<UUID, EnumMap<Relic, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, Ritual> rituals = new HashMap<>();
    public final Map<UUID, BukkitTask> veiled = new HashMap<>();
    private UUID crownHolder;

    private static class Ritual {
        Relic relic;
        Location start;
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
        for (UUID id : new ArrayList<>(rituals.keySet())) cancelRitual(id);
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

    public void cancelRitual(UUID id) {
        endRitual(id, false);
    }

    private void endRitual(UUID id, boolean completed) {
        Ritual r = rituals.remove(id);
        if (r == null) return;
        if (r.task != null) r.task.cancel();
        if (r.bar != null) {
            for (Player o : Bukkit.getOnlinePlayers()) o.hideBossBar(r.bar);
            if (!completed) {
                Bukkit.broadcast(c("&7The &6" + r.relic.display + " &7ritual was cancelled."));
            }
        }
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

    private void startRitual(Player p, Relic r) {
        if (!enabled(r)) {
            msg(p, "&cThis relic is currently disabled.");
            return;
        }
        if (rituals.containsKey(p.getUniqueId())) {
            msg(p, "&cA ritual is already in progress. &7(/relic cancel)");
            return;
        }
        if (r == Relic.ASHEN_CROWN && crownExists()) {
            msg(p, "&cAn Ashen Crown already exists on the server, a second one cannot be made.");
            return;
        }
        LinkedHashMap<Material, Integer> rec = recipe(r);
        if (rec.isEmpty() || !hasAll(p, rec)) {
            msg(p, "&cYou are missing ingredients. &7/relic recipe " + r.id);
            return;
        }
        final int secs = getConfig().getInt("ritual.seconds", 30);
        final double maxd = getConfig().getDouble("ritual.max-move-distance", 3.0);
        final Ritual rt = new Ritual();
        rt.relic = r;
        rt.start = p.getLocation().clone();
        final boolean reveal = getConfig().getBoolean("ritual.reveal.enabled", true);
        final int xyAt = getConfig().getInt("ritual.reveal.xy-at-seconds-left", 600);
        final int fullAt = getConfig().getInt("ritual.reveal.full-at-seconds-left", 300);
        final boolean showName = getConfig().getBoolean("ritual.reveal.show-player-name", true);
        if (reveal) {
            rt.bar = BossBar.bossBar(c("&6&l" + r.display + " ritual"), 1.0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            for (Player o : Bukkit.getOnlinePlayers()) o.showBossBar(rt.bar);
        }
        msg(p, "&6" + r.display + " &7ritual started! Stand still for &e" + fmt(secs) + "&7.");
        rt.task = new BukkitRunnable() {
            int left = secs;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead()) {
                    cancelRitual(p.getUniqueId());
                    return;
                }
                Location l = p.getLocation();
                if (l.getWorld() != rt.start.getWorld() || l.distance(rt.start) > maxd) {
                    msg(p, "&cYou moved too far, the ritual was cancelled.");
                    cancelRitual(p.getUniqueId());
                    return;
                }
                for (int i = 0; i < 12; i++) {
                    double a = 2 * Math.PI * i / 12.0 + left * 0.4;
                    Location pl = l.clone().add(Math.cos(a) * 1.5, 0.3 + (secs - left) * 0.02 % 1.8, Math.sin(a) * 1.5);
                    l.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, pl, 1, 0, 0, 0, 0);
                }
                if (rt.bar != null) updateRitualBar(p, rt, left, secs, xyAt, fullAt, showName);
                if (left <= 0) {
                    finishRitual(p, rt.relic);
                    return;
                }
                p.sendActionBar(c("&6Ritual: &e" + fmt(left)));
                left--;
            }
        }.runTaskTimer(this, 0L, 20L);
        rituals.put(p.getUniqueId(), rt);
    }

    private void finishRitual(Player p, Relic r) {
        endRitual(p.getUniqueId(), true);
        LinkedHashMap<Material, Integer> rec = recipe(r);
        if (r == Relic.ASHEN_CROWN && crownExists()) {
            msg(p, "&cSomeone just created the Ashen Crown. Ritual failed.");
            return;
        }
        if (!hasAll(p, rec)) {
            msg(p, "&cYou no longer have all the ingredients. Ritual failed.");
            return;
        }
        for (Map.Entry<Material, Integer> e : rec.entrySet()) take(p, e.getKey(), e.getValue());
        giveItem(p, createItem(r));
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.3);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.4f);
        if (getConfig().getBoolean("ritual.broadcast-craft", true)) {
            Bukkit.broadcast(c("&6" + p.getName() + " &7forged the &e" + r.display + " &7through a ritual!"));
        } else {
            msg(p, "&a" + r.display + " has been forged!");
        }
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
        s.sendMessage(c("&e/relic recipe <relic> &7- ritual ingredients"));
        s.sendMessage(c("&e/relic craft <relic> &7- start the ritual"));
        s.sendMessage(c("&e/relic cancel &7- cancel your ritual"));
        s.sendMessage(c("&e/relic crown &7- who holds the Crown"));
        if (s.hasPermission("ashenrelics.admin")) {
            s.sendMessage(c("&c/relic give <player> <relic>"));
            s.sendMessage(c("&c/relic reload  /relic resetcrown"));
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
                Relic r = Relic.byId(a[1]);
                msg(s, "&6" + r.display + " &7ritual ingredients:");
                for (Map.Entry<Material, Integer> e : recipe(r).entrySet()) {
                    s.sendMessage(c(" &e" + e.getValue() + "x &7" + e.getKey().name()));
                }
            }
            case "craft" -> {
                if (!(s instanceof Player)) {
                    msg(s, "&cOnly players can use this.");
                    return true;
                }
                if (a.length < 2 || Relic.byId(a[1]) == null) {
                    msg(s, "&cUse: /relic craft <relic>");
                    return true;
                }
                startRitual((Player) s, Relic.byId(a[1]));
            }
            case "cancel" -> {
                if (s instanceof Player) {
                    Player p = (Player) s;
                    if (rituals.containsKey(p.getUniqueId())) {
                        cancelRitual(p.getUniqueId());
                        msg(p, "&cRitual cancelled.");
                    } else {
                        msg(p, "&7You have no ritual in progress.");
                    }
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
            List<String> base = new ArrayList<>(List.of("list", "recipe", "craft", "cancel", "crown"));
            if (admin) base.addAll(List.of("give", "reload", "resetcrown"));
            return filter(base, a[0]);
        }
        if (a.length == 2) {
            String sub = a[0].toLowerCase();
            if (sub.equals("recipe") || sub.equals("craft")) return filter(ids(), a[1]);
            if (sub.equals("give") && admin) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
                return filter(names, a[1]);
            }
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("give") && admin) return filter(ids(), a[2]);
        return new ArrayList<>();
    }
}
