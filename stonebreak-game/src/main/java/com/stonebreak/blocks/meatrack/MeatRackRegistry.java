package com.stonebreak.blocks.meatrack;

import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.blocks.container.Containers;
import com.stonebreak.blocks.container.SlotGridRegistry;

/** The world's meat racks; see {@link SlotGridRegistry}. */
public class MeatRackRegistry extends SlotGridRegistry<MeatRackState> {

    public MeatRackRegistry(Containers containers) {
        super(containers, ContainersAbi.SBG_MEAT_RACK, MeatRackState::new);
    }
}
