package cn.mits.loginhall;

import com.google.common.net.HostAndPort;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import net.lenni0451.lambdaevents.EventHandler;
import net.raphimc.netminecraft.constants.IntendedState;
import net.raphimc.viaproxy.ViaProxy;
import net.raphimc.viaproxy.plugins.ViaProxyPlugin;
import net.raphimc.viaproxy.plugins.events.ConnectEvent;
import net.raphimc.viaproxy.plugins.events.PreConnectEvent;
import net.raphimc.viaproxy.proxy.session.ProxyConnection;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class LoginHallPlugin extends ViaProxyPlugin {
    private static final AttributeKey<String> CONNECTION_ROUTE =
            AttributeKey.valueOf("login-hall-connection-route");
    private static final ConcurrentHashMap<InetAddress, PendingTransferRoute> PENDING_TRANSFER_ROUTES =
            new ConcurrentHashMap<>();

    private record PendingTransferRoute(String route, long expiresAtNanos) {}

    static void markTransferRoute(Channel channel, String route) {
        InetAddress address = remoteAddress(channel);
        if (address == null) {
            System.err.println("[Login-Hall] Cannot record transfer route: client remote IP is unavailable");
            return;
        }
        PENDING_TRANSFER_ROUTES.put(address, new PendingTransferRoute(
                route, System.nanoTime() + TimeUnit.SECONDS.toNanos(30)));
        System.out.println("[Login-Hall] Transfer route armed: " + route + " for " + address);
    }

    private static String consumeTransferRoute(Channel channel) {
        InetAddress address = remoteAddress(channel);
        if (address == null) return null;
        PendingTransferRoute pending = PENDING_TRANSFER_ROUTES.remove(address);
        if (pending == null || System.nanoTime() > pending.expiresAtNanos()) return null;
        return pending.route();
    }

    private static InetAddress remoteAddress(Channel channel) {
        SocketAddress remote = channel.remoteAddress();
        return remote instanceof InetSocketAddress inet ? inet.getAddress() : null;
    }

    private volatile LobbyServer lobby;

    @Override
    public void onEnable() {
        try {
            this.lobby = LobbyServer.start(Path.of(getDataFolder().getPath()));
        } catch (IOException error) {
            throw new IllegalStateException("[Login-Hall] Could not start the embedded lobby. "
                    + "Check plugins/Login-Hall/lobby.properties and the world directory.", error);
        }
        ViaProxy.EVENT_MANAGER.register(new Listener());
        System.out.println("[Login-Hall] Enabled. Lobby entry port: " + this.lobby.lobbyEntryPort()
                + ", game entry port: " + this.lobby.gameEntryPort());
    }

    @Override
    public void onDisable() {
        LobbyServer current = this.lobby;
        this.lobby = null;
        if (current != null) current.close();
    }

    private final class Listener {
        @EventHandler
        public void onPreConnect(PreConnectEvent event) {
            LobbyServer current = lobby;
            if (current == null) return;

            HostAndPort handshake = event.getClientHandshakeAddress();
            if (event.getIntendedState() == IntendedState.TRANSFER) {
                if (current.samePortMode()) {
                    // The route is recorded when the command is issued, then consumed
                    // on this player's Transfer-intent reconnect. Do not infer intent
                    // by comparing InetSocketAddress instances: resolved/unresolved
                    // addresses and aliases can compare differently.
                    String route = consumeTransferRoute(event.getClientChannel());
                    if (route == null) {
                        route = current.address().equals(event.getServerAddress()) ? "lobby" : "game";
                        System.err.println("[Login-Hall] Transfer route marker missing; falling back to address comparison");
                    }
                    event.getClientChannel().attr(CONNECTION_ROUTE).set(route);
                    if ("lobby".equals(route)) event.setServerVersion(ProtocolVersion.v1_21_11);
                    System.out.println("[Login-Hall] Transfer reconnect: route=" + route
                            + ", target=" + event.getServerAddress()
                            + ", client=" + event.getClientChannel().remoteAddress());
                } else if (current.isLobbyEntry(handshake)) {
                    event.setServerAddress(current.address());
                    event.setServerVersion(ProtocolVersion.v1_21_11);
                    event.getClientChannel().attr(CONNECTION_ROUTE).set("lobby");
                } else if (current.isGameEntry(handshake)) {
                    event.getClientChannel().attr(CONNECTION_ROUTE).set("game");
                }
                return;
            }

            if (!current.isLobbyEntry(handshake)) return;
            event.setServerAddress(current.address());
            event.setServerVersion(ProtocolVersion.v1_21_11);
            event.getClientChannel().attr(CONNECTION_ROUTE).set("lobby");
        }

        @EventHandler
        public void onConnect(ConnectEvent event) {
            LobbyServer current = lobby;
            if (current == null) return;

            ProxyConnection connection = event.getProxyConnection();
            String route = connection.getC2P().attr(CONNECTION_ROUTE).getAndSet(null);
            if (route == null) {
                HostAndPort handshake = connection.getClientHandshakeAddress();
                if (current.isLobbyEntry(handshake)) route = "lobby";
                else if (current.isGameEntry(handshake)) route = "game";
            }
            if (route == null) return;

            System.out.println("[Login-Hall] Connected route=" + route
                    + ", backend=" + connection.getServerAddress()
                    + ", client=" + connection.getC2P().remoteAddress());
            connection.getPacketHandlers().add(
                    new LobbyCommandPacketHandler(current, connection, "game".equals(route)));
        }
    }
}
