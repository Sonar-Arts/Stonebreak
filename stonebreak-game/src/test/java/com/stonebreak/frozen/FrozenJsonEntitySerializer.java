package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.world.save.model.EntityData;
import org.joml.Vector3f;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 * <p>One thing is not as it was: entries of maps and sets are written by name ({@link FrozenOrder}) and no longer in the order of their hashes.
 */
public class FrozenJsonEntitySerializer {

    public byte[] serialize(EntityData entity) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"entityType\": \"").append(entity.getEntityType().name()).append("\",\n");

        // Position
        org.joml.Vector3d pos = entity.getPosition();
        json.append("  \"position\": {\"x\": ").append(pos.x).append(", \"y\": ").append(pos.y)
            .append(", \"z\": ").append(pos.z).append("},\n");

        // Velocity
        Vector3f vel = entity.getVelocity();
        json.append("  \"velocity\": {\"x\": ").append(vel.x).append(", \"y\": ").append(vel.y)
            .append(", \"z\": ").append(vel.z).append("},\n");

        // Rotation
        Vector3f rot = entity.getRotation();
        json.append("  \"rotation\": {\"x\": ").append(rot.x).append(", \"y\": ").append(rot.y)
            .append(", \"z\": ").append(rot.z).append("},\n");

        // Basic properties
        json.append("  \"health\": ").append(entity.getHealth()).append(",\n");
        json.append("  \"maxHealth\": ").append(entity.getMaxHealth()).append(",\n");
        json.append("  \"age\": ").append(entity.getAge()).append(",\n");
        json.append("  \"alive\": ").append(entity.isAlive()).append(",\n");

        // Custom data
        json.append("  \"customData\": {\n");
        Map<String, Object> customData = entity.getCustomData();
        int index = 0;
        for (Map.Entry<String, Object> entry : FrozenOrder.entries(customData)) {
            json.append("    \"").append(entry.getKey()).append("\": ");
            serializeValue(json, entry.getValue());
            if (index < customData.size() - 1) {
                json.append(",");
            }
            json.append("\n");
            index++;
        }
        json.append("  }\n");
        json.append("}");

        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    public EntityData deserialize(byte[] data) {
        String json = new String(data, StandardCharsets.UTF_8);

        try {
            EntityType entityType = EntityType.valueOf(FrozenJsonParsingUtil.extractString(json, "entityType"));
            org.joml.Vector3d position = FrozenJsonParsingUtil.extractVector3d(json, "position");
            Vector3f velocity = FrozenJsonParsingUtil.extractVector3f(json, "velocity");
            Vector3f rotation = FrozenJsonParsingUtil.extractVector3f(json, "rotation");
            float health = (float) FrozenJsonParsingUtil.extractDouble(json, "health");
            float maxHealth = (float) FrozenJsonParsingUtil.extractDouble(json, "maxHealth");
            float age = (float) FrozenJsonParsingUtil.extractDouble(json, "age");
            boolean alive = FrozenJsonParsingUtil.extractBoolean(json, "alive");

            // Extract custom data
            Map<String, Object> customData = extractCustomData(json, entityType);

            return EntityData.builder()
                .entityType(entityType)
                .position(position)
                .velocity(velocity)
                .rotation(rotation)
                .health(health)
                .maxHealth(maxHealth)
                .age(age)
                .alive(alive)
                .customData(customData)
                .build();

        } catch (Exception e) {
            throw new RuntimeException("Failed to deserialize EntityData: " + e.getMessage(), e);
        }
    }

    private void serializeValue(StringBuilder json, Object value) {
        if (value == null) {
            json.append("null");
        } else if (value instanceof String) {
            json.append("\"").append(FrozenJsonParsingUtil.escapeJson((String) value)).append("\"");
        } else if (value instanceof BlockType) {
            json.append("\"").append(((BlockType) value).name()).append("\"");
        } else if (value instanceof Boolean) {
            json.append(value);
        } else if (value instanceof Number) {
            json.append(value);
        } else {
            json.append("\"").append(value.toString()).append("\"");
        }
    }

    private Map<String, Object> extractCustomData(String json, EntityType entityType) {
        Map<String, Object> customData = new HashMap<>();

        switch (entityType) {
            case BLOCK_DROP -> {
                String blockTypeStr = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "blockType");
                float despawnTimer = (float) FrozenJsonParsingUtil.extractDoubleFromObject(json, "customData", "despawnTimer");
                int stackCount = FrozenJsonParsingUtil.extractIntFromObject(json, "customData", "stackCount");

                customData.put("blockType", BlockType.valueOf(blockTypeStr));
                customData.put("despawnTimer", despawnTimer);
                customData.put("stackCount", stackCount);
            }
            case ITEM_DROP -> {
                int itemId = FrozenJsonParsingUtil.extractIntFromObject(json, "customData", "itemId");
                boolean isBlockType = FrozenJsonParsingUtil.extractBooleanFromObject(json, "customData", "isBlockType");
                int itemCount = FrozenJsonParsingUtil.extractIntFromObject(json, "customData", "itemCount");
                float despawnTimer = (float) FrozenJsonParsingUtil.extractDoubleFromObject(json, "customData", "despawnTimer");
                int stackCount = FrozenJsonParsingUtil.extractIntFromObject(json, "customData", "stackCount");

                customData.put("itemId", itemId);
                customData.put("isBlockType", isBlockType);
                customData.put("itemCount", itemCount);
                customData.put("despawnTimer", despawnTimer);
                customData.put("stackCount", stackCount);
                // Optional (#342): the stack's named state; absent in older saves and for
                // default-state stacks.
                try {
                    customData.put("itemState",
                            FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "itemState"));
                } catch (IllegalArgumentException noState) {
                    // default state
                }
            }
            case COW -> {
                String textureVariant = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "textureVariant");
                boolean canBeMilked = FrozenJsonParsingUtil.extractBooleanFromObject(json, "customData", "canBeMilked");
                float milkRegenTimer = (float) FrozenJsonParsingUtil.extractDoubleFromObject(json, "customData", "milkRegenTimer");
                String aiState = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "aiState");

                customData.put("textureVariant", textureVariant);
                customData.put("canBeMilked", canBeMilked);
                customData.put("milkRegenTimer", milkRegenTimer);
                customData.put("aiState", aiState);
            }
            case CHICKEN -> {
                String aiState = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "aiState");
                customData.put("aiState", aiState);
            }
            case GOOSE -> {
                String aiState = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "aiState");
                customData.put("aiState", aiState);
            }
            case SHEEP -> {
                String textureVariant = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "textureVariant");
                String aiState = FrozenJsonParsingUtil.extractStringFromObject(json, "customData", "aiState");
                customData.put("textureVariant", textureVariant);
                customData.put("aiState", aiState);
            }
            case GOBLIN -> customData.put("loadout", FrozenJsonParsingUtil.extractStringFromObject(
                    json, "customData", "loadout"));
            default -> { /* no entity-specific custom data */ }
        }

        return customData;
    }
}
