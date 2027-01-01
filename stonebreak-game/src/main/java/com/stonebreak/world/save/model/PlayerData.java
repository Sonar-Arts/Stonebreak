package com.stonebreak.world.save.model;

import com.stonebreak.player.PlayerStats;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;
import org.joml.Vector2f;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.ItemStack;
import com.stonebreak.blocks.BlockType;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure data model for player state.
 * No serialization logic - follows SOLID principles.
 * Immutable for thread safety.
 */
public final class PlayerData {
    /** World position (double, Phase 4). */
    private final Vector3d position;
    private final Vector2f rotation; // yaw, pitch
    private final float health;
    private final boolean flightEnabled;
    private final boolean flying;
    private final boolean spectator;
    private final int gameMode; // 0=Survival, 1=Creative
    private final ItemStack[] inventory; // 36 slots: 9 hotbar + 27 main
    private final ItemStack[] equipment; // worn items, by Inventory.EquipmentSlot
    private final int selectedHotbarSlot;
    private final LocalDateTime lastSaved;
    private final String worldName;
    /** Remote player's join secret (issue #335); null for the host and for saves made before it. */
    private final String clientSecret;
    /** Where the boat the player sat in was, or null on foot: the next load boards it again. */
    private final Vector3d vehiclePosition;

    // RPG / character progression
    private final String selectedClassId;
    /** Class ids in multiclass investment order, or null for saves that predate it. */
    private final List<String> classInvestmentOrder;
    private final Map<String, Integer> spentAbilityCp;
    private final Map<String, Integer> skillLevels;
    private final Set<String> acquiredFeatIds;
    private final int remainingCp;
    private final int remainingSp;
    private final int remainingFp;
    private final int[] abilityScores;  // length 6: STR DEX CON INT WIS CHA
    private final int remainingAp;
    private final int level;
    private final int xp;

    // Statistics
    private final long statEntitiesKilled;
    private final double statDamageDealt;
    private final double statTotalDistance;
    private final double statDistanceWalked;
    private final double statDistanceSprinted;
    private final double statDistanceInAir;
    private final double statTimeInAir;
    private final double statTimeFishing;
    private final long statBassCaught;
    private final long statItemsCrafted;
    private final Map<String, Long> statKillsByEntityType;

    // Entity glossary discoveries
    private final Map<String, Set<String>> discoveredVariantsByEntityType;
    private final Set<String> discoveredWeaknessEntityTypes;
    /** The player's look (#459): an omlook JSON record kept by the server, or null = never set (old saves). */
    private final String appearance;
    /** The Arcanist's runes (pouch, permanent pool, spell slots); EMPTY for everyone else. */
    private final com.stonebreak.player.combat.magic.runes.RunePouchSnapshot runes;

    /** What scripts keep with the player, as the record has it ({@code sbg_blob_*} reads it); null for nothing. */
    private final String scriptData;

