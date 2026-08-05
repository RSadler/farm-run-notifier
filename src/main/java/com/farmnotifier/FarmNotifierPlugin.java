package com.farmnotifier;

import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.task.Schedule;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;
import okhttp3.*;

import javax.inject.Inject;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

@Slf4j
@PluginDescriptor(
    name = "Farm Run Notifier",
    description = "Sends a Discord notification when your farm runs are ready to harvest.",
    tags = {"farming", "discord", "notification", "timer", "herb", "tree"}
)
public class FarmNotifierPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "farmnotifier";

    /**
     * YOUR Firebase project ID — replace this with the project ID from
     * Firebase Console → Project Settings → General → Project ID.
     * This is the single central database all plugin users share.
     */
    private static final String FIREBASE_PROJECT_ID = "farm-runs";

    private static final String FIRESTORE_DOC_URL =
        "https://firestore.googleapis.com/v1/projects/" + FIREBASE_PROJECT_ID
        + "/databases/(default)/documents/farmtimers/%s";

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

    private final Map<FarmType, Instant> activeTimers = new EnumMap<>(FarmType.class);
    private final Map<FarmType, Instant> notifiedAt   = new EnumMap<>(FarmType.class);

    /** Auto-generated UUID that uniquely identifies this user in the database. */
    private String userKey;

    private FarmNotifierPanel panel;
    private NavigationButton navButton;

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    protected void startUp()
    {
        userKey = getOrCreateUserKey();
        loadTimersFromConfig();

        panel = new FarmNotifierPanel(this);

        navButton = NavigationButton.builder()
            .tooltip("Farm Run Notifier")
            .icon(loadIcon())
            .priority(7)
            .panel(panel)
            .build();

        clientToolbar.addNavigation(navButton);
        log.info("Farm Run Notifier started. User key: {}", userKey);
    }

    @Override
    protected void shutDown()
    {
        clientToolbar.removeNavigation(navButton);
        if (panel != null) panel.shutdown();
        activeTimers.clear();
        notifiedAt.clear();
    }

    // -------------------------------------------------------------------------
    // Local timer check — every 30 seconds
    // -------------------------------------------------------------------------

    @Schedule(period = 30, unit = ChronoUnit.SECONDS, asynchronous = true)
    public void checkTimers()
    {
        Instant now = Instant.now();

        for (FarmType type : FarmType.values())
        {
            Instant readyAt = activeTimers.get(type);
            if (readyAt == null || now.isBefore(readyAt)) continue;

            Instant alreadyNotified = notifiedAt.get(type);
            if (alreadyNotified != null && alreadyNotified.equals(readyAt)) continue;

            if (!isNotificationEnabled(type)) continue;

            if (config.notifyOnlyWhenLoggedOut()
                && client.getGameState() == GameState.LOGGED_IN) continue;

            notifiedAt.put(type, readyAt);
            sendWebhook(buildNotificationMessage(type, readyAt));
        }
    }

    // -------------------------------------------------------------------------
    // Config change listener
    // -------------------------------------------------------------------------

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        if (!event.getGroup().equals(CONFIG_GROUP)) return;

        if ("sendTestMessage".equals(event.getKey()) && "true".equals(event.getNewValue()))
        {
            sendWebhook(buildMention() + "🌿 Farm Run Notifier test message — webhook is working!");
        }

        // If the user updates their webhook URL or user ID, push the change to
        // Firebase so the cloud checker always has the latest values.
        if ("webhookUrl".equals(event.getKey()) || "discordUserId".equals(event.getKey()))
        {
            syncAllToFirebase();
        }
    }

    // -------------------------------------------------------------------------
    // Public API used by the panel
    // -------------------------------------------------------------------------

    public void startTimer(FarmType type)
    {
        Instant readyAt = Instant.now().plusSeconds(type.getGrowMinutes() * 60L);
        activeTimers.put(type, readyAt);
        notifiedAt.remove(type);

        configManager.setConfiguration(CONFIG_GROUP, type.configKey(),
            String.valueOf(readyAt.toEpochMilli()));

        syncAllToFirebase();

        log.debug("Timer started for {} — ready at {}",
            type.getDisplayName(), TIME_FMT.format(readyAt));
    }

    public void resetTimer(FarmType type)
    {
        activeTimers.remove(type);
        notifiedAt.remove(type);
        configManager.unsetConfiguration(CONFIG_GROUP, type.configKey());

        syncAllToFirebase();

        log.debug("Timer reset for {}", type.getDisplayName());
    }

    public void sendTestWebhook()
    {
        sendWebhook(buildMention() + "🌿 Farm Run Notifier test message — webhook is working!");
    }

    public Map<FarmType, Instant> getActiveTimers()
    {
        return Collections.unmodifiableMap(activeTimers);
    }

    // -------------------------------------------------------------------------
    // Firebase sync
    // -------------------------------------------------------------------------

    /**
     * Writes the complete current state to Firestore — all timer values plus
     * the user's Discord webhook URL and user ID.
     *
     * The cloud checker reads these values so it can send the correct
     * Discord notification for each user without any manual configuration.
     *
     * Security: documents are write-only from the public. Only the server-side
     * GitHub Actions service account can read them.
     */
    private void syncAllToFirebase()
    {
        if (FIREBASE_PROJECT_ID.equals("YOUR-FIREBASE-PROJECT-ID"))
        {
            log.debug("Firebase project ID not set — skipping cloud sync.");
            return;
        }

        String webhookUrl = config.webhookUrl();
        if (webhookUrl == null || webhookUrl.isBlank())
        {
            log.debug("No webhook URL configured — skipping cloud sync.");
            return;
        }

        // Build the Firestore fields JSON
        StringBuilder fields = new StringBuilder("{\"fields\":{");

        // Always write webhook URL and user ID so the checker has them
        fields.append("\"discord_webhook_url\":{\"stringValue\":\"")
              .append(escapeJson(webhookUrl)).append("\"},");

        String userId = config.discordUserId();
        fields.append("\"discord_user_id\":{\"stringValue\":\"")
              .append(userId != null ? escapeJson(userId) : "").append("\"},");

        // Write each farm type timer
        for (FarmType type : FarmType.values())
        {
            Instant readyAt = activeTimers.get(type);
            if (readyAt != null)
            {
                fields.append("\"").append(type.name()).append("\":")
                      .append("{\"integerValue\":\"").append(readyAt.toEpochMilli()).append("\"},");
            }
            else
            {
                fields.append("\"").append(type.name()).append("\":")
                      .append("{\"nullValue\":null},");
            }
        }

        // Remove trailing comma and close
        fields.deleteCharAt(fields.length() - 1);
        fields.append("}}");

        String url = String.format(FIRESTORE_DOC_URL, userKey);

        RequestBody body = RequestBody.create(
            MediaType.get("application/json; charset=utf-8"),
            fields.toString()
        );

        Request request = new Request.Builder()
            .url(url)
            .patch(body)
            .build();

        okHttpClient.newCall(request).enqueue(new Callback()
        {
            @Override
            public void onFailure(Call call, IOException e)
            {
                log.error("Firebase sync failed: {}", e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException
            {
                try (response)
                {
                    if (!response.isSuccessful())
                        log.error("Firebase PATCH HTTP {}: {}", response.code(), response.message());
                    else
                        log.debug("Firebase sync successful for user key: {}", userKey);
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // Discord webhook
    // -------------------------------------------------------------------------

    private void sendWebhook(String message)
    {
        String url = config.webhookUrl();
        if (url == null || url.isBlank())
        {
            log.warn("No Discord webhook URL configured.");
            return;
        }

        String json = "{\"content\": \"" + escapeJson(message) + "\"}";

        RequestBody body = RequestBody.create(
            MediaType.get("application/json; charset=utf-8"),
            json
        );

        Request request = new Request.Builder().url(url).post(body).build();

        okHttpClient.newCall(request).enqueue(new Callback()
        {
            @Override
            public void onFailure(Call call, IOException e)
            {
                log.error("Webhook failed: {}", e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException
            {
                try (response)
                {
                    if (!response.isSuccessful())
                        log.error("Webhook HTTP {}: {}", response.code(), response.message());
                }
            }
        });
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Returns a persistent UUID for this user, generating one if none exists.
     * Stored in ConfigManager so it survives restarts.
     */
    private String getOrCreateUserKey()
    {
        String existing = configManager.getConfiguration(CONFIG_GROUP, "userKey");
        if (existing != null && !existing.isBlank())
        {
            return existing.trim();
        }
        String newKey = UUID.randomUUID().toString();
        configManager.setConfiguration(CONFIG_GROUP, "userKey", newKey);
        log.info("Generated new Farm Run Notifier user key: {}", newKey);
        return newKey;
    }

    private void loadTimersFromConfig()
    {
        for (FarmType type : FarmType.values())
        {
            String raw = configManager.getConfiguration(CONFIG_GROUP, type.configKey());
            if (raw == null || raw.isBlank()) continue;
            try
            {
                activeTimers.put(type, Instant.ofEpochMilli(Long.parseLong(raw.trim())));
            }
            catch (NumberFormatException e)
            {
                log.warn("Bad saved timer for {}: {}", type.getDisplayName(), raw);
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
        return (userId != null && !userId.isBlank()) ? "<@" + userId.trim() + "> " : "";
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

    /** Escapes characters that would break a JSON string value. */
    private static String escapeJson(String s)
    {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private BufferedImage loadIcon()
    {
        try
        {
            return ImageUtil.loadImageResource(getClass(), "/skill_icons_small/farming.png");
        }
        catch (Exception e)
        {
            return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        }
    }

    @Provides
    FarmNotifierConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(FarmNotifierConfig.class);
    }
}
