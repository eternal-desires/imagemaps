package net.imagemaps;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Reads images from the images folder or from http(s) URLs. Runs off the server thread. */
public final class ImageLoader {
    public static final List<String> EXTENSIONS = List.of("png", "jpg", "jpeg", "gif", "bmp");

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private ImageLoader() {
    }

    /** A message for the player, shown instead of a stack trace. */
    public static final class LoadException extends Exception {
        public LoadException(String message) {
            super(message);
        }
    }

    public static boolean isUrl(String source) {
        String lower = source.toLowerCase(Locale.ROOT);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    public static BufferedImage load(String source, Path imagesDir, ImageMapsConfig config) throws LoadException {
        byte[] data = isUrl(source) ? download(source, config) : readFile(source, imagesDir, config);
        return decode(data, config);
    }

    private static byte[] readFile(String name, Path imagesDir, ImageMapsConfig config) throws LoadException {
        Path dir = imagesDir.toAbsolutePath().normalize();
        Path file = dir.resolve(name).normalize();
        if (!file.startsWith(dir)) throw new LoadException("Image names must stay inside the images folder.");
        if (!Files.isRegularFile(file)) throw new LoadException("No image called '" + name + "' in config/imagemaps/images.");
        try {
            if (Files.size(file) > config.maxDownloadBytes) throw new LoadException("That image file is too large.");
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new LoadException("Could not read '" + name + "': " + e.getMessage());
        }
    }

    private static byte[] download(String url, ImageMapsConfig config) throws LoadException {
        if (!config.allowUrls) throw new LoadException("Loading images from URLs is turned off on this server.");
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new LoadException("That is not a valid URL.");
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "ImageMaps-Minecraft-Mod")
                .header("Accept", "image/png,image/jpeg,image/gif,image/bmp,image/*;q=0.8")
                .GET().build();
        try {
            HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() / 100 != 2) throw new LoadException("The server answered HTTP " + response.statusCode() + ".");
                long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                if (declared > config.maxDownloadBytes) throw new LoadException("That image is too large to download.");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > config.maxDownloadBytes) throw new LoadException("That image is too large to download.");
                }
                return out.toByteArray();
            }
        } catch (IOException e) {
            throw new LoadException("Could not download the image: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LoadException("The download was interrupted.");
        }
    }

    private static BufferedImage decode(byte[] data, ImageMapsConfig config) throws LoadException {
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = stream == null ? null : ImageIO.getImageReaders(stream);
            if (readers == null || !readers.hasNext()) throw new LoadException("That is not a PNG, JPEG, GIF or BMP image.");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w > config.maxSourcePixels || h > config.maxSourcePixels)
                    throw new LoadException("That image is " + w + "x" + h + "; the limit is " + config.maxSourcePixels + " pixels per side.");
                BufferedImage image = reader.read(0);
                if (image == null) throw new LoadException("Could not decode the image.");
                return image;
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new LoadException("Could not decode the image: " + e.getMessage());
        }
    }

    /** Image files in the images folder, for command suggestions and /imagemap list. */
    public static List<String> listImages(Path imagesDir) {
        if (!Files.isDirectory(imagesDir)) return List.of();
        try (Stream<Path> files = Files.walk(imagesDir, 3)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        int dot = n.lastIndexOf('.');
                        return dot > 0 && EXTENSIONS.contains(n.substring(dot + 1));
                    })
                    .map(p -> imagesDir.relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }
}
