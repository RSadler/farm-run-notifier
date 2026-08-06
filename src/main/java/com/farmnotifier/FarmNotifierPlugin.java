package com.farmnotifier;

import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.Getter;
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
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.DrawManager;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.util.ImageUtil;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

@Slf4j
@PluginDescriptor(
        name = "Farm Run Notifier",
        description = "Tracks farm run timers and sends Discord notifications when patches are ready to harvest.",
        tags = {"farming", "discord", "notification", "timer", "herb", "tree", "allotment", "hops"}
)
public class FarmNotifierPlugin extends Plugin
{
    // -------------------------------------------------------------------------
    // Constants
    // -------------------------------------------------------------------------

    private static final String FIREBASE_PROJECT_ID = "farm-runs";
    private static final String CONFIG_GROUP = "farmnotifier";
    private static final int NEARBY_TILES = 15;

    // -------------------------------------------------------------------------
    // Patch health status
    // -------------------------------------------------------------------------

    public enum HealthStatus { HEALTHY, DISEASED, DEAD }

    // -------------------------------------------------------------------------
    // Per-patch state
    // -------------------------------------------------------------------------

    public static class PatchState
    {
        public final String patchKey;      // e.g. "falador_herb"
        public final String displayName;   // e.g. "Falador Herb Patch"
        public final FarmType farmType;
        public long readyAt;               // epoch ms; 0 = no active timer
        public HealthStatus health = HealthStatus.HEALTHY;
        public boolean warningSent = false;

        public PatchState(String patchKey, String displayName, FarmType farmType)
        {
            this.patchKey = patchKey;
            this.displayName = displayName;
            this.farmType = farmType;
        }

        public boolean isActive() { return readyAt > 0; }
    }

    // -------------------------------------------------------------------------
    // Patch registry — every known farming patch in the game
    // -------------------------------------------------------------------------

    /** Maps WorldPoint → patchKey */
    private static final Map<WorldPoint, String> LOCATION_INDEX = new HashMap<>();

    /** Maps patchKey → PatchState (definition + live state) */
    @Getter
    private final Map<String, PatchState> patchRegistry = new LinkedHashMap<>();

