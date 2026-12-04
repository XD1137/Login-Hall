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
spawn.use-world-spawn=true
spawn.x=0.5
spawn.y=65
spawn.z=0.5
spawn.yaw=0
spawn.pitch=0
```

By default, the lobby uses the world spawn saved in `level.dat`. Startup fails with a clear error if the world-spawn tags are missing or the selected position does not have a solid floor and two blocks of headroom; it never silently falls back to the NBT default `(0, 0, 0)`. To use manually configured coordinates, set `spawn.use-world-spawn=false` and set `spawn.x/y/z` to a safe location.

## Player flow

- Players connecting to the NekoProxy lobby entry (default TCP port `25565`) are routed to the embedded Minestom world.
- Players connecting to the game entry (default TCP port `25566`) are routed to the normal NekoProxy backend.
- In the lobby, a player can enter `/ng start` to transfer only their own connection to the game entry.
- Minecraft clients supporting the transfer packet (1.20.5+) switch automatically. Older clients receive a reconnect address.

The two public TCP ports must both be forwarded to the same NekoProxy instance. The Minestom listener is bound to loopback by default and should not be exposed publicly.

## License

MIT
