package me.thanhtnt2.tickrust.core;

import net.minecraft.world.entity.item.ItemEntity;

public interface CoreItemEntityAccess {
    boolean tickrust$isMergable();

    void tickrust$tryToMerge(ItemEntity other);
}
