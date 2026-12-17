package dev.warpinvite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class ToggleStore {
    private final Path file;
    private final Set<UUID> blocked = new HashSet<>();

    ToggleStore(Path file) throws IOException {
        this.file = file;
        if (Files.notExists(file)) {
            return;
        }
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            try {
                blocked.add(UUID.fromString(lines.get(i)));
            } catch (IllegalArgumentException ex) {
                throw new IOException("Invalid UUID in " + file.getFileName() + " at line " + (i + 1), ex);
            }
        }
    }

    boolean blocked(UUID player) {
        return blocked.contains(player);
    }

    boolean toggle(UUID player) throws IOException {
        var updated = new HashSet<>(blocked);
        if (!updated.remove(player)) {
            updated.add(player);
        }
        var temp = Files.createTempFile(file.getParent(), "toggles-", ".tmp");
        try {
            Files.write(temp, updated.stream().map(UUID::toString).sorted().toList());
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        blocked.clear();
        blocked.addAll(updated);
        return blocked(player);
    }
}
