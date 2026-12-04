package cn.mits.loginhall;

import com.google.common.net.HostAndPort;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import io.netty.channel.Channel;
import net.lenni0451.lambdaevents.EventHandler;
import net.raphimc.viaproxy.ViaProxy;
import net.raphimc.viaproxy.plugins.ViaProxyPlugin;
import net.raphimc.viaproxy.plugins.events.ConnectEvent;
import net.raphimc.viaproxy.plugins.events.PreConnectEvent;
import net.raphimc.viaproxy.proxy.session.ProxyConnection;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;

public final class LoginHallPlugin extends ViaProxyPlugin {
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
            if (handshake == null || handshake.getPort() != current.lobbyEntryPort()) return;

            event.setServerAddress(current.address());
            event.setServerVersion(ProtocolVersion.v1_21_11);
        }

        @EventHandler
        public void onConnect(ConnectEvent event) {
            LobbyServer current = lobby;
            if (current == null) return;

            ProxyConnection connection = event.getProxyConnection();
            HostAndPort handshake = connection.getClientHandshakeAddress();
            if (handshake == null
                    || (handshake.getPort() != current.lobbyEntryPort()
                    && handshake.getPort() != current.gameEntryPort())) return;

            // /ng start is handled on the lobby entry; /ng exit is handled on
            // the game entry. Each handler belongs to one proxy connection.
            connection.getPacketHandlers().add(new LobbyCommandPacketHandler(current, connection));
        }
    }
}
