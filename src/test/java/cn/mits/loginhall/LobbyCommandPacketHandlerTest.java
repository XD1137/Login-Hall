package cn.mits.loginhall;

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
    void ignoresUnrelatedStringMembers() {
        assertNull(LobbyCommandPacketHandler.readStringField(new UnrelatedPacket()));
    }
}
