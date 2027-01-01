package com.stonebreak.frozen;


/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * The world's meat racks; see {@link FrozenSlotGridRegistry}. */
public class FrozenMeatRackRegistry extends FrozenSlotGridRegistry<FrozenMeatRackState> {

    public FrozenMeatRackRegistry() {
        super(FrozenMeatRackState::new, FrozenMeatRackState::isMeatRackState);
    }
}