    private PlayerData(Builder builder) {
        this.position = new Vector3d(builder.position);
        this.rotation = new Vector2f(builder.rotation);
        this.health = builder.health;
        this.flightEnabled = builder.flightEnabled;
        this.flying = builder.flying;
        this.spectator = builder.spectator;
        this.gameMode = builder.gameMode;
        this.inventory = Arrays.copyOf(builder.inventory, builder.inventory.length);
        this.equipment = builder.equipment.clone();
        this.selectedHotbarSlot = builder.selectedHotbarSlot;
        this.lastSaved = builder.lastSaved;
        this.worldName = builder.worldName;
        this.clientSecret = builder.clientSecret;
        this.vehiclePosition = builder.vehiclePosition == null ? null : new Vector3d(builder.vehiclePosition);
        this.selectedClassId = builder.selectedClassId;
        this.classInvestmentOrder = builder.classInvestmentOrder == null ? null : List.copyOf(builder.classInvestmentOrder);
        this.spentAbilityCp = Collections.unmodifiableMap(new HashMap<>(builder.spentAbilityCp));
        this.skillLevels = Collections.unmodifiableMap(new HashMap<>(builder.skillLevels));
        this.acquiredFeatIds = Collections.unmodifiableSet(new HashSet<>(builder.acquiredFeatIds));
        this.remainingCp = builder.remainingCp;
        this.remainingSp = builder.remainingSp;
        this.remainingFp = builder.remainingFp;
        this.abilityScores = Arrays.copyOf(builder.abilityScores, 6);
        this.remainingAp = builder.remainingAp;
        this.level = builder.level;
        this.xp    = builder.xp;
        this.statEntitiesKilled  = builder.statEntitiesKilled;
        this.statDamageDealt     = builder.statDamageDealt;
        this.statTotalDistance   = builder.statTotalDistance;
        this.statDistanceWalked  = builder.statDistanceWalked;
        this.statDistanceSprinted = builder.statDistanceSprinted;
        this.statDistanceInAir   = builder.statDistanceInAir;
        this.statTimeInAir       = builder.statTimeInAir;
        this.statTimeFishing     = builder.statTimeFishing;
        this.statBassCaught      = builder.statBassCaught;
        this.statItemsCrafted    = builder.statItemsCrafted;
        this.statKillsByEntityType = Collections.unmodifiableMap(new HashMap<>(builder.statKillsByEntityType));
        this.discoveredVariantsByEntityType = Collections.unmodifiableMap(new HashMap<>(builder.discoveredVariantsByEntityType));
        this.discoveredWeaknessEntityTypes = Collections.unmodifiableSet(new HashSet<>(builder.discoveredWeaknessEntityTypes));
        this.appearance = builder.appearance;
        this.runes = builder.runes;
        this.scriptData = builder.scriptData;
    }

    // Getters - return defensive copies for mutable objects
    public Vector3d getPosition() { return new Vector3d(position); }
    public Vector2f getRotation() { return new Vector2f(rotation); }
    public float getHealth() { return health; }
    public boolean isFlightEnabled() { return flightEnabled; }
    public boolean isFlying() { return flying; }
    public boolean isSpectator() { return spectator; }
    public int getGameMode() { return gameMode; }
    public ItemStack[] getInventory() { return Arrays.copyOf(inventory, inventory.length); }
    /** Worn items by {@code Inventory.EquipmentSlot} ordinal. */
    public ItemStack[] getEquipment() { return equipment.clone(); }
    public int getSelectedHotbarSlot() { return selectedHotbarSlot; }
    public LocalDateTime getLastSaved() { return lastSaved; }
    public String getWorldName() { return worldName; }
    public String getClientSecret() { return clientSecret; }
    public Vector3d getVehiclePosition() { return vehiclePosition == null ? null : new Vector3d(vehiclePosition); }
    public String getSelectedClassId() { return selectedClassId; }
    /** Null when the save predates multiclassing; {@code CharacterStats.restore} rebuilds it. */
    public List<String> getClassInvestmentOrder() { return classInvestmentOrder; }
    public Map<String, Integer> getSpentAbilityCp() { return spentAbilityCp; }
    public Map<String, Integer> getSkillLevels() { return skillLevels; }
    public Set<String> getAcquiredFeatIds() { return acquiredFeatIds; }
    public int getRemainingCp() { return remainingCp; }
    public int getRemainingSkillPoints() { return remainingSp; }
    public int getRemainingFeatPoints() { return remainingFp; }
    public int[] getAbilityScores() { return Arrays.copyOf(abilityScores, 6); }
    public int getRemainingAp() { return remainingAp; }
    public int getLevel() { return level; }
    public int getXp()    { return xp; }

    public long   getStatEntitiesKilled()   { return statEntitiesKilled; }
    public double getStatDamageDealt()      { return statDamageDealt; }
    public double getStatTotalDistance()    { return statTotalDistance; }
    public double getStatDistanceWalked()   { return statDistanceWalked; }
    public double getStatDistanceSprinted() { return statDistanceSprinted; }
    public double getStatDistanceInAir()    { return statDistanceInAir; }
    public double getStatTimeInAir()        { return statTimeInAir; }
    public double getStatTimeFishing()      { return statTimeFishing; }
    public long   getStatBassCaught()       { return statBassCaught; }
    public long   getStatItemsCrafted()     { return statItemsCrafted; }
    public Map<String, Long> getStatKillsByEntityType() { return statKillsByEntityType; }

