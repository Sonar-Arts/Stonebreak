package com.stonebreak.items.weapon;

import com.stonebreak.abi.ItemsAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.Item;


/**
 * Tooltip text for an item: its name, plus the weapon group, damage type and damage dice
 * when it is a weapon ("Sword (One-Handed, Slashing, 1d6)").
 */
public final class WeaponTooltip {

    private WeaponTooltip() {
    }

    public static String text(Item item) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> ItemsAbi.sbg_item_tooltip(GameContent.handle(), item.getId(), out, cap));
        }
    }
}
