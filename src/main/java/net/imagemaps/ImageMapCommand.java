package net.imagemaps;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * /imagemap create &lt;size&gt; &lt;file or url&gt; - gives a placer for the image. Size is auto, W, WxH, xH or Wx*.
 * /imagemap list - images in config/imagemaps/images.
 * /imagemap reload - reads the config again.
 */
public final class ImageMapCommand {
    private static final Pattern SIZE = Pattern.compile("(?:(\\d+|\\*)?(?:x(\\d+|\\*))?)", Pattern.CASE_INSENSITIVE);
    private static final SimpleCommandExceptionType BAD_SIZE = new SimpleCommandExceptionType(
            Component.literal("Size must be auto, a width (4), width x height (4x3) or a height (x3)."));
    private static final Set<UUID> BUSY = ConcurrentHashMap.newKeySet();

    private ImageMapCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("imagemap")
                .requires(src -> src.hasPermission(ImageMaps.config().commandPermissionLevel))
                .then(Commands.literal("create")
                        .then(Commands.argument("size", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(List.of("auto", "1x1", "2x2", "3x2", "4x3", "x2"), b))
                                .then(Commands.argument("source", StringArgumentType.greedyString())
                                        .suggests((ctx, b) -> SharedSuggestionProvider.suggest(
                                                Stream.concat(ImageLoader.listImages(ImageMaps.imagesDir()).stream(), Stream.of("https://")), b))
                                        .executes(ImageMapCommand::create))))
                .then(Commands.literal("list").executes(ImageMapCommand::list))
                .then(Commands.literal("reload")
                        .requires(src -> src.hasPermission(3))
                        .executes(ctx -> {
                            ImageMaps.reloadConfig();
                            ctx.getSource().sendSuccess(() -> Component.literal("Image Maps config reloaded."), true);
                            return 1;
                        })));
    }

    static int[] parseSize(String text) throws CommandSyntaxException {
        if (text.equalsIgnoreCase("auto")) return new int[]{0, 0};
        Matcher m = SIZE.matcher(text);
        if (text.isEmpty() || !m.matches()) throw BAD_SIZE.create();
        int w = number(m.group(1)), h = number(m.group(2));
        if (w < 0 || h < 0) throw BAD_SIZE.create();
        return new int[]{w, h};
    }

    private static int number(String s) {
        if (s == null || s.equals("*")) return 0;
        try {
            int v = Integer.parseInt(s);
            return v == 0 ? -1 : v;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        List<String> images = ImageLoader.listImages(ImageMaps.imagesDir());
        if (images.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No images yet. Put PNG, JPEG, GIF or BMP files in config/imagemaps/images."), false);
        } else {
            ctx.getSource().sendSuccess(() -> Component.literal("Images: " + String.join(", ", images)), false);
        }
        return images.size();
    }

    private record Rendered(String name, MapRenderer.Size size, byte[][] tiles) {
    }

    private static int create(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        int[] requested = parseSize(StringArgumentType.getString(ctx, "size"));
        String src = StringArgumentType.getString(ctx, "source").trim();
        UUID id = player.getUUID();
        if (!BUSY.add(id)) {
            source.sendFailure(Component.literal("Your previous image is still being prepared."));
            return 0;
        }
        ImageMapsConfig config = ImageMaps.config();
        MinecraftServer server = source.getServer();
        source.sendSuccess(() -> Component.literal("Preparing image...").withStyle(ChatFormatting.GRAY), false);

        CompletableFuture.supplyAsync(() -> {
            try {
                BufferedImage image = ImageLoader.load(src, ImageMaps.imagesDir(), config);
                String[] error = new String[1];
                MapRenderer.Size size = MapRenderer.chooseSize(image.getWidth(), image.getHeight(), requested[0], requested[1], config, error);
                if (size == null) throw new ImageLoader.LoadException(error[0]);
                return new Rendered(displayName(src), size, MapRenderer.render(image, size, config));
            } catch (ImageLoader.LoadException e) {
                throw new CompletionException(e);
            }
        }, Util.backgroundExecutor()).whenCompleteAsync((rendered, failure) -> {
            BUSY.remove(id);
            ServerPlayer target = server.getPlayerList().getPlayer(id);
            if (target == null) return;
            if (failure != null) {
                Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
                if (cause instanceof ImageLoader.LoadException) {
                    target.sendSystemMessage(Component.literal(cause.getMessage()).withStyle(ChatFormatting.RED));
                } else {
                    ImageMaps.LOGGER.error("Could not prepare image {}", src, cause);
                    target.sendSystemMessage(Component.literal("Could not prepare that image; see the server log.").withStyle(ChatFormatting.RED));
                }
                return;
            }
            ItemStack placer = PlacerItem.create(createMaps(target.level(), rendered));
            if (!target.getInventory().add(placer)) target.drop(placer, false);
            target.sendSystemMessage(Component.literal("Created " + rendered.name() + " (" + rendered.size().width() + "x" + rendered.size().height()
                    + " maps). Right-click the block where its top-left corner should go.").withStyle(ChatFormatting.GREEN));
        }, server);
        return 1;
    }

    /** Stores one locked map per tile and returns the placer data. Server thread only. */
    static PlacerItem.ImageData createMaps(ServerLevel level, Rendered rendered) {
        int[] ids = new int[rendered.tiles().length];
        for (int i = 0; i < ids.length; i++) {
            MapId mapId = level.getFreeMapId();
            // Locked: never redrawn from the world. createForClient is just the plain constructor, fine on the server
            MapItemSavedData data = MapItemSavedData.createForClient((byte) 0, true, level.dimension());
            System.arraycopy(rendered.tiles()[i], 0, data.colors, 0, data.colors.length);
            data.setDirty();
            level.setMapData(mapId, data);
            ids[i] = mapId.id();
        }
        return new PlacerItem.ImageData(rendered.name(), rendered.size().width(), rendered.size().height(), ids);
    }

    /** Builds the placer for an image on the server thread; used by the tests. */
    public static PlacerItem.ImageData createMaps(ServerLevel level, String name, MapRenderer.Size size, byte[][] tiles) {
        return createMaps(level, new Rendered(name, size, tiles));
    }

    private static String displayName(String source) {
        String s = source;
        int q = s.indexOf('?');
        if (ImageLoader.isUrl(s) && q >= 0) s = s.substring(0, q);
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0 && slash < s.length() - 1) s = s.substring(slash + 1);
        return s.length() > 40 ? s.substring(0, 40) + "..." : s;
    }
}