    static
    {
        // Format: register(WorldPoint, patchKey, displayName, FarmType)
        // Herb patches
        reg(3058, 3307, "falador_herb",        "Falador Herb Patch",         FarmType.HERB);
        reg(2670, 3374, "ardougne_herb",       "Ardougne Herb Patch",        FarmType.HERB);
        reg(2813, 3463, "catherby_herb",       "Catherby Herb Patch",        FarmType.HERB);
        reg(3600, 3525, "morytania_herb",      "Morytania Herb Patch",       FarmType.HERB);
        reg(1738, 3552, "hosidius_herb",       "Hosidius Herb Patch",        FarmType.HERB);
        reg(2826, 3694, "troll_herb",          "Troll Stronghold Herb Patch",FarmType.HERB);
        reg(2848, 3934, "weiss_herb",          "Weiss Herb Patch",           FarmType.HERB);
        reg(1238, 3726, "guild_herb",          "Farming Guild Herb Patch",   FarmType.HERB);

        // Tree patches
        reg(3193, 3231, "lumbridge_tree",      "Lumbridge Tree Patch",       FarmType.TREE);
        reg(3228, 3459, "varrock_tree",        "Varrock Tree Patch",         FarmType.TREE);
        reg(2994, 3317, "falador_tree",        "Falador Tree Patch",         FarmType.TREE);
        reg(2936, 3436, "taverley_tree",       "Taverley Tree Patch",        FarmType.TREE);
        reg(2477, 3416, "gnome_tree",          "Gnome Stronghold Tree Patch",FarmType.TREE);
        reg(1232, 3740, "guild_tree",          "Farming Guild Tree Patch",   FarmType.TREE);

        // Fruit tree patches
        reg(2472, 3444, "gnome_fruit",         "Gnome Stronghold Fruit Tree",FarmType.FRUIT_TREE);
        reg(2860, 3432, "catherby_fruit",      "Catherby Fruit Tree Patch",  FarmType.FRUIT_TREE);
        reg(2765, 3213, "brimhaven_fruit",     "Brimhaven Fruit Tree Patch", FarmType.FRUIT_TREE);
        reg(2343, 3161, "lleyta_fruit",        "Lleyta Fruit Tree Patch",    FarmType.FRUIT_TREE);
        reg(2490, 3178, "village_fruit",       "Tree Gnome Village Fruit Tree",FarmType.FRUIT_TREE);
        reg(1242, 3758, "guild_fruit",         "Farming Guild Fruit Tree",   FarmType.FRUIT_TREE);

        // Hardwood tree patches (Fossil Island + Mos Le'Harmless)
        reg(3722, 3807, "fossil_hardwood_1",   "Fossil Island Hardwood (1)", FarmType.HARDWOOD_TREE);
        reg(3729, 3807, "fossil_hardwood_2",   "Fossil Island Hardwood (2)", FarmType.HARDWOOD_TREE);
        reg(3744, 2973, "harmony_hardwood",    "Mos Le'Harmless Hardwood",   FarmType.HARDWOOD_TREE);

        // Seaweed patches (underwater Fossil Island)
        reg(3741, 10273, "fossil_seaweed_1",   "Fossil Island Seaweed (1)",  FarmType.SEAWEED);
        reg(3739, 10273, "fossil_seaweed_2",   "Fossil Island Seaweed (2)",  FarmType.SEAWEED);

        // Cactus patches
        reg(3312, 3201, "alkharid_cactus",     "Al Kharid Cactus Patch",     FarmType.CACTUS);
        reg(1265, 3740, "guild_cactus",        "Farming Guild Cactus Patch", FarmType.CACTUS);

        // Calquat
        reg(2796, 3101, "taibwo_calquat",      "Tai Bwo Wannai Calquat",     FarmType.CALQUAT);

        // Crystal tree
        reg(3295, 6049, "prifddinas_crystal",  "Prifddinas Crystal Tree",    FarmType.CRYSTAL_TREE);

        // Celastrus
        reg(1244, 3759, "guild_celastrus",     "Farming Guild Celastrus",    FarmType.CELASTRUS);

        // Redwood
        reg(1236, 3758, "guild_redwood",       "Farming Guild Redwood",      FarmType.REDWOOD);

        // Hops patches
        reg(3227, 3315, "lumbridge_hops",      "Lumbridge Hops Patch",       FarmType.HOPS);
        reg(2574, 3102, "yanille_hops",        "Yanille Hops Patch",         FarmType.HOPS);
        reg(2667, 3523, "seers_hops",          "Seers Village Hops Patch",   FarmType.HOPS);
        reg(2810, 3336, "entrana_hops",        "Entrana Hops Patch",         FarmType.HOPS);

        // Flower patches
        reg(2976, 3313, "rimmington_flower",   "Rimmington Flower Patch",    FarmType.FLOWER);
        reg(2662, 3375, "ardougne_flower",     "Ardougne Flower Patch",      FarmType.FLOWER);
        reg(3057, 3308, "falador_flower",      "Falador Flower Patch",       FarmType.FLOWER);
        reg(2809, 3462, "catherby_flower",     "Catherby Flower Patch",      FarmType.FLOWER);
        reg(3601, 3523, "morytania_flower",    "Morytania Flower Patch",     FarmType.FLOWER);
        reg(1261, 3729, "guild_flower",        "Farming Guild Flower Patch", FarmType.FLOWER);

        // Allotment patches (representative centre of each location)
        reg(2975, 3314, "rimmington_allot",    "Rimmington Allotment",       FarmType.ALLOTMENT);
        reg(3082, 3259, "draynor_allot",       "Draynor Allotment",          FarmType.ALLOTMENT);
        reg(3056, 3309, "falador_allot",       "Falador Allotment",          FarmType.ALLOTMENT);
        reg(2663, 3374, "ardougne_allot",      "Ardougne Allotment",         FarmType.ALLOTMENT);
        reg(2808, 3465, "catherby_allot",      "Catherby Allotment",         FarmType.ALLOTMENT);
        reg(3599, 3523, "morytania_allot",     "Morytania Allotment",        FarmType.ALLOTMENT);
        reg(1271, 3729, "guild_allot",         "Farming Guild Allotment",    FarmType.ALLOTMENT);
        reg(3794, 2836, "harmony_allot",       "Harmony Island Allotment",   FarmType.ALLOTMENT);

        // Bush patches
        reg(2974, 3315, "rimmington_bush",     "Rimmington Bush Patch",      FarmType.BUSH);
        reg(2664, 3374, "ardougne_bush",       "Ardougne Bush Patch",        FarmType.BUSH);
        reg(2590, 3863, "etceteria_bush",      "Etceteria Bush Patch",       FarmType.BUSH);
        reg(3228, 3458, "varrock_bush",        "Varrock Bush Patch",         FarmType.BUSH);
        reg(1231, 3732, "guild_bush",          "Farming Guild Bush Patch",   FarmType.BUSH);

        // Mushroom
        reg(3452, 3473, "morytania_mushroom",  "Morytania Mushroom Patch",   FarmType.MUSHROOM);

        // Belladonna
        reg(3088, 3358, "draynor_belladonna",  "Draynor Manor Belladonna",   FarmType.BELLADONNA);
    }

