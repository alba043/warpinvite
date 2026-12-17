package dev.warpinvite;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import org.bukkit.Material;

record Settings(int expirySeconds, int cooldownSeconds, int incomingLimit, int warmupSeconds,
                double tolerance, boolean cancelOnDamage, boolean crossWorld,
                Set<String> blockedWorlds, boolean safetyChecks, Menu menu) {
    record Menu(boolean enabled, int rows, int tpaSend, int tpahereSend, int head, int cancel,
                Material sendMaterial, Material headMaterial, Material cancelMaterial) {
        int sendSlot(Requests.Direction direction) {
            return direction == Requests.Direction.TPA ? tpaSend : tpahereSend;
        }
    }

    static Settings load(Path file, Predicate<Material> isUsableItem) throws YamlFile.Problem {
        var yaml = new YamlFile(file);
        var expiry = yaml.integer("requests.expiry-seconds", 0, Integer.MAX_VALUE);
        var cooldown = yaml.integer("requests.send-cooldown-seconds", 0, Integer.MAX_VALUE);
        var limit = yaml.integer("requests.incoming-limit", 0, Integer.MAX_VALUE);
        var warmup = yaml.integer("warmup.seconds", 0, Integer.MAX_VALUE);
        var tolerance = yaml.number("warmup.horizontal-tolerance");
        var damage = yaml.bool("warmup.cancel-on-damage");
        var crossWorld = yaml.bool("teleport.allow-cross-world");
        var blockedWorlds = new HashSet<String>();
        var worlds = yaml.strings("teleport.blocked-worlds");
        for (int i = 0; i < worlds.size(); i++) {
            var name = worlds.get(i);
            if (name.isBlank()) {
                throw yaml.problem("teleport.blocked-worlds[" + i + "]", "Expected a world name.");
            }
            blockedWorlds.add(name.toLowerCase(Locale.ROOT));
        }
        var safety = yaml.bool("teleport.safety-checks");
        var enabled = yaml.bool("gui.enabled");
        var rows = yaml.integer("gui.rows", 1, 6);
        var maxSlot = rows * 9 - 1;
        var head = yaml.integer("gui.head-slot", 0, maxSlot);
        var cancel = yaml.integer("gui.cancel-slot", 0, maxSlot);
        if (head == cancel) {
            throw yaml.problem("gui.cancel-slot", "Must differ from gui.head-slot.");
        }
        var tpa = sendSlot(yaml, "gui.tpa-send-slot", maxSlot, head, cancel);
        var here = sendSlot(yaml, "gui.tpahere-send-slot", maxSlot, head, cancel);
        var menu = new Menu(enabled, rows, tpa, here, head, cancel,
                yaml.material("gui.send-material", isUsableItem),
                yaml.material("gui.head-material", isUsableItem),
                yaml.material("gui.cancel-material", isUsableItem));
        yaml.rejectUnknownKeys();
        return new Settings(expiry, cooldown, limit, warmup, tolerance, damage, crossWorld,
                Set.copyOf(blockedWorlds), safety, menu);
    }

    private static int sendSlot(YamlFile yaml, String key, int maxSlot, int head, int cancel)
            throws YamlFile.Problem {
        int slot = yaml.integer(key, 0, maxSlot);
        if (slot == head || slot == cancel) {
            throw yaml.problem(key, "Must differ from gui.head-slot and gui.cancel-slot.");
        }
        return slot;
    }
}

