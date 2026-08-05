package com.farmnotifier;

import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;  // fixed package
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.task.Schedule;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;
import okhttp3.*;

import javax.inject.Inject;
import javax.swing.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Farm Run Notifier — main plugin class.
 *
 * How it works:
 *  1. The sidebar panel shows a [Start] button for each farm type.
 *  2. When you finish a farm run, click [Start] — this stores "ready at = now + growMinutes"
 *     in ConfigManager so it survives log-outs and client restarts.
 *  3. Every 30 seconds, the plugin checks whether any stored timer has elapsed.
 *  4. If a timer fires and Discord is configured, it POSTs a webhook message.
 *  5. The sidebar panel shows a live countdown updated every second.
 */
@Slf4j
@PluginDescriptor(
    name = "Farm Run Notifier",
    description = "Sends a Discord notification when your farm runs are ready to harvest.",
    tags = {"farming", "discord", "notification", "timer", "herb", "tree"}
)
public class FarmNotifierPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "farmnotifier";

    private static final DateTimeFormatter TIME_FMT =
        DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    // -------------------------------------------------------------------------
    // Injected dependencies
    // -------------------------------------------------------------------------

    @Inject private Client client;
    @Inject private ClientToolbar clientToolbar;
    @Inject private ConfigManager configManager;
    @Inject private OkHttpClient okHttpClient;
    @Inject private FarmNotifierConfig config;

    // -------------------------------------------------------------------------
    // State
    // -------------------------------------------------------------------------

    // No @Getter here — we expose an unmodifiable view via getActiveTimers() below
    private final Map<FarmType, Instant> activeTimers = new EnumMap<>(FarmType.class);

    private final Map<FarmType, Instant> notifiedAt = new EnumMap<>(FarmType.class);

    private FarmNotifierPanel panel;
    private NavigationButton navButton;

    // -------------------------------------------------------------------------
    // Plugin lifecycle
    // -------------------------------------------------------------------------

    @Override
    protected void startUp()
    {
        loadTimersFromConfig();

        panel = new FarmNotifierPanel(this);

        BufferedImage icon = loadIcon();

        navButton = NavigationButton.builder()
            .tooltip("Farm Run Notifier")
            .icon(icon)
            .priority(7)
            .panel(panel)
            .build();

        clientToolbar.addNavigation(navButton);
        log.info("Farm Run Notifier started. Active timers loaded: {}", activeTimers.size());
    }

    @Override
    protected void shutDown()
    {
        clientToolbar.removeNavigation(navButton);
        if (panel != null)
        {
            panel.shutdown();
        }
        activeTimers.clear();
        notifiedAt.clear();
        log.info("Farm Run Notifier stopped.");
    }

    // -------------------------------------------------------------------------
    // Scheduled check — runs every 30 seconds
    // -------------------------------------------------------------------------

    @Schedule(period = 30, unit = ChronoUnit.SECONDS, asynchronous = true)
    public void checkTimers()
    {
        Instant now = Instant.now();

        for (FarmType type : FarmType.values())
        {
            Instant readyAt = activeTimers.get(type);
            if (readyAt == null)
            {
                continue;
            }

            if (now.isBefore(readyAt))
            {
                continue;
            }

            Instant alreadyNotified = notifiedAt.get(type);
            if (alreadyNotified != null && alreadyNotified.equals(readyAt))
            {
                continue;
            }

            if (!isNotificationEnabled(type))
            {
                continue;
            }

            if (config.notifyOnlyWhenLoggedOut() && client.getGameState() == GameState.LOGGED_IN)
            {
                continue;
            }

            notifiedAt.put(type, readyAt);
            sendWebhook(buildNotificationMessage(type, readyAt));
        }
    }

    // -------------------------------------------------------------------------
    // Config change listener — handles the "Send test message" toggle
    // -------------------------------------------------------------------------

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        if (!event.getGroup().equals(CONFIG_GROUP))
        {
            return;
        }

        if ("sendTestMessage".equals(event.getKey()) && "true".equals(event.getNewValue()))
        {
            sendWebhook(buildMention() + "🌿 Farm Run Notifier test message — webhook is working!");
        }
    }

    // -------------------------------------------------------------------------
    // Public API called by the panel
    // -------------------------------------------------------------------------

    public void startTimer(FarmType type)
    {
        Instant readyAt = Instant.now().plusSeconds(type.getGrowMinutes() * 60L);
        activeTimers.put(type, readyAt);
        notifiedAt.remove(type);

        configManager.setConfiguration(CONFIG_GROUP, type.configKey(),
            String.valueOf(readyAt.toEpochMilli()));

        log.debug("Timer started for {} — ready at {}", type.getDisplayName(),
            TIME_FMT.format(readyAt));
    }

    public void resetTimer(FarmType type)
    {
        activeTimers.remove(type);
        notifiedAt.remove(type);
        configManager.unsetConfiguration(CONFIG_GROUP, type.configKey());
        log.debug("Timer reset for {}", type.getDisplayName());
    }

    public void sendTestWebhook()
    {
        sendWebhook(buildMention() + "🌿 Farm Run Notifier test message — webhook is working!");
    }

    /** Returns an unmodifiable view of the active timers for the panel to read. */
    public Map<FarmType, Instant> getActiveTimers()
    {
        return Collections.unmodifiableMap(activeTimers);
    }

    // -------------------------------------------------------------------------
    // Discord webhook
    // -------------------------------------------------------------------------

    private void sendWebhook(String message)
    {
        String url = config.webhookUrl();
        if (url == null || url.isBlank())
        {
            log.warn("Discord webhook URL is not configured — skipping notification.");
            return;
        }

        String safeMessage = message.replace("\\", "\\\\").replace("\"", "\\\"");
        String json = "{\"content\": \"" + safeMessage + "\"}";

        RequestBody body = RequestBody.create(
                MediaType.get("application/json; charset=utf-8"),
                json
        );

        Request request = new Request.Builder()
            .url(url)
            .post(body)
            .build();

        okHttpClient.newCall(request).enqueue(new Callback()
        {
            @Override
            public void onFailure(Call call, IOException e)
            {
                log.error("Discord webhook request failed: {}", e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException
            {
                try (response)
                {
                    if (!response.isSuccessful())
                    {
                        log.error("Discord webhook returned HTTP {}: {}",
                            response.code(), response.message());
                    }
                    else
                    {
                        log.debug("Discord webhook sent successfully.");
                    }
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void loadTimersFromConfig()
    {
        for (FarmType type : FarmType.values())
        {
            String raw = configManager.getConfiguration(CONFIG_GROUP, type.configKey());
            if (raw == null || raw.isBlank())
            {
                continue;
            }
            try
            {
                long epochMillis = Long.parseLong(raw.trim());
                activeTimers.put(type, Instant.ofEpochMilli(epochMillis));
            }
            catch (NumberFormatException e)
            {
                log.warn("Could not parse saved timer for {}: '{}'", type.getDisplayName(), raw);
            }
        }
    }

    private String buildNotificationMessage(FarmType type, Instant readyAt)
    {
        return buildMention() + "🌿 **" + type.getDisplayName() + "** are ready to harvest! "
            + "(Timer expired at " + TIME_FMT.format(readyAt) + ")";
    }

    private String buildMention()
    {
        String userId = config.discordUserId();
        if (userId != null && !userId.isBlank())
        {
            return "<@" + userId.trim() + "> ";
        }
        return "";
    }

    private boolean isNotificationEnabled(FarmType type)
    {
        switch (type)
        {
            case HERB:          return config.notifyHerbs();
            case TREE:          return config.notifyTrees();
            case FRUIT_TREE:    return config.notifyFruitTrees();
            case HARDWOOD_TREE: return config.notifyHardwood();
            case SEAWEED:       return config.notifySeaweed();
            case CACTUS:        return config.notifyCactus();
            case CALQUAT:       return config.notifyCalquat();
            case CELASTRUS:     return config.notifyCelastrus();
            case REDWOOD:       return config.notifyRedwood();
            default:            return false;
        }
    }

    private BufferedImage loadIcon()
    {
        try
        {
            return ImageUtil.loadImageResource(getClass(), "/skill_icons_small/farming.png");
        }
        catch (Exception e)
        {
            log.debug("Could not load farming icon, using fallback.");
            return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        }
    }

    @Provides
    FarmNotifierConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(FarmNotifierConfig.class);
    }
}
