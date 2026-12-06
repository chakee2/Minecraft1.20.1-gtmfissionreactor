package com.gtmfissionreactor.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import org.jetbrains.annotations.Nullable;

/**
 * The item of a fission fuel block. It can be enchanted (Unbreaking only); the level is copied into
 * the placed block's block entity and comes back with the dropped item.
 */
public class FissionFuelBlockItem extends BlockItem {

    public FissionFuelBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    /** A fuel block may be enchanted with Unbreaking. */
    @Override
    public boolean isEnchantable(ItemStack stack) {
        return true;
    }

    /**
     * 1.20.1's BREAKABLE enchantment category checks canBeDepleted(), not isEnchantable(stack).
     * Fuel blocks have no vanilla durability, so opt in here to make the enchanting table offer
     * Unbreaking (the level is still stored on the block entity, not as item damage).
     */
    @Override
    public boolean canBeDepleted() {
        return true;
    }

    @Override
    protected boolean updateCustomBlockEntityTag(BlockPos pos, Level level, @Nullable Player player, ItemStack stack,
                                                 BlockState state) {
        boolean changed = super.updateCustomBlockEntityTag(pos, level, player, stack, state);
        if (level.getBlockEntity(pos) instanceof FissionFuelBlockEntity cell) {
            cell.setUnbreakingLevel(EnchantmentHelper.getItemEnchantmentLevel(Enchantments.UNBREAKING, stack));
        }
        return changed;
    }
}