    // Discoveries
    public Map<String, Set<String>> getDiscoveredVariantsByEntityType() { return discoveredVariantsByEntityType; }
    public Set<String> getDiscoveredWeaknessEntityTypes() { return discoveredWeaknessEntityTypes; }
    /** The look as omlook JSON, or null when the save has none (it then loads with the defaults). */
    public String getAppearance() { return appearance; }

    public com.stonebreak.player.combat.magic.runes.RunePouchSnapshot getRunes() { return runes; }

    /** What scripts keep with the player, to be handed on as it is; null for nothing. The server's: a client's never counts. */
    public String getScriptData() { return scriptData; }

    /**
     * Creates default player data with spawn position.
     */
    public static PlayerData createDefault(String worldName) {
        return builder()
            .worldName(worldName)
            .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Vector3d position = new Vector3d(0, 100, 0);
        private Vector2f rotation = new Vector2f(0, 0);
        private float health = 20.0f;
        private boolean flightEnabled = false;
        private boolean flying = false;
        private boolean spectator = false;
        private int gameMode = 1; // Creative mode default
        private ItemStack[] inventory = new ItemStack[36];
        private ItemStack[] equipment = noEquipment();
        private int selectedHotbarSlot = 0;
        private LocalDateTime lastSaved = LocalDateTime.now();
        private String worldName;
        private String clientSecret;
        private Vector3d vehiclePosition;
        private String selectedClassId = null;
        private List<String> classInvestmentOrder = null;
        private Map<String, Integer> spentAbilityCp = new HashMap<>();
        private Map<String, Integer> skillLevels = new HashMap<>();
        private Set<String> acquiredFeatIds = new HashSet<>();
        private int remainingCp = 100;
        private int remainingSp = 100;
        private int remainingFp = 100;
        private int[] abilityScores = {10, 10, 10, 10, 10, 10};
        private int remainingAp = 27;
        private int level = 1;
        private int xp    = 0;
        private long   statEntitiesKilled   = 0;
        private double statDamageDealt      = 0.0;
        private double statTotalDistance    = 0.0;
        private double statDistanceWalked   = 0.0;
        private double statDistanceSprinted = 0.0;
        private double statDistanceInAir    = 0.0;
        private double statTimeInAir        = 0.0;
        private double statTimeFishing      = 0.0;
        private long   statBassCaught       = 0;
        private long   statItemsCrafted     = 0;
        private Map<String, Long> statKillsByEntityType = new HashMap<>();

        // Discoveries (default empty — backward-compatible for old saves)
        private Map<String, Set<String>> discoveredVariantsByEntityType = new HashMap<>();
        private Set<String> discoveredWeaknessEntityTypes = new HashSet<>();
        private String appearance;
        private String scriptData;
        private com.stonebreak.player.combat.magic.runes.RunePouchSnapshot runes =
                com.stonebreak.player.combat.magic.runes.RunePouchSnapshot.EMPTY;

        public Builder() {
            // Initialize empty inventory
            for (int i = 0; i < inventory.length; i++) {
                inventory[i] = new ItemStack(BlockType.AIR.getId(), 0);
            }
        }

        public Builder(PlayerData data) {
            this.position = new Vector3d(data.position);
            this.rotation = new Vector2f(data.rotation);
            this.health = data.health;
            this.flightEnabled = data.flightEnabled;
            this.flying = data.flying;
            this.spectator = data.spectator;
            this.gameMode = data.gameMode;
            this.inventory = Arrays.copyOf(data.inventory, data.inventory.length);
            this.equipment = data.equipment.clone();
            this.selectedHotbarSlot = data.selectedHotbarSlot;
            this.lastSaved = data.lastSaved;
            this.worldName = data.worldName;
            this.clientSecret = data.clientSecret;
            this.vehiclePosition = data.vehiclePosition;
            this.selectedClassId = data.selectedClassId;
            this.classInvestmentOrder = data.classInvestmentOrder;
            this.spentAbilityCp = new HashMap<>(data.spentAbilityCp);
            this.skillLevels = new HashMap<>(data.skillLevels);
            this.acquiredFeatIds = new HashSet<>(data.acquiredFeatIds);
            this.remainingCp = data.remainingCp;
            this.remainingSp = data.remainingSp;
            this.remainingFp = data.remainingFp;
            this.abilityScores = Arrays.copyOf(data.abilityScores, 6);
            this.remainingAp = data.remainingAp;
            this.level = data.level;
            this.xp    = data.xp;
            this.statEntitiesKilled  = data.statEntitiesKilled;
            this.statDamageDealt     = data.statDamageDealt;
            this.statTotalDistance   = data.statTotalDistance;
            this.statDistanceWalked  = data.statDistanceWalked;
            this.statDistanceSprinted = data.statDistanceSprinted;
            this.statDistanceInAir   = data.statDistanceInAir;
            this.statTimeInAir       = data.statTimeInAir;
            this.statTimeFishing     = data.statTimeFishing;
            this.statBassCaught      = data.statBassCaught;
            this.statItemsCrafted    = data.statItemsCrafted;
            this.statKillsByEntityType = new HashMap<>(data.statKillsByEntityType);
            this.discoveredVariantsByEntityType = new HashMap<>(data.discoveredVariantsByEntityType);
            this.discoveredWeaknessEntityTypes = new HashSet<>(data.discoveredWeaknessEntityTypes);
            this.appearance = data.appearance;
            this.runes = data.runes;
            this.scriptData = data.scriptData;
        }

        /** Float convenience (widened exactly); prefer {@link #position(Vector3dc)}. */
        public Builder position(Vector3fc position) {
            this.position = new Vector3d(position);
            return this;
        }

        public Builder position(double x, double y, double z) {
            this.position = new Vector3d(x, y, z);
            return this;
        }

        public Builder position(Vector3dc position) {
            this.position = new Vector3d(position);
            return this;
        }

        public Builder rotation(Vector2f rotation) {
            this.rotation = new Vector2f(rotation);
            return this;
        }

        public Builder health(float health) {
            this.health = health;
            return this;
        }

        public Builder flightEnabled(boolean flightEnabled) {
            this.flightEnabled = flightEnabled;
            return this;
        }

        public Builder flying(boolean flying) {
            this.flying = flying;
            return this;
        }

        public Builder spectator(boolean spectator) {
            this.spectator = spectator;
            return this;
        }

        public Builder gameMode(int gameMode) {
            this.gameMode = gameMode;
            return this;
        }

        public Builder equipment(ItemStack[] equipment) {
            if (equipment.length != EquipmentSlot.COUNT) {
                throw new IllegalArgumentException("Equipment must have exactly " + EquipmentSlot.COUNT + " slots");
            }
            this.equipment = equipment.clone();
            return this;
        }

        private static ItemStack[] noEquipment() {
            ItemStack[] none = new ItemStack[EquipmentSlot.COUNT];
            Arrays.setAll(none, _ -> new ItemStack(BlockType.AIR.getId(), 0));
            return none;
        }

        public Builder inventory(ItemStack[] inventory) {
            if (inventory.length != 36) {
                throw new IllegalArgumentException("Inventory must have exactly 36 slots");
            }
            this.inventory = Arrays.copyOf(inventory, inventory.length);
            return this;
        }

        public Builder selectedHotbarSlot(int selectedHotbarSlot) {
            this.selectedHotbarSlot = selectedHotbarSlot;
            return this;
        }

        public Builder lastSaved(LocalDateTime lastSaved) {
            this.lastSaved = lastSaved;
            return this;
        }

        public Builder worldName(String worldName) {
            this.worldName = worldName;
            return this;
        }

        public Builder clientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
            return this;
        }

