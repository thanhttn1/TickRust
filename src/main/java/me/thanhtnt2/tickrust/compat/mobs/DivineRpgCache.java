package me.thanhtnt2.tickrust.compat.mobs;

import divinerpg.recipe.FireConversionRecipe;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class DivineRpgCache {
    private record FireInputCache(ReferenceOpenHashSet<Item> validItems, boolean exactValid) {
    }

    private static final Map<RecipeManager, FireInputCache> FIRE_RECIPES = new WeakHashMap<>();

    static {
        TickRust.registerTagsUpdatedHook(DivineRpgCache::clearAll);
        TickRust.registerUnloadHook(DivineRpgCache::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_MISC_IDLE_GUARDS, DivineRpgCache::clearAll);
    }

    private DivineRpgCache() {
    }

    public static void clearAll() {
        synchronized (FIRE_RECIPES) {
            FIRE_RECIPES.clear();
        }
    }

    public static boolean canSkipFireConversion(RecipeManager rm, Item item) {
        FireInputCache cache;
        synchronized (FIRE_RECIPES) {
            cache = FIRE_RECIPES.get(rm);
            if (cache == null) {
                cache = buildCache(rm);
                FIRE_RECIPES.put(rm, cache);
            }
        }
        return cache.exactValid && !cache.validItems.contains(item);
    }

    private static FireInputCache buildCache(RecipeManager rm) {
        ReferenceOpenHashSet<Item> items = new ReferenceOpenHashSet<>(16);
        List<RecipeHolder<FireConversionRecipe>> list = rm.getAllRecipesFor(FireConversionRecipe.TYPE);
        boolean exactValid = true;
        for (int i = 0; i < list.size(); i++) {
            FireConversionRecipe recipe = list.get(i).value();
            if (recipe == null || recipe.inputItem() == null) {
                exactValid = false;
                break;
            }
            ItemStack[] matching = recipe.inputItem().getItems();
            if (matching.length == 0) {
                exactValid = false;
                break;
            }
            for (int j = 0; j < matching.length; j++) {
                if (!matching[j].isEmpty()) {
                    items.add(matching[j].getItem());
                }
            }
        }
        return new FireInputCache(items, exactValid);
    }
}
