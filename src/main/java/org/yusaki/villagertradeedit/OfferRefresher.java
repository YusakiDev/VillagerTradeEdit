package org.yusaki.villagertradeedit;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftInventoryMerchant;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.inventory.CraftMerchant;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;

import java.util.Map;
import java.util.logging.Logger;

/**
 * Updates an open trade window in place, so the mouse and the selected trade stay put. The client gets
 * a copy of the offers whose results carry display-only changes; the server's own offers stay as they are,
 * so bought items never carry them. Paper has no API for this, so it uses Paper's internals; on a server
 * version where they differ, {@link #refresh} returns false from then on.
 */
final class OfferRefresher {

    private static final Logger LOGGER = Logger.getLogger("VillagerTradeEdit");
    private volatile boolean broken;

    /** Must run on the player's thread with {@code open} showing {@code merchant}; {@code shown} maps trade index to the result the client sees. */
    boolean refresh(Player player, Merchant merchant, MerchantInventory open, Map<Integer, ItemStack> shown) {
        if (broken) return false;
        try {
            var tradeInventory = ((CraftInventoryMerchant) open).getInventory();
            tradeInventory.updateSellItem();
            MerchantOffers offers = ((CraftMerchant) merchant).getMerchant().getOffers();
            MerchantOffers display = new MerchantOffers();
            for (int i = 0; i < offers.size(); i++) {
                MerchantOffer offer = offers.get(i).copy();
                ItemStack result = shown.get(i);
                if (result != null) offer.getResult().applyComponents(CraftItemStack.asNMSCopy(result).getComponentsPatch());
                display.add(offer);
            }
            ServerPlayer handle = ((CraftPlayer) player).getHandle();
            MerchantMenu menu = (MerchantMenu) handle.containerMenu;
            handle.sendMerchantOffers(menu.containerId, display,
                    menu.getTraderLevel(), menu.getTraderXp(), menu.showProgressBar(), menu.canRestock());
            menu.broadcastChanges();
            // The client recalculates the result on a slot update, not when it receives new offers.
            menu.forceSlot(tradeInventory, 2);
            menu.broadcastCarriedItem();
            return true;
        } catch (LinkageError e) {
            broken = true;
            LOGGER.warning("Can't update trade windows in place on this server version (" + e + "); stock text is off");
            return false;
        }
    }
}
