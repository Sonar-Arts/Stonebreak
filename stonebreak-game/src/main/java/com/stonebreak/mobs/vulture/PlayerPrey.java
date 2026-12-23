package com.stonebreak.mobs.vulture;

import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.behavior.PlayerLocator;
import com.stonebreak.player.PlayerConstants;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/** A player as prey, reached through the {@link PlayerLocator}. */
final class PlayerPrey implements Prey {

    private final PlayerLocator players;
    private final int id;

    PlayerPrey(PlayerLocator players, int id) {
        this.players = players;
        this.id = id;
    }

    @Override
    public EntityType kind() {
        return EntityType.REMOTE_PLAYER;
    }

    @Override
    public Vector3d feet(Vector3d out) {
        return players.playerPosition(id, out, out);
    }

    @Override
    public float height() {
        return PlayerConstants.PLAYER_HEIGHT;
    }

    @Override
    public boolean seizable() {
        return players.canSeizePlayer(id);
    }

    @Override
    public boolean visibleFrom(Vector3dc eye) {
        return players.canSeePlayer(id, eye, eye);
    }

    @Override
    public boolean saves(int dc) {
        return players.playerSaves(id, dc);
    }

    @Override
    public void strike(float amount, Vector3dc from) {
        players.hurtPlayer(id, from, amount, 0f);
    }

    @Override
    public void peck(float amount, Vector3dc from) {
        players.hurtPlayer(id, from, amount, 0f);
    }

    @Override
    public boolean seize(DireVulture vulture) {
        if (!players.seizePlayer(id, vulture)) {
            return false;
        }
        vulture.holdPlayer(id);
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PlayerPrey prey && prey.id == id;
    }

    @Override
    public int hashCode() {
        return id;
    }
}
