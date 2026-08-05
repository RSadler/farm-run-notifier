package com.farmnotifier;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Represents the different types of farm runs, each with a display name
 * and the number of minutes until the crop is ready to harvest.
 *
 * Growth times are base values. Most don't change with ultracompost/magic secateurs —
 * those items improve yield and disease-resistance, not speed.
 */
@Getter
@RequiredArgsConstructor
public enum FarmType
{
    HERB(
        "Herb Patches",
        80,
        "Herbs take 80 minutes to fully grow."
    ),
    TREE(
        "Tree Patches",
        420, // 7 hours
        "Trees take 7 hours to grow. Check with the gardener to confirm."
    ),
    FRUIT_TREE(
        "Fruit Tree Patches",
        960, // 16 hours
        "Fruit trees take 16 hours to grow."
    ),
    HARDWOOD_TREE(
        "Hardwood Tree Patches",
        5760, // 4 days (Fossil Island hardwoods: teak=3240, mahogany=5760)
        "Mahogany hardwood trees take 4 days to grow. Adjust for teak (2.25 days)."
    ),
    SEAWEED(
        "Seaweed Patches",
        25,
        "Seaweed takes 25 minutes to grow (Giant Seaweed)."
    ),
    CACTUS(
        "Cactus Patch",
        480, // 8 hours
        "Cacti take 8 hours to grow."
    ),
    CALQUAT(
        "Calquat Patch",
        1200, // 20 hours
        "Calquat trees take 20 hours to grow."
    ),
    CRYSTAL_TREE(
        "Crystal Tree Patch",
        480, // 8 hours
        "Crystal trees take 8 hours to grow."
    ),
    CELASTRUS(
        "Celastrus Patch",
        480, // 8 hours
        "Celastrus trees take 8 hours to grow."
    ),
    REDWOOD(
        "Redwood Patch",
        5760, // 4 days
        "Redwood trees take 4 days to grow."
    );

    /** Human-readable name shown in the sidebar panel. */
    private final String displayName;

    /** Base grow time in minutes. */
    private final int growMinutes;

    /** Tooltip shown next to the timer button. */
    private final String tooltip;

    /** Config key used to persist the timer epoch value. */
    public String configKey()
    {
        return "timer_" + name().toLowerCase();
    }
}
