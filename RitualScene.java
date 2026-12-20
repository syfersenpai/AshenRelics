package com.ashen.relics;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * The visual part of a ritual: the relic floats above the crafting table, the ingredients
 * orbit around it, a rune circle and a light beam glow, and a floating label shows the timer.
 */
public final class RitualScene {

    private final World world;
    private final Location center;
    private final Color color;
    private final String title;
    private final List<ItemDisplay> orbit = new ArrayList<>();
    private ItemDisplay relicItem;
    private TextDisplay label;
    private BukkitTask task;
    private int tick = 0;
    private float progress = 1f;

    public RitualScene(AshenRelics plugin, Location tableBlock, ItemStack relicStack,
                       List<Material> ingredients, String title, String hex) {
        this.world = tableBlock.getWorld();
        this.center = tableBlock.clone().add(0.5, 1.0, 0.5);
        this.title = title;
        final Color col = Color.fromRGB(Integer.parseInt(hex.substring(1), 16));
        this.color = col;

        relicItem = world.spawn(center.clone().add(0, 1.7, 0), ItemDisplay.class, d -> {
            d.setItemStack(relicStack);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setGlowing(true);
            d.setGlowColorOverride(col);
            d.setInterpolationDuration(2);
            d.setTransformation(new Transformation(new Vector3f(0, 0, 0), new AxisAngle4f(0, 0, 1, 0),
                    new Vector3f(1.2f, 1.2f, 1.2f), new AxisAngle4f(0, 0, 1, 0)));
        });

        for (Material m : ingredients) {
            ItemDisplay d = world.spawn(center.clone().add(0, 1.2, 0), ItemDisplay.class, e -> {
                e.setItemStack(new ItemStack(m));
                e.setPersistent(false);
                e.setBillboard(Display.Billboard.CENTER);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setTransformation(new Transformation(new Vector3f(0, 0, 0), new AxisAngle4f(0, 0, 1, 0),
                        new Vector3f(0.55f, 0.55f, 0.55f), new AxisAngle4f(0, 0, 1, 0)));
            });
            orbit.add(d);
        }

        label = world.spawn(center.clone().add(0, 3.1, 0), TextDisplay.class, t -> {
            t.setPersistent(false);
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setSeeThrough(false);
            t.setBackgroundColor(Color.fromARGB(110, 0, 0, 0));
            t.text(AshenRelics.c("&6&l" + title + "\n&7Ritual"));
        });

        world.playSound(center, Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1.2f, 0.8f);
        task = new BukkitRunnable() {
            @Override
            public void run() {
                step();
            }
        }.runTaskTimer(plugin, 0L, 2L);
    }

    private void step() {
        tick += 2;
        double ang = tick * 0.07;
        int n = orbit.size();
        for (int i = 0; i < n; i++) {
            ItemDisplay d = orbit.get(i);
            if (!d.isValid()) continue;
            double a = ang + i * 2 * Math.PI / Math.max(1, n);
            double y = 1.1 + 0.25 * Math.sin(tick * 0.09 + i);
            d.teleport(center.clone().add(Math.cos(a) * 1.8, y, Math.sin(a) * 1.8));
        }
        if (relicItem.isValid()) {
            float bob = (float) (0.12 * Math.sin(tick * 0.08));
            relicItem.setInterpolationDelay(0);
            relicItem.setInterpolationDuration(2);
            relicItem.setTransformation(new Transformation(new Vector3f(0, bob, 0),
                    new AxisAngle4f((float) (tick * 0.09), 0, 1, 0),
                    new Vector3f(1.2f, 1.2f, 1.2f), new AxisAngle4f(0, 0, 1, 0)));
        }
        if (tick % 4 == 0) {
            Particle.DustOptions dust = new Particle.DustOptions(color, 1.3f);
            for (int i = 0; i < 24; i++) {
                double a = 2 * Math.PI * i / 24 - ang;
                world.spawnParticle(Particle.DUST, center.clone().add(Math.cos(a) * 2.3, 0.08, Math.sin(a) * 2.3),
                        1, 0, 0, 0, 0, dust);
            }
        }
        double h = 0.3 + (1.0 - progress) * 3.5;
        for (double y = 0.3; y <= h; y += 0.45) {
            world.spawnParticle(Particle.END_ROD, center.clone().add(0, y, 0), 1, 0.04, 0, 0.04, 0.0);
        }
        if (tick % 6 == 0) {
            world.spawnParticle(Particle.ENCHANT, center.clone().add(0, 1.6, 0), 8, 1.4, 0.8, 1.4, 0.4);
        }
        if (tick % 80 == 0) world.playSound(center, Sound.BLOCK_BEACON_AMBIENT, 1.0f, 0.7f);
        if (tick % 60 == 0) world.playSound(center, Sound.ENTITY_WARDEN_HEARTBEAT, 0.8f, 1.0f);
    }

    /** Called once per second with the time left and the remaining fraction (1 = just started). */
    public void update(String timeText, float progress) {
        this.progress = progress;
        if (label != null && label.isValid()) {
            label.text(AshenRelics.c("&6&l" + title + "\n&7Ritual &8| &f" + timeText));
        }
    }

    /** Effect when the coordinate reveal moves to the next stage. */
    public void onStage(int stage) {
        world.spawnParticle(Particle.END_ROD, center.clone().add(0, 1.6, 0), 80, 0.7, 0.9, 0.7, 0.12);
        world.playSound(center, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.6f);
        if (stage >= 2) world.strikeLightningEffect(center);
    }

    /** Removes everything. With success = true the finish effect plays first. */
    public void close(boolean success) {
        if (task != null) task.cancel();
        if (success) {
            world.spawnParticle(Particle.TOTEM_OF_UNDYING, center.clone().add(0, 1.6, 0), 120, 0.8, 1.0, 0.8, 0.4);
            world.strikeLightningEffect(center);
            world.playSound(center, Sound.ITEM_TOTEM_USE, 1.2f, 0.8f);
        }
        for (ItemDisplay d : orbit) {
            if (d != null && d.isValid()) d.remove();
        }
        if (relicItem != null && relicItem.isValid()) relicItem.remove();
        if (label != null && label.isValid()) label.remove();
    }
}
