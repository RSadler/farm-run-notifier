# Farm Run Notifier

A RuneLite plugin that automatically tracks your farming patches and sends Discord notifications when they are ready to harvest — even when your PC is off.

---

## Features

- **Auto-detects planting** — listens to in-game chat messages and automatically starts a timer the moment you plant a seed or sapling, no manual input needed
- **Auto-detects harvesting** — clears the timer automatically when you harvest or clear a patch
- **Health tracking** — detects when a patch becomes diseased or dies via in-game messages and sends an immediate Discord alert
- **Per-patch tracking** — each individual patch is tracked separately, so you can run multiple patches of the same type simultaneously (e.g. all 8 herb patches at once)
- **Screenshot on plant** — attaches a screenshot of your game client to the Discord notification when a patch is planted so you can see exactly what was planted and where
- **Early warning notifications** — optionally get a Discord ping X minutes before a patch is ready so you can plan your route
- **Cloud notifications** — timer data is synced to Firebase Firestore so a GitHub Actions script checks your timers every few minutes and sends Discord notifications even when RuneLite is closed or your PC is off
- **@mention pings** — Discord notifications can ping your account directly so you never miss a ready patch

---

## Supported Farm Types

| Farm Type | Growth Time | Patches Tracked |
|---|---|---|
| Herb Patches | 80 min | Falador, Ardougne, Catherby, Morytania, Hosidius, Troll Stronghold, Weiss, Farming Guild |
| Tree Patches | 7 hrs | Lumbridge, Varrock, Falador, Taverley, Gnome Stronghold, Farming Guild |
| Fruit Tree Patches | 16 hrs | Gnome Stronghold, Catherby, Brimhaven, Lleyta, Tree Gnome Village, Farming Guild |
| Hardwood Trees | 4 days | Fossil Island (×2), Mos Le'Harmless |
| Seaweed Patches | 25 min | Fossil Island (×2) |
| Cactus Patches | 8 hrs | Al Kharid, Farming Guild |
| Calquat Patch | 20 hrs | Tai Bwo Wannai |
| Crystal Tree | 8 hrs | Prifddinas |
| Celastrus Patch | 8 hrs | Farming Guild |
| Redwood Patch | 4 days | Farming Guild |
| Hops Patches | 70 min | Lumbridge, Yanille, Seers' Village, Entrana |
| Flower Patches | 20 min | Rimmington, Ardougne, Falador, Catherby, Morytania, Farming Guild |
| Allotment Patches | ~40 min | Rimmington, Draynor, Falador, Ardougne, Catherby, Morytania, Farming Guild, Harmony Island |
| Bush Patches | 160 min | Rimmington, Ardougne, Etceteria, Varrock, Farming Guild |
| Mushroom Patch | 4 hrs | Morytania Swamp |
| Belladonna Patch | 8 hrs | Draynor Manor |

---

## Setup

### 1. Create a Discord Webhook

1. In your Discord server, right-click the channel you want notifications in
2. Click **Edit Channel → Integrations → Webhooks → New Webhook**
3. Give it a name (e.g. "Farm Notifier") and click **Copy Webhook URL**

### 2. Get Your Discord User ID (optional, for @mentions)

1. In Discord, go to **Settings → Advanced** and enable **Developer Mode**
2. Right-click your username anywhere → **Copy User ID**

### 3. Configure the Plugin

1. In RuneLite, open the plugin config panel and search for **Farm Run Notifier**
2. Paste your **Webhook URL** into the Webhook URL field
3. Paste your **Discord User ID** if you want @mention pings
4. Toggle **Send screenshot when planting** on or off depending on your preference
5. Optionally enable **Notify before patch is ready** and set how many minutes early you want the warning

---

## How Auto-Detection Works

The plugin listens to your in-game chat messages in real time.

**Planting** — when the game sends a message like *"You plant the snapdragon seed."*, the plugin identifies the crop type, finds the nearest matching patch within 15 tiles of your character, and automatically starts a timer for that specific patch.

**Harvesting** — when you harvest or clear a patch, the plugin detects the harvest message and automatically clears the timer for the nearest active patch.

**Health changes** — if the game tells you a patch is diseased or has died (via the health check or farming cape check), the plugin updates the patch status and sends an immediate Discord alert so you can treat or replant it.

Because detection is location-based, the plugin correctly identifies which patch you're interacting with even when multiple patches of the same type are active.

---

## Cloud Notifications (Works When PC is Off)

When a timer starts, the plugin syncs your patch data to a Firebase Firestore database. A GitHub Actions script runs every few minutes (triggered by cron-job.org) and checks all users' timers. When a patch is ready, it sends a Discord notification to your webhook — regardless of whether RuneLite is running.

This means you can plant your herbs, close your PC, and still receive a Discord ping when they're ready to harvest.

---

## Sidebar Panel

The plugin adds a sidebar panel showing all 57 tracked patches grouped by farm type. Each row displays:

- The patch name and location
- A live countdown timer (e.g. *45m 32s*)
- Health status if the patch is diseased or dead
- **Start** and **Reset** buttons for manual control

Timers update every second and persist across client restarts.

---

## Config Options

| Setting | Description |
|---|---|
| Webhook URL | Your Discord webhook URL (stored securely) |
| Your Discord User ID | Enables @mention pings in notifications |
| Send test message | Fires a test webhook to confirm the connection |
| Only notify when offline | Suppresses in-client notifications while logged in |
| Send screenshot when planting | Attaches a game screenshot to the planting notification |
| Notify before patch is ready | Sends an early warning notification before a patch finishes |
| Minutes before ready | How many minutes early to send the warning (1–120) |

---

## Notes

- Growth times are base values and do not account for disease or the effects of compost
- The plugin identifies patches by proximity — you must be within 15 tiles of a patch for auto-detection to work
- Cloud notifications may arrive a few minutes late depending on the checker schedule
- If a patch dies, the timer is cleared automatically and a Discord alert is sent
