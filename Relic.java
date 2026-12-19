package com.ashen.relics;

import org.bukkit.Material;

public enum Relic {
    EMBER_HEART("ember_heart", "Ember Heart", Material.MAGMA_CREAM, "#FF6A1F", true,
            "Inventory me ho to Fire Resistance milta hai.",
            "Right-click: aas-paas aag ka ring."),
    ASHEN_TOTEM("ashen_totem", "Ashen Totem", Material.ECHO_SHARD, "#B0B0B0", true,
            "Inventory me ho to maut se ek baar bachata hai.",
            "Use hone ke baad raakh ban ke toot jata hai."),
    CINDER_COMPASS("cinder_compass", "Cinder Compass", Material.RECOVERY_COMPASS, "#E8A33D", true,
            "Right-click: sabse paas wale player ki direction.",
            "Jisko track kiya jaye usse pata chal jata hai."),
    PHOENIX_FEATHER("phoenix_feather", "Phoenix Feather", Material.FEATHER, "#FFD34D", true,
            "Badi fall damage se ek baar bachata hai",
            "aur tumhe upar uchhal deta hai."),
    VEIL_OF_ASH("veil_of_ash", "Veil of Ash", Material.GRAY_DYE, "#9AA0A6", true,
            "Sneak + Right-click: kuch der ke liye invisible.",
            "Attack karte hi khatam."),
    SOUL_SHARD("soul_shard", "Soulbound Ash Shard", Material.NETHERITE_SCRAP, "#7A5CFF", true,
            "Maut pe ye aur ek aur relic tumhare saath rehta hai."),
    BLAST_CHARM("blast_charm", "Blast Charm", Material.FIRE_CHARGE, "#FF4D2E", true,
            "Right-click: aas-paas ke dushmano ko dhakka deta hai.",
            "Damage nahi hota."),
    ASHEN_CROWN("ashen_crown", "Ashen Crown", Material.NETHER_STAR, "#FFB400", false,
            "Server me sirf ek hi hota hai.",
            "Jiske paas ho wo sabko glow karta dikhta hai.");

    public final String id;
    public final String display;
    public final Material material;
    public final String hex;
    public final boolean countsLimit;
    public final String[] lore;

    Relic(String id, String display, Material material, String hex, boolean countsLimit, String... lore) {
        this.id = id;
        this.display = display;
        this.material = material;
        this.hex = hex;
        this.countsLimit = countsLimit;
        this.lore = lore;
    }

    public static Relic byId(String s) {
        if (s == null) return null;
        for (Relic r : values()) {
            if (r.id.equalsIgnoreCase(s)) return r;
        }
        return null;
    }
}
