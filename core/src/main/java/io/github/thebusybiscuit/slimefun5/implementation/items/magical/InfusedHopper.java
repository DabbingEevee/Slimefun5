package io.github.thebusybiscuit.slimefun5.implementation.items.magical;

import io.github.thebusybiscuit.slimefun5.utils.compatibility.BlockDataCompat;
import io.github.thebusybiscuit.slimefun5.utils.compatibility.EntityCompat;
import javax.annotation.Nonnull;
import javax.annotation.ParametersAreNonnullByDefault;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Hopper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import io.github.thebusybiscuit.slimefun5.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun5.api.items.ItemSetting;
import io.github.thebusybiscuit.slimefun5.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun5.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun5.api.items.settings.DoubleRangeSetting;
import io.github.thebusybiscuit.slimefun5.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun5.core.services.sounds.SoundEffect;
import io.github.thebusybiscuit.slimefun5.implementation.handlers.VanillaInventoryDropHandler;
import io.github.thebusybiscuit.slimefun5.implementation.items.SimpleSlimefunItem;
import io.github.thebusybiscuit.slimefun5.utils.SlimefunUtils;

import me.mrCookieSlime.CSCoreLibPlugin.Configuration.Config;
import me.mrCookieSlime.Slimefun.Objects.handlers.BlockTicker;
import me.mrCookieSlime.Slimefun.api.BlockStorage;

/**
 * The {@link InfusedHopper} is a special kind of {@link Hopper} which teleports any
 * nearby {@link Item} to itself.
 * The radius can be configured in the config.
 *
 * @author TheBusyBiscuit
 * @author Walshy
 * 
 * @see InfusedMagnet
 */
public class InfusedHopper extends SimpleSlimefunItem<BlockTicker> {

    private final ItemSetting<Boolean> silent = new ItemSetting<>(this, "silent", false);
    private final ItemSetting<Boolean> toggleable = new ItemSetting<>(this, "toggleable-with-redstone", false);
    private final ItemSetting<Double> radius = new DoubleRangeSetting(this, "radius", 0.1, 3.5, Double.MAX_VALUE);

    @ParametersAreNonnullByDefault
    public InfusedHopper(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);

        addItemSetting(silent, radius, toggleable);

        // Fixes #2895 - Make sure we drop all inventory contents
        addItemHandler(new VanillaInventoryDropHandler<>(org.bukkit.block.Hopper.class));
    }

    @Override
    public @Nonnull BlockTicker getItemHandler() {
        return new BlockTicker() {

            @Override
            public void tick(Block b, SlimefunItem sfItem, Config data) {
                if (b.getType() != Material.HOPPER) {
                    // we're no longer a hopper, we were probably destroyed. skipping this tick.
                    BlockStorage.clearBlockInfo(b);
                    return;
                }

                // Check if this was enabled in the config
                if (toggleable.getValue()) {
                    Object hopper = BlockDataCompat.getBlockData(b);

                    /*
                     * If the Hopper was disabled by a redstone signal,
                     * we just don't do anything. (On legacy servers without block data we can't
                     * tell, so we assume it is enabled.)
                     */
                    if (Boolean.FALSE.equals(BlockDataCompat.get(hopper, "isEnabled"))) {
                        return;
                    }
                }

                Inventory inventory = ((Hopper) b.getState()).getInventory();
				ItemStack[] contents = inventory.getContents();
                int maxStackSize = inventory.getMaxStackSize();

                Location l = b.getLocation().add(0.5, 1.2, 0.5);
                double range = radius.getValue();
                boolean playSound = false;

                // Check for any nearby Items that can be picked up
                for (Entity entity : EntityCompat.getNearbyEntities(b.getWorld(), l, range, range, range, n -> isValidItem(l, n))) {
                    Item item = (Item) entity;

                    if (!item.isValid()) {
                        continue;
                    }

                    ItemStack stack = item.getItemStack();
                    ItemStack[] updated = contents.clone();
                    int accepted = simulateInsertion(updated, stack, maxStackSize);

                    if (accepted <= 0) {
                        continue;
                    }

                    if (teleportItem(item, stack, accepted, l)) {
                        // Reserve space for this item so later teleports cannot overbook the hopper.
                        contents = updated;
                        playSound = true;
                    }
                }

                /*
                 * Play a sound if at least one item was teleported and
                 * the "silent" setting is set to false.
                 */
                if (playSound && !silent.getValue()) {
                    SoundEffect.INFUSED_HOPPER_TELEPORT_SOUND.playAt(b);
                }
            }

            @Override
            public boolean isSynchronized() {
                return true;
            }
        };
    }

    private boolean teleportItem(Item item, ItemStack stack, int amount, Location location) {
        if (amount == stack.getAmount()) {
            if (!item.teleport(location)) {
                return false;
            }

            item.setVelocity(new Vector(0, 0.1, 0));
            return true;
        }

        ItemStack moved = stack.clone();
        moved.setAmount(amount);

        ItemStack remaining = stack.clone();
        remaining.setAmount(stack.getAmount() - amount);

        // Only reduce the original stack if the split item was successfully spawned.
        Item split = item.getWorld().dropItem(location, moved);

        if (!split.isValid()) {
            return false;
        }

        split.setPickupDelay(item.getPickupDelay());
        split.setVelocity(new Vector(0, 0.1, 0));
        item.setItemStack(remaining);
        return true;
    }

    // Simulate insertion into a copied array without modifying the actual inventory or its ItemStacks.
    private int simulateInsertion(ItemStack[] updated, ItemStack stack, int maxStackSize) {
        int remaining = stack.getAmount();
        int limit = Math.min(maxStackSize, stack.getMaxStackSize());

        for (int i = 0; i < updated.length && remaining > 0; i++) {
            ItemStack current = updated[i];
            int amount = 0;

            if (current != null && current.getType() != Material.AIR) {
                if (!current.isSimilar(stack)) {
                    continue;
                }

                amount = current.getAmount();
            }

            int accepted = Math.min(remaining, limit - amount);

            if (accepted <= 0) {
                continue;
            }

            updated[i] = stack.clone();
            updated[i].setAmount(amount + accepted);
            remaining -= accepted;
        }

        return stack.getAmount() - remaining;
    }

    private boolean isValidItem(@Nonnull Location l, @Nonnull Entity entity) {
        if (entity instanceof Item && entity.isValid()) {
            Item item = (Item) entity;            // Check if the item cannot be picked up or has the "no pickup" metadata
            return item.getPickupDelay() <= 0 && !SlimefunUtils.hasNoPickupFlag(item) && item.getLocation().distanceSquared(l) > 0.25;
        }

        return false;
    }
}

