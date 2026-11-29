package net.imagemaps;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings read from {@code config/imagemaps/config.json}. Missing keys keep their defaults. */
public final class ImageMapsConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Permission level needed for /imagemap create (0 = everyone, 2 = ops). */
    public int commandPermissionLevel = 2;
    /** Whether /imagemap create accepts http(s) URLs in addition to files in the images folder. */
    public boolean allowUrls = true;
    /** Largest image a URL may download, in bytes. */
    public long maxDownloadBytes = 16L * 1024 * 1024;
    /** Largest source image accepted, in pixels per side (guards against decompression bombs). */
    public int maxSourcePixels = 8192;
    /** Largest image in maps (tiles), width times height. */
    public int maxTiles = 100;
    /** Largest width or height in maps. */
    public int maxSide = 16;
    /** fit (keep aspect, transparent bars), fill (keep aspect, crop) or stretch. */
    public String scaleMode = "fit";
    /** Floyd-Steinberg dithering towards the map palette, which looks far better for photos. */
    public boolean dither = true;
    /** Place glow item frames, which keep the image fully lit in the dark. */
    public boolean glowFrames = false;
    /** Make the frames invisible so only the image shows. */
    public boolean invisibleFrames = true;
    /** Fixed frames cannot be broken, rotated or emptied by survival players. */
    public boolean fixedFrames = false;
    /** Remove the placer item from survival players once the image is placed. */
    public boolean consumePlacerInSurvival = true;

    public static ImageMapsConfig load(Path file) {
        ImageMapsConfig config = new ImageMapsConfig();
        try {
            if (Files.exists(file)) {
                ImageMapsConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ImageMapsConfig.class);
                if (read != null) config = read;
            }
        } catch (IOException | JsonParseException e) {
            ImageMaps.LOGGER.error("Could not read {}, using defaults", file, e);
            return config;
        }
        config.sanitize();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(config), StandardCharsets.UTF_8);
        } catch (IOException e) {
            ImageMaps.LOGGER.warn("Could not write {}", file, e);
        }
        return config;
    }

    private void sanitize() {
        commandPermissionLevel = Math.clamp(commandPermissionLevel, 0, 4);
        maxSide = Math.clamp(maxSide, 1, 64);
        maxTiles = Math.clamp(maxTiles, 1, maxSide * maxSide);
        maxSourcePixels = Math.clamp(maxSourcePixels, 128, 32768);
        maxDownloadBytes = Math.max(1024, maxDownloadBytes);
        if (!scaleMode.equals("fit") && !scaleMode.equals("fill") && !scaleMode.equals("stretch")) scaleMode = "fit";
    }
}
