package com.farmnotifier;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum FarmType
{
    HERB(80,    "Herb Patch"),
    TREE(420,   "Tree Patch"),
    FRUIT_TREE(960,   "Fruit Tree Patch"),
    HARDWOOD_TREE(5760,  "Hardwood Tree Patch"),
    SEAWEED(25,    "Seaweed Patch"),
    CACTUS(480,   "Cactus Patch"),
    CALQUAT(1200,  "Calquat Patch"),
    CRYSTAL_TREE(480,   "Crystal Tree Patch"),
    CELASTRUS(480,   "Celastrus Patch"),
    REDWOOD(5760,  "Redwood Patch"),
    HOPS(70,    "Hops Patch"),
    FLOWER(20,    "Flower Patch"),
    ALLOTMENT(40,    "Allotment Patch"),
    BUSH(160,   "Bush Patch"),
    MUSHROOM(240,   "Mushroom Patch"),
    BELLADONNA(480,   "Belladonna Patch");

    private final int growthMinutes;
    private final String displayName;

    public String configKey()
    {
        return name().toLowerCase();
    }
}