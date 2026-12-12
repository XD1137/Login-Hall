# Login-Hall

**Login-Hall** is an embedded login-lobby plugin for ViaProxy / NekoProxy. It runs a Minestom server inside the ViaProxy JVM and loads a normal Minecraft Java 1.21.11 Anvil world. No separate Paper, Spigot, or standalone Minecraft server is required.

## Requirements

- ViaProxy 3.5.0 or newer (the minimum supported version)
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
- In the lobby, a player can enter `/ng start` to transfer only their own connection to the game entry.
- While connected through the game entry, a player can enter `/ng exit` to return to the lobby. Only `/ng exit` is intercepted there; other `/ng` commands continue to the game backend.
- Other `/ng` subcommands entered in the lobby are consumed by Login-Hall and are not forwarded to the embedded server.
- Minecraft clients supporting the transfer packet (1.20.5+) switch automatically. Older clients receive a reconnect address.

The two public TCP ports must both be forwarded to the same NekoProxy instance. The Minestom listener is bound to loopback by default and should not be exposed publicly.

### Minecraft SRV records and transfer addresses

Java Edition resolves `_minecraft._tcp.<player-domain>` before a normal join. When an SRV record redirects to another host, the login handshake carries that resolved target host. Login-Hall uses the handshake host unchanged in its Transfer Packet and changes only the port to `entry.game-port`. It does not hardcode a domain, and it cannot reliably reconstruct the original hostname typed by the player from older handshake formats.

Example DNS records (documentation-only example):

```dns
_minecraft._tcp.play.example.org.  300  IN  SRV  0 5 25565 edge.example.net.
edge.example.net.                  300  IN  A    203.0.113.10
```

In this example, players initially connect through `edge.example.net:25565`. After `/ng start`, they connect to `edge.example.net:25566` (the configured game entry port). Both TCP ports must therefore be reachable at the same proxy host. An SRV record only supplies the initial connection target and port; it does not open, forward, or automatically resolve the second transfer port.

Configure NekoProxy with `--game-listen 0.0.0.0:25566` and keep `entry.game-port=25566`. If that port is already occupied by the backend or another service, choose a free port and update both settings plus firewall/NAT forwarding. The NekoProxy `--target` value must point to the actual backend address; it is not the public transfer address.

## License

MIT


## Publish the LobbyExtension API

The stable embedded-lobby SPI is published as `cn.mits:login-hall-api:1.1.0`. Before building first-party lobby extensions, publish it to the local Maven repository:

```sh
gradle publishToMavenLocal
```

Extension projects should resolve this artifact from `mavenLocal()`, compile against it, and keep it out of their runtime JARs.

## Lobby game mode and protection

The default lobby game mode and each player's game mode can be configured independently in `plugins/Login-Hall/lobby.properties`.

```properties
# Default mode for players without an individual setting
# SURVIVAL, CREATIVE, ADVENTURE or SPECTATOR
player.default-gamemode=ADVENTURE

# Per-player mode (use the player's Minecraft UUID)
players.00000000-0000-0000-0000-000000000000.gamemode=CREATIVE
players.11111111-1111-1111-1111-111111111111.gamemode=SURVIVAL
```

Supported modes are `SURVIVAL`, `CREATIVE`, `ADVENTURE` and `SPECTATOR`. A player's `players.<UUID>.gamemode` setting overrides the default. Players without an individual entry use `player.default-gamemode`, which defaults to `ADVENTURE`.

For backward compatibility, UUIDs listed in the older `creative.players` comma-separated setting continue to receive Creative mode. An explicit `players.<UUID>.gamemode` entry takes priority over that legacy list. Invalid UUIDs or game mode names prevent startup and are reported with the offending property key.


## Lobby-only extensions

Login-Hall can load optional Java extensions that run inside the embedded Minestom lobby. This is separate from ViaProxy plugins and NekoGate extensions: these JARs are loaded only by the Login-Hall embedded server and do not affect players routed to the game backend.

Place extension JARs in:

```
plugins/Login-Hall/extensions/
```

Extensions implement `cn.mits.loginhall.api.LobbyExtension` and register their implementation through Java ServiceLoader:

```
META-INF/services/cn.mits.loginhall.api.LobbyExtension
```

The extension classloader shares the Login-Hall API and embedded Minestom classes with the host plugin. Extensions are enabled after the lobby server starts and disabled before it shuts down. Extensions are optional; an empty or missing directory is created automatically.


## Extension API compatibility

The embedded lobby extension SPI is versioned as API `1.1` through `LobbyExtension.API_VERSION` and `LobbyExtension.API_MINOR_VERSION`. Extensions must compile against the matching API snapshot, exclude that snapshot from their JAR, and check the parent-provided runtime API before enabling. Current first-party extensions reject older or incompatible hosts instead of failing later with linkage errors.
