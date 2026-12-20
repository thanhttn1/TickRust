package me.thanhtnt2.tickrust.core;

import net.minecraft.core.Direction;

public record CoreNeighborUpdateKey(byte kind, long pos, long other, Object payload, int meta) {
    public static final Direction[] DIRECTIONS = new Direction[]{
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };
}
