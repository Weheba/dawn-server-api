---
id: server-mods
title: Turning Off Client Mods
sidebar_label: Turning Off Client Mods
description: Turn off a player's Fabric mods while they are connected, on servers Dawn allows
sidebar_position: 4
---

# Turning Off Client Mods

A server that Dawn allows can turn off a player's Fabric mods for as long as the player stays connected. Dawn turns
them off without a restart and turns them back on when the player leaves. Nothing changes in the player's profile.
This works on Dawn for Fabric 1.21.5 and newer.

:::info
Only servers on Dawn's allowlist can do this. Dawn checks the address the player connected to and ignores this
channel on every other server. Contact Dawn to be added.
:::

This is separate from the `FeatherPlayer` mod methods on the [Mods](./mods.md) page, which manage Dawn's built-in mods.

## Channel

Messages go over the plugin channel `dawn:mods`, without the Dawn server API's own envelope. The `messaging` artifact
has a codec for them, `gg.dawn.serverapi.messaging.DawnModsChannel`.

```java
public final class ForbiddenMods implements Listener, PluginMessageListener {
  private static final List<String> FORBIDDEN = Arrays.asList("freecam", "xaerominimap");
  private final Plugin plugin;

  public ForbiddenMods(Plugin plugin) {
    this.plugin = plugin;
    Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, DawnModsChannel.CHANNEL);
    Bukkit.getMessenger().registerIncomingPluginChannel(plugin, DawnModsChannel.CHANNEL, this);
  }

  @EventHandler
  public void onJoin(PlayerJoinEvent event) {
    Player player = event.getPlayer();
    // Wait for the client to register the channel.
    Bukkit.getScheduler().runTaskLater(plugin, () -> player.sendPluginMessage(plugin, DawnModsChannel.CHANNEL,
        DawnModsChannel.disable(1, FORBIDDEN)), 20L);
  }

  @Override
  public void onPluginMessageReceived(String channel, Player player, byte[] message) {
    DawnModsChannel.Message read = DawnModsChannel.read(message);
    if (read instanceof DawnModsChannel.Result && !((DawnModsChannel.Result) read).stillOn().isEmpty()) {
      player.kickPlayer("Please remove " + String.join(", ", ((DawnModsChannel.Result) read).stillOn()));
    }
  }
}
```

## Messages

| From | Message | What it does |
| --- | --- | --- |
| Server | `DawnModsChannel.query()` | Asks for the client's mod list. The client answers with a `ModList`. |
| Server | `DawnModsChannel.disable(requestId, ids)` | Sets the mods to keep off. A new list replaces the old one, and an empty list turns everything back on. The client answers with a `Result`. |
| Client | `ModList` | Every loaded mod, with its version and whether it is off, off because of this server, or can never be turned off. The client also sends it when it joins an allowed server that registered the channel. |
| Client | `Result` | Every id from the request, either in `off` or in `refused` with a reason. |

`Result.stillOn()` lists the mods that were asked for and are still running. Refusal reasons include:

- `absent`: the player doesn't have the mod.
- `core`: Dawn, Fabric API, renderers and other mods that never turn off.
- `needed`: other running mods need it. Name them too.
- `unavailable`: this client can't turn mods off.
- `failed`: Dawn tried and rolled back.

Dawn may add more reasons, so treat any reason you don't know as a refusal.

The first change can take a few seconds. Allow about 15 seconds for the `Result` before treating it as a refusal.

When a proxy moves the player to another backend, the mods stay off. Every backend that cares should send its own
list, and an empty list turns the mods back on.
