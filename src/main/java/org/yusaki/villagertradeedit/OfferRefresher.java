package org.yusaki.villagertradeedit;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Updates an open trade window in place: rewrites trade results on the offers the window already holds and
 * sends the client the offers again, so the mouse and the selected trade stay put. Paper has no API for
 * this, so it calls Paper's Mojang-mapped internals by reflection; if those change, {@link #refresh}
 * returns false from then on and callers reopen the window instead.
 */
final class OfferRefresher {

    private static final Logger LOGGER = Logger.getLogger("VillagerTradeEdit");
    private volatile boolean broken;

    /** Must run on the player's thread with {@code merchant} open; {@code results} maps trade index to its new result. */
    boolean refresh(Player player, Merchant merchant, Map<Integer, ItemStack> results) {
        if (broken) return false;
        try {
            Class<?> craftItemStack = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack");
            for (Map.Entry<Integer, ItemStack> entry : results.entrySet()) {
                Object recipe = merchant.getRecipe(entry.getKey());
                Object offer = recipe.getClass().getMethod("toMinecraft").invoke(recipe);
                Object result = offer.getClass().getMethod("getResult").invoke(offer);
                ItemStack mirror = (ItemStack) craftItemStack.getMethod("asBukkitMirror", result.getClass()).invoke(null, result);
                mirror.setItemMeta(entry.getValue().getItemMeta());
            }

            Object handle = player.getClass().getMethod("getHandle").invoke(player);
            Object menu = handle.getClass().getField("containerMenu").get(handle);
            Field tradeContainer = menu.getClass().getDeclaredField("tradeContainer");
            tradeContainer.setAccessible(true);
            Object container = tradeContainer.get(menu);
            container.getClass().getMethod("updateSellItem").invoke(container);

            Object nmsMerchant = merchant.getClass().getMethod("getMerchant").invoke(merchant);
            Object offers = nmsMerchant.getClass().getMethod("getOffers").invoke(nmsMerchant);
            int containerId = menu.getClass().getField("containerId").getInt(menu);
            handle.getClass()
                    .getMethod("sendMerchantOffers", int.class, offers.getClass(), int.class, int.class, boolean.class, boolean.class)
                    .invoke(handle, containerId, offers,
                            menu.getClass().getMethod("getTraderLevel").invoke(menu),
                            menu.getClass().getMethod("getTraderXp").invoke(menu),
                            menu.getClass().getMethod("showProgressBar").invoke(menu),
                            menu.getClass().getMethod("canRestock").invoke(menu));
            menu.getClass().getMethod("broadcastChanges").invoke(menu);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            LOGGER.warning("Can't update trade windows in place on this server version (" + e + "); reopening them instead");
            return false;
        }
    }
}
