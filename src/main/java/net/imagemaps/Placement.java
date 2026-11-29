package net.imagemaps;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gameevent.GameEvent;

import java.util.ArrayList;
import java.util.List;

/** Hangs a whole image of item frames, starting at the top-left corner the player clicked. */
public final class Placement {
    private Placement() {
    }

    public enum Outcome { PLACED, NO_ROOM }

    /**
     * Which way "right" and "down" in the image go on the clicked face, and how far each map has to be turned in its
     * frame. On walls the image hangs upright. On floors its top points the way the player is facing and it grows
     * towards the player; on ceilings its top points back at the player and it grows away from them, because looking
     * up puts the near side of a ceiling at the top of the screen. Either way it reads upright from where they stand
     * and grows to their right.
     */
    public record Layout(Direction face, Direction right, Direction down, int rotation) {
        public static Layout of(Direction face, Direction playerFacing) {
            if (face.getAxis().isHorizontal()) return new Layout(face, face.getCounterClockWise(), Direction.DOWN, 0);
            Direction facing = playerFacing.getAxis().isHorizontal() ? playerFacing : Direction.NORTH;
            Direction up = face == Direction.UP ? facing : facing.getOpposite();
            return new Layout(face, facing.getClockWise(), up.getOpposite(), mapRotation(face, up));
        }

        public BlockPos position(BlockPos origin, int column, int row) {
            return origin.relative(right, column).relative(down, row);
        }
    }

    /**
     * Item frame rotation (in quarter turns, as maps use it) that makes the top of a map point {@code up} on a floor
     * or ceiling frame. With rotation 0 a map's top points north on a floor and south on a ceiling, and each step
     * turns it clockwise as seen from the front of the frame.
     */
    static int mapRotation(Direction face, Direction up) {
        // Quarter turns clockwise from north as seen from above
        int fromNorth = switch (up) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
        // Seen from below (a ceiling frame) clockwise is the other way round, and rotation 0 starts from south
        return face == Direction.UP ? fromNorth : Math.floorMod(2 - fromNorth, 4);
    }

    public static Outcome place(ServerLevel level, ServerPlayer player, ItemStack placer, PlacerItem.ImageData image,
                                BlockPos clicked, Direction face, ImageMapsConfig config) {
        Layout layout = Layout.of(face, player.getDirection());
        BlockPos origin = clicked.relative(face);

        List<ItemFrame> frames = new ArrayList<>(image.width() * image.height());
        int blocked = 0, protectedSpots = 0;
        BlockPos firstBlocked = null;
        for (int row = 0; row < image.height(); row++) {
            for (int col = 0; col < image.width(); col++) {
                BlockPos pos = layout.position(origin, col, row);
                ItemFrame frame = config.glowFrames ? new GlowItemFrame(level, pos, face) : new ItemFrame(level, pos, face);
                boolean ok;
                if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
                    ok = false;
                } else if (!level.mayInteract(player, pos) || !player.mayUseItemAt(pos, face, placer)) {
                    ok = false;
                    protectedSpots++;
                } else {
                    // Same check vanilla makes for a hand-placed frame: free space and a solid block behind it
                    ok = frame.survives();
                }
                if (!ok) {
                    blocked++;
                    if (firstBlocked == null) firstBlocked = pos;
                    continue;
                }
                ItemStack map = new ItemStack(Items.FILLED_MAP);
                map.set(DataComponents.MAP_ID, image.mapAt(col, row));
                frame.setItem(map, false);
                frame.setRotation(layout.rotation());
                frames.add(frame);
            }
        }

        if (blocked > 0) {
            String where = face.getAxis().isHorizontal() ? "wall" : face == Direction.UP ? "floor" : "ceiling";
            String reason = protectedSpots > 0 ? " (" + protectedSpots + " protected)" : "";
            player.sendSystemMessage(Component.literal("Not enough room to place this " + image.width() + "x" + image.height()
                    + " image here: " + blocked + " of " + (image.width() * image.height()) + " spots are blocked" + reason
                    + ", first at " + firstBlocked.toShortString() + ". It needs a flat, solid " + where + " "
                    + image.width() + " wide and " + image.height() + " " + (face.getAxis().isHorizontal() ? "tall" : "deep")
                    + " with nothing in front of it, extending right and " + (face.getAxis().isHorizontal() ? "down" : "towards you")
                    + " from the corner you click.").withStyle(ChatFormatting.RED));
            return Outcome.NO_ROOM;
        }

        for (ItemFrame frame : frames) {
            frame.setInvisible(config.invisibleFrames);
            if (config.fixedFrames) frame.fixed = true;
            level.addFreshEntity(frame);
            level.gameEvent(player, GameEvent.ENTITY_PLACE, frame.position());
        }
        level.playSound(null, origin, SoundEvents.ITEM_FRAME_ADD_ITEM, SoundSource.BLOCKS, 1.0F, 1.0F);
        player.displayClientMessage(Component.literal("Placed " + image.name() + " (" + image.width() + "x" + image.height() + ")")
                .withStyle(ChatFormatting.GREEN), true);
        if (config.consumePlacerInSurvival && !player.getAbilities().instabuild) placer.shrink(1);
        return Outcome.PLACED;
    }
}
