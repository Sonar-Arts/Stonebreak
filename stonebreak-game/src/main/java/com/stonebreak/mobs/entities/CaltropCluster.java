package com.stonebreak.mobs.entities;

import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

/**
 * The Rogue's caltrops: they lie there for a while, and the first creature that steps on them is caught flat-footed and uses them up. Players are no
 * creatures, so the Rogue walks over them.
 */
public class CaltropCluster extends Entity {

    public CaltropCluster(World world, Vector3dc position, float duration) {
        super(world, position, desc -> ThingsAbi.sbg_caltrops_create(desc, ThingHost.FUNCTIONS, duration,
            PlayerConstants.CALTROP_CONTACT_RADIUS, PlayerConstants.FLAT_FOOTED_DURATION));
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.CALTROP_CLUSTER;
    }
}