        /** Float convenience (widened exactly); prefer {@link #vehiclePosition(Vector3dc)}. */
        public Builder vehiclePosition(Vector3fc vehiclePosition) {
            this.vehiclePosition = vehiclePosition == null ? null : new Vector3d(vehiclePosition);
            return this;
        }

        public Builder vehiclePosition(Vector3dc vehiclePosition) {
            this.vehiclePosition = vehiclePosition == null ? null : new Vector3d(vehiclePosition);
            return this;
        }

        public Builder selectedClassId(String selectedClassId) {
            this.selectedClassId = selectedClassId;
            return this;
        }

        public Builder classInvestmentOrder(List<String> classInvestmentOrder) {
            this.classInvestmentOrder = classInvestmentOrder == null ? null : new ArrayList<>(classInvestmentOrder);
            return this;
        }

        public Builder spentAbilityCp(Map<String, Integer> spentAbilityCp) {
            this.spentAbilityCp = new HashMap<>(spentAbilityCp);
            return this;
        }

        public Builder skillLevels(Map<String, Integer> skillLevels) {
            this.skillLevels = new HashMap<>(skillLevels);
            return this;
        }

        public Builder acquiredFeatIds(Set<String> acquiredFeatIds) {
            this.acquiredFeatIds = new HashSet<>(acquiredFeatIds);
            return this;
        }

