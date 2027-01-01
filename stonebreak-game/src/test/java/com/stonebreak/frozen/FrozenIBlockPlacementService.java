package com.stonebreak.frozen;

import org.joml.Vector3dc;
import org.joml.Vector3i;
import com.stonebreak.blocks.BlockType;

/**
 * Interface for block placement validation services.
 * Follows Dependency Inversion Principle (SOLID) by depending on abstractions.
 */
public interface FrozenIBlockPlacementService {

    /**
     * Validates whether a block can be placed at the given position.
     *
     * @param blockPos The position to place the block
     * @param playerPos The current player position
     * @param blockType The type of block to place
     * @param playerOnGround Whether the player is currently on the ground
     * @return ValidationResult containing whether placement is valid and any adjustments needed
     */
    FrozenBlockPlacementValidator.PlacementValidationResult validatePlacement(Vector3i blockPos, Vector3dc playerPos, BlockType blockType, boolean playerOnGround);

    /**
     * Checks if placing a specific block type would intersect with the player.
     *
     * @param blockPos The block position to check
     * @param playerPos The player position
     * @param blockType The type of block to place
     * @param playerOnGround Whether the player is currently on the ground
     * @return true if intersection would occur
     */
    boolean wouldIntersectWithPlayer(Vector3i blockPos, Vector3dc playerPos, BlockType blockType, boolean playerOnGround);
}