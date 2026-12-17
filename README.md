# WarpInvite

Teleport requests for **Paper, Purpur, and Folia**. The JAR targets **Minecraft 1.21.5 through 26.4** on versions each server project publishes. Players get a send/cancel menu and clickable replies in chat. After someone accepts, only the player being moved sees the five-second countdown.

## Install

Build with a Java 21 JDK, then put `build/libs/WarpInvite-1.0.0.jar` in your server's `plugins/` folder and restart.

```sh
./gradlew build
```

On Windows, run `gradlew.bat build`. Paper 1.21.5–1.21.11 runs on Java 21. Paper 26.1 and later needs Java 25. Paper's 26.4 builds are experimental. [Paper downloads](https://papermc.io/downloads/paper) · [Java requirements](https://docs.papermc.io/paper/getting-started/#requirements)

## Commands

| Command | What it does |
| --- | --- |
| `/tpa <player>` | Ask to go to them. |
| `/tpahere <player>` | Ask them to come to you. |
| `/tpaccept [player]`, `/tpdeny [player]` | Reply to a request. If several are pending, add a name or click the reply in chat. |
| `/tpacancel` | Cancel a request or countdown started by your invite. |
| `/tpatoggle` | Turn incoming requests on or off. Your choice is saved across restarts. |
| `/wi help`, `/wi version` | Show help or the installed version. |
| `/wi reload` | Reload the config and messages. |

Players get `warpinvite.use` by default. Reload requires `warpinvite.admin.reload` (ops by default) or the server console. `/wi` is short for `/warpinvite`.

## Settings

Edit `plugins/WarpInvite/config.yml` for timing, worlds, safety checks, and menu layout. The defaults are 45 seconds to answer, 5 seconds between sends, 5 incoming requests per player, and a 5-second warmup. Edit `messages.yml` for chat, action bars, and menu text. It uses MiniMessage.

For direct sends, same-world requests, and damage cancellation, change these keys and keep the rest of the generated config.

```yaml
gui:
  enabled: false
teleport:
  allow-cross-world: false
  blocked-worlds: [event_arena]
warmup:
  cancel-on-damage: true
```

Run `/wi reload` after editing. A valid reload cancels active requests and countdowns and closes open confirm menus. If there’s an error, the previous settings stay active and the command tells you where to look.

## Replacing old TPA commands

- **Skript:** If TPA is in its own script, disable that script. If it’s part of UnitedSMP’s `core.sk`, remove just the TPA commands and their dedicated `unitedTPA*` helpers and `utpa::` state. Keep shared imports and the sections for homes, warps, and other features.
- **EssentialsX:** Add `tpa`, `tpahere`, `tpaccept`, `tpdeny`, `tpacancel`, and `tpatoggle` to the existing `disabled-commands` list. Keep the other entries. [EssentialsX config](https://github.com/EssentialsX/Essentials/blob/2.x/Essentials/src/main/resources/config.yml)

Restart and try the bare commands. If one still goes to the old plugin, try its namespaced form, such as `/warpinvite:tpa`. If that works, point the bare alias at WarpInvite in the server’s `commands.yml`, for example `tpa: [warpinvite:tpa $1-]` under `aliases`. Check that `/home` and `/sethome` still work.

## Test with two players

1. Alice runs `/tpa Bob`. Check the head, then try closing the menu, clicking Cancel, shift-clicking, dragging, and swapping with a hotbar key. None should send a request. Click Send and have Bob accept in chat. Only Alice should get the countdown. Bob can move to another safe spot during the countdown and Alice should arrive there.
2. Repeat with `/tpahere Bob`. This time Bob moves. Looking around and jumping in place should work. A sidestep should cancel. Try a disconnect, death, world change, and damage with the damage setting on.
3. Deny a request, send another after the cooldown, and try the old Accept button. It should leave the new request alone. Also test expiry, `/tpacancel`, and `/tpatoggle` across a restart. With a third player, check that an unnamed reply lists both requesters.
4. Try an unsafe spot, a blocked world, and a teleport blocked by another plugin. Try a bad config edit during a countdown, then fix it and reload again. The bad edit should leave the countdown running and the successful reload should cancel it.

Test both directions with your combat-tag plugin before using WarpInvite on PvP. WarpInvite doesn’t inherit combat-tag rules from Skript or EssentialsX.

On Folia, repeat the test with the players far enough apart to tick in separate regions. Start with the players in different worlds and test both directions. Then have a player change worlds during a countdown and check that it cancels. Folia doesn’t fire `PlayerTeleportEvent` for most teleports, so protection plugins that rely on that event may behave differently there. [Folia teleport event discussion](https://github.com/PaperMC/Folia/issues/490)
