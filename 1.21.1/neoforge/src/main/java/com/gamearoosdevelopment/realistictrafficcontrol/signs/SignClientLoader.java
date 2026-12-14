package com.gamearoosdevelopment.realistictrafficcontrol.signs;

import com.gamearoosdevelopment.realistictrafficcontrol.ModRealisticTrafficControl;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Client-only loader for legacy {@code tc_signpacks/*.zip} sign packs. */
final class SignClientLoader {

    static void loadExternalPacks(SignRepository repository) {
        Path packsDirectory = SignRepository.resolveSignpackDirectory();
        if (!Files.isDirectory(packsDirectory)) {
            return;
        }
        long started = System.currentTimeMillis();
        int packs = 0;
        try (var paths = Files.list(packsDirectory)) {
            for (Path path : paths.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".zip")).toList()) {
                loadPack(repository, path);
                packs++;
            }
        } catch (Exception ex) {
            ModRealisticTrafficControl.LOGGER.error("Could not scan tc_signpacks.", ex);
        }
        ModRealisticTrafficControl.LOGGER.info("Loaded {} external sign pack(s) in {} ms", packs,
                System.currentTimeMillis() - started);
    }

    private static void loadPack(SignRepository repository, Path path) {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry jsonEntry = zip.getEntry("signs.json");
            if (jsonEntry == null) {
                ModRealisticTrafficControl.LOGGER.error("Sign pack {} has no signs.json", path.getFileName());
                return;
            }
            JsonObject json;
            try (InputStream stream = zip.getInputStream(jsonEntry);
                    InputStreamReader reader = new InputStreamReader(stream)) {
                json = JsonParser.parseReader(reader).getAsJsonObject();
            }
            UUID packId = UUID.fromString(json.get("pack_id").getAsString());
            int before = repository.getAllSigns().size();
            repository.processExternalSignFile(json);

            // Index zip entries by sanitized relative path so "(big)" filenames still load.
            Map<String, ZipEntry> bySanitized = indexZipEntries(zip);
            String marker = "/signs/" + packId + "/";
            var signs = repository.getAllSigns();
            // Only textures for signs added by THIS pack — not O(packs × allSigns).
            for (int i = before; i < signs.size(); i++) {
                Sign sign = signs.get(i);
                loadTexture(zip, bySanitized, sign.getFrontImageResourceLocation(), marker);
                loadTexture(zip, bySanitized, sign.getBackImageResourceLocation(), marker);
            }
        } catch (Exception ex) {
            ModRealisticTrafficControl.LOGGER.error("Could not load sign pack {}", path.getFileName(), ex);
        }
    }

    private static Map<String, ZipEntry> indexZipEntries(ZipFile zip) {
        Map<String, ZipEntry> map = new HashMap<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory()) {
                continue;
            }
            String name = entry.getName().replace('\\', '/');
            map.put(SignRepository.sanitizePathSegment(name), entry);
            // Also index basename-only for safety.
            int slash = name.lastIndexOf('/');
            if (slash >= 0) {
                map.putIfAbsent(SignRepository.sanitizePathSegment(name.substring(slash + 1)), entry);
            }
        }
        return map;
    }

    private static void loadTexture(ZipFile zip, Map<String, ZipEntry> bySanitized, ResourceLocation location,
            String marker) {
        if (location == null) {
            return;
        }
        String path = location.getPath();
        int markerIndex = path.indexOf(marker);
        if (markerIndex < 0) {
            return;
        }
        String relative = path.substring(markerIndex + marker.length());
        ZipEntry imageEntry = bySanitized.get(SignRepository.sanitizePathSegment(relative));
        if (imageEntry == null) {
            imageEntry = zip.getEntry(relative);
        }
        if (imageEntry == null) {
            return;
        }
        try (InputStream stream = zip.getInputStream(imageEntry)) {
            NativeImage image = NativeImage.read(stream);
            Minecraft.getInstance().getTextureManager().register(location, new DynamicTexture(image));
        } catch (Exception ex) {
            ModRealisticTrafficControl.LOGGER.warn("Failed to register sign texture {}: {}", relative,
                    ex.toString());
        }
    }

    private SignClientLoader() {
    }
}
