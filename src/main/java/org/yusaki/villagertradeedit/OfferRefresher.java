package org.yusaki.villagertradeedit;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;

import java.util.Map;
import java.util.logging.Logger;

/**
 * Updates an open trade window in place, so the mouse and the selected trade stay put. Paper has no API for
 * this; {@link NmsOfferRefresher} uses Paper's internals and is only loaded on the first call, so a server
 * version where they differ fails here instead of at plugin start, and {@link #refresh} returns false from then on.
 */
final class OfferRefresher {

    private static final Logger LOGGER = Logger.getLogger("VillagerTradeEdit");
    private volatile boolean broken;

    /**
     * Must run on the player's thread with {@code open} showing {@code merchant}; {@code shown} maps trade index
     * to the result the client sees. {@code resync} also resends the cursor, after a click the client predicted.
     */
    boolean refresh(Player player, Merchant merchant, MerchantInventory open, Map<Integer, ItemStack> shown, boolean resync) {
        if (broken) return false;
        try {
            NmsOfferRefresher.refresh(player, merchant, open, shown, resync);
            return true;
        } catch (LinkageError | ClassCastException e) {
            broken = true;
            LOGGER.warning("Can't update trade windows in place on this server version (" + e + "); stock text is off");
            return false;
        }
    }
}
