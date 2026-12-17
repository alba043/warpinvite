# WarpInvite

WarpInvite is a standalone player-to-player teleport request plugin for **Minecraft Paper 1.21.11** and **Java 21**. It uses Paper and Adventure MiniMessage and requires no EssentialsX, Skript, Vault, or database.

Build with a Java 21 JDK and run `./gradlew build` (`gradlew.bat build` on Windows). The expected artifact is `build/libs/WarpInvite-1.0.0.jar`. Install that JAR in the Paper server's `plugins/` directory and start the server.

## Commands and permissions

| Command | Behavior | Permission |
| --- | --- | --- |
| `/tpa <player>` | Ask to teleport to that player. | `warpinvite.use` |
| `/tpahere <player>` | Ask that player to teleport to you. | `warpinvite.use` |
| `/tpaccept [player]` | Accept an incoming request. | `warpinvite.use` |
| `/tpdeny [player]` | Deny an incoming request. | `warpinvite.use` |
| `/tpacancel` | Cancel your pending outgoing request and any countdowns started by your invites. | `warpinvite.use` |
| `/tpatoggle` | Block or unblock incoming requests. Blocking cancels pending incoming requests. | `warpinvite.use` |
| `/warpinvite help`, `/wi help` | Show available commands. | Everyone |
| `/warpinvite version`, `/wi version` | Show the plugin version. | Everyone |
| `/warpinvite reload`, `/wi reload` | Reload both YAML files. | Console or `warpinvite.admin.reload` |

`warpinvite.use` defaults to everyone and applies to receiving as well as sending. `warpinvite.admin.reload` defaults to operators. If more than one visible incoming request matches, a reply without a name lists the requesters. Clickable Accept and Deny buttons apply to the individual request shown in chat.

## Configuration

Edit `plugins/WarpInvite/config.yml` and `plugins/WarpInvite/messages.yml`, then use `/wi reload`. On validation failure, the command reports the file and key, or a line and column for YAML syntax errors. The last working settings remain active. A successful reload cancels pending requests and countdowns and closes open confirmation menus. Reload keeps cooldown history and the UUID preferences stored in `blocked-players.txt`.

The default menu has three rows, with TPA Send in slot 11, TPAHERE Send in slot 10, the player head in slot 13, and Cancel in slot 15. To send directly, cancel on damage, and allow requests within a single world at a time, change these keys in the generated file and retain its other entries.

```yaml
warmup:
  cancel-on-damage: true
teleport:
  allow-cross-world: false
  blocked-worlds: [event_arena]
gui:
  enabled: false
```

By default, requests expire after 45 seconds. Sending has a five-second cooldown and each recipient can have up to five pending requests. The five-second warmup measures total horizontal displacement from the starting point in blocks, with a default tolerance of 0.05. A zero value disables expiry, the send cooldown, the incoming cap, or the warmup for its respective key. A zero movement tolerance cancels for any horizontal displacement. The timers use elapsed time and run on the next available server tick.

The destination is the anchor's position when the warmup ends. Safety checks require standing clearance, dry space, solid footing and room within the world border. The checks can reject an airborne anchor, hazards, or positions touching unloaded adjacent chunks. Changing worlds, dying, or disconnecting during warmup cancels the teleport for either participant. When enabled, damage cancellation applies to the mover.

`messages.yml` documents the available MiniMessage placeholders. For example, `sent: 'Request sent to <yellow><player></yellow>.'` styles the target name while inserting its value as plain text.

## Switching from Skript or EssentialsX

1. On a staging copy, back up the scripts and plugin configuration and stop the server. In Skript, remove or comment out the old TPA section and its dedicated command definitions, helpers, options, and event handlers from `core.sk`. In the UnitedSMP excerpt these use the `utpa::` state and `unitedTPA*` helpers. Keep shared imports and unrelated sections that other features still need. If the TPA implementation already lives in a dedicated script, disable only that script. Leave Skript and its homes, warps, and other features enabled.
2. In EssentialsX, add the overlapping teleport-request commands to the existing `disabled-commands` list in `plugins/Essentials/config.yml`. Leave existing list entries and other Essentials features in place. Some EssentialsX versions still register disabled command labels, so verify how bare commands resolve after starting Paper. [EssentialsX configuration reference](https://github.com/EssentialsX/Essentials/blob/2.x/Essentials/src/main/resources/config.yml)
3. On staging, if a bare command still routes to another plugin, first test the namespaced command such as `/warpinvite:tpa`. If needed, add explicit aliases for the overlapping commands in the server's `commands.yml`, using the example below. Restart and verify both bare and namespaced commands. Check that `/home` and `/sethome` still resolve as before.

Add only the overlapping entries to the existing EssentialsX list.

```yaml
disabled-commands:
  - tpa
  - tpahere
  - tpaccept
  - tpdeny
  - tpacancel
  - tpatoggle
```

Merge these aliases into the existing server configuration only if needed.

```yaml
aliases:
  tpa: [warpinvite:tpa $1-]
  tpahere: [warpinvite:tpahere $1-]
  tpaccept: [warpinvite:tpaccept $1-]
  tpdeny: [warpinvite:tpdeny $1-]
  tpacancel: [warpinvite:tpacancel $1-]
  tpatoggle: [warpinvite:tpatoggle $1-]
```

Combat-tag rules from Skript, EssentialsX, or other plugins are not inherited automatically. Verify both directions with the production combat-tag plugin on a staging server before enabling WarpInvite on PvP.

## Two-player smoke test

Use two players, Alice and Bob, on a private Paper 1.21.11 test server.

1. As Alice, run `/tpa Bob`. Check the target head and buttons. Close the menu, then open it again and click Cancel. Neither should send. Also try a shift-click, drag, and number-key swap. Check that neither items nor requests are affected.
2. Send `/tpa Bob` and let Bob accept from chat. Alice alone should see the countdown. Move Bob to new safe footing during the countdown and confirm Alice arrives there. Repeat with `/tpahere Bob`; Bob should see the countdown and move to Alice.
3. During successive countdowns, have the mover turn and jump in place, then try taking a step sideways. The first attempt should finish and the second should cancel. Try a participant dying, disconnecting, or changing worlds and verify cancellation. Enable damage cancellation and test damage to the mover.
4. Deny a request and save its old Accept button. Send another request after the cooldown. The old button should fail and the new one should work. Let a request expire, test `/tpacancel` before and after acceptance, and verify a toggle persists across a restart. With an optional third player, test two incoming requests and an unnamed reply.
5. Test a blocked world, an unsafe destination, and an external plugin cancelling `PlayerTeleportEvent`. Both players should receive a failure message when the teleport is blocked. Try an invalid YAML value during a warmup to verify the countdown continues under the old settings. Fix it and reload during another countdown to verify cancellation and menu closure.
