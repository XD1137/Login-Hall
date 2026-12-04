package cn.mits.loginhall;

import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

final class LobbyServer implements AutoCloseable {
    private static final int DEFAULT_BIND_PORT = 25569;
    private static final int DEFAULT_LOBBY_ENTRY_PORT = 25565;
    private static final int DEFAULT_GAME_ENTRY_PORT = 25566;

    private final int lobbyEntryPort;
    private final int gameEntryPort;
    private final InetSocketAddress address;

    private LobbyServer(int lobbyEntryPort, int gameEntryPort, String bindHost, int bindPort) {
        this.lobbyEntryPort = lobbyEntryPort;
        this.gameEntryPort = gameEntryPort;
        this.address = new InetSocketAddress(bindHost, bindPort);
    }

    static LobbyServer start(Path dataFolder) throws IOException {
        Files.createDirectories(dataFolder);
        Path configPath = dataFolder.resolve("lobby.properties");
        Properties config = loadProperties(configPath, defaults(dataFolder),
                "Login-Hall embedded Minecraft Java 1.21.11 lobby");

        Path spawnConfigPath = dataFolder.resolve("spawn.properties");
        Properties spawnConfig = loadProperties(spawnConfigPath, spawnDefaults(),
                "Login-Hall player spawn location. Set spawn.mode=custom to use the coordinates below.");

        Path worldPath = Path.of(config.getProperty("world.path")).toAbsolutePath().normalize();
        if (!Files.isRegularFile(worldPath.resolve("level.dat")) || !Files.isDirectory(worldPath.resolve("region"))) {
            throw new IOException("Invalid or missing Java Anvil world at " + worldPath
                    + "; expected level.dat and region/");
        }

        String bindHost = config.getProperty("bind.host", "127.0.0.1").trim();
        int bindPort = parsePort(config, "bind.port", DEFAULT_BIND_PORT);
        int lobbyPort = parsePort(config, "entry.lobby-port", DEFAULT_LOBBY_ENTRY_PORT);
        int gamePort = parsePort(config, "entry.game-port", DEFAULT_GAME_ENTRY_PORT);
        if (lobbyPort == gamePort) throw new IOException("Lobby and game entry ports must be different");

        Pos spawn = readSpawn(worldPath, spawnConfig);
        MinecraftServer server = MinecraftServer.init();
        try {
            InstanceContainer instance = MinecraftServer.getInstanceManager()
                    .createInstanceContainer(new AnvilLoader(worldPath));
            instance.enableAutoChunkLoad(true);
            instance.loadChunk(spawn.blockX() >> 4, spawn.blockZ() >> 4).join();
            validateSpawn(instance, spawn);

            MinecraftServer.getGlobalEventHandler().addListener(AsyncPlayerConfigurationEvent.class, event -> {
                event.setSpawningInstance(instance);
                event.getPlayer().setRespawnPoint(spawn);
            });

            server.start(bindHost, bindPort);
            System.out.println("[Login-Hall] Loaded world " + worldPath + " at "
                    + bindHost + ":" + bindPort + "; spawn=" + spawn);
            return new LobbyServer(lobbyPort, gamePort, bindHost, bindPort);
        } catch (Throwable error) {
            try {
                MinecraftServer.stopCleanly();
            } catch (Throwable stopError) {
                error.addSuppressed(stopError);
            }
            if (error instanceof IOException io) throw io;
            throw new IOException("Failed to initialize the embedded Minestom lobby", error);
        }
    }

    private static Properties defaults(Path dataFolder) {
        Properties config = new Properties();
        config.setProperty("world.path", dataFolder.resolve("world").toString());
        config.setProperty("bind.host", "127.0.0.1");
        config.setProperty("bind.port", Integer.toString(DEFAULT_BIND_PORT));
        config.setProperty("entry.lobby-port", Integer.toString(DEFAULT_LOBBY_ENTRY_PORT));
        config.setProperty("entry.game-port", Integer.toString(DEFAULT_GAME_ENTRY_PORT));
        return config;
    }

    private static Properties spawnDefaults() {
        Properties config = new Properties();
        config.setProperty("spawn.mode", "world");
        config.setProperty("spawn.x", "0.5");
        config.setProperty("spawn.y", "65");
        config.setProperty("spawn.z", "0.5");
        config.setProperty("spawn.yaw", "0");
        config.setProperty("spawn.pitch", "0");
        return config;
    }

