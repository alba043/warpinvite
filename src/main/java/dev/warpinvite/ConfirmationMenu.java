package dev.warpinvite;

import java.util.UUID;

import com.destroystokyo.paper.profile.PlayerProfile;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

final class ConfirmationMenu implements InventoryHolder {
    final UUID owner;
    final UUID target;
    final Requests.Direction direction;
    final Configuration.Snapshot configuration;
    final int sendSlot;
    final int cancelSlot;
    boolean handled;
    private final Inventory inventory;

    ConfirmationMenu(Player owner, Player target, PlayerProfile targetProfile, Requests.Direction direction,
                     Configuration.Snapshot config) {
        this.owner = owner.getUniqueId();
        this.target = target.getUniqueId();
        this.direction = direction;
        this.configuration = config;
        var menu = config.settings().menu();
        var messages = config.messages();
        sendSlot = menu.sendSlot(direction);
        cancelSlot = menu.cancel();
        var kind = direction == Requests.Direction.TPA ? "tpa" : "tpahere";
        inventory = Bukkit.createInventory(this, menu.rows() * 9, messages.render("gui." + kind + "-title"));
        inventory.setItem(sendSlot, item(menu.sendMaterial(), "gui." + kind + "-send", "gui.send-lore", config, target));
        inventory.setItem(cancelSlot, item(menu.cancelMaterial(), "gui.cancel", "gui.cancel-lore", config, target));
        var head = item(menu.headMaterial(), "gui.head", "gui.head-lore", config, target);
        if (head.getItemMeta() instanceof SkullMeta skull && head.getType() == Material.PLAYER_HEAD) {
            skull.setPlayerProfile(targetProfile);
            head.setItemMeta(skull);
        }
        inventory.setItem(menu.head(), head);
    }

    private ItemStack item(Material material, String title, String lore, Configuration.Snapshot config, Player target) {
        var item = new ItemStack(material);
        var meta = item.getItemMeta();
        var name = Placeholder.unparsed("player", target.getName());
        meta.displayName(config.messages().render(title, name));
        meta.lore(config.messages().lore(lore, name));
        item.setItemMeta(meta);
        return item;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
