package cn.mits.loginhall;

import com.google.common.net.HostAndPort;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class LobbyCommandPacketHandlerTest {
    private static final class ChatCommandPacket {
        private final String command = "ng start";
        private final String unrelated = "must not be treated as a command";
    }

    private static final class ChatMessagePacket {
        private String getMessage() { return "/ng exit"; }
        private String unrelated() { return "not a chat payload"; }
    }

    private static final class UnrelatedPacket {
        private final String payload = "arbitrary string";
    }

    @Test
    void readsOnlyAllowlistedCommandFields() {
        assertEquals("ng start", LobbyCommandPacketHandler.readStringField(new ChatCommandPacket()));
    }

    @Test
    void readsOnlyAllowlistedChatAccessorMethods() {
        assertEquals("/ng exit", LobbyCommandPacketHandler.readStringField(new ChatMessagePacket()));
    }

    @Test
    void preservesSrvResolvedHostAndUsesConfiguredGameEntryPort() {
        HostAndPort handshake = HostAndPort.fromParts("edge.example.net", 25565);

        HostAndPort transfer = LobbyCommandPacketHandler.transferAddress(handshake, 25566);

        assertEquals("edge.example.net", transfer.getHost());
        assertEquals(25566, transfer.getPort());
    }

    @Test
    void doesNotSubstituteAnyHardcodedServerDomain() {
        HostAndPort handshake = HostAndPort.fromParts("proxy.example.org", 24444);

        HostAndPort transfer = LobbyCommandPacketHandler.transferAddress(handshake, 25567);

        assertEquals("proxy.example.org", transfer.getHost());
        assertEquals(25567, transfer.getPort());
    }

    @Test
    void marksSamePortGameTransferAndRestoresLobbyHost() {
        HostAndPort handshake = HostAndPort.fromParts("edge.example.net", 25565);

        HostAndPort game = LobbyCommandPacketHandler.transferAddress(handshake, 25565, true, true);
        assertEquals("edge.example.net.", game.getHost());
        assertEquals(25565, game.getPort());
        assertTrue(LobbyCommandPacketHandler.isGameRouteHost(game.getHost()));

        HostAndPort lobby = LobbyCommandPacketHandler.transferAddress(game, 25565, true, false);
        assertEquals("edge.example.net", lobby.getHost());
        assertFalse(LobbyCommandPacketHandler.isGameRouteHost(lobby.getHost()));
    }

    @Test
    void rejectsSamePortMarkerForIpLiteralsAndAlreadyAbsoluteHosts() {
        assertNull(LobbyCommandPacketHandler.transferAddress(
                HostAndPort.fromParts("43.227.71.122", 25565), 25565, true, true));
        assertNull(LobbyCommandPacketHandler.transferAddress(
                HostAndPort.fromParts("2001:db8::1", 25565), 25565, true, true));
        assertNull(LobbyCommandPacketHandler.transferAddress(
                HostAndPort.fromParts("edge.example.net.", 25565), 25565, true, true));
    }

    @Test
    void rejectsMissingHandshakeAddress() {
        assertNull(LobbyCommandPacketHandler.transferAddress(null, 25566));
    }

    @Test
    void ignoresUnrelatedStringMembers() {
        assertNull(LobbyCommandPacketHandler.readStringField(new UnrelatedPacket()));
    }
    @Test
    void configuredPublicAddressReplacesLanHandshakeForGameTransfer() {
        HostAndPort lanHandshake = HostAndPort.fromString("192.168.1.20:25565");
        HostAndPort publicAddress = HostAndPort.fromString("proxy.example.net:25565");

        HostAndPort target = LobbyCommandPacketHandler.transferAddress(
                lanHandshake, 25565, true, true, publicAddress);

        assertEquals(HostAndPort.fromString("proxy.example.net.:25565"), target);
    }

    @Test
    void configuredPublicAddressReturnsPlayerToLobbyWithoutRouteMarker() {
        HostAndPort gameHandshake = HostAndPort.fromString("proxy.example.net.:25565");
        HostAndPort publicAddress = HostAndPort.fromString("proxy.example.net:25565");

        HostAndPort target = LobbyCommandPacketHandler.transferAddress(
                gameHandshake, 25565, true, false, publicAddress);

        assertEquals(publicAddress, target);
    }

    @Test
    void configuredPublicHostUsesGamePortInTwoPortMode() {
        HostAndPort lanHandshake = HostAndPort.fromString("192.168.1.20:25565");
        HostAndPort publicAddress = HostAndPort.fromString("proxy.example.net:25565");

        HostAndPort target = LobbyCommandPacketHandler.transferAddress(
                lanHandshake, 25566, false, true, publicAddress);

        assertEquals(HostAndPort.fromString("proxy.example.net:25566"), target);
    }

    @Test
    void missingConfiguredAddressRetainsHandshakeFallback() {
        HostAndPort handshake = HostAndPort.fromString("edge.example.net:25565");

        HostAndPort target = LobbyCommandPacketHandler.transferAddress(
                handshake, 25566, false, true, null);

        assertEquals(HostAndPort.fromString("edge.example.net:25566"), target);
    }

    @Test
    void samePortModeStillRejectsIpLiteralWithoutConfiguredDnsAddress() {
        HostAndPort handshake = HostAndPort.fromString("192.168.1.20:25565");

        HostAndPort target = LobbyCommandPacketHandler.transferAddress(
                handshake, 25565, true, true, null);

        assertNull(target);
    }

}
