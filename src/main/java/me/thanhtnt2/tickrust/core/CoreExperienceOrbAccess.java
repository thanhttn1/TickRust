package me.thanhtnt2.tickrust.core;

import net.minecraft.world.entity.ExperienceOrb;

public interface CoreExperienceOrbAccess {
    boolean tickrust$canMerge(ExperienceOrb other);

    void tickrust$merge(ExperienceOrb other);
}
