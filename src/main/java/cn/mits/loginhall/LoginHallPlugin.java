package cn.mits.loginhall;

import com.google.common.net.HostAndPort;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import io.netty.util.AttributeKey;
import net.lenni0451.lambdaevents.EventHandler;
import net.raphimc.netminecraft.constants.IntendedState;
import net.raphimc.viaproxy.ViaProxy;
import net.raphimc.viaproxy.plugins.ViaProxyPlugin;
import net.raphimc.viaproxy.plugins.events.ConnectEvent;
import net.raphimc.viaproxy.plugins.events.PreConnectEvent;
import net.raphimc.viaproxy.proxy.session.ProxyConnection;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;

public final class LoginHallPlugin extends ViaProxyPlugin {
    private static final AttributeKey<String> CONNECTION_ROUTE =
            AttributeKey.valueOf("login-hall-connection-route");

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
                    // ViaProxy has already consumed the per-client temporary redirect:
                    // the lobby's embedded address means /ng exit, any other target
                    // means /ng start. The public handshake address stays unchanged.
                    boolean lobbyTarget = current.address().equals(event.getServerAddress());
                    event.getClientChannel().attr(CONNECTION_ROUTE).set(lobbyTarget ? "lobby" : "game");
                    if (lobbyTarget) event.setServerVersion(ProtocolVersion.v1_21_11);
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

            connection.getPacketHandlers().add(
                    new LobbyCommandPacketHandler(current, connection, "game".equals(route)));
        }
    }
}
