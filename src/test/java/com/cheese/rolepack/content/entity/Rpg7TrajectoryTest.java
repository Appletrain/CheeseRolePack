package com.cheese.rolepack.content.entity;

import com.cheese.rolepack.content.item.Rpg7Item;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Rpg7TrajectoryTest {

    @Test
    void rocketGravityIsZeroForStrictStraightFlight() {
        assertEquals(0.0D, Rpg7Item.ROCKET_GRAVITY, 1.0E-9D);
    }

    @Test
    void resolveAimDirectionPrefersPreRecoilClientAimWithinTolerance() {
        // 服务端视角已被客户端后坐力抬高 3°，客户端包内仍携带后坐力前的精确红外线角度
        float preRecoilYaw = 45.0F;
        float preRecoilPitch = 10.0F;
        float serverRecoiledPitch = preRecoilPitch - 3.0F;

        Vec3 resolved = Rpg7TrajectoryMath.resolveAimDirection(
                preRecoilYaw, serverRecoiledPitch, true, preRecoilYaw, preRecoilPitch);
        Vec3 expected = Vec3.directionFromRotation(preRecoilPitch, preRecoilYaw).normalize();

        assertEquals(expected.x, resolved.x, 1.0E-6D);
        assertEquals(expected.y, resolved.y, 1.0E-6D);
        assertEquals(expected.z, resolved.z, 1.0E-6D);
    }

    @Test
    void resolveAimDirectionRejectsSpoofedOrInvalidClientAim() {
        float serverYaw = 0.0F;
        float serverPitch = 0.0F;
        Vec3 expectedServer = Vec3.directionFromRotation(serverPitch, serverYaw).normalize();

        // 偏差 90° 超出 25° 容差，应回退服务端视角
        Vec3 spoofed = Rpg7TrajectoryMath.resolveAimDirection(serverYaw, serverPitch, true, 90.0F, 0.0F);
        assertEquals(expectedServer.x, spoofed.x, 1.0E-6D);
        assertEquals(expectedServer.y, spoofed.y, 1.0E-6D);
        assertEquals(expectedServer.z, spoofed.z, 1.0E-6D);

        // 非有限数值，应回退服务端视角
        Vec3 nanAim = Rpg7TrajectoryMath.resolveAimDirection(serverYaw, serverPitch, true, Float.NaN, 0.0F);
        assertEquals(expectedServer.x, nanAim.x, 1.0E-6D);
        assertEquals(expectedServer.y, nanAim.y, 1.0E-6D);
        assertEquals(expectedServer.z, nanAim.z, 1.0E-6D);
    }

    @Test
    void computeBlockImpactCenterPullsBackSlightlyWithoutPassingStart() {
        Vec3 start = new Vec3(0.0D, 64.0D, 0.0D);
        Vec3 hit = new Vec3(4.0D, 64.0D, 0.0D);

        Vec3 center = Rpg7TrajectoryMath.computeBlockImpactCenter(start, hit);
        assertEquals(3.95D, center.x, 1.0E-6D);
        assertEquals(64.0D, center.y, 1.0E-6D);
        assertEquals(0.0D, center.z, 1.0E-6D);

        // 极近距离贴墙射击（0.02 格）不能回退到起点后方
        Vec3 closeHit = new Vec3(0.02D, 64.0D, 0.0D);
        Vec3 closeCenter = Rpg7TrajectoryMath.computeBlockImpactCenter(start, closeHit);
        assertTrue(closeCenter.x >= start.x && closeCenter.x < closeHit.x);
    }

    @Test
    void sampleTrailPointsProducesContinuousCollinearSamples() {
        Vec3 start = new Vec3(0.0D, 65.0D, 0.0D);
        Vec3 end = new Vec3(4.0D, 65.0D, 0.0D);

        List<Vec3> firstTickPoints = Rpg7TrajectoryMath.sampleTrailPoints(start, end, 0.45D, 0.75D);
        assertTrue(firstTickPoints.size() >= 7);
        assertEquals(0.75D, firstTickPoints.getFirst().x, 1.0E-6D);
        for (Vec3 p : firstTickPoints) {
            assertEquals(65.0D, p.y, 1.0E-6D);
            assertEquals(0.0D, p.z, 1.0E-6D);
            assertTrue(p.x >= 0.75D - 1.0E-6D && p.x <= 4.0D + 1.0E-6D);
        }
    }

    @Test
    void blastParticleDirectionsMatchUnitSphereAndHorizontalRing() {
        List<Vec3> sphere = Rpg7TrajectoryMath.fibonacciSphereDirections(24);
        assertEquals(24, sphere.size());
        for (Vec3 d : sphere) {
            assertEquals(1.0D, d.length(), 1.0E-6D);
        }

        List<Vec3> ring = Rpg7TrajectoryMath.horizontalRingDirections(36);
        assertEquals(36, ring.size());
        for (Vec3 d : ring) {
            assertEquals(0.0D, d.y, 1.0E-9D);
            assertEquals(1.0D, d.length(), 1.0E-6D);
            assertEquals(Rpg7Item.BLAST_RADIUS, d.scale(Rpg7Item.BLAST_RADIUS).length(), 1.0E-5D);
        }
    }

    @Test
    void rpg7TaczAssetsPresentAndExcludeInspectAnimations() throws Exception {
        String projectDirProp = System.getProperty("cheeserolepack.projectDir");
        assertNotNull(projectDirProp);
        Path resRoot = Path.of(projectDirProp).resolve("src/main/resources/assets/cheeserolepack");
        Path geoPath = resRoot.resolve("bedrock/rpg7_geo.json");
        assertTrue(Files.isRegularFile(geoPath));
        var geoBones = JsonParser.parseString(Files.readString(geoPath, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonArray("minecraft:geometry").get(0)
                .getAsJsonObject().getAsJsonArray("bones");
        int rocketCubes = 0;
        for (var el : geoBones) {
            JsonObject bone = el.getAsJsonObject();
            if ("rocket".equals(bone.get("name").getAsString())) {
                rocketCubes = bone.getAsJsonArray("cubes").size();
            }
        }
        // 48 个弹头立方体 + 8 个八棱圆柱推进尾管立方体
        assertTrue(rocketCubes >= 56, "Expected cylindrical booster tail cubes on rocket bone, got " + rocketCubes);

        assertTrue(Files.isRegularFile(resRoot.resolve("textures/item/rpg7_atlas.png")));
        assertFalse(Files.exists(resRoot.resolve("textures/bedrock/rpg7.png")));

        Path animPath = resRoot.resolve("bedrock/rpg7.animation.json");
        assertTrue(Files.isRegularFile(animPath));
        JsonObject anims = JsonParser.parseString(Files.readString(animPath, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("animations");
        assertTrue(anims.has("static_idle"));
        assertTrue(anims.has("draw"));
        assertTrue(anims.has("shoot"));
        assertTrue(anims.has("reload_empty"));
        assertTrue(anims.has("idle"));
        assertTrue(anims.has("walk_forward"));
        assertTrue(anims.has("walk_backward"));
        assertTrue(anims.has("walk_sideway"));
        assertTrue(anims.has("run_start"));
        assertTrue(anims.has("run"));
        assertTrue(anims.has("run_end"));
        assertFalse(anims.has("inspect"));
        assertFalse(anims.has("inspect_empty"));
    }
}