    /** Registers a patch in both the registry and location index. */
    private static void reg(int x, int y, String key, String name, FarmType type)
    {
        reg(x, y, 0, key, name, type);
    }

    private static void reg(int x, int y, int plane, String key, String name, FarmType type)
    {
        LOCATION_INDEX.put(new WorldPoint(x, y, plane), key);
        // PatchState will be populated per-instance in startUp()
        // We store a prototype here so the registry order is correct.
        // Actual instances created in startUp().
    }

    // -------------------------------------------------------------------------
    // Plant keyword → FarmType detection
    // -------------------------------------------------------------------------

    private static final Map<String, FarmType> PLANT_KEYWORDS = new HashMap<>();
    static
    {
        // Herbs
        for (String s : new String[]{
                "ranarr", "snapdragon", "toadflax", "kwuarm", "cadantine", "lantadyme",
                "dwarf weed", "avantoe", "irit", "harralander", "guam", "marrentill",
                "tarromin", "torstol", "bloodweed", "spirit weed", "arbuck", "wergali",
                "kronos", "golpar", "herb seed"
        }) PLANT_KEYWORDS.put(s, FarmType.HERB);

        // Trees
        for (String s : new String[]{"oak sapling", "willow sapling", "maple sapling",
                "yew sapling", "magic sapling"})
            PLANT_KEYWORDS.put(s, FarmType.TREE);

        // Fruit trees
        for (String s : new String[]{"apple", "banana", "orange", "curry", "pineapple",
                "papaya", "palm", "dragonfruit"})
            PLANT_KEYWORDS.put(s, FarmType.FRUIT_TREE);

        // Hardwood
        for (String s : new String[]{"teak", "mahogany"})
            PLANT_KEYWORDS.put(s, FarmType.HARDWOOD_TREE);

        // Seaweed
        PLANT_KEYWORDS.put("seaweed spore", FarmType.SEAWEED);
        PLANT_KEYWORDS.put("giant seaweed", FarmType.SEAWEED);

        // Hops
        for (String s : new String[]{"barley", "hammerstone", "asgarnian", "jute",
                "yanillian", "krandorian", "wildblood"})
            PLANT_KEYWORDS.put(s, FarmType.HOPS);

        // Flowers
        for (String s : new String[]{"marigold", "rosemary", "nasturtium", "woad", "limpwurt"})
            PLANT_KEYWORDS.put(s, FarmType.FLOWER);

        // Allotments
        for (String s : new String[]{"potato", "onion", "cabbage", "tomato", "sweetcorn",
                "strawberry", "watermelon", "snape grass"})
            PLANT_KEYWORDS.put(s, FarmType.ALLOTMENT);

        // Bushes
        for (String s : new String[]{"redberry", "cadavaberry", "dwellberry", "jangerberry",
                "whiteberry", "poison ivy"})
            PLANT_KEYWORDS.put(s, FarmType.BUSH);

        // Specific patches
        PLANT_KEYWORDS.put("mushroom spore", FarmType.MUSHROOM);
        PLANT_KEYWORDS.put("morchella", FarmType.MUSHROOM);
        PLANT_KEYWORDS.put("belladonna", FarmType.BELLADONNA);
        PLANT_KEYWORDS.put("nightshade", FarmType.BELLADONNA);
        PLANT_KEYWORDS.put("cactus seed", FarmType.CACTUS);
        PLANT_KEYWORDS.put("calquat", FarmType.CALQUAT);
        PLANT_KEYWORDS.put("crystal sapling", FarmType.CRYSTAL_TREE);
        PLANT_KEYWORDS.put("celastrus", FarmType.CELASTRUS);
        PLANT_KEYWORDS.put("redwood sapling", FarmType.REDWOOD);
    }

    // -------------------------------------------------------------------------
    // Injected dependencies
    // -------------------------------------------------------------------------

    @Inject private Client client;
    @Inject private ClientToolbar clientToolbar;
    @Inject private ConfigManager configManager;
    @Inject private FarmNotifierConfig config;
    @Inject private OkHttpClient okHttpClient;
    @Inject private DrawManager drawManager;

    private FarmNotifierPanel panel;
    private NavigationButton navButton;
    private javax.swing.Timer swingTimer;
    private String userKey;

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @Override
    protected void startUp()
    {
        userKey = getOrCreateUserKey();

        // Populate patch registry instances
        // We define an ordered list so the panel shows patches in logical order.
        buildRegistry();

        // Load saved state from ConfigManager
        loadSavedState();

        // Build sidebar panel
        panel = new FarmNotifierPanel(this, config);
        final BufferedImage icon = ImageUtil.loadImageResource(getClass(), "/farming_icon.png");
        navButton = NavigationButton.builder()
                .tooltip("Farm Run Notifier")
                .icon(icon)
                .priority(6)
                .panel(panel)
                .build();
        clientToolbar.addNavigation(navButton);

        // Tick every second to update countdown labels and check warnings
        swingTimer = new javax.swing.Timer(1000, e -> onTick());
        swingTimer.start();

        log.info("Farm Run Notifier started. User key: {}", userKey);
    }