    private static Properties loadProperties(Path path, Properties defaults, String comment) throws IOException {
        Properties config = defaults;
        if (Files.exists(path)) {
            try (var input = Files.newInputStream(path)) {
                Properties saved = new Properties();
                saved.load(input);
                saved.forEach((key, value) -> config.setProperty(key.toString(), value.toString()));
            }
        }
        try (var output = Files.newOutputStream(path)) {
            config.store(output, comment);
        }
        return config;
    }

    private static void validateSpawn(InstanceContainer instance, Pos spawn) throws IOException {
        int x = spawn.blockX();
        int y = spawn.blockY();
        int z = spawn.blockZ();

        if (y <= instance.getCachedDimensionType().minY()
                || y + 1 >= instance.getCachedDimensionType().minY()
                + instance.getCachedDimensionType().height()) {
            throw new IOException("Lobby spawn is outside the world build height: " + spawn);
        }

        var floor = instance.getBlock(x, y - 1, z);
        var feet = instance.getBlock(x, y, z);
        var head = instance.getBlock(x, y + 1, z);
        if (!floor.isSolid() || !feet.isAir() || !head.isAir()) {
            throw new IOException("Lobby spawn is not safe at " + spawn
                    + " (expected a solid floor and two air blocks). "
                    + "Choose another world spawn or set spawn.mode=custom "
                    + "and configure spawn.x/y/z in spawn.properties.");
        }
    }

    private static Pos readSpawn(Path worldPath, Properties config) throws IOException {
        String mode = config.getProperty("spawn.mode", "world").trim().toLowerCase(java.util.Locale.ROOT);
        if (mode.equals("world")) {
            try (var input = Files.newInputStream(worldPath.resolve("level.dat"))) {
                CompoundBinaryTag root = BinaryTagIO.reader()
                        .readNamed(input, BinaryTagIO.Compression.GZIP).getValue();
                CompoundBinaryTag data = root.getCompound("Data");
                if (!data.keySet().contains("SpawnX")
                        || !data.keySet().contains("SpawnY")
                        || !data.keySet().contains("SpawnZ")) {
                    throw new IOException("level.dat does not contain a complete world spawn (SpawnX/SpawnY/SpawnZ); "
                            + "refusing to use the NBT default (0, 0, 0). Set spawn.mode=custom "
                            + "and configure spawn.x/y/z in spawn.properties to choose a manual spawn.");
                }
                return new Pos(data.getInt("SpawnX") + 0.5, data.getInt("SpawnY") + 1.0,
                        data.getInt("SpawnZ") + 0.5, 0, 0);
            } catch (RuntimeException error) {
                throw new IOException("Could not read the world spawn from level.dat", error);
            }
        }

        if (!mode.equals("custom")) {
            throw new IOException("Invalid spawn.mode in spawn.properties: " + mode
                    + " (expected 'world' or 'custom')");
        }

        try {
            double x = Double.parseDouble(config.getProperty("spawn.x"));
            double y = Double.parseDouble(config.getProperty("spawn.y"));
            double z = Double.parseDouble(config.getProperty("spawn.z"));
            float yaw = Float.parseFloat(config.getProperty("spawn.yaw"));
            float pitch = Float.parseFloat(config.getProperty("spawn.pitch"));
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                throw new IOException("Manual spawn coordinates and rotation must be finite numbers");
            }
            return new Pos(x, y, z, yaw, pitch);
        } catch (NumberFormatException error) {
            throw new IOException("Invalid manual spawn coordinates in spawn.properties", error);
        }
    }

    private static int parsePort(Properties config, String key, int fallback) throws IOException {
        try {
            int port = Integer.parseInt(config.getProperty(key, Integer.toString(fallback)).trim());
            if (port < 1 || port > 65535) throw new NumberFormatException("out of range");
            return port;
        } catch (NumberFormatException error) {
            throw new IOException("Invalid port value for " + key, error);
        }
    }

    int lobbyEntryPort() {
        return lobbyEntryPort;
    }

    int gameEntryPort() {
        return gameEntryPort;
    }

    InetSocketAddress address() {
        return address;
    }

    @Override
    public void close() {
        try {
            MinecraftServer.stopCleanly();
            System.out.println("[Login-Hall] Embedded lobby stopped.");
        } catch (Throwable error) {
            System.err.println("[Login-Hall] Failed to stop embedded lobby cleanly: " + error);
        }
    }
}
