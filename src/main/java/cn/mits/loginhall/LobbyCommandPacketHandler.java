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
import net.raphimc.viaproxy.ViaProxy;
import net.raphimc.viaproxy.proxy.session.ProxyConnection;
import net.raphimc.viaproxy.proxy.util.TransferDataHolder;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class LobbyCommandPacketHandler extends PacketHandler {
    private static final int TRANSFER_PACKET_PROTOCOL = 766;
    private static final Set<String> COMMAND_STRING_FIELDS = Set.of("command", "message");
    private static final Set<String> COMMAND_STRING_METHODS =
            Set.of("command", "getCommand", "message", "getMessage");

    private final LobbyServer lobby;
    private final boolean gameRoute;

    LobbyCommandPacketHandler(LobbyServer lobby, ProxyConnection connection, boolean gameRoute) {
        super(connection);
        this.lobby = lobby;
        this.gameRoute = gameRoute;
    }

    @Override
    public boolean handleC2P(Packet packet, List<ChannelFutureListener> listeners) throws Exception {
        if (this.proxyConnection.getC2pConnectionState() != ConnectionState.PLAY) return true;

        var profile = this.proxyConnection.getGameProfile();
        if (profile != null && profile.id() != null) {
            LoginHallPlugin.registerLobbyConnection(profile.id(), this, this.proxyConnection.getC2P());
        }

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
        return !this.gameRoute;
    }

    private boolean isGameConnection() {
        return this.gameRoute;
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
     * A same-port transfer reconnects to the exact same public endpoint. ViaProxy's
     * TransferDataHolder redirects that one reconnect to the selected backend.
     * This works with IP literals and does not rely on DNS hostname decoration.
     */
    static HostAndPort transferAddress(HostAndPort handshake, int targetPort,
                                       boolean samePortMode, boolean gameDestination) {
        return transferAddress(handshake, targetPort, samePortMode, gameDestination, null);
    }

    static HostAndPort transferAddress(HostAndPort handshake, int targetPort,
                                       boolean samePortMode, boolean gameDestination,
                                       HostAndPort publicAddress) {
        HostAndPort source = publicAddress != null ? publicAddress : handshake;
        if (source == null || source.getHost().isBlank()) return null;
        String host = source.getHost();
        // Accept old absolute-hostname markers during upgrades, but never create one.
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        int port = samePortMode && publicAddress != null ? publicAddress.getPort() : targetPort;
        try {
            return HostAndPort.fromParts(host, port);
        } catch (IllegalArgumentException invalidAddress) {
            return null;
        }
    }

    boolean requestGameTransfer() {
        if (this.gameRoute || !this.proxyConnection.getC2P().isActive()) return false;
        this.proxyConnection.getC2P().eventLoop().execute(() -> {
            if (!this.gameRoute && this.proxyConnection.getC2P().isActive()
                    && this.proxyConnection.getC2pConnectionState() == ConnectionState.PLAY) {
                transferTo(this.lobby.gameEntryPort(), "game");
            }
        });
        return true;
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
            if (this.lobby.samePortMode()) {
                InetSocketAddress redirect = "game".equals(destination)
                        ? configuredGameBackendAddress()
                        : this.lobby.address();
                if (redirect == null) {
                    kick("Could not determine the configured game backend. Please reconnect manually.");
                    return;
                }
                // Record the intended logical route before ViaProxy consumes the
                // temporary redirect on the next Transfer-intent handshake.
                LoginHallPlugin.markTransferRoute(
                        this.proxyConnection.getC2P(), "game".equals(destination) ? "game" : "lobby");
                TransferDataHolder.addTempRedirect(this.proxyConnection.getC2P(), redirect);
                System.out.println("[Login-Hall] Transfer requested: destination=" + destination
                        + ", publicTarget=" + target + ", backendRedirect=" + redirect
                        + ", client=" + this.proxyConnection.getC2P().remoteAddress());
            }
            this.proxyConnection.getC2P().writeAndFlush(
                    new S2CPlayTransferPacket(target.getHost(), target.getPort()));
            return;
        }

        if (this.lobby.samePortMode()) {
            kick("Your Minecraft version does not support Transfer Packet. Automatic /ng "
                    + destination + " is unavailable in single-port mode. Please connect directly "
                    + "to the game server or ask the administrator to enable a separate game entry port.");
        } else {
            kick("Please reconnect to " + target.toString()
                    + "\nYour Minecraft version does not support automatic transfer to the " + destination + ".");
        }
    }

    private static InetSocketAddress configuredGameBackendAddress() {
        SocketAddress address = ViaProxy.getConfig().getBackend().getAddress();
        return address instanceof InetSocketAddress inet ? inet : null;
    }

    private void kick(String message) {
        try {
            this.proxyConnection.kickClient(message);
        } catch (Throwable ignored) {
            // ViaProxy closes the client channel as part of kickClient.
        }
    }
}
