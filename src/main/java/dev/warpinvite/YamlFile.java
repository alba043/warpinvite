package dev.warpinvite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.bukkit.Material;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

final class YamlFile {
    static final class Problem extends Exception {
        private final String file;
        private final String key;

        Problem(String file, String key, String detail) {
            super(detail);
            this.file = file;
            this.key = key;
        }

        String file() {
            return file;
        }

        String key() {
            return key;
        }
    }

    private final String file;
    private final Map<String, Object> values = new LinkedHashMap<>();
    private final Set<String> knownKeys = new HashSet<>();

    YamlFile(Path path) throws Problem {
        this.file = path.getFileName().toString();
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        var yaml = new Yaml(new SafeConstructor(options));
        try (var reader = Files.newBufferedReader(path)) {
            if (!(yaml.load(reader) instanceof Map<?, ?> root)) {
                throw problem("<yaml>", "Expected a mapping.");
            }
            collect(root, "", 0);
        } catch (MarkedYAMLException ex) {
            var mark = ex.getProblemMark();
            String detail = mark == null ? ex.getProblem()
                    : "Line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1) + ": " + ex.getProblem();
            throw problem("<yaml>", detail);
        } catch (IOException | YAMLException ex) {
            throw problem("<yaml>", ex.getMessage());
        }
    }

    private void collect(Map<?, ?> mapping, String prefix, int depth) throws Problem {
        if (depth >= 50) {
            throw problem(prefix, "Mappings are nested too deeply.");
        }
        for (var entry : mapping.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank() || key.contains(".")) {
                throw problem(prefix.isEmpty() ? "<yaml>" : prefix, "Expected a plain string key without dots.");
            }
            var path = prefix.isEmpty() ? key : prefix + "." + key;
            var value = entry.getValue();
            values.put(path, value);
            if (value instanceof Map<?, ?> nested) {
                collect(nested, path, depth + 1);
            }
        }
    }

    Problem problem(String key, String detail) {
        return new Problem(file, key, detail);
    }

    private Object value(String key) throws Problem {
        knownKeys.add(key);
        for (int end = key.indexOf('.'); end >= 0; end = key.indexOf('.', end + 1)) {
            var parent = key.substring(0, end);
            knownKeys.add(parent);
            if (!(values.get(parent) instanceof Map<?, ?>)) {
                throw problem(parent, "Expected a mapping.");
            }
        }
        if (!values.containsKey(key)) {
            throw problem(key, "Missing key.");
        }
        return values.get(key);
    }

    int integer(String key, int min, int max) throws Problem {
        if (value(key) instanceof Integer number && number >= min && number <= max) {
            return number;
        }
        throw problem(key, "Expected a whole number from " + min + " to " + max + ".");
    }

    double number(String key) throws Problem {
        if (value(key) instanceof Number number) {
            var result = number.doubleValue();
            if (Double.isFinite(result) && result >= 0) {
                return result;
            }
        }
        throw problem(key, "Expected a finite nonnegative number.");
    }

    boolean bool(String key) throws Problem {
        if (value(key) instanceof Boolean result) {
            return result;
        }
        throw problem(key, "Expected true or false.");
    }

    String string(String key) throws Problem {
        if (value(key) instanceof String result) {
            return result;
        }
        throw problem(key, "Expected a string.");
    }

    List<String> strings(String key) throws Problem {
        if (value(key) instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                if (!(list.get(i) instanceof String)) {
                    throw problem(key + "[" + i + "]", "Expected a string.");
                }
            }
            return list.stream().map(String.class::cast).toList();
        }
        throw problem(key, "Expected a list of strings.");
    }

    Material material(String key, Predicate<Material> isUsableItem) throws Problem {
        var value = string(key);
        var material = Material.matchMaterial(value);
        if (material == null || material.isLegacy() || !isUsableItem.test(material)) {
            throw problem(key, "Expected an item material, got " + value + ".");
        }
        return material;
    }

    void rejectUnknownKeys() throws Problem {
        for (var key : values.keySet()) {
            if (!knownKeys.contains(key)) {
                throw problem(key, "Unknown key.");
            }
        }
    }
}
