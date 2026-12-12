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
    void rejectsMissingHandshakeAddress() {
        assertNull(LobbyCommandPacketHandler.transferAddress(null, 25566));
    }

    @Test
    void ignoresUnrelatedStringMembers() {
        assertNull(LobbyCommandPacketHandler.readStringField(new UnrelatedPacket()));
    }
}
