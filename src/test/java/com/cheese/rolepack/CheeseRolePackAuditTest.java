package com.cheese.rolepack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class CheeseRolePackAuditTest {

    @Test
    void greenResolvesRoomsBeforeTheCastAndChargesFixedSanWithoutTimeEffects() throws IOException {
        String text = Files.readString(getProjectDir().resolve(
                "src/main/java/com/cheese/rolepack/role/GreenRole.java"));
        String cast = text.substring(text.indexOf("boolean useReturnSkill("), text.indexOf("private record RoomReturn"));
        assertTrue(cast.contains("isEligibleForSkill(target)"));
        assertTrue(cast.contains("green.missing_room"));
        assertTrue(cast.indexOf("green.missing_room") < cast.indexOf("entry.teleport()"));
        assertTrue(cast.indexOf("entry.teleport()") < cast.indexOf("data.consumeUse()"));
        assertTrue(cast.contains("before - SKILL_MOOD_COST"));
        assertTrue(text.contains("SKILL_MOOD_COST = 0.50F"));
        assertFalse(cast.contains("TIME_REWIND") || cast.contains("TIME_STOP") || cast.contains("isTargetBlocked"));
    }

    private static Path getProjectDir() {
        String prop = System.getProperty("cheeserolepack.projectDir");
        assertNotNull(prop, "cheeserolepack.projectDir system property must be set");
        return Path.of(prop);
    }

    private static Path getCompiledMainRoot() throws URISyntaxException {
        URL marker = CheeseRolePack.class.getProtectionDomain().getCodeSource().getLocation();
        assertNotNull(marker, "Compiled main output root should be resolvable");
        return Path.of(marker.toURI());
    }

    @Test
    void testDedicatedServerBytecodeIsolation() throws Exception {
        Path mainRoot = getCompiledMainRoot();
        assertTrue(Files.isDirectory(mainRoot), "Main classes directory should exist: " + mainRoot);

        List<String> violations = new ArrayList<>();
        List<String> forbiddenTokens = List.of(
                "net/minecraft/client/",
                "net/fabricmc/fabric/api/client/",
                "com/mojang/blaze3d/",
                "org/lwjgl/",
                "io/wifi/starrailexpress/client/",
                "org/agmas/noellesroles/client/",
                "com/cheese/rolepack/client/",
                "java/awt/"
        );

        try (Stream<Path> walk = Files.walk(mainRoot)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(classFile -> {
                String rel = mainRoot.relativize(classFile).toString().replace('\\', '/');
                if (rel.startsWith("com/cheese/rolepack/client/")) {
                    return;
                }
                try {
                    for (String utf : extractConstantPoolUtf8(classFile)) {
                        for (String forbidden : forbiddenTokens) {
                            if (utf.contains(forbidden)) {
                                violations.add(rel + " -> " + utf);
                            }
                        }
                    }
                } catch (IOException e) {
                    violations.add(rel + " -> failed to parse class file: " + e.getMessage());
                }
            });
        }

        assertTrue(violations.isEmpty(),
                "Server/common classes must not reference client-only or java.awt classes:\n"
                        + String.join("\n", violations));
    }

    @Test
    void testOptionalModDependencyIsolation() throws Exception {
        Path mainRoot = getCompiledMainRoot();
        List<String> violations = new ArrayList<>();
        List<String> optionalTokens = List.of(
                "com/cowboymod/",
                "com/habitrain/core/game/", "com/habitrain/core/client/", "com/habitrain/core/role/",
                "com/habitrain/core/api/spi/"
        );

        try (Stream<Path> walk = Files.walk(mainRoot)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(classFile -> {
                String rel = mainRoot.relativize(classFile).toString().replace('\\', '/');
                try {
                    for (String utf : extractConstantPoolUtf8(classFile)) {
                        for (String token : optionalTokens) {
                            if (utf.contains(token)) {
                                violations.add(rel + " -> " + utf);
                            }
                        }
                    }
                } catch (IOException e) {
                    violations.add(rel + " -> failed to parse class file: " + e.getMessage());
                }
            });
        }

        assertTrue(violations.isEmpty(),
                "Optional mod references must stay inside com.cheese.rolepack.compat:\n"
                        + String.join("\n", violations));
    }

    @Test
    void testManifestMixinsAndResourcesIntegrity() throws Exception {
        Path projectDir = getProjectDir();
        Path resRoot = projectDir.resolve("src/main/resources");
        Path processedResRoot = projectDir.resolve("build/resources/main");
        Path mainRoot = getCompiledMainRoot();

        Path manifestPath = Files.isRegularFile(processedResRoot.resolve("fabric.mod.json"))
                ? processedResRoot.resolve("fabric.mod.json")
                : resRoot.resolve("fabric.mod.json");
        JsonObject fabricMod = JsonParser.parseString(
                Files.readString(manifestPath, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject depends = fabricMod.getAsJsonObject("depends");
        assertEquals(">=5.1.0", depends.get("starrailexpress").getAsString());
        assertEquals(">=2.2.0", depends.get("habitrain_core").getAsString());
        assertEquals(java.util.Set.of("sre:role_bootstrap", "sre:role_client_bootstrap"),
                fabricMod.getAsJsonObject("entrypoints").keySet().stream().filter(key -> key.contains("role"))
                        .collect(java.util.stream.Collectors.toSet()));
        var providers = fabricMod.getAsJsonObject("entrypoints").getAsJsonArray("sre:role_bootstrap");
        assertEquals(1, providers.size());
        assertTrue(Files.isRegularFile(mainRoot.resolve(providers.get(0).getAsString().replace('.', '/') + ".class")));
        assertEquals(">=0.18.2", depends.get("fabricloader").getAsString());
        assertEquals("1.1.0", fabricMod.get("version").getAsString());

        assertFalse(fabricMod.has("mixins"));
        assertFalse(Files.exists(resRoot.resolve("cheeserolepack.mixins.json")));
        var client = fabricMod.getAsJsonObject("entrypoints").getAsJsonArray("sre:role_client_bootstrap");
        assertTrue(client.asList().stream().anyMatch(value ->
                value.getAsString().equals("com.cheese.rolepack.client.CheeseAudioBootstrap")));
        var gangster = JsonParser.parseString(Files.readString(
                resRoot.resolve("data/cheeserolepack/sre_roles/better_gangster.json"))).getAsJsonObject();
        var audio = gangster.getAsJsonObject("components").getAsJsonObject("starrailexpress:voice_and_audio_rule");
        var suppressed = audio.getAsJsonArray("suppress_ambience_ids").asList().stream()
                .map(JsonElement::getAsString).toList();
        assertTrue(suppressed.contains("starrailexpress:ambient.psycho_drone"));
        assertTrue(suppressed.contains("wathe:ambient.psycho_drone"));

        JsonObject sounds = JsonParser.parseString(
                Files.readString(resRoot.resolve("assets/cheeserolepack/sounds.json"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : sounds.entrySet()) {
            JsonObject eventObj = entry.getValue().getAsJsonObject();
            for (JsonElement soundEl : eventObj.getAsJsonArray("sounds")) {
                String soundName = soundEl.isJsonObject()
                        ? soundEl.getAsJsonObject().get("name").getAsString()
                        : soundEl.getAsString();
                if (soundName.startsWith("cheeserolepack:")) {
                    String relPath = soundName.substring("cheeserolepack:".length());
                    Path ogg = resRoot.resolve("assets/cheeserolepack/sounds/" + relPath + ".ogg");
                    assertTrue(Files.isRegularFile(ogg), "Missing local .ogg sound file: " + ogg);
                }
            }
        }

        JsonObject zh = JsonParser.parseString(
                Files.readString(resRoot.resolve("assets/cheeserolepack/lang/zh_cn.json"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        JsonObject en = JsonParser.parseString(
                Files.readString(resRoot.resolve("assets/cheeserolepack/lang/en_us.json"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertTrue(zh.has("announcement.star.role.green"));
        assertTrue(zh.has("announcement.star.role.better_gangster"));
        assertTrue(zh.has("announcement.star.role.otaku"));
        assertTrue(en.has("announcement.star.role.green"));
        assertTrue(en.has("announcement.star.role.better_gangster"));
        assertTrue(en.has("announcement.star.role.otaku"));
    }

    private static List<String> extractConstantPoolUtf8(Path classFile) throws IOException {
        List<String> strings = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(Files.newInputStream(classFile))) {
            int magic = in.readInt();
            assertEquals(0xCAFEBABE, magic, "Invalid class file magic: " + classFile);
            in.readUnsignedShort();
            in.readUnsignedShort();
            int cpCount = in.readUnsignedShort();
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> strings.add(in.readUTF());
                    case 3, 4 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("Unknown constant pool tag " + tag + " in " + classFile);
                }
            }
        }
        return strings;
    }
}
