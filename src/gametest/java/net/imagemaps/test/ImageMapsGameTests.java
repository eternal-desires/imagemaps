package net.imagemaps.test;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.imagemaps.ImageMapCommand;
import net.imagemaps.ImageMapsConfig;
import net.imagemaps.MapRenderer;
import net.imagemaps.Placement;
import net.imagemaps.PlacerItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.AABB;

import java.awt.image.BufferedImage;
import java.util.List;

public class ImageMapsGameTests {
    private static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(Component.literal(message), 0);
    }

    /** Synthetic tiles where every pixel of tile i has map colour 4 + i*4 + 1, so each tile is recognisable. */
    private static PlacerItem.ImageData image(ServerLevel level, int w, int h) {
        byte[][] tiles = new byte[w * h][128 * 128];
        for (int i = 0; i < tiles.length; i++) java.util.Arrays.fill(tiles[i], (byte) (4 + i * 4 + 1));
        return ImageMapCommand.createMaps(level, "test", new MapRenderer.Size(w, h), tiles);
    }

    private static List<ItemFrame> frames(GameTestHelper helper) {
        AABB box = AABB.encapsulatingFullBlocks(helper.absolutePos(BlockPos.ZERO), helper.absolutePos(new BlockPos(7, 7, 7)));
        return helper.getLevel().getEntitiesOfClass(ItemFrame.class, box);
    }

    private static ItemFrame frameAt(GameTestHelper helper, BlockPos absolute) {
        return frames(helper).stream().filter(f -> f.getPos().equals(absolute)).findFirst().orElse(null);
    }

    private static ServerPlayer player(GameTestHelper helper, GameType type) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(type);
        return player;
    }

    @GameTest
    public void sizesAndParsing(GameTestHelper helper) {
        ImageMapsConfig config = new ImageMapsConfig();
        String[] err = new String[1];
        check(MapRenderer.chooseSize(256, 128, 0, 0, config, err).equals(new MapRenderer.Size(2, 1)), "auto 256x128");
        check(MapRenderer.chooseSize(100, 50, 0, 0, config, err).equals(new MapRenderer.Size(1, 1)), "auto small");
        check(MapRenderer.chooseSize(400, 300, 4, 0, config, err).equals(new MapRenderer.Size(4, 3)), "width only");
        check(MapRenderer.chooseSize(400, 300, 0, 3, config, err).equals(new MapRenderer.Size(4, 3)), "height only");
        MapRenderer.Size big = MapRenderer.chooseSize(8000, 8000, 0, 0, config, err);
        check(big != null && big.width() * big.height() <= config.maxTiles, "auto must respect maxTiles: " + big);
        check(MapRenderer.chooseSize(100, 100, 20, 20, config, err) == null && err[0] != null, "too big must fail");

        // A pure red image comes out as map colours that are red, and transparency as colour 0
        BufferedImage red = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 64; x++) for (int y = 0; y < 64; y++) red.setRGB(x, y, y < 32 ? 0xFFFF0000 : 0x00000000);
        config.scaleMode = "stretch";
        byte[][] tiles = MapRenderer.render(red, new MapRenderer.Size(1, 1), config);
        int top = net.minecraft.world.level.material.MapColor.getColorFromPackedId(tiles[0][10 * 128 + 10]);
        check(((top >> 16) & 0xFF) > 150 && ((top >> 8) & 0xFF) < 80 && (top & 0xFF) < 80, "red maps to " + Integer.toHexString(top));
        check(tiles[0][120 * 128 + 10] == 0, "transparent must be colour 0");
        helper.succeed();
    }

    @GameTest
    public void mapsAreStoredLocked(GameTestHelper helper) {
        PlacerItem.ImageData data = image(helper.getLevel(), 2, 2);
        ItemStack placer = PlacerItem.create(data);
        PlacerItem.ImageData back = PlacerItem.read(placer);
        check(back != null && back.width() == 2 && back.height() == 2, "placer data round trip");
        check(placer.get(DataComponents.MAP_ID).equals(new MapId(data.mapIds()[0])), "placer shows the top-left tile");
        MapItemSavedData saved = helper.getLevel().getMapData(new MapId(data.mapIds()[3]));
        check(saved != null && saved.locked && saved.colors[500] == (byte) (4 + 3 * 4 + 1), "tile 3 stored and locked");
        check(PlacerItem.read(new ItemStack(net.minecraft.world.item.Items.FILLED_MAP)) == null, "a plain map is not a placer");
        helper.succeed();
    }

    /** A wall of stone at relative z=6 from x=1..6, y=1..5; its north face looks at the player. */
    private static void wall(GameTestHelper helper) {
        for (int x = 1; x <= 6; x++) for (int y = 1; y <= 5; y++) helper.setBlock(new BlockPos(x, y, 6), Blocks.STONE);
    }

    @GameTest
    public void wallPlacementFillsRightAndDown(GameTestHelper helper) {
        wall(helper);
        ServerPlayer player = player(helper, GameType.SURVIVAL);
        PlacerItem.ImageData data = image(helper.getLevel(), 3, 2);
        ItemStack placer = PlacerItem.create(data);
        BlockPos clicked = helper.absolutePos(new BlockPos(5, 4, 6));
        Placement.Outcome outcome = Placement.place(helper.getLevel(), player, placer, data, clicked, Direction.NORTH, new ImageMapsConfig());
        check(outcome == Placement.Outcome.PLACED, "placement failed");
        check(placer.isEmpty(), "survival placer must be used up");
        check(frames(helper).size() == 6, "expected 6 frames, got " + frames(helper).size());
        // Facing the north side of the wall (looking south), right is west and down is down
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 3; col++) {
                BlockPos pos = clicked.north().west(col).below(row);
                ItemFrame frame = frameAt(helper, pos);
                check(frame != null, "no frame at col " + col + " row " + row);
                check(frame.getDirection() == Direction.NORTH && frame.isInvisible() && frame.getRotation() == 0, "frame state at " + pos);
                check(new MapId(data.mapIds()[row * 3 + col]).equals(frame.getItem().get(DataComponents.MAP_ID)), "wrong map at col " + col + " row " + row);
            }
        }
        helper.succeed();
    }

    @GameTest
    public void noRoomPlacesNothing(GameTestHelper helper) {
        wall(helper);
        // A block where the bottom-right map would hang
        helper.setBlock(new BlockPos(3, 3, 5), Blocks.GLASS);
        ServerPlayer player = player(helper, GameType.SURVIVAL);
        PlacerItem.ImageData data = image(helper.getLevel(), 3, 2);
        ItemStack placer = PlacerItem.create(data);
        BlockPos clicked = helper.absolutePos(new BlockPos(5, 4, 6));
        Placement.Outcome outcome = Placement.place(helper.getLevel(), player, placer, data, clicked, Direction.NORTH, new ImageMapsConfig());
        check(outcome == Placement.Outcome.NO_ROOM, "expected NO_ROOM");
        check(frames(helper).isEmpty(), "nothing may be placed when there is no room");
        check(placer.getCount() == 1, "placer must be kept");

        // Running off the edge of the wall is not enough room either
        helper.setBlock(new BlockPos(3, 3, 5), Blocks.AIR);
        outcome = Placement.place(helper.getLevel(), player, placer, data, helper.absolutePos(new BlockPos(2, 4, 6)), Direction.NORTH, new ImageMapsConfig());
        check(outcome == Placement.Outcome.NO_ROOM && frames(helper).isEmpty(), "edge of wall must fail");

        // An existing frame in the way blocks too
        ItemFrame existing = new ItemFrame(helper.getLevel(), helper.absolutePos(new BlockPos(4, 4, 5)), Direction.NORTH);
        helper.getLevel().addFreshEntity(existing);
        outcome = Placement.place(helper.getLevel(), player, placer, data, clicked, Direction.NORTH, new ImageMapsConfig());
        check(outcome == Placement.Outcome.NO_ROOM && frames(helper).size() == 1, "existing frame must block");
        helper.succeed();
    }

    @GameTest
    public void floorAndCeilingFollowPlayerFacing(GameTestHelper helper) {
        for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) {
            helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            helper.setBlock(new BlockPos(x, 6, z), Blocks.STONE);
        }
        ServerPlayer player = player(helper, GameType.CREATIVE);
        player.setYRot(180); // facing north
        player.setYHeadRot(180);
        check(player.getDirection() == Direction.NORTH, "player should face north, faces " + player.getDirection());
        PlacerItem.ImageData data = image(helper.getLevel(), 2, 3);
        ItemStack placer = PlacerItem.create(data);

        BlockPos floorClick = helper.absolutePos(new BlockPos(2, 1, 1));
        check(Placement.place(helper.getLevel(), player, placer, data, floorClick, Direction.UP, new ImageMapsConfig()) == Placement.Outcome.PLACED, "floor");
        check(!placer.isEmpty(), "creative keeps the placer");
        // Facing north: right is east, rows come towards the player (south)
        ItemFrame bottomRight = frameAt(helper, floorClick.above().east(1).south(2));
        check(bottomRight != null && bottomRight.getDirection() == Direction.UP, "floor bottom right");
        check(new MapId(data.mapIds()[5]).equals(bottomRight.getItem().get(DataComponents.MAP_ID)), "floor bottom right map");

        BlockPos ceilingClick = helper.absolutePos(new BlockPos(5, 6, 4));
        check(Placement.place(helper.getLevel(), player, placer, data, ceilingClick, Direction.DOWN, new ImageMapsConfig()) == Placement.Outcome.PLACED, "ceiling");
        // On a ceiling the rows go away from the player (north), still growing to the right (east)
        ItemFrame ceilingBR = frameAt(helper, ceilingClick.below().east(1).north(2));
        check(ceilingBR != null && ceilingBR.getDirection() == Direction.DOWN, "ceiling bottom right");
        check(new MapId(data.mapIds()[5]).equals(ceilingBR.getItem().get(DataComponents.MAP_ID)), "ceiling bottom right map");
        check(frames(helper).size() == 12, "12 frames");
        helper.succeed();
    }
}
