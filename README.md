# Login-Hall

**Login-Hall** is an embedded login-lobby plugin for ViaProxy / NekoProxy. It runs a Minestom server inside the ViaProxy JVM and loads a normal Minecraft Java 1.21.11 Anvil world. No separate Paper, Spigot, or standalone Minecraft server is required.

## Requirements

- ViaProxy 3.4.14 (the version bundled by the current NekoProxy project)
- Java 25 or newer
- Minecraft Java 1.21.11 world save

## Build

```bash
gradle build
```

The plugin JAR is generated at:

```
build/libs/login-hall-plugin.jar
```

Copy that JAR into the NekoProxy runtime `plugins/` directory. ViaProxy loads the plugin from that directory on startup.

## World and configuration

On first startup, Login-Hall creates:

```
plugins/
└── Login-Hall/
    ├── lobby.properties
    ├── spawn.properties
    └── world/
        ├── level.dat
        └── region/
```

Place your Minecraft Java 1.21.11 world save contents in `plugins/Login-Hall/world/`. The folder must contain `level.dat` and `region/`.

The plugin generates `plugins/Login-Hall/lobby.properties` on first start:

```properties
world.path=plugins/Login-Hall/world
bind.host=127.0.0.1
bind.port=25569
entry.lobby-port=25565
entry.game-port=25566
```

Player spawn is configured separately in `plugins/Login-Hall/spawn.properties`:

```properties
# world = use the spawn saved in level.dat
# custom = use the coordinates configured below
spawn.mode=world

# Used only when spawn.mode=custom
spawn.x=0.5
spawn.y=65
spawn.z=0.5
spawn.yaw=0
spawn.pitch=0
```

Set `spawn.mode=custom` to choose exactly where players appear. Coordinates are the player's feet position; yaw and pitch control the direction they face. The configured coordinates are used as-is; Login-Hall does not inspect the floor or the space around the spawn. Make sure the selected position is suitable for players. Missing world-spawn metadata still causes startup to fail instead of silently placing players at `(0, 0, 0)`.

## Player flow

- Players connecting to the NekoProxy lobby entry (default TCP port `25565`) are routed to the embedded Minestom world.
- Players connecting to the game entry (default TCP port `25566`) are routed to the normal NekoProxy backend.
- In the lobby, a player can enter `/ng start` to transfer only their own connection to the game entry. Other `/ng` subcommands are consumed by Login-Hall and are not forwarded to the embedded server.
- Minecraft clients supporting the transfer packet (1.20.5+) switch automatically. Older clients receive a reconnect address.

The two public TCP ports must both be forwarded to the same NekoProxy instance. The Minestom listener is bound to loopback by default and should not be exposed publicly.

## License

MIT


## Lobby game mode and protection

Players joining the lobby are placed in Adventure mode by default. Adventure mode prevents normal block breaking and placement. To grant Creative mode to trusted staff, add their Minecraft UUIDs to `creative.players` in `plugins/Login-Hall/lobby.properties`, separated by commas:

```properties
creative.players=00000000-0000-0000-0000-000000000000,11111111-1111-1111-1111-111111111111
```

Only UUIDs listed there receive Creative mode; all other players remain in Adventure mode. Invalid UUID entries prevent startup so a typo cannot silently change the access list.