    @Override
    protected void shutDown()
    {
        if (swingTimer != null)
        {
            swingTimer.stop();
        }
        clientToolbar.removeNavigation(navButton);
        saveAllState();
        log.info("Farm Run Notifier stopped.");
    }

    // -------------------------------------------------------------------------
    // Registry builder
    // -------------------------------------------------------------------------

    private void buildRegistry()
    {
        patchRegistry.clear();
        // Register in display order by iterating through the location index
        // We use the static block's ordering by re-enumerating known keys.
        registerPatch("falador_herb",        "Falador Herb Patch",          FarmType.HERB);
        registerPatch("ardougne_herb",       "Ardougne Herb Patch",         FarmType.HERB);
        registerPatch("catherby_herb",       "Catherby Herb Patch",         FarmType.HERB);
        registerPatch("morytania_herb",      "Morytania Herb Patch",        FarmType.HERB);
        registerPatch("hosidius_herb",       "Hosidius Herb Patch",         FarmType.HERB);
        registerPatch("troll_herb",          "Troll Stronghold Herb Patch", FarmType.HERB);
        registerPatch("weiss_herb",          "Weiss Herb Patch",            FarmType.HERB);
        registerPatch("guild_herb",          "Farming Guild Herb Patch",    FarmType.HERB);

        registerPatch("lumbridge_tree",      "Lumbridge Tree Patch",        FarmType.TREE);
        registerPatch("varrock_tree",        "Varrock Tree Patch",          FarmType.TREE);
        registerPatch("falador_tree",        "Falador Tree Patch",          FarmType.TREE);
        registerPatch("taverley_tree",       "Taverley Tree Patch",         FarmType.TREE);
        registerPatch("gnome_tree",          "Gnome Stronghold Tree Patch", FarmType.TREE);
        registerPatch("guild_tree",          "Farming Guild Tree Patch",    FarmType.TREE);

        registerPatch("gnome_fruit",         "Gnome Stronghold Fruit Tree", FarmType.FRUIT_TREE);
        registerPatch("catherby_fruit",      "Catherby Fruit Tree Patch",   FarmType.FRUIT_TREE);
        registerPatch("brimhaven_fruit",     "Brimhaven Fruit Tree Patch",  FarmType.FRUIT_TREE);
        registerPatch("lleyta_fruit",        "Lleyta Fruit Tree Patch",     FarmType.FRUIT_TREE);
        registerPatch("village_fruit",       "Tree Gnome Village Fruit Tree",FarmType.FRUIT_TREE);
        registerPatch("guild_fruit",         "Farming Guild Fruit Tree",    FarmType.FRUIT_TREE);

        registerPatch("fossil_hardwood_1",   "Fossil Island Hardwood (1)",  FarmType.HARDWOOD_TREE);
        registerPatch("fossil_hardwood_2",   "Fossil Island Hardwood (2)",  FarmType.HARDWOOD_TREE);
        registerPatch("harmony_hardwood",    "Mos Le'Harmless Hardwood",    FarmType.HARDWOOD_TREE);

        registerPatch("fossil_seaweed_1",    "Fossil Island Seaweed (1)",   FarmType.SEAWEED);
        registerPatch("fossil_seaweed_2",    "Fossil Island Seaweed (2)",   FarmType.SEAWEED);

        registerPatch("alkharid_cactus",     "Al Kharid Cactus Patch",      FarmType.CACTUS);
        registerPatch("guild_cactus",        "Farming Guild Cactus Patch",  FarmType.CACTUS);

        registerPatch("taibwo_calquat",      "Tai Bwo Wannai Calquat",      FarmType.CALQUAT);
        registerPatch("prifddinas_crystal",  "Prifddinas Crystal Tree",     FarmType.CRYSTAL_TREE);
        registerPatch("guild_celastrus",     "Farming Guild Celastrus",     FarmType.CELASTRUS);
        registerPatch("guild_redwood",       "Farming Guild Redwood",       FarmType.REDWOOD);

        registerPatch("lumbridge_hops",      "Lumbridge Hops Patch",        FarmType.HOPS);
        registerPatch("yanille_hops",        "Yanille Hops Patch",          FarmType.HOPS);
        registerPatch("seers_hops",          "Seers Village Hops Patch",    FarmType.HOPS);
        registerPatch("entrana_hops",        "Entrana Hops Patch",          FarmType.HOPS);

        registerPatch("rimmington_flower",   "Rimmington Flower Patch",     FarmType.FLOWER);
        registerPatch("ardougne_flower",     "Ardougne Flower Patch",       FarmType.FLOWER);
        registerPatch("falador_flower",      "Falador Flower Patch",        FarmType.FLOWER);
        registerPatch("catherby_flower",     "Catherby Flower Patch",       FarmType.FLOWER);
        registerPatch("morytania_flower",    "Morytania Flower Patch",      FarmType.FLOWER);
        registerPatch("guild_flower",        "Farming Guild Flower Patch",  FarmType.FLOWER);

        registerPatch("rimmington_allot",    "Rimmington Allotment",        FarmType.ALLOTMENT);
        registerPatch("draynor_allot",       "Draynor Allotment",           FarmType.ALLOTMENT);
        registerPatch("falador_allot",       "Falador Allotment",           FarmType.ALLOTMENT);
        registerPatch("ardougne_allot",      "Ardougne Allotment",          FarmType.ALLOTMENT);
        registerPatch("catherby_allot",      "Catherby Allotment",          FarmType.ALLOTMENT);
        registerPatch("morytania_allot",     "Morytania Allotment",         FarmType.ALLOTMENT);
        registerPatch("guild_allot",         "Farming Guild Allotment",     FarmType.ALLOTMENT);
        registerPatch("harmony_allot",       "Harmony Island Allotment",    FarmType.ALLOTMENT);

        registerPatch("rimmington_bush",     "Rimmington Bush Patch",       FarmType.BUSH);
        registerPatch("ardougne_bush",       "Ardougne Bush Patch",         FarmType.BUSH);
        registerPatch("etceteria_bush",      "Etceteria Bush Patch",        FarmType.BUSH);
        registerPatch("varrock_bush",        "Varrock Bush Patch",          FarmType.BUSH);
        registerPatch("guild_bush",          "Farming Guild Bush Patch",    FarmType.BUSH);

        registerPatch("morytania_mushroom",  "Morytania Mushroom Patch",    FarmType.MUSHROOM);
        registerPatch("draynor_belladonna",  "Draynor Manor Belladonna",    FarmType.BELLADONNA);
    }

