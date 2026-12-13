package cn.mits.loginhall;

import com.google.common.net.HostAndPort;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import net.raphimc.netminecraft.constants.ConnectionState;
import net.raphimc.netminecraft.constants.MCPackets;
import net.raphimc.netminecraft.constants.PacketDirection;
import net.raphimc.netminecraft.packet.Packet;
import net.raphimc.netminecraft.packet.PacketTypes;
import net.raphimc.netminecraft.packet.UnknownPacket;
import net.raphimc.netminecraft.packet.impl.play.S2CPlayTransferPacket;
import net.raphimc.viaproxy.proxy.packethandler.PacketHandler;
import net.raphimc.viaproxy.proxy.session.ProxyConnection;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class LobbyCommandPacketHandler extends PacketHandler {
    private static final int TRANSFER_PACKET_PROTOCOL = 766;
    private static final Set<String> COMMAND_STRING_FIELDS = Set.of("command", "message");
    private static final Set<String> COMMAND_STRING_METHODS =
            Set.of("command", "getCommand", "message", "getMessage");

    private final LobbyServer lobby;

    LobbyCommandPacketHandler(LobbyServer lobby, ProxyConnection connection) {
        super(connection);
        this.lobby = lobby;
    }

    @Override
    public boolean handleC2P(Packet packet, List<ChannelFutureListener> listeners) throws Exception {
        if (this.proxyConnection.getC2pConnectionState() != ConnectionState.PLAY) return true;

        String command = readCommand(packet);
        if (isLobbyConnection()) {
            // Login-Hall owns only the exact /ng start command. Authentication
            // and extension subcommands such as /ng login must continue through
            // the remaining packet handlers (including NekoGate).
            if (!isStartCommand(command)) return true;
            transferTo(this.lobby.gameEntryPort(), "game");
            return false;
        }

        // Only reserve /ng exit on the game entry. Other /ng commands are
        // still handled by the actual game backend.
        if (isGameConnection() && isExitCommand(command)) {
            transferTo(this.lobby.lobbyEntryPort(), "lobby");
            return false;
        }
        return true;
    }

    private boolean isLobbyConnection() {
        return this.lobby.isLobbyEntry(this.proxyConnection.getClientHandshakeAddress());
    }

    private boolean isGameConnection() {
        return this.lobby.isGameEntry(this.proxyConnection.getClientHandshakeAddress());
    }

    private String readCommand(Packet packet) {
        if (packet instanceof UnknownPacket unknown) {
            MCPackets type = MCPackets.getPacket(
                    ConnectionState.PLAY,
                    PacketDirection.SERVERBOUND,
                    this.proxyConnection.getClientVersion().getVersion(),
                    unknown.packetId);
            if (type != MCPackets.C2S_CHAT_COMMAND
                    && type != MCPackets.C2S_CHAT_COMMAND_SIGNED
                    && type != MCPackets.C2S_CHAT) return null;

            if (unknown.data == null || unknown.data.length == 0) return null;
            ByteBuf buffer = Unpooled.wrappedBuffer(unknown.data);
            try {
                return PacketTypes.readString(buffer, 32767);
            } catch (RuntimeException ignored) {
                return null;
            } finally {
                buffer.release();
            }
        }

        String simpleName = packet.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (!simpleName.contains("chatcommand") && !simpleName.contains("chatmessage")) return null;
        return readStringField(packet);
    }

    static String readStringField(Object packet) {
        for (Class<?> type = packet.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getType() != String.class || !COMMAND_STRING_FIELDS.contains(field.getName())) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(packet);
                    if (value instanceof String string) return string;
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                if (method.getParameterCount() != 0 || method.getReturnType() != String.class
                        || !COMMAND_STRING_METHODS.contains(method.getName())) continue;
                try {
                    if (!method.trySetAccessible()) continue;
                    Object value = method.invoke(packet);
                    if (value instanceof String string) return string;
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                }
            }
        }
        return null;
    }

    private static String[] commandParts(String value) {
        if (value == null) return new String[0];
        String normalized = value.trim();
        if (normalized.startsWith("/")) normalized = normalized.substring(1);
        return normalized.split("\\s+");
    }

    private static boolean isStartCommand(String value) {
        String[] parts = commandParts(value);
        return parts.length == 2
                && parts[0].equalsIgnoreCase("ng")
                && parts[1].equalsIgnoreCase("start");
    }

    private static boolean isExitCommand(String value) {
        String[] parts = commandParts(value);
        return parts.length == 2
                && parts[0].equalsIgnoreCase("ng")
                && parts[1].equalsIgnoreCase("exit");
    }

    /**
     * Build a transfer destination from the address supplied by the client's
     * login handshake. Vanilla Java clients resolve _minecraft._tcp SRV records
     * before joining, so this host is the resolved SRV target when an SRV record
     * was used. Keep that host; only the Login-Hall entry port changes.
     *
     * The original hostname typed by the player is not reliably available in
     * older handshake formats, so do not guess it or substitute a server domain.
     */
    static HostAndPort transferAddress(HostAndPort handshake, int targetPort) {
        return transferAddress(handshake, targetPort, false, false);
    }

    /**
     * A trailing DNS root dot is a valid absolute-hostname spelling and is
     * preserved in the Minecraft handshake. In same-port mode it marks the
     * game route without requiring another public TCP port.
     */
    static HostAndPort transferAddress(HostAndPort handshake, int targetPort,
                                       boolean samePortMode, boolean gameDestination) {
        return transferAddress(handshake, targetPort, samePortMode, gameDestination, null);
    }

    /**
     * Use the explicitly configured public endpoint when present. This is
     * important for players who entered the lobby through a LAN world: their
     * login handshake address may be a private/LAN address that cannot be
     * reached again after a transfer.
     *
     * The configured address supplies the public host (and, in same-port mode,
     * its public port). In two-port mode the destination entry port still
     * selects lobby versus game.
     */
    static HostAndPort transferAddress(HostAndPort handshake, int targetPort,
                                       boolean samePortMode, boolean gameDestination,
                                       HostAndPort publicAddress) {
        HostAndPort source = publicAddress != null ? publicAddress : handshake;
        if (source == null || source.getHost().isBlank()) return null;
        String host = source.getHost();
        if (samePortMode) {
            host = gameDestination ? markGameRouteHost(host) : removeGameRouteMarker(host);
            if (host == null || host.isBlank()) return null;
        }
        int port = samePortMode && publicAddress != null ? publicAddress.getPort() : targetPort;
        try {
            return HostAndPort.fromParts(host, port);
        } catch (IllegalArgumentException invalidAddress) {
            return null;
        }
    }

    static String markGameRouteHost(String host) {
        if (host == null || host.isBlank() || host.endsWith(".")
                || host.indexOf(':') >= 0 || host.matches("[0-9.]+")) {
            return null;
        }
        return host + ".";
    }

    static boolean isGameRouteHost(String host) {
        return host != null && host.length() > 1 && host.endsWith(".");
    }

    static String removeGameRouteMarker(String host) {
        if (host == null) return null;
        return isGameRouteHost(host) ? host.substring(0, host.length() - 1) : host;
    }

    private void transferTo(int targetPort, String destination) {
        HostAndPort target = transferAddress(
                this.proxyConnection.getClientHandshakeAddress(),
                targetPort,
                this.lobby.samePortMode(),
                "game".equals(destination),
                this.lobby.publicTransferAddress());
        if (target == null) {
            kick("Could not determine the proxy address. Please reconnect manually.");
            return;
        }

        if (this.proxyConnection.getClientVersion().getVersion() >= TRANSFER_PACKET_PROTOCOL) {
            this.proxyConnection.getC2P().writeAndFlush(
                    new S2CPlayTransferPacket(target.getHost(), target.getPort()));
            return;
        }

        kick("Please reconnect to " + target.toString()
                + "\nYour Minecraft version does not support automatic transfer to the " + destination + ".");
    }

    private void kick(String message) {
        try {
            this.proxyConnection.kickClient(message);
        } catch (Throwable ignored) {
            // ViaProxy closes the client channel as part of kickClient.
        }
    }
}
