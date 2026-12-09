package org.yusaki.villagertradeedit;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * {@code %vte_stock_<villager id>_<trade>%} gives uses left as {@code 1/2}; {@code %vte_restock_<villager id>_<trade>%}
 * gives the time until it restocks, {@code ready} when nothing is used up, or {@code never}. Trades count from 1.
 */
final class VTEPlaceholders extends PlaceholderExpansion {

    private final VillagerTradeEdit plugin;
    private final VillagerEditListener listener;

    VTEPlaceholders(VillagerTradeEdit plugin, VillagerEditListener listener) {
        this.plugin = plugin;
        this.listener = listener;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "vte";
    }

    @Override
    public @NotNull String getAuthor() {
        return String.join(", ", plugin.getPluginMeta().getAuthors());
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        String[] parts = params.split("_");
        if (parts.length != 3 || !(parts[0].equals("stock") || parts[0].equals("restock"))) return null;
        int id;
        int trade;
        try {
            id = Integer.parseInt(parts[1]);
            trade = Integer.parseInt(parts[2]) - 1;
        } catch (NumberFormatException e) {
            return null;
        }
        if (!plugin.getConfig().getBoolean("advanced-mode", false)) return "";

        VillagerEntry villager = plugin.getVillagerRegistry().getById(id);
        if (villager == null) return "";
        List<TradeLimit> limits = listener.cachedLimits(villager.uuid());
        TradeLimit limit = trade >= 0 && trade < limits.size() ? limits.get(trade) : null;
        if (limit == null) return "";
        UUID buyer = player == null ? null : player.getUniqueId();
        if (!limit.global() && buyer == null) return "";

        TradeStock stock = plugin.getTradeStock();
        if (parts[0].equals("stock")) {
            return (limit.limit() - stock.used(villager.uuid(), trade, buyer, limit)) + "/" + limit.limit();
        }
        if (limit.intervalMillis() == 0) return "never";
        long restockAt = stock.restockAt(villager.uuid(), trade, buyer, limit);
        return restockAt == 0 ? "ready" : TradeLimit.formatCountdown(restockAt - System.currentTimeMillis());
    }
}
