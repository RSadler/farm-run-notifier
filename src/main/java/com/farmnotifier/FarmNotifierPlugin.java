package com.farmnotifier;

import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.ChatMessage;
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
import java.util.*;

@Slf4j
@PluginDescriptor(
    name = "Farm Run Notifier",
    description = "Automatically detects farm runs and sends Discord notifications when patches are ready.",
    tags = {"farming", "discord", "notification", "timer", "herb", "tree"}
)
public class FarmNotifierPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "farmnotifier";

    /** Replace with your Firebase project ID from Firebase Console → Project Settings */
    private static final String FIREBASE_PROJECT_ID = "farm-runs";

    private static final String FIRESTORE_DOC_URL =
        "https://firestore.googleapis.com/v1/projects/" + FIREBASE_PROJECT_ID
        + "/databases/(default)/documents/farmtimers/%s";

    private static final DateTimeFormatter TIME_FMT =
        DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    // -------------------------------------------------------------------------
    // Patch location lookup — WorldPoint → patch name
    // Coordinates are the centre tile of each patch.
    // -------------------------------------------------------------------------

    private static final Map<WorldPoint, String> PATCH_LOCATIONS = new LinkedHashMap<>();

    static
    {
        // Herb patches
        PATCH_LOCATIONS.put(new WorldPoint(3058, 3311, 0), "Falador");
        PATCH_LOCATIONS.put(new WorldPoint(2813, 3464, 0), "Catherby");
        PATCH_LOCATIONS.put(new WorldPoint(2670, 3374, 0), "Ardougne");
        PATCH_LOCATIONS.put(new WorldPoint(3600, 3524, 0), "Canifis");
        PATCH_LOCATIONS.put(new WorldPoint(2828, 3693, 0), "Trollheim");
        PATCH_LOCATIONS.put(new WorldPoint(1737, 3555, 0), "Hosidius");
        PATCH_LOCATIONS.put(new WorldPoint(2848, 3934, 0), "Weiss");
        PATCH_LOCATIONS.put(new WorldPoint(1238, 3731, 0), "Farming Guild");
        PATCH_LOCATIONS.put(new WorldPoint(3788, 2836, 0), "Harmony Island");

        // Tree patches
        PATCH_LOCATIONS.put(new WorldPoint(3193, 3231, 0), "Lumbridge");
        PATCH_LOCATIONS.put(new WorldPoint(3004, 3373, 0), "Falador Park");
        PATCH_LOCATIONS.put(new WorldPoint(3228, 3459, 0), "Varrock");
        PATCH_LOCATIONS.put(new WorldPoint(2936, 3438, 0), "Taverley");
        PATCH_LOCATIONS.put(new WorldPoint(2477, 3416, 0), "Gnome Stronghold");

        // Fruit tree patches
        PATCH_LOCATIONS.put(new WorldPoint(2490, 3446, 0), "Gnome Stronghold (fruit)");
        PATCH_LOCATIONS.put(new WorldPoint(2860, 3432, 0), "Catherby (fruit)");
        PATCH_LOCATIONS.put(new WorldPoint(2765, 3213, 0), "Brimhaven");
        PATCH_LOCATIONS.put(new WorldPoint(2343, 3162, 0), "Lleyta");
        PATCH_LOCATIONS.put(new WorldPoint(2490, 3179, 0), "Tree Gnome Village");
        PATCH_LOCATIONS.put(new WorldPoint(1243, 3759, 0), "Farming Guild (fruit)");

        // Other
        PATCH_LOCATIONS.put(new WorldPoint(2799, 3103, 0), "Brimhaven (cactus)");
        PATCH_LOCATIONS.put(new WorldPoint(3315, 3203, 0), "Al Kharid (cactus)");
        PATCH_LOCATIONS.put(new WorldPoint(2966, 2977, 0), "Zeah (seaweed)");
    }

    // -------------------------------------------------------------------------
    // Plant keyword detection — maps message keywords to FarmType
    // -------------------------------------------------------------------------

    /** Returns the FarmType detected from a planting chat message, or null if unrecognised. */
    private static FarmType detectFarmType(String msg)
    {
        // Herbs — all have "seed" in the message
        if (containsAny(msg,
            "guam seed", "marrentill seed", "tarromin seed", "harralander seed",
            "ranarr seed", "toadflax seed", "irit seed", "avantoe seed",
            "kwuarm seed", "snapdragon seed", "cadantine seed", "lantadyme seed",
            "dwarf weed seed", "torstol seed", "bloodweed seed", "wergali seed"))
            return FarmType.HERB;

        // Trees
        if (containsAny(msg, "oak sapling", "willow sapling", "maple sapling",
            "yew sapling", "magic sapling"))
            return FarmType.TREE;

        // Fruit trees
        if (containsAny(msg, "apple sapling", "banana sapling", "orange sapling",
            "curry sapling", "pineapple sapling", "papaya sapling",
            "palm sapling", "dragonfruit sapling"))
            return FarmType.FRUIT_TREE;

        // Hardwood
        if (containsAny(msg, "teak sapling", "mahogany sapling"))
            return FarmType.HARDWOOD_TREE;

        // Others
        if (msg.contains("giant seaweed"))    return FarmType.SEAWEED;
        if (msg.contains("cactus seed"))      return FarmType.CACTUS;
        if (msg.contains("calquat sapling"))  return FarmType.CALQUAT;
        if (msg.contains("celastrus sapling"))return FarmType.CELASTRUS;
        if (msg.contains("redwood sapling"))  return FarmType.REDWOOD;

        return null;
    }

    private static boolean containsAny(String text, String... keywords)
    {
        for (String kw : keywords)
        {
            if (text.contains(kw)) return true;
        }
        return false;
    }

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
    // Auto-detect planting from chat messages
    // -------------------------------------------------------------------------

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        // Planting messages come through as GAMEMESSAGE or SPAM
        if (event.getType() != ChatMessageType.GAMEMESSAGE
            && event.getType() != ChatMessageType.SPAM)
            return;

        String msg = event.getMessage().toLowerCase();

        // All planting messages start with "you plant the"
        if (!msg.contains("you plant the")) return;

        FarmType type = detectFarmType(msg);
        if (type == null) return;

        // Find out which patch location the player is nearest to
        String location = findNearestPatchName();
        startTimer(type, location);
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
            sendWebhook(buildReadyMessage(type, readyAt));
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

        if ("webhookUrl".equals(event.getKey()) || "discordUserId".equals(event.getKey()))
        {
            syncAllToFirebase();
        }
    }

    // -------------------------------------------------------------------------
    // Public API used by the panel
    // -------------------------------------------------------------------------

    /** Called by the sidebar panel Start button — no location known. */
    public void startTimer(FarmType type)
    {
        startTimer(type, null);
    }

    /** Called internally when auto-detection fires, with an optional patch location. */
    public void startTimer(FarmType type, String location)
    {
        Instant readyAt = Instant.now().plusSeconds(type.getGrowMinutes() * 60L);
        activeTimers.put(type, readyAt);
        notifiedAt.remove(type);

        configManager.setConfiguration(CONFIG_GROUP, type.configKey(),
            String.valueOf(readyAt.toEpochMilli()));

        syncAllToFirebase();

        // Announce the start to Discord
        String locationPart = (location != null && !location.isBlank())
            ? " at **" + location + "**" : "";
        sendWebhook(buildMention()
            + "🌱 **" + type.getDisplayName() + "** planted" + locationPart
            + " — ready at " + TIME_FMT.format(readyAt) + ".");

        log.debug("Timer started for {} (location: {}) — ready at {}",
            type.getDisplayName(), location, TIME_FMT.format(readyAt));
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
    // Location helper
    // -------------------------------------------------------------------------

    /**
     * Finds the name of the nearest known farming patch to the player's
     * current position. Returns null if no patch is within 15 tiles,
     * or if the player is not logged in.
     */
    private String findNearestPatchName()
    {
        if (client.getGameState() != GameState.LOGGED_IN) return null;
        if (client.getLocalPlayer() == null) return null;

        WorldPoint playerPos = client.getLocalPlayer().getWorldLocation();
        String nearest = null;
        int nearestDist = Integer.MAX_VALUE;

        for (Map.Entry<WorldPoint, String> entry : PATCH_LOCATIONS.entrySet())
        {
            int dist = entry.getKey().distanceTo(playerPos);
            if (dist < nearestDist)
            {
                nearestDist = dist;
                nearest = entry.getValue();
            }
        }

        // Only return a location if we're within 15 tiles of a known patch
        return nearestDist <= 15 ? nearest : null;
    }

    // -------------------------------------------------------------------------
    // Firebase sync
    // -------------------------------------------------------------------------

    private void syncAllToFirebase()
    {
        String webhookUrl = config.webhookUrl();
        if (webhookUrl == null || webhookUrl.isBlank()) return;

        StringBuilder fields = new StringBuilder("{\"fields\":{");

        fields.append("\"discord_webhook_url\":{\"stringValue\":\"")
              .append(escapeJson(webhookUrl)).append("\"},");

        String userId = config.discordUserId();
        fields.append("\"discord_user_id\":{\"stringValue\":\"")
              .append(userId != null ? escapeJson(userId) : "").append("\"},");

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

        fields.deleteCharAt(fields.length() - 1);
        fields.append("}}");

        String url = String.format(FIRESTORE_DOC_URL, userKey);

        RequestBody body = RequestBody.create(
            MediaType.get("application/json; charset=utf-8"),
            fields.toString()
        );

        Request request = new Request.Builder().url(url).patch(body).build();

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
        if (url == null || url.isBlank()) return;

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

    private String buildReadyMessage(FarmType type, Instant readyAt)
    {
        return buildMention() + "🌿 **" + type.getDisplayName() + "** are ready to harvest! "
            + "(Timer expired at " + TIME_FMT.format(readyAt) + ")";
    }

    private String buildMention()
    {
        String userId = config.discordUserId();
        return (userId != null && !userId.isBlank()) ? "<@" + userId.trim() + "> " : "";
    }

    private String getOrCreateUserKey()
    {
        String existing = configManager.getConfiguration(CONFIG_GROUP, "userKey");
        if (existing != null && !existing.isBlank()) return existing.trim();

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