        public Builder remainingCp(int remainingCp) {
            this.remainingCp = remainingCp;
            return this;
        }

        public Builder remainingSp(int remainingSp) {
            this.remainingSp = remainingSp;
            return this;
        }

        public Builder remainingFp(int remainingFp) {
            this.remainingFp = remainingFp;
            return this;
        }

        public Builder abilityScores(int[] abilityScores) {
            if (abilityScores != null && abilityScores.length == 6) {
                this.abilityScores = Arrays.copyOf(abilityScores, 6);
            }
            return this;
        }

        public Builder remainingAp(int remainingAp) {
            this.remainingAp = remainingAp;
            return this;
        }

        public Builder level(int level) {
            this.level = Math.max(1, level);
            return this;
        }

        public Builder xp(int xp) {
            this.xp = Math.max(0, xp);
            return this;
        }

        public Builder stats(PlayerStats s) {
            if (s != null) {
                this.statEntitiesKilled  = s.getEntitiesKilled();
                this.statDamageDealt     = s.getDamageDealt();
                this.statTotalDistance   = s.getTotalDistance();
                this.statDistanceWalked  = s.getDistanceWalked();
                this.statDistanceSprinted = s.getDistanceSprinted();
                this.statDistanceInAir   = s.getDistanceInAir();
                this.statTimeInAir       = s.getTimeInAir();
                this.statTimeFishing     = s.getTimeFishing();
                this.statBassCaught      = s.getBassCaught();
                this.statItemsCrafted    = s.getItemsCrafted();
                this.statKillsByEntityType = new HashMap<>();
                s.getKillsByType().forEach((type, count) ->
                    this.statKillsByEntityType.put(type.name(), count));
            }
            return this;
        }

        public Builder statKillsByEntityType(Map<String, Long> map) {
            this.statKillsByEntityType = new HashMap<>(map);
            return this;
        }

        public Builder discoveredVariantsByEntityType(Map<String, Set<String>> map) {
            this.discoveredVariantsByEntityType = new HashMap<>(map);
            return this;
        }

        public Builder runes(com.stonebreak.player.combat.magic.runes.RunePouchSnapshot runes) {
            this.runes = runes == null ? com.stonebreak.player.combat.magic.runes.RunePouchSnapshot.EMPTY : runes;
            return this;
        }

        public Builder appearance(String lookJson) {
            this.appearance = lookJson == null || lookJson.isBlank() ? null : lookJson;
            return this;
        }

        public Builder discoveredWeaknessEntityTypes(Set<String> set) {
            this.discoveredWeaknessEntityTypes = new HashSet<>(set);
            return this;
        }

        public Builder scriptData(String scriptData) {
            this.scriptData = scriptData;
            return this;
        }

        public PlayerData build() {
            return new PlayerData(this);
        }
    }
}
