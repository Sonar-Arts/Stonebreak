package com.stonebreak.mobs.vulture;

import com.stonebreak.audio.EntitySounds;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.ai.nav.Steering;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/** A goblin-sized Dire Vulture chick: never leaves its nest, and pecks at whatever is in there with it. */
public class VultureChick extends LivingEntity {

    /** The beak coming down, hit or miss; bound by its SBE. */
    static final String EVENT_PECK = "peck";

    private static final float TURN_SPEED = 360f;

    private VultureHome home;
    /** Where it sat when it first acted: it stays there, and without a nest that is its nest. */
    private MakeshiftHome seat;

    public VultureChick(World world, Vector3dc position) {
        super(world, position, EntityType.DIRE_VULTURE_CHICK);
        this.mobAI = new MobAI(this, new Steering(this, TURN_SPEED, 0f, 0f), new ChickPeckBehavior(this));
    }

    /** The nest it sits in; null for one spawned by command. */
    public void setHome(VultureHome home) {
        this.home = home;
    }

    public VultureHome home() {
        return home;
    }

    /** The nest it goes by: its own, or for a chick without one the spot it sits on. */
    VultureHome den() {
        return home != null ? home : seat();
    }

    private MakeshiftHome seat() {
        if (seat == null) {
            seat = new MakeshiftHome(getPosition());
        }
        return seat;
    }

    void emit(String event) {
        EntitySounds.emit(this, event);
    }

    /** It never leaves its spot: whatever pushed it since the last tick, it is back. It can still fall. */
    @Override
    public void update(float deltaTime) {
        Vector3dc spot = seat().spot();
        position.x = spot.x();
        position.z = spot.z();
        velocity.x = 0f;
        velocity.z = 0f;
        super.update(deltaTime);
    }

    /** Nothing shoves it out of its nest. */
    @Override
    public void applyKnockback(Vector3f horizontalDirection, float horizontalForce, float verticalForce) {
        // Rooted to the nest.
    }

    @Override
    protected float clipFadeSeconds() {
        return 0.12f; // quick: a peck is over in half a second
    }

    /** It never takes a step. */
    @Override
    protected boolean hasFootsteps() {
        return false;
    }

    @Override
    public void render(Renderer renderer) {
        // Rendering handled by EntityRenderer.
    }

    @Override
    public EntityType getType() {
        return EntityType.DIRE_VULTURE_CHICK;
    }

    /** The nest owns its birds and brings them back; none is saved with the world. */
    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public void onInteract(Player player) {
        // Hungry, not friendly.
    }

    @Override
    public void onDamage(float damage, DamageSource source) {
        if (mobAI != null) {
            mobAI.onDamaged(damage);
        }
    }

    /** Its cry brings its parent down on them, wherever that is. */
    @Override
    public void onHurtByPlayer(int playerId) {
        if (home != null) {
            home.chickHurt(playerId);
        }
    }

    @Override
    protected void onDeath() {
        if (mobAI != null) {
            mobAI.cleanup();
        }
        for (ItemStack drop : getDrops()) {
            DropUtil.createItemDrop(world, getPosition(), drop);
        }
        if (home != null) {
            home.birdDied(this);
        }
    }

    @Override
    public ItemStack[] getDrops() {
        return new ItemStack[] {new ItemStack(ItemType.RAW_VULTURE, 1)};
    }

    @Override
    public int getXpReward() {
        return 5;
    }
}
