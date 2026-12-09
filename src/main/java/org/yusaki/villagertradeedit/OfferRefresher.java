package org.yusaki.villagertradeedit;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantMenu;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftInventoryMerchant;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.inventory.CraftMerchant;
import org.bukkit.craftbukkit.inventory.CraftMerchantRecipe;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;

import java.util.Map;
import java.util.logging.Logger;

/**
 * Updates an open trade window in place: rewrites trade results on the offers the window already holds and
 * sends the client the offers again, so the mouse and the selected trade stay put. Paper has no API for
 * this, so it uses Paper's internals; on a server version where they differ, {@link #refresh} returns false
 * from then on and callers reopen the window instead.
 */
final class OfferRefresher {

    private static final Logger LOGGER = Logger.getLogger("VillagerTradeEdit");
    private volatile boolean broken;

    /** Must run on the player's thread with {@code open} showing {@code merchant}; {@code results} maps trade index to its new result. */
    boolean refresh(Player player, Merchant merchant, MerchantInventory open, Map<Integer, ItemStack> results) {
        if (broken) return false;
        try {
            for (Map.Entry<Integer, ItemStack> entry : results.entrySet()) {
                ((CraftMerchantRecipe) merchant.getRecipe(entry.getKey())).toMinecraft().getResult()
                        .applyComponents(CraftItemStack.asNMSCopy(entry.getValue()).getComponentsPatch());
            }
            ((CraftInventoryMerchant) open).getInventory().updateSellItem();
            ServerPlayer handle = ((CraftPlayer) player).getHandle();
            MerchantMenu menu = (MerchantMenu) handle.containerMenu;
            handle.sendMerchantOffers(menu.containerId, ((CraftMerchant) merchant).getMerchant().getOffers(),
                    menu.getTraderLevel(), menu.getTraderXp(), menu.showProgressBar(), menu.canRestock());
            menu.broadcastChanges();
            return true;
        } catch (LinkageError e) {
            broken = true;
            LOGGER.warning("Can't update trade windows in place on this server version (" + e + "); reopening them instead");
            return false;
        }
    }
}