    private void registerPatch(String key, String name, FarmType type)
    {
        patchRegistry.put(key, new PatchState(key, name, type));
    }

    // -------------------------------------------------------------------------
    // State persistence (ConfigManager)
    // -------------------------------------------------------------------------

    private void loadSavedState()
    {
        for (PatchState ps : patchRegistry.values())
        {
            String readyStr = configManager.getConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_ready");
            if (readyStr != null)
            {
                try { ps.readyAt = Long.parseLong(readyStr); } catch (NumberFormatException ignored) {}
            }
            String healthStr = configManager.getConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_health");
            if (healthStr != null)
            {
                try { ps.health = HealthStatus.valueOf(healthStr); } catch (IllegalArgumentException ignored) {}
            }
            String warnedStr = configManager.getConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_warned");
            ps.warningSent = "true".equals(warnedStr);
        }
    }

    private void savePatchState(PatchState ps)
    {
        if (ps.readyAt > 0)
        {
            configManager.setConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_ready", ps.readyAt);
            configManager.setConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_health", ps.health.name());
            configManager.setConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_warned", ps.warningSent);
        }
        else
        {
            configManager.unsetConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_ready");
            configManager.unsetConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_health");
            configManager.unsetConfiguration(CONFIG_GROUP, "p_" + ps.patchKey + "_warned");
        }
    }

    private void saveAllState()
    {
        for (PatchState ps : patchRegistry.values())
        {
            savePatchState(ps);
        }
    }

    // -------------------------------------------------------------------------
    // Chat message handling
    // -------------------------------------------------------------------------

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        ChatMessageType type = event.getType();
        if (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM
                && type != ChatMessageType.MESBOX)
        {
            return;
        }

        String msg = event.getMessage().toLowerCase().replaceAll("<[^>]+>", "");

        // --- Planting detection ---
        if (msg.contains("you plant") || msg.contains("you pot the"))
        {
            FarmType ft = detectFarmType(msg);
            if (ft != null)
            {
                PatchState ps = findNearestPatch(ft);
                if (ps != null)
                {
                    startPatchTimer(ps);
                }
            }
        }

        // --- Harvest / clear detection ---
        else if (isHarvestMessage(msg))
        {
            // Try to detect farm type from message content
            FarmType ft = detectFarmType(msg);
            PatchState ps = null;
            if (ft != null)
            {
                ps = findNearestPatch(ft);
            }
            else
            {
                ps = findNearestActivePatch();
            }
            if (ps != null && ps.isActive())
            {
                clearPatchTimer(ps, true);
            }
        }

