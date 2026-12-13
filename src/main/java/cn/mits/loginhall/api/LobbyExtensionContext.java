package cn.mits.loginhall.api;

import java.util.UUID;

/** Host-provided services available to embedded lobby extensions. */
@FunctionalInterface
public interface LobbyExtensionContext {
    /** Requests the same proxy-managed lobby-to-game route as the player's /ng start command. */
    boolean transferToGame(UUID playerId);
}
