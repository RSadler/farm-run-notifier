package com.farmnotifier;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup("farmnotifier")
public interface FarmNotifierConfig extends Config
{
    // -------------------------------------------------------------------------
    // Sections
    // -------------------------------------------------------------------------

    @ConfigSection(
            name = "Discord",
            description = "Settings for Discord notifications",
            position = 0
    )
    String discordSection = "discord";

    @ConfigSection(
            name = "Notifications",
            description = "When and how to send notifications",
            position = 1
    )
    String notifySection = "notifications";

    @ConfigSection(
            name = "Farm Run Types",
            description = "Toggle which farm run types send Discord notifications",
            position = 2
    )
    String farmTypesSection = "farmTypes";

    // -------------------------------------------------------------------------
    // Discord settings
    // -------------------------------------------------------------------------

    @ConfigItem(
            keyName = "webhookUrl",
            name = "Webhook URL",
            description = "Your Discord channel webhook URL. "
                    + "Create one in: Channel Settings → Integrations → Webhooks → New Webhook.",
            section = discordSection,
            position = 0,
            secret = true
    )
    default String webhookUrl()
    {
        return "";
    }

    @ConfigItem(
            keyName = "discordUserId",
            name = "Your Discord User ID",
            description = "Your Discord user ID for @mention pings. "
                    + "Enable Developer Mode (Settings → Advanced), then right-click your name → Copy User ID.",
            section = discordSection,
            position = 1
    )
    default String discordUserId()
    {
        return "";
    }

    @ConfigItem(
            keyName = "sendTestMessage",
            name = "Send test message",
            description = "Toggle on then off to fire a test webhook and confirm everything is connected.",
            section = discordSection,
            position = 2
    )
    default boolean sendTestMessage()
    {
        return false;
    }

    // -------------------------------------------------------------------------
    // Notification timing
    // -------------------------------------------------------------------------

    @ConfigItem(
            keyName = "notifyOnlyWhenLoggedOut",
            name = "Only notify when offline",
            description = "If enabled, in-client notifications are suppressed while you are logged in. "
                    + "Cloud notifications always fire regardless.",
            section = notifySection,
            position = 0
    )
    default boolean notifyOnlyWhenLoggedOut()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyBeforeReady",
            name = "Notify before patch is ready",
            description = "Send an early warning notification X minutes before a patch finishes growing.",
            section = notifySection,
            position = 1
    )
    default boolean notifyBeforeReady()
    {
        return false;
    }

    @Range(min = 1, max = 120)
    @ConfigItem(
            keyName = "minutesBefore",
            name = "Minutes before ready",
            description = "How many minutes before the patch is ready to send the early warning. "
                    + "Only used if 'Notify before patch is ready' is enabled.",
            section = notifySection,
            position = 2
    )
    default int minutesBefore()
    {
        return 10;
    }

    // -------------------------------------------------------------------------
    // Farm run type toggles
    // -------------------------------------------------------------------------

    @ConfigItem(
            keyName = "notifyHerbs",
            name = "Herb Patches (80 min)",
            description = "Notify when herb patch timers expire.",
            section = farmTypesSection,
            position = 0
    )
    default boolean notifyHerbs()
    {
        return true;
    }

    @ConfigItem(
            keyName = "notifyTrees",
            name = "Tree Patches (7 hrs)",
            description = "Notify when tree patch timers expire.",
            section = farmTypesSection,
            position = 1
    )
    default boolean notifyTrees()
    {
        return true;
    }

    @ConfigItem(
            keyName = "notifyFruitTrees",
            name = "Fruit Tree Patches (16 hrs)",
            description = "Notify when fruit tree patch timers expire.",
            section = farmTypesSection,
            position = 2
    )
    default boolean notifyFruitTrees()
    {
        return true;
    }

    @ConfigItem(
            keyName = "notifyHardwood",
            name = "Hardwood Trees (4 days)",
            description = "Notify when hardwood tree timers expire.",
            section = farmTypesSection,
            position = 3
    )
    default boolean notifyHardwood()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifySeaweed",
            name = "Seaweed Patches (25 min)",
            description = "Notify when seaweed patch timers expire.",
            section = farmTypesSection,
            position = 4
    )
    default boolean notifySeaweed()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyCactus",
            name = "Cactus Patch (8 hrs)",
            description = "Notify when cactus patch timers expire.",
            section = farmTypesSection,
            position = 5
    )
    default boolean notifyCactus()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyCalquat",
            name = "Calquat Patch (20 hrs)",
            description = "Notify when calquat tree timers expire.",
            section = farmTypesSection,
            position = 6
    )
    default boolean notifyCalquat()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyCelastrus",
            name = "Celastrus Patch (8 hrs)",
            description = "Notify when celastrus patch timers expire.",
            section = farmTypesSection,
            position = 7
    )
    default boolean notifyCelastrus()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyRedwood",
            name = "Redwood Patch (4 days)",
            description = "Notify when redwood patch timers expire.",
            section = farmTypesSection,
            position = 8
    )
    default boolean notifyRedwood()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyHops",
            name = "Hops Patches (70 min)",
            description = "Notify when hops patch timers expire.",
            section = farmTypesSection,
            position = 9
    )
    default boolean notifyHops()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyFlower",
            name = "Flower Patches (20 min)",
            description = "Notify when flower patch timers expire.",
            section = farmTypesSection,
            position = 10
    )
    default boolean notifyFlower()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyAllotment",
            name = "Allotment Patches (~40 min)",
            description = "Notify when allotment patch timers expire. Growth time varies by crop.",
            section = farmTypesSection,
            position = 11
    )
    default boolean notifyAllotment()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyBush",
            name = "Bush Patches (160 min)",
            description = "Notify when bush patch timers expire.",
            section = farmTypesSection,
            position = 12
    )
    default boolean notifyBush()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyMushroom",
            name = "Mushroom Patch (4 hrs)",
            description = "Notify when mushroom patch timer expires.",
            section = farmTypesSection,
            position = 13
    )
    default boolean notifyMushroom()
    {
        return false;
    }

    @ConfigItem(
            keyName = "notifyBelladonna",
            name = "Belladonna Patch (8 hrs)",
            description = "Notify when belladonna patch timer expires.",
            section = farmTypesSection,
            position = 14
    )
    default boolean notifyBelladonna()
    {
        return false;
    }
}