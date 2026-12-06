package com.gtmfissionreactor.data;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.event.AddReloadListenerEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.HashMap;
import java.util.Map;

/**
 * Reads the three numbers of every fuel block from a built-in data pack:
 * data/gtmfissionreactor/fission_fuel/&lt;fresh_block&gt;.json
 *
 * {"max_durability": 5000, "heat_per_face": 2.0, "durability_loss": 1.0}
 *
 * A resource pack with the same path overrides the built-in value. Decayed stages of a chain read
 * the entry of their fresh block and scale heat/loss by the stage factor.
 */
public final class FissionFuelDataLoader extends SimpleJsonResourceReloadListener {
    public static final String FOLDER = "gtmfissionreactor/fission_fuel";
    private static final Logger LOGGER = LogManager.getLogger("GtmFissionReactor");
    private static final Gson GSON = new Gson();
    /** Fresh block id -> its three values. Empty until the first reload. */
    private static final Map<ResourceLocation, FissionFuelData> VALUES = new HashMap<>();

    public FissionFuelDataLoader() {
        super(GSON, FOLDER);
    }

    public static void register(AddReloadListenerEvent event) {
        event.addListener(new FissionFuelDataLoader());
    }

    /** The data-pack value, or null when no entry exists (the block's built-in values are used). */
    public static FissionFuelData get(ResourceLocation freshBlockId) {
        FissionFuelData data = VALUES.get(freshBlockId);
        if (data != null) return data;
        // Some launchers never fire the reload listener for mod data. Read the built-in file straight
        // from this jar as a fallback, so editing data/gtmfissionreactor/fission_fuel/*.json still works.
        java.io.InputStream in = FissionFuelDataLoader.class.getResourceAsStream(
                "/data/" + freshBlockId.getNamespace() + "/fission_fuel/" + freshBlockId.getPath() + ".json");
        if (in == null) return null;
        try {
            JsonObject json = GSON.fromJson(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8),
                    JsonObject.class);
            data = new FissionFuelData(json.get("max_durability").getAsInt(),
                    json.get("heat_per_face").getAsDouble(), json.get("durability_loss").getAsDouble());
            VALUES.put(freshBlockId, data);
            LOGGER.info("Loaded fission fuel data {} from jar: {}", freshBlockId, data);
            return data;
        } catch (JsonParseException | IllegalStateException | NullPointerException e) {
            LOGGER.error("Parsing error loading fission fuel data {}: {}", freshBlockId, e.getMessage());
            return null;
        } finally {
            try { in.close(); } catch (java.io.IOException ignored) {}
        }
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        // Merge instead of clear: a later reload with an empty file set must not wipe loaded values.
        for (Map.Entry<ResourceLocation, JsonElement> entry : files.entrySet()) {
            try {
                JsonObject json = entry.getValue().getAsJsonObject();
                FissionFuelData data = new FissionFuelData(
                        json.get("max_durability").getAsInt(),
                        json.get("heat_per_face").getAsDouble(),
                        json.get("durability_loss").getAsDouble());
                VALUES.put(entry.getKey(), data);
                LOGGER.info("Loaded fission fuel data {}: {}", entry.getKey(), data);
            } catch (JsonParseException | IllegalStateException | NullPointerException e) {
                LOGGER.error("Parsing error loading fission fuel data {}: {}", entry.getKey(), e.getMessage());
            }
        }
    }
}