        // --- Health change detection ---
        else if (msg.contains("is diseased") || msg.contains("has become diseased"))
        {
            PatchState ps = findNearestActivePatch();
            if (ps != null)
            {
                updatePatchHealth(ps, HealthStatus.DISEASED);
            }
        }
        else if (msg.contains("has died") || msg.contains("the crop has died"))
        {
            PatchState ps = findNearestActivePatch();
            if (ps != null)
            {
                updatePatchHealth(ps, HealthStatus.DEAD);
                clearPatchTimer(ps, false);
            }
        }
        else if (msg.contains("has been cured") || msg.contains("is healthy")
                || msg.contains("growing well") || msg.contains("you cure"))
        {
            PatchState ps = findNearestActivePatch();
            if (ps != null && ps.health == HealthStatus.DISEASED)
            {
                updatePatchHealth(ps, HealthStatus.HEALTHY);
            }
        }
    }

    private boolean isHarvestMessage(String msg)
    {
        return msg.contains("you harvest")
                || msg.contains("you've cleared")
                || msg.contains("you clear the")
                || msg.contains("successfully completed")
                || msg.contains("the patch has been cleared");
    }

    // -------------------------------------------------------------------------
    // Periodic tick (every second via Swing timer)
    // -------------------------------------------------------------------------

    private void onTick()
    {
        long now = System.currentTimeMillis();

        for (PatchState ps : patchRegistry.values())
        {
            if (!ps.isActive()) continue;

            // Fire ready notification
            if (now >= ps.readyAt)
            {
                if (isNotifyEnabled(ps.farmType))
                {
                    boolean loggedIn = client.getGameState() == GameState.LOGGED_IN;
                    if (!config.notifyOnlyWhenLoggedOut() || !loggedIn)
                    {
                        sendDiscordWebhook(buildReadyMessage(ps));
                    }
                }
                clearPatchTimer(ps, false);
                continue;
            }

            // Fire warning notification (before ready)
            if (config.notifyBeforeReady() && !ps.warningSent)
            {
                long warningAt = ps.readyAt - (long) config.minutesBefore() * 60_000L;
                if (now >= warningAt)
                {
                    if (isNotifyEnabled(ps.farmType))
                    {
                        boolean loggedIn = client.getGameState() == GameState.LOGGED_IN;
                        if (!config.notifyOnlyWhenLoggedOut() || !loggedIn)
                        {
                            sendDiscordWebhook(buildWarningMessage(ps));
                        }
                    }
                    ps.warningSent = true;
                    savePatchState(ps);
                    syncToFirebase();
                }
            }
        }

        // Update panel countdown labels
        SwingUtilities.invokeLater(() -> {
            if (panel != null) panel.refresh();
        });
    }

    // -------------------------------------------------------------------------
    // Timer management (public so panel can call them)
    // -------------------------------------------------------------------------

    public void startPatchTimer(PatchState ps)
    {
        long now = System.currentTimeMillis();
        ps.readyAt = now + (long) ps.farmType.getGrowthMinutes() * 60_000L;
        ps.health = HealthStatus.HEALTHY;
        ps.warningSent = false;
        savePatchState(ps);
        syncToFirebase();
        if (config.sendScreenshotOnPlant())
        {
            sendDiscordWebhookWithScreenshot(buildStartMessage(ps));
        }
        else
        {
            sendDiscordWebhook(buildStartMessage(ps));
        }
        log.info("Timer started: {} — ready in {} min", ps.displayName, ps.farmType.getGrowthMinutes());
    }

    public void clearPatchTimer(PatchState ps, boolean harvested)
    {
        log.info("Timer cleared: {} (harvested={})", ps.displayName, harvested);
        ps.readyAt = 0;
        ps.health = HealthStatus.HEALTHY;
        ps.warningSent = false;
        savePatchState(ps);
        syncToFirebase();
    }

    private void updatePatchHealth(PatchState ps, HealthStatus newHealth)
    {
        if (ps.health == newHealth) return;
        ps.health = newHealth;
        savePatchState(ps);
        syncToFirebase();

        String emoji = newHealth == HealthStatus.DISEASED ? "🤒" : "💀";
        String status = newHealth == HealthStatus.DISEASED ? "diseased" : "dead";
        sendDiscordWebhook(buildMention() + emoji + " **" + ps.displayName + "** is " + status + "!");
        log.info("Health update: {} → {}", ps.displayName, newHealth);
    }

    // -------------------------------------------------------------------------
    // Patch location helpers
    // -------------------------------------------------------------------------

    private PatchState findNearestPatch(FarmType type)
    {
        WorldPoint player = getPlayerLocation();
        if (player == null) return null;

        PatchState best = null;
        int bestDist = Integer.MAX_VALUE;

        for (Map.Entry<WorldPoint, String> entry : LOCATION_INDEX.entrySet())
        {
            PatchState ps = patchRegistry.get(entry.getValue());
            if (ps == null || ps.farmType != type) continue;

            int dist = player.distanceTo(entry.getKey());
            if (dist < bestDist && dist <= NEARBY_TILES)
            {
                bestDist = dist;
                best = ps;
            }
        }
        return best;
    }

    private PatchState findNearestActivePatch()
    {
        WorldPoint player = getPlayerLocation();
        if (player == null) return null;

        PatchState best = null;
        int bestDist = Integer.MAX_VALUE;

        for (Map.Entry<WorldPoint, String> entry : LOCATION_INDEX.entrySet())
        {
            PatchState ps = patchRegistry.get(entry.getValue());
            if (ps == null || !ps.isActive()) continue;

            int dist = player.distanceTo(entry.getKey());
            if (dist < bestDist && dist <= NEARBY_TILES)
            {
                bestDist = dist;
                best = ps;
            }
        }
        return best;
    }

    private WorldPoint getPlayerLocation()
    {
        if (client.getGameState() != GameState.LOGGED_IN) return null;
        return client.getLocalPlayer() != null ? client.getLocalPlayer().getWorldLocation() : null;
    }

    // -------------------------------------------------------------------------
    // Farm type detection from chat message
    // -------------------------------------------------------------------------

    private FarmType detectFarmType(String msg)
    {
        for (Map.Entry<String, FarmType> e : PLANT_KEYWORDS.entrySet())
        {
            if (msg.contains(e.getKey()))
            {
                return e.getValue();
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Notification enabled check
    // -------------------------------------------------------------------------

    private boolean isNotifyEnabled(FarmType type)
    {
        return true;
    }

    // -------------------------------------------------------------------------
    // Discord message builders
    // -------------------------------------------------------------------------

    private String buildMention()
    {
        String uid = config.discordUserId().trim();
        return uid.isEmpty() ? "" : "<@" + uid + "> ";
    }

    private String buildStartMessage(PatchState ps)
    {
        return buildMention() + "🌱 **" + ps.displayName + "** planted — ready in "
                + ps.farmType.getGrowthMinutes() + " minutes.";
    }

    private String buildReadyMessage(PatchState ps)
    {
        return buildMention() + "🌿 **" + ps.displayName + "** is ready to harvest!";
    }

    private String buildWarningMessage(PatchState ps)
    {
        return buildMention() + "⏰ **" + ps.displayName + "** will be ready in "
                + config.minutesBefore() + " minutes.";
    }

    // -------------------------------------------------------------------------
    // Discord webhook
    // -------------------------------------------------------------------------

    /** Captures the next rendered game frame and sends it to Discord with the message. */
    private void sendDiscordWebhookWithScreenshot(String message)
    {
        String webhookUrl = config.webhookUrl().trim();
        if (webhookUrl.isEmpty()) return;

        drawManager.requestNextFrameListener(image ->
        {
            // Capture image bytes on the render thread — keep this fast, no network calls here
            byte[] imageBytes = null;
            try
            {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write((RenderedImage) image, "png", baos);
                imageBytes = baos.toByteArray();
            }
            catch (Exception e)
            {
                log.warn("Failed to capture screenshot: {}", e.getMessage());
            }

            // Hand off to a background thread for the HTTP upload
            final byte[] finalBytes = imageBytes;
            new Thread(() ->
            {
                if (finalBytes == null)
                {
                    sendDiscordWebhook(message);
                    return;
                }
                try
                {
                    RequestBody multipart = new MultipartBody.Builder()
                            .setType(MultipartBody.FORM)
                            .addFormDataPart("payload_json", null,
                                    RequestBody.create(JSON_TYPE,
                                            "{\"content\":\"" + escapeJson(message) + "\"}"))
                            .addFormDataPart("file[0]", "farm_patch.png",
                                    RequestBody.create(MediaType.parse("image/png"), finalBytes))
                            .build();

                    Request request = new Request.Builder()
                            .url(webhookUrl)
                            .post(multipart)
                            .build();

                    try (Response response = okHttpClient.newCall(request).execute())
                    {
                        if (!response.isSuccessful())
                        {
                            log.warn("Discord screenshot webhook HTTP {} — falling back to text", response.code());
                            sendDiscordWebhook(message);
                        }
                    }
                }
                catch (Exception e)
                {
                    log.warn("Screenshot upload failed, sending text only: {}", e.getMessage());
                    sendDiscordWebhook(message);
                }
            }, "FarmNotifier-Screenshot-Upload").start();
        });
    }

    private void sendDiscordWebhook(String message)
    {
        String webhookUrl = config.webhookUrl().trim();
        if (webhookUrl.isEmpty()) return;

        new Thread(() -> {
            try
            {
                RequestBody body = RequestBody.create(JSON_TYPE,
                        "{\"content\":\"" + escapeJson(message) + "\"}");
                Request request = new Request.Builder()
                        .url(webhookUrl)
                        .post(body)
                        .build();
                try (Response response = okHttpClient.newCall(request).execute())
                {
                    if (!response.isSuccessful())
                    {
                        log.warn("Discord webhook returned HTTP {}", response.code());
                    }
                }
            }
            catch (Exception e)
            {
                log.warn("Failed to send Discord webhook: {}", e.getMessage());
            }
        }, "FarmNotifier-Discord").start();
    }

    // -------------------------------------------------------------------------
    // Firebase sync
    // -------------------------------------------------------------------------

    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");

    private void syncToFirebase()
    {
        String webhookUrl = config.webhookUrl().trim();
        if (webhookUrl.isEmpty()) return;

        // Snapshot active patches on the calling thread before handing off
        List<PatchState> active = new ArrayList<>();
        for (PatchState ps : patchRegistry.values())
        {
            if (ps.isActive()) active.add(ps);
        }

        final String webhookSnapshot = webhookUrl;
        final String discordUid      = config.discordUserId().trim();
        final int    notifyMins      = config.notifyBeforeReady() ? config.minutesBefore() : 0;

        new Thread(() -> {
            try
            {
                String url = "https://firestore.googleapis.com/v1/projects/" + FIREBASE_PROJECT_ID
                        + "/databases/(default)/documents/farmtimers/" + userKey;

                StringBuilder fields = new StringBuilder();
                fields.append("{\"fields\":{");
                appendStr(fields, "discord_webhook_url", webhookSnapshot);
                fields.append(",");
                appendStr(fields, "discord_user_id", discordUid);
                fields.append(",");
                appendInt(fields, "notify_minutes_before", notifyMins);

                for (PatchState ps : active)
                {
                    String k = "p_" + ps.patchKey;
                    fields.append(",");
                    appendInt(fields, k + "_ready", ps.readyAt);
                    fields.append(",");
                    appendStr(fields, k + "_health", ps.health.name());
                    fields.append(",");
                    appendBool(fields, k + "_warned", ps.warningSent);
                }
                fields.append("}}");

                RequestBody body = RequestBody.create(JSON_TYPE, fields.toString());
                Request request = new Request.Builder()
                        .url(url)
                        .patch(body)
                        .build();

                try (Response response = okHttpClient.newCall(request).execute())
                {
                    log.info("Firebase sync: HTTP {} ({} active patches)", response.code(), active.size());
                    if (!response.isSuccessful() && response.body() != null)
                    {
                        log.warn("Firebase sync error: {}", response.body().string());
                    }
                }
            }
            catch (Exception e)
            {
                log.warn("Firebase sync failed: {}", e.getMessage());
            }
        }, "FarmNotifier-Firebase").start();
    }

    // -------------------------------------------------------------------------
    // Config change handler
    // -------------------------------------------------------------------------

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        if (!CONFIG_GROUP.equals(event.getGroup())) return;

        if ("sendTestMessage".equals(event.getKey()) && "true".equals(event.getNewValue()))
        {
            sendDiscordWebhook(buildMention() + "✅ Farm Run Notifier is connected and working!");
            syncToFirebase();
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private String getOrCreateUserKey()
    {
        String key = configManager.getConfiguration(CONFIG_GROUP, "userKey");
        if (key == null || key.isEmpty())
        {
            key = UUID.randomUUID().toString();
            configManager.setConfiguration(CONFIG_GROUP, "userKey", key);
        }
        return key;
    }

    private static String escapeJson(String s)
    {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static void appendStr(StringBuilder sb, String key, String value)
    {
        sb.append("\"").append(key).append("\":{\"stringValue\":\"")
                .append(escapeJson(value)).append("\"}");
    }

    private static void appendInt(StringBuilder sb, String key, long value)
    {
        sb.append("\"").append(key).append("\":{\"integerValue\":\"")
                .append(value).append("\"}");
    }

    private static void appendBool(StringBuilder sb, String key, boolean value)
    {
        sb.append("\"").append(key).append("\":{\"booleanValue\":")
                .append(value).append("}");
    }

    private static void appendNull(StringBuilder sb, String key)
    {
        sb.append("\"").append(key).append("\":{\"nullValue\":null}");
    }

    @Provides
    FarmNotifierConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(FarmNotifierConfig.class);
    }
}