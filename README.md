# Farm Run Notifier

A RuneLite plugin that sends Discord notifications when your farm runs are ready to harvest.

## Features

- Countdown timers for all major farm run types
- Discord webhook notifications when timers expire
- Optional @mention ping so you get a personal notification
- Timers persist across log-outs and client restarts
- Per-farm-type toggles — only get notified for what you care about
- Sidebar panel with live countdowns and one-click Start/Reset buttons

## Supported Farm Run Types

| Farm Type | Growth Time |
|---|---|
| Herb Patches | 80 minutes |
| Tree Patches | 7 hours |
| Fruit Tree Patches | 16 hours |
| Hardwood Trees | ~4 days |
| Seaweed Patches | 25 minutes |
| Cactus Patch | 8 hours |
| Calquat Patch | 20 hours |
| Celastrus Patch | 8 hours |
| Redwood Patch | 4 days |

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
4. Toggle on whichever farm types you want to be notified for

## Usage

After completing a farm run, open the sidebar panel (look for the farming icon) and click **Start** next to the farm type you just did. The timer starts immediately and a Discord message will be sent when it expires.

Click **Reset** to cancel a timer early.

Use the **Send Test Message** button in the config panel to confirm your webhook is connected correctly before relying on it.

## Notes

- Growth times are base values and apply regardless of compost or magic secateurs used
- The plugin checks for expired timers every 30 seconds, so notifications may be up to 30 seconds late
- Enable **Only notify when offline** in config if you prefer Discord messages only when you're not actively playing
