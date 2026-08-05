package com.farmnotifier;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

@ConfigGroup("farmnotifier")
public interface FarmNotifierConfig extends Config
{
    // -------------------------------------------------------------------------
    // Sections
    // -------------------------------------------------------------------------

    @ConfigSection(
        name = "Discord",
        description = "Settings for the Discord webhook",
        position = 0
    )
    String discordSection = "discord";

    @ConfigSection(
        name = "Farm Run Types",
        description = "Toggle which farm run types send Discord notifications",
        position = 1
    )
    String farmTypesSection = "farmTypes";

    // -------------------------------------------------------------------------
    // Discord settings
    // -------------------------------------------------------------------------

    @ConfigItem(
        keyName = "webhookUrl",
        name = "Webhook URL",
        description = "Paste your Discord channel webhook URL here. "
            + "Create one in: Channel Settings → Integrations → Webhooks → New Webhook.",
        section = discordSection,
        position = 0,
        secret = true  // hides the value in the config panel UI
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
        keyName = "notifyOnlyWhenLoggedOut",
        name = "Only notify when offline",
        description = "If checked, Discord messages are only sent when you are NOT currently logged in. "
            + "Useful if you prefer the in-game sound alert while playing.",
        section = discordSection,
        position = 2
    )
    default boolean notifyOnlyWhenLoggedOut()
    {
        return false;
    }

    @ConfigItem(
        keyName = "sendTestMessage",
        name = "Send test message",
        description = "Toggle this on then off to fire a test webhook and confirm everything is connected.",
        section = discordSection,
        position = 3
    )
    default boolean sendTestMessage()
    {
        return false;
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
        name = "Hardwood Trees (varies)",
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
}
