package dev.warpinvite;

import java.nio.file.Path;
import java.util.function.Predicate;

import org.bukkit.Material;

final class Configuration {
    record Snapshot(Settings settings, Messages messages) {}

    private final Path directory;
    private final Predicate<Material> isUsableItem;
    private Snapshot current;

    Configuration(Path directory) {
        this(directory, material -> !material.isAir() && material.isItem());
    }

    Configuration(Path directory, Predicate<Material> isUsableItem) {
        this.directory = directory;
        this.isUsableItem = isUsableItem;
    }

    Snapshot current() {
        return current;
    }

    void reload() throws YamlFile.Problem {
        var settings = Settings.load(directory.resolve("config.yml"), isUsableItem);
        var messages = Messages.load(directory.resolve("messages.yml"));
        current = new Snapshot(settings, messages);
    }
}
