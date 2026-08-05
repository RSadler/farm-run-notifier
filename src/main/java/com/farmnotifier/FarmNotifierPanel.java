package com.farmnotifier;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

import javax.inject.Inject;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;

/**
 * Sidebar panel for Farm Run Notifier.
 *
 * Each farm type gets a row with:
 *   - A label showing the farm name
 *   - A countdown label ("Ready!" or "hh:mm:ss")
 *   - A [Start] button to begin the timer
 *   - A [Reset] button to cancel it
 *
 * The plugin calls {@link #updateCountdowns(Map)} on a 1-second Swing timer
 * so the countdown is always current.
 */
public class FarmNotifierPanel extends PluginPanel
{
    private final FarmNotifierPlugin plugin;

    /** Maps each farm type to its live countdown label. */
    private final Map<FarmType, JLabel> countdownLabels = new EnumMap<>(FarmType.class);

    /** Swing timer that refreshes countdown labels every second. */
    private final Timer refreshTimer;

    @Inject
    FarmNotifierPanel(FarmNotifierPlugin plugin)
    {
        this.plugin = plugin;

        setLayout(new BorderLayout());
        setBackground(ColorScheme.DARK_GRAY_COLOR);
        setBorder(new EmptyBorder(8, 8, 8, 8));

        JPanel content = buildContent();
        add(content, BorderLayout.NORTH);

        // Refresh countdown labels every second on the EDT
        refreshTimer = new Timer(1000, e -> refreshCountdowns());
        refreshTimer.start();
    }

    // -------------------------------------------------------------------------
    // UI construction
    // -------------------------------------------------------------------------

    private JPanel buildContent()
    {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(ColorScheme.DARK_GRAY_COLOR);

        // Title
        JLabel title = new JLabel("Farm Run Notifier");
        title.setFont(FontManager.getRunescapeBoldFont());
        title.setForeground(Color.WHITE);
        title.setAlignmentX(Component.CENTER_ALIGNMENT);
        title.setBorder(new EmptyBorder(0, 0, 10, 0));
        panel.add(title);

        // One row per farm type
        for (FarmType type : FarmType.values())
        {
            panel.add(buildFarmRow(type));
            panel.add(Box.createVerticalStrut(6));
        }

        // Send test button at the bottom
        panel.add(Box.createVerticalStrut(10));
        panel.add(buildTestButton());

        return panel;
    }

    private JPanel buildFarmRow(FarmType type)
    {
        JPanel row = new JPanel(new GridBagLayout());
        row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        row.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR),
            new EmptyBorder(6, 6, 6, 6)
        ));

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 2, 2, 2);
        c.fill = GridBagConstraints.HORIZONTAL;

        // Farm name label
        JLabel nameLabel = new JLabel(type.getDisplayName());
        nameLabel.setForeground(Color.WHITE);
        nameLabel.setFont(FontManager.getRunescapeSmallFont());
        nameLabel.setToolTipText(type.getTooltip());
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        c.weightx = 1.0;
        row.add(nameLabel, c);

        // Countdown label
        JLabel countdown = new JLabel("No timer set");
        countdown.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
        countdown.setFont(FontManager.getRunescapeSmallFont());
        c.gridy = 1;
        row.add(countdown, c);
        countdownLabels.put(type, countdown);

        // [Start] button
        JButton startBtn = new JButton("Start");
        startBtn.setToolTipText("Start the " + type.getDisplayName() + " timer ("
            + formatMinutes(type.getGrowMinutes()) + ")");
        startBtn.setFocusable(false);
        startBtn.addActionListener(e -> plugin.startTimer(type));
        c.gridy = 2;
        c.gridwidth = 1;
        c.weightx = 0.5;
        row.add(startBtn, c);

        // [Reset] button
        JButton resetBtn = new JButton("Reset");
        resetBtn.setToolTipText("Cancel the " + type.getDisplayName() + " timer");
        resetBtn.setFocusable(false);
        resetBtn.addActionListener(e -> plugin.resetTimer(type));
        c.gridx = 1;
        row.add(resetBtn, c);

        return row;
    }

    private JButton buildTestButton()
    {
        JButton testBtn = new JButton("Send Test Webhook");
        testBtn.setToolTipText("Fires a test message to your configured Discord webhook");
        testBtn.setFocusable(false);
        testBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        testBtn.addActionListener(e -> plugin.sendTestWebhook());
        return testBtn;
    }

    // -------------------------------------------------------------------------
    // Countdown refresh
    // -------------------------------------------------------------------------

    /**
     * Called every second by the Swing timer.
     * Reads current timer state from the plugin and updates each label.
     */
    private void refreshCountdowns()
    {
        Map<FarmType, Instant> timers = plugin.getActiveTimers();

        for (FarmType type : FarmType.values())
        {
            JLabel label = countdownLabels.get(type);
            Instant readyAt = timers.get(type);

            if (readyAt == null)
            {
                label.setText("No timer set");
                label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
            }
            else if (Instant.now().isAfter(readyAt))
            {
                label.setText("✓ Ready!");
                label.setForeground(new Color(0x5AF078)); // green
            }
            else
            {
                Duration remaining = Duration.between(Instant.now(), readyAt);
                label.setText(formatDuration(remaining));
                label.setForeground(new Color(0xFFD700)); // gold
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Formats a Duration as hh:mm:ss or mm:ss for shorter durations. */
    private static String formatDuration(Duration d)
    {
        long hours   = d.toHours();
        long minutes = d.toMinutesPart();
        long seconds = d.toSecondsPart();

        if (hours > 0)
        {
            return String.format("%dh %02dm %02ds", hours, minutes, seconds);
        }
        return String.format("%dm %02ds", minutes, seconds);
    }

    /** Converts raw minutes into a human-readable string for tooltips. */
    private static String formatMinutes(int minutes)
    {
        if (minutes < 60)
        {
            return minutes + " min";
        }
        int h = minutes / 60;
        int m = minutes % 60;
        return m == 0 ? h + " hr" : h + " hr " + m + " min";
    }

    /** Called by the plugin when it is shutting down to stop the Swing timer. */
    public void shutdown()
    {
        refreshTimer.stop();
    }
}
