package net.imagemaps;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.saveddata.maps.MapId;

import java.util.List;

/**
 * The item a player gets from /imagemap create: a vanilla filled map showing the top-left tile, so unmodded clients
 * see it normally, with the whole grid of map ids in its custom data.
 */
public final class PlacerItem {
    private static final String KEY = "imagemaps";

    private PlacerItem() {
    }

    /** An image ready to be hung: its size in maps and the map id of each tile, row by row from the top left. */
    public record ImageData(String name, int width, int height, int[] mapIds) {
        public MapId mapAt(int column, int row) {
            return new MapId(mapIds[row * width + column]);
        }
    }

    public static ItemStack create(ImageData data) {
        ItemStack stack = new ItemStack(Items.FILLED_MAP);
        stack.set(DataComponents.MAP_ID, new MapId(data.mapIds()[0]));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Image: " + data.name())
                .withStyle(Style.EMPTY.withItalic(false).withColor(ChatFormatting.AQUA)));
        Style grey = Style.EMPTY.withItalic(false).withColor(ChatFormatting.GRAY);
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal(data.width() + " x " + data.height() + " maps").withStyle(grey),
                Component.literal("Right-click where the top-left corner goes;").withStyle(grey),
                Component.literal("the rest is placed right and down.").withStyle(grey))));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);

        CompoundTag tag = new CompoundTag();
        tag.putString("name", data.name());
        tag.putInt("width", data.width());
        tag.putInt("height", data.height());
        tag.putIntArray("maps", data.mapIds());
        CompoundTag root = new CompoundTag();
        root.put(KEY, tag);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        return stack;
    }

    /** The image a placer carries, or null for any other item. */
    public static ImageData read(ItemStack stack) {
        if (!stack.is(Items.FILLED_MAP)) return null;
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return null;
        CompoundTag tag = custom.copyTag().getCompound(KEY).orElse(null);
        if (tag == null) return null;
        int w = tag.getIntOr("width", 0), h = tag.getIntOr("height", 0);
        int[] maps = tag.getIntArray("maps").orElse(new int[0]);
        if (w <= 0 || h <= 0 || maps.length != w * h) return null;
        return new ImageData(tag.getStringOr("name", "image"), w, h, maps);
    }
}
