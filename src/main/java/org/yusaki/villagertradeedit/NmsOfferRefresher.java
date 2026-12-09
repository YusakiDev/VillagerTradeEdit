package org.yusaki.villagertradeedit;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantContainer;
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

/**
 * The client gets a copy of the offers whose results carry display-only changes; the server's own offers stay
 * as they are, so bought items never carry them.
 */
final class NmsOfferRefresher {

    private static final int RESULT_SLOT = 2;

    private NmsOfferRefresher() { }

    static void refresh(Player player, Merchant merchant, MerchantInventory open, Map<Integer, ItemStack> shown, boolean resync) {
        MerchantContainer tradeInventory = ((CraftInventoryMerchant) open).getInventory();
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
        // The client rebuilds its result slot from the offers only on a slot update, and predicts the cursor on a click
        if (resync || !tradeInventory.getItem(RESULT_SLOT).isEmpty()) menu.forceSlot(tradeInventory, RESULT_SLOT);
        if (resync) menu.broadcastCarriedItem();
    }
}
