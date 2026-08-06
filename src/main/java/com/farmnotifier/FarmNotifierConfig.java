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
    // Notification settings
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
            keyName = "sendScreenshotOnPlant",
            name = "Send screenshot when planting",
            description = "Attaches a screenshot of your game to the Discord message when a patch is planted.",
            section = notifySection,
            position = 1
    )
    default boolean sendScreenshotOnPlant()
    {
        return true;
    }

    @ConfigItem(
            keyName = "notifyBeforeReady",
            name = "Notify before patch is ready",
            description = "Send an early warning notification X minutes before a patch finishes growing.",
            section = notifySection,
            position = 2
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
            position = 3
    )
    default int minutesBefore()
    {
        return 10;
    }
}