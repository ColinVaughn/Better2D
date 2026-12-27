package org.texboobcat.better2d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Better2D {
    public static final String ID = "better2d";
    public static final Logger LOG = LoggerFactory.getLogger("Better2D");

    public static boolean enabled = loadEnabled();

    private Better2D() {
    }

    private static boolean loadEnabled() {
        Path file = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve(ID + ".properties");
        try {
            if (Files.exists(file)) {
                Properties properties = new Properties();
                try (var reader = Files.newBufferedReader(file)) {
                    properties.load(reader);
                }
                return !"false".equalsIgnoreCase(properties.getProperty("enabled", "true").trim());
            }
            Files.createDirectories(file.getParent());
            Files.writeString(file, "# Set to false to render dropped items the vanilla way. Needs a restart.\nenabled=true\n");
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Could not read {}; staying enabled", file, e);
        }
        return true;
    }
}
